// Sends every operation in docs/openapi.yaml requests it must refuse (no token, someone else's ids, malformed
// values and bodies) and writes what came back for contract-check.mjs. Nothing sent can change data.
//   node dev-tools/verification/probe.mjs <report.json>      (from the repository root, with the stack and app up)
//   node dev-tools/verification/contract-check.mjs <report.json>
import { readFileSync, writeFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import http from 'node:http';

const env = Object.fromEntries(readFileSync('../../INFRA/platform-infra/.env', 'utf8').split(/\r?\n/)
  .filter(l => /^[A-Z0-9_]+=/.test(l)).map(l => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]));
const send = (host, method, path, headers, body) => new Promise((resolve, reject) => {
  const req = http.request({ host: '127.0.0.1', port: env.TRAEFIK_HTTP_PORT || 80, method, path,
    headers: { host, ...headers, ...(body !== undefined && { 'content-length': Buffer.byteLength(body) }) } }, res => {
    let text = '';
    res.on('data', c => text += c);
    res.on('end', () => { let data = text; try { data = JSON.parse(text); } catch { /* not json */ } resolve({ status: res.statusCode, headers: res.headers, data }); });
  });
  req.on('error', reject);
  req.end(body);
});
const signIn = async user => (await send('auth.platform.localhost', 'POST', '/realms/platform-dev/protocol/openid-connect/token',
  { 'content-type': 'application/x-www-form-urlencoded' }, new URLSearchParams({ grant_type: 'password', client_id: 'platform-core',
    client_secret: env.PLATFORM_CORE_CLIENT_SECRET, username: user, password: env.KEYCLOAK_TEST_USER_PASSWORD, scope: 'openid' }).toString())).data.access_token;

const operations = [];
let path = null;
for (const line of readFileSync('docs/openapi.yaml', 'utf8').split(/\r?\n/)) {
  if (/^  \/\S+:$/.test(line)) path = line.trim().slice(0, -1);
  else if (/^\S/.test(line)) path = null;
  const method = line.match(/^    (get|post|put|patch|delete):/);
  if (path && method) operations.push({ method: method[1].toUpperCase(), path });
}

const admin = await signIn('admin@example.test');
const user = await signIn('dev@example.test');
const csrf = randomUUID();
const results = [];
const mine = (await send('api.platform.localhost', 'GET', '/api/v1/me/tenants', { authorization: `Bearer ${admin}` })).data;
const ownTenant = (mine.items ?? mine)[0]?.tenantId ?? (mine.items ?? mine)[0]?.id ?? randomUUID();

async function probe(operation, token, tenant, ids, body, extra) {
  const url = operation.path.replace('{capabilityCode}', 'NOPE').replace(/\{[^}]+\}/g, ids);
  const headers = { 'x-xsrf-token': csrf, cookie: `XSRF-TOKEN=${csrf}`, 'idempotency-key': randomUUID(),
    ...(token && { authorization: `Bearer ${token}` }), ...(tenant && { 'x-tenant-id': tenant }),
    ...(body !== undefined && { 'content-type': 'application/json' }), ...extra };
  const response = await send('api.platform.localhost', operation.method, url, headers, body);
  results.push({ request: { method: operation.method, url: `http://api.platform.localhost${url}` }, response });
}

for (const operation of operations) {
  const writes = ['POST', 'PUT', 'PATCH'].includes(operation.method);
  const body = writes ? '{' : undefined;
  const none = writes ? '{}' : undefined;
  const unknown = randomUUID();
  await probe(operation, null, ownTenant, unknown, none);
  await probe(operation, user, ownTenant, unknown, none);
  await probe(operation, admin, ownTenant, unknown, body);
  await probe(operation, admin, ownTenant, unknown, none);
  await probe(operation, admin, ownTenant, 'not-a-uuid', none);
  await probe(operation, admin, undefined, unknown, none);
  // Chat customers: a made-up session, so that the session and the widget checks are what refuses
  if (operation.path.startsWith('/api/v1/chat/widget/')) {
    const forged = { origin: 'https://evil.example', 'x-chat-session': `${ownTenant}.${'A'.repeat(43)}` };
    await probe(operation, null, undefined, unknown, none, forged);
    await probe(operation, null, undefined, 'not-a-uuid', none, forged);
    await probe(operation, null, undefined, unknown, body, { origin: forged.origin, 'x-chat-session': 'garbage' });
  }
}

writeFileSync(process.argv[2], JSON.stringify(results));
const server = results.filter(r => r.response.status >= 500);
server.forEach(r => console.log(`server error ${r.response.status}: ${r.request.method} ${r.request.url}`));
console.log(`${results.length} hostile requests to ${operations.length} operations, ${server.length} server errors`);
