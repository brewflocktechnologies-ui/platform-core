// Restarts and stops the parts under a running platform and checks what the API does meanwhile. Local only.
//   node dev-tools/verification/reliability.mjs        (from the repository root, with the stack and the app up)
// Containers are stopped and started, never removed: no data is deleted. Passwords are read from
// platform-infra's .env and never printed.
import { readFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import http from 'node:http';

const env = Object.fromEntries(readFileSync('../../INFRA/platform-infra/.env', 'utf8').split(/\r?\n/)
  .filter(l => /^[A-Z0-9_]+=/.test(l)).map(l => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]));
const docker = (...args) => execFileSync('docker', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
const pause = ms => new Promise(r => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok || !detail ? '' : `  (${detail})`}`);
  if (!ok) failed++;
};

const call = (host, method, path, { headers = {}, body, timeout = 20000 } = {}) => new Promise(resolve => {
  const req = http.request({ host: '127.0.0.1', port: env.TRAEFIK_HTTP_PORT || 80, method, path,
    headers: { host, ...headers, ...(body && { 'content-length': Buffer.byteLength(body) }) } }, res => {
    let text = '';
    res.on('data', c => text += c);
    res.on('end', () => { let data = text; try { data = JSON.parse(text); } catch { /* not json */ } resolve({ status: res.statusCode, data }); });
  });
  req.setTimeout(timeout, () => req.destroy());
  req.on('error', () => resolve({ status: 0 }));
  req.end(body);
});
const signIn = async user => (await call('auth.platform.localhost', 'POST', '/realms/platform-dev/protocol/openid-connect/token',
  { headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams({ grant_type: 'password',
    client_id: 'platform-core', client_secret: env.PLATFORM_CORE_CLIENT_SECRET, username: user,
    password: env.KEYCLOAK_TEST_USER_PASSWORD, scope: 'openid' }).toString() })).data?.access_token;
let token;
let tenant;
const api = (method, path, body, extra = {}) => call('api.platform.localhost', method, path,
  { headers: { authorization: `Bearer ${token}`, ...(body && { 'content-type': 'application/json' }), ...extra }, body });
const read = () => api('GET', `/api/v1/tenants/${tenant}/entitlements`);
async function until(what, probe, seconds = 120) {
  const started = Date.now();
  while (Date.now() - started < seconds * 1000) {
    if (await probe()) return Math.round((Date.now() - started) / 1000);
    await pause(1000);
  }
  return undefined;
}
async function healthy(container) {
  return until(container, async () => docker('inspect', '-f', '{{.State.Health.Status}}', container) === 'healthy', 180);
}
const recovered = async (name, probe) => {
  const seconds = await until(name, probe);
  check(`${name}${seconds === undefined ? '' : ` after ${seconds} s`}`, seconds !== undefined);
};
const ok = async () => (await read()).status === 200;

token = await signIn('admin@example.test');
const me = (await api('GET', '/api/v1/me')).data;
tenant = (await api('POST', '/api/v1/tenants', JSON.stringify({ tenantKey: `reliability-${Date.now().toString(36)}`,
  name: 'Reliability', ownerUserId: me.userId }), { 'idempotency-key': `reliability-${Date.now()}` })).data.id;
check('a tenant to work with', Boolean(tenant) && await ok());

console.log('== application restart');
docker('restart', 'platform-core-service');
await recovered('the API answers again, data kept', ok);

console.log('== Keycloak down, then back');
docker('stop', 'platform-keycloak');
check('a token already issued still works', await ok());
check('nobody new can sign in', !(await signIn('dev@example.test')));
docker('start', 'platform-keycloak');
await healthy('platform-keycloak');
await recovered('sign-in works again', async () => Boolean(await signIn('dev@example.test')));

console.log('== database down, then back');
docker('stop', 'platform-db-local');
const down = await read();
check('a read is refused while the database is down, nothing is granted', down.status !== 200, `HTTP ${down.status}`);
check('the application process stays up', docker('inspect', '-f', '{{.State.Running}}', 'platform-core-service') === 'true');
docker('start', 'platform-db-local');
await healthy('platform-db-local');
await recovered('the API answers again without a restart', ok);
const logins = [];
for (let i = 0; i < 10; i++) logins.push(Boolean(await signIn('dev@example.test')));
check('every sign-in works after the database restart', logins.every(Boolean), `${logins.filter(l => !l).length} of 10 refused`);

for (const [name, container] of [['Unleash', 'platform-unleash'], ['Valkey', 'platform-valkey'], ['SeaweedFS', 'platform-seaweedfs']]) {
  console.log(`== ${name} down, then back`);
  docker('stop', container);
  const during = await read();
  check(`the API keeps answering without ${name}`, during.status === 200, `HTTP ${during.status}`);
  const capability = await api('GET', `/api/v1/tenants/${tenant}/capabilities/HUMAN_CHAT`);
  check(`human chat stays allowed without ${name}`, capability.data?.allowed === true);
  docker('start', container);
  check(`${name} is healthy again`, await healthy(container) !== undefined);
}

console.log('== concurrency through the gateway');
const key = `race-${Date.now()}`;
const create = () => api('POST', '/api/v1/tenants', JSON.stringify({ tenantKey: `race-${key.slice(-8)}`, name: 'Race', ownerUserId: me.userId }),
  { 'idempotency-key': key });
const creations = await Promise.all(Array.from({ length: 10 }, create));
check('10 identical creations make one tenant',
  creations.filter(r => r.status === 201).length === 1 && creations.every(r => r.status === 200 || r.status === 201)
  && new Set(creations.map(r => r.data.id)).size === 1, creations.map(r => r.status).join(','));
const raced = creations[0].data.id;
const inRaced = { 'x-tenant-id': raced };
const userToken = await signIn('dev@example.test');
const user = (await call('api.platform.localhost', 'GET', '/api/v1/me', { headers: { authorization: `Bearer ${userToken}` } })).data;
const adds = await Promise.all(Array.from({ length: 8 }, () => api('POST', '/api/v1/memberships',
  JSON.stringify({ userId: user.userId, role: 'MEMBER' }), inRaced)));
const members = (await api('GET', '/api/v1/memberships', undefined, inRaced)).data;
check('8 concurrent adds make one membership', adds.every(r => r.status === 200) && members.total === 2, `${adds.map(r => r.status)} total ${members.total}`);

console.log(failed ? `${failed} CHECKS FAILED` : 'ALL CHECKS PASSED');
process.exit(failed ? 1 : 0);
