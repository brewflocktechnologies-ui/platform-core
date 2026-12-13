// End-to-end demonstration of PRODUCTOPS-3 through the gateway, with real NATS and Centrifugo.
// Needs: platform-infra stack up, setup-db.sh just run, and the app running against that database.
// It restarts the platform-centrifugo and platform-nats containers. Exit code 0 = every check passed.
import dns from 'node:dns';
import {execFileSync} from 'node:child_process';
import {randomUUID} from 'node:crypto';

// Node does not resolve *.localhost on every system; browsers and curl do
const lookup = dns.lookup;
dns.lookup = (host, options, callback) =>
    lookup(host.endsWith('.localhost') ? 'localhost' : host, options, callback);

const BASE = process.env.BASE_URL ?? 'http://api.platform.localhost';
const INBOX = '11111111-1111-4111-8111-111111111111';
const AGENTS = ['aaaaaaa1-0000-4000-8000-000000000001', 'aaaaaaa2-0000-4000-8000-000000000002'];
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
let failures = 0;

function check(name, ok, detail = '') {
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok || !detail ? '' : `  (${detail})`}`);
    if (!ok) failures++;
}

async function until(condition, timeoutMs = 30000) {
    const end = Date.now() + timeoutMs;
    while (Date.now() < end) {
        if (await condition()) return true;
        await sleep(250);
    }
    return false;
}

// The server issues the CSRF token as a cookie; every write sends it back in a header as well
const issued = (await fetch(BASE + '/actuator/info')).headers.getSetCookie().find(c => c.startsWith('XSRF-TOKEN='));
if (!issued) throw new Error('no XSRF-TOKEN cookie from /actuator/info');
const xsrf = issued.slice('XSRF-TOKEN='.length).split(';')[0];
const CSRF = {Cookie: `XSRF-TOKEN=${xsrf}`, 'X-XSRF-TOKEN': xsrf};

async function http(method, path, headers, body, tenant = 'default-org', csrf = CSRF) {
    const response = await fetch(BASE + path, {
        method,
        headers: {'X-Tenant-Key': tenant, ...csrf, ...headers, ...(body && {'Content-Type': 'application/json'})},
        body: body && JSON.stringify(body)
    });
    const text = await response.text();
    return {status: response.status, data: text ? JSON.parse(text) : null};
}

const asAgent = (id, method, path, body) => http(method, `/chat/agent${path}`, {'X-Agent-Id': id}, body);
const asVisitor = (v, method, path = '', body) =>
    http(method, `/chat/visitor/conversations/${v.id}${path}`, {'X-Visitor-Token': v.token}, body);
const message = content => ({content, clientMessageId: randomUUID()});
const contents = response => response.data.map(m => m.content);
const state = async v => (await asVisitor(v, 'GET')).data;

async function start(name, text) {
    const {status, data} = await http('POST', '/chat/visitor/conversations', {},
        {inboxId: INBOX, displayName: name, message: text, clientMessageId: randomUUID()});
    if (status !== 201) throw new Error(`start failed: ${status} ${JSON.stringify(data)}`);
    return {id: data.conversationId, token: data.visitorToken};
}

/** Connects to Centrifugo through the gateway and collects pushed events. */
async function browser(tokenResponse) {
    const events = [];
    const socket = new WebSocket(`${BASE.replace(/^http/, 'ws')}/connection/websocket`);
    let connected = false;
    socket.onopen = () => socket.send(JSON.stringify({id: 1, connect: {token: tokenResponse.data.token}}));
    socket.onmessage = ({data}) => {
        for (const line of data.split('\n').filter(Boolean)) {
            const reply = JSON.parse(line);
            if (reply.connect) connected = true;
            else if (reply.push?.pub) events.push(reply.push.pub.data);
            else if (Object.keys(reply).length === 0) socket.send('{}');
        }
    };
    if (!await until(() => connected, 10000)) throw new Error('WebSocket did not connect through the gateway');
    return {events, close: () => socket.close()};
}

const psql = sql => execFileSync('docker',
    ['exec', 'platform-db-local', 'psql', '-U', 'postgres', '-d', 'platform_e2e', '-Atc', sql]).toString().trim();
const docker = (...args) => execFileSync('docker', args, {stdio: 'ignore'});
const pendingOutbox = () => Number(psql('select count(*) from platform.chat_outbox_event where published_at is null'));
const undelivered = () => Number(psql(`select count(*) from platform.chat_outbox_event o where not exists
    (select 1 from platform.chat_event_consumer_checkpoint c where c.event_id = o.id)`));

// 1-2. Two customers start conversations; with no agent online they wait in the queue
const ana = await start('Ana', 'My order is missing');
const ben = await start('Ben', 'I cannot sign in');
check('two conversations start and are queued',
    (await state(ana)).assignmentStatus === 'QUEUED' && (await state(ben)).assignmentStatus === 'QUEUED');
check('the agent sees both in the queue', (await asAgent(AGENTS[0], 'GET', '/queue')).data.length === 2);

const anaBrowser = await browser(await asVisitor(ana, 'GET', '/realtime-token'));
const desks = [];
for (const agent of AGENTS) desks.push(await browser(await asAgent(agent, 'GET', '/realtime-token')));

// 3-4. Two agents come online and are allocated automatically
for (const agent of AGENTS) await asAgent(agent, 'PUT', '/status', {availability: 'ONLINE'});
check('both conversations are allocated automatically', await until(async () =>
    (await state(ana)).assignmentStatus === 'ASSIGNED' && (await state(ben)).assignmentStatus === 'ASSIGNED'));
const agentOf = v => psql(`select assigned_agent_id from platform.chat_conversation where id = '${v.id}'`);
const anaAgent = agentOf(ana);
const anaDesk = desks[AGENTS.indexOf(anaAgent)];
check('one conversation per agent', anaAgent !== agentOf(ben));
check('the customer is told nothing about the agent', !JSON.stringify(await state(ana)).includes(anaAgent));

// 5. Realtime messages in both directions
const reply = await asAgent(anaAgent, 'POST', `/conversations/${ana.id}/messages`, message('Looking into it'));
const note = await asAgent(anaAgent, 'POST', `/conversations/${ana.id}/messages`,
    {...message('VIP customer'), visibility: 'INTERNAL'});
const thanks = await asVisitor(ana, 'POST', '/messages', message('Thank you'));
const got = (desk, id) => desk.events.some(e => e.data?.messageId === id);
check('the customer receives the agent reply over WebSocket', await until(() => got(anaBrowser, reply.data.id)));
check('the agent receives the customer message over WebSocket', await until(() => got(anaDesk, thanks.data.id)));
await sleep(1500);
check('the internal note never reaches the customer',
    !got(anaBrowser, note.data.id) && !contents(await asVisitor(ana, 'GET', '/messages')).includes('VIP customer'));

// Idempotent retry
const once = message('Sent once');
const first = await asVisitor(ana, 'POST', '/messages', once);
const retry = await asVisitor(ana, 'POST', '/messages', once);
check('a retried message is stored once', first.data.id === retry.data.id
    && contents(await asVisitor(ana, 'GET', '/messages')).filter(c => c === 'Sent once').length === 1);

// 6. History survives a refresh (a fresh read from the database)
check('history is complete and ordered after a refresh', JSON.stringify(contents(await asVisitor(ana, 'GET', '/messages')))
    === JSON.stringify(['My order is missing', 'Looking into it', 'Thank you', 'Sent once']));

// 7. Capacity: both agents are full, so a third customer waits
const cal = await start('Cal', 'Refund please');
await sleep(2500);
check('capacity is enforced: the third conversation waits', (await state(cal)).assignmentStatus === 'QUEUED');
check('no agent exceeds capacity', psql('select max(active_count) from platform.chat_agent_profile') === '1');

// 8-9. Resolving frees capacity and the waiting conversation is allocated
const resolved = await asAgent(anaAgent, 'POST', `/conversations/${ana.id}/resolve`);
check('a conversation is resolved', resolved.status === 204 && (await state(ana)).status === 'RESOLVED');
check('the waiting conversation is allocated to the freed agent',
    await until(() => agentOf(cal) === anaAgent));

// 10. Centrifugo restart loses no message
docker('stop', 'platform-centrifugo');
const whileDown = await asVisitor(ben, 'POST', '/messages', message('Sent while Centrifugo is down'));
docker('start', 'platform-centrifugo');
check('a message is accepted while Centrifugo is down', whileDown.status === 200);
check('its event is delivered after Centrifugo returns', await until(() => undelivered() === 0, 120000),
    `${undelivered()} undelivered`);

// 11. NATS restart loses no committed message
docker('stop', 'platform-nats');
const noNats = await asVisitor(ben, 'POST', '/messages', message('Sent while NATS is down'));
await sleep(1500);
const waiting = pendingOutbox();
docker('start', 'platform-nats');
check('a message is accepted while NATS is down and waits in the outbox', noNats.status === 200 && waiting >= 1,
    `status ${noNats.status}, pending ${waiting}`);
check('the outbox drains and is delivered after NATS returns', await until(() => undelivered() === 0, 120000),
    `${pendingOutbox()} unpublished, ${undelivered()} undelivered`);
const benHistory = contents(await asVisitor(ben, 'GET', '/messages'));
check('nothing sent during the outages is missing', ['Sent while Centrifugo is down', 'Sent while NATS is down']
    .every(c => benHistory.includes(c)));

// 12. Cross-tenant access is rejected
const foreign = await http('GET', `/chat/visitor/conversations/${ben.id}/messages`,
    {'X-Visitor-Token': ben.token}, undefined, 'other-org');
const foreignAgent = await http('GET', '/chat/agent/me', {'X-Agent-Id': AGENTS[0]}, undefined, 'other-org');
const otherVisitor = await http('GET', `/chat/visitor/conversations/${ben.id}/messages`,
    {'X-Visitor-Token': cal.token});
check('another tenant cannot read the conversation', foreign.status === 403 && foreignAgent.status === 404,
    `${foreign.status} ${foreignAgent.status}`);
check('another customer cannot read the conversation', otherVisitor.status === 404, `${otherVisitor.status}`);

anaBrowser.close();
desks.forEach(desk => desk.close());
console.log(failures === 0 ? 'ALL CHECKS PASSED' : `${failures} CHECK(S) FAILED`);
process.exit(failures === 0 ? 0 : 1);
