// Stops and restarts what chat runs on and checks that nothing committed is lost and the queue resumes; then the
// database invariants. Local only, with the stack (profiles identity and chat-sim) and the app's container up.
//   node dev-tools/verification/chat-recovery.mjs               (from the repository root)
//   node dev-tools/verification/chat-recovery.mjs --invariants  only the invariants, over every chat row
// Containers are stopped and started, never removed. Passwords are read by chat-setup from platform-infra's .env.
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { ORIGIN, call, setup, token } from '../../../../INFRA/platform-infra/tests/chat-setup.mjs';
import { realtime } from '../../../../INFRA/platform-infra/tests/chat-simulator/js/realtime.js';

const docker = (...args) => execFileSync('docker', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim();
const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
let failed = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok || !detail ? '' : `  (${detail})`}`);
  if (!ok) failed++;
};

// Read only, as the database administrator: row-level security would hide other tenants from the application role
const sql = query => docker('exec', 'platform-db-local', 'psql', '-U', 'postgres', '-d', 'platform', '-Atc', query);
const INVARIANTS = {
  'agent counters match their assignments': `SELECT count(*) FROM platform.chat_agent a CROSS JOIN LATERAL (
    SELECT count(*) FILTER (WHERE status = 'ACTIVE') active, count(*) FILTER (WHERE status = 'OFFERED') offered
    FROM platform.chat_assignment x WHERE x.tenant_id = a.tenant_id AND x.agent_user_id = a.user_id) n
    WHERE a.active_count <> n.active OR a.reserved_count <> n.offered`,
  'no agent over capacity': `SELECT count(*) FROM platform.chat_agent WHERE active_count + reserved_count > max_concurrent`,
  'at most one current assignment per conversation': `SELECT count(*) FROM (SELECT 1 FROM platform.chat_assignment
    WHERE status IN ('OFFERED', 'ACTIVE') GROUP BY conversation_id HAVING count(*) > 1) d`,
  'at most one current queue entry per conversation': `SELECT count(*) FROM (SELECT 1 FROM platform.chat_queue_entry
    WHERE status IN ('WAITING', 'OFFERED') GROUP BY conversation_id HAVING count(*) > 1) d`,
  'a conversation state agrees with its queue entry and assignment': `SELECT count(*) FROM platform.chat_conversation c
    CROSS JOIN LATERAL (SELECT
      (SELECT status FROM platform.chat_queue_entry q WHERE q.conversation_id = c.id AND q.status IN ('WAITING', 'OFFERED')) entry,
      (SELECT status FROM platform.chat_assignment a WHERE a.conversation_id = c.id AND a.status IN ('OFFERED', 'ACTIVE')) held) s
    WHERE coalesce(s.entry, '-') || ' ' || coalesce(s.held, '-') <> CASE
      WHEN c.lifecycle = 'CLOSED' OR c.handling_state = 'UNASSIGNED' THEN '- -' WHEN c.handling_state = 'QUEUED' THEN 'WAITING -'
      WHEN c.handling_state = 'OFFERED' THEN 'OFFERED OFFERED' ELSE '- ACTIVE' END`,
  'message sequences have no gap or repeat': `SELECT count(*) FROM platform.chat_conversation c CROSS JOIN LATERAL (
    SELECT count(*) n, coalesce(max(conversation_seq), 0) top, count(DISTINCT conversation_seq) d
    FROM platform.chat_message m WHERE m.conversation_id = c.id) m
    WHERE m.n <> m.top OR m.d <> m.n OR c.last_message_seq <> m.top`,
  'no event given up on': `SELECT count(*) FROM platform.chat_outbox WHERE status = 'DEAD'`,
  'no event left unpublished for a minute': `SELECT count(*) FROM platform.chat_outbox
    WHERE status <> 'PUBLISHED' AND created_at < now() - interval '1 minute'`,
};

function invariants() {
  console.log('== database invariants');
  for (const [name, query] of Object.entries(INVARIANTS)) {
    const broken = sql(query);
    check(name, broken === '0', `${broken} rows`);
  }
  console.log(`      over ${sql('SELECT count(*) FROM platform.chat_conversation')} conversations, `
    + `${sql('SELECT count(*) FROM platform.chat_message')} messages, `
    + `${sql('SELECT count(*) FROM platform.chat_assignment')} assignments`);
}

async function until(probe, seconds = 120) {
  const started = Date.now();
  while (Date.now() - started < seconds * 1000) {
    try {
      if (await probe()) return Math.round((Date.now() - started) / 100) / 10;
    } catch { /* not there yet */ }
    await pause(500);
  }
  return undefined;
}
async function recovered(name, probe, seconds) {
  const took = await until(probe, seconds);
  check(`${name}${took === undefined ? '' : ` after ${took} s`}`, took !== undefined);
}
const healthy = container => until(() => docker('inspect', '-f', '{{.State.Health.Status}}', container) === 'healthy', 180);

async function api(method, path, options) {
  return call(method, `/api/v1/chat${path}`, options);
}

async function scenario() {
  const fixture = await setup('chat-recovery');
  const workspace = `/workspaces/${fixture.workspaceId}`;
  const supervisor = { bearer: await token('admin'), tenant: fixture.tenantId };
  const agent = { bearer: await token('agent01'), tenant: fixture.tenantId };
  const clientSession = randomUUID();
  const beat = () => api('PUT', `/agents/me/sessions/${clientSession}`, agent).catch(() => {});
  const closeAll = async () => {
    for (const c of (await api('GET', `${workspace}/conversations?lifecycle=OPEN&limit=100`, supervisor)).data.items) {
      await api('POST', `${workspace}/conversations/${c.id}/close`, supervisor);
    }
  };
  await closeAll();
  await beat();
  const timer = setInterval(beat, 10000);
  await api('PUT', '/agents/me/status', { ...agent, body: { status: 'AVAILABLE' } });

  const origin = { origin: ORIGIN };
  const boot = (await api('POST', '/widget/bootstrap', { headers: origin, body: { widgetKey: fixture.widgetKey } })).data;
  const visitor = { headers: { ...origin, 'x-chat-session': boot.sessionToken } };
  const events = [];
  const socket = realtime({ getToken: async () => {
    const reply = await api('POST', '/widget/realtime/token', visitor);
    if (reply.status !== 200) throw Object.assign(new Error(`token ${reply.status}`), { status: reply.status });
    return reply.data;
  }, onEvent: event => events.push(event) });
  const pushed = seq => () => events.some(e => e.type === 'message.created' && e.seq === seq);

  const offer = () => until(async () => {
    for (const o of (await api('GET', '/agents/me/offers', agent)).data.items) {
      return (await api('POST', `${workspace}/assignments/${o.id}/accept`, agent)).status === 200;
    }
  }, 60);

  try {
    const first = await api('POST', '/widget/conversations', { ...visitor, body: { clientMessageId: randomUUID(), body: 'one' } });
    check('a conversation is opened, offered and accepted', first.status === 201 && await offer() !== undefined);
    const id = first.data.id;
    const path = `/widget/conversations/${id}/messages`;
    const send = body => api('POST', path, { ...visitor, body: { clientMessageId: randomUUID(), body } });
    const after = async seq => (await api('GET', `${path}?afterSeq=${seq}`, visitor)).data.items.map(m => m.body);
    const unpublished = () => sql(`SELECT count(*) FROM platform.chat_outbox WHERE aggregate_id = '${id}' AND status <> 'PUBLISHED'`);

    // The setup's own events must be out, or they sit in the outbox beside the one under test
    await until(() => unpublished() === '0');
    console.log('== NATS down, then back');
    docker('stop', 'platform-nats');
    const during = await send('while NATS is down');
    check('a message is stored while NATS is down', during.status === 201, `HTTP ${during.status}`);
    await pause(3000);
    check('its event waits in the outbox, no attempt burnt',
      sql(`SELECT count(*) || ' ' || coalesce(max(attempts), 0) FROM platform.chat_outbox WHERE aggregate_id = '${id}' AND status = 'PENDING'`) === '1 0');
    docker('start', 'platform-nats');
    await healthy('platform-nats');
    await recovered('the outbox drains', () => unpublished() === '0');
    await recovered('and the message is pushed', pushed(during.data.seq));

    console.log('== Centrifugo down, then back');
    docker('stop', 'platform-centrifugo');
    const blind = await send('while Centrifugo is down');
    check('a message is stored while Centrifugo is down', blind.status === 201, `HTTP ${blind.status}`);
    check('REST catches up with afterSeq', (await after(during.data.seq)).join() === 'while Centrifugo is down');
    docker('start', 'platform-centrifugo');
    await healthy('platform-centrifugo');
    await pause(3000);
    let probe;
    await recovered('the socket reconnects and gets live messages again', async () => {
      probe = (await send(`after ${randomUUID()}`)).data;
      await pause(1500);
      return pushed(probe.seq)();
    });

    console.log('== application restart');
    const waiting = (await api('POST', '/widget/conversations',
      { ...visitor, body: { clientMessageId: randomUUID(), body: 'queued across a restart' } })).data;
    await api('PUT', '/agents/me/status', { ...agent, body: { status: 'BUSY' } });
    docker('restart', 'platform-core-service');
    await recovered('the API answers again with the messages', async () => (await after(probe.seq - 1)).length === 1);
    await beat();
    await api('PUT', '/agents/me/status', { ...agent, body: { status: 'AVAILABLE' } });
    check('what waited in the queue is offered and accepted', await offer() !== undefined, 'no offer in 60 s');
    check('and is with the agent', (await api('GET', `/widget/conversations/${waiting.id}`, visitor)).data.handlingState === 'HUMAN_ACTIVE');

    console.log('== database down, then back');
    docker('stop', 'platform-db-local');
    const refused = await send('while the database is down');
    check('a send is refused while the database is down', refused.status >= 500, `HTTP ${refused.status}`);
    docker('start', 'platform-db-local');
    await healthy('platform-db-local');
    await recovered('the API answers again without a restart', async () => (await api('GET', `/widget/conversations/${id}`, visitor)).status === 200);
    const back = await send('after the database');
    check('messages continue in sequence', back.status === 201 && back.data.seq === probe.seq + 1, `HTTP ${back.status} seq ${back.data?.seq}`);
    await recovered('and are pushed live', pushed(back.data.seq));
    await until(() => unpublished() === '0');
  } finally {
    clearInterval(timer);
    socket.stop();
    await api('PUT', '/agents/me/status', { ...agent, body: { status: 'OFFLINE' } }).catch(() => {});
    await api('DELETE', `/agents/me/sessions/${clientSession}`, agent).catch(() => {});
    await closeAll().catch(error => console.log(`cleanup: ${error.message}`));
  }
}

if (!process.argv.includes('--invariants')) await scenario();
invariants();
console.log(failed ? `${failed} CHECKS FAILED` : 'ALL CHECKS PASSED');
process.exit(failed ? 1 : 0);
