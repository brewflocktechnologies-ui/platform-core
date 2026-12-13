// Contract test of every operation with Microcks. The chat operations have no examples in the code because
// their ids and tokens only exist at runtime, so this creates the data and uploads the examples.
// Needs: setup-db.sh just run, the app on :8081 against that database, and
// `docker compose --profile tools up -d microcks` in INFRA/platform-infra. Exit code 0 = every operation passed.
import {randomUUID} from 'node:crypto';

const APP = process.env.APP_URL ?? 'http://localhost:8081';
const MICROCKS = process.env.MICROCKS_URL ?? 'http://localhost:8585';
const INBOX = '11111111-1111-4111-8111-111111111111';
const [A1, A2] = ['aaaaaaa1-0000-4000-8000-000000000001', 'aaaaaaa2-0000-4000-8000-000000000002'];
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function json(url, method = 'GET', body, headers = {}) {
    const response = await fetch(url, {
        method,
        headers: {...headers, ...(body && {'Content-Type': 'application/json'})},
        body: body && JSON.stringify(body)
    });
    const text = await response.text();
    if (!response.ok) throw new Error(`${method} ${url}: ${response.status} ${text}`);
    return text ? JSON.parse(text) : null;
}

// Any matching cookie and header pair is accepted: another site can set neither
const CSRF = {Cookie: 'XSRF-TOKEN=contract', 'X-XSRF-TOKEN': 'contract'};
const api = (path, method, body, headers) =>
    json(APP + path, method, body, {'X-Tenant-Key': 'default-org', ...CSRF, ...headers});
const start = name => api('/chat/visitor/conversations', 'POST',
    {inboxId: INBOX, displayName: name, message: 'Contract test', clientMessageId: randomUUID()});

// A1 holds one conversation (read and written), A2 one to resolve, and a third stays free to claim.
// A2 claims it, once resolving has freed its capacity.
const agentStatus = (id, availability) => api('/chat/agent/status', 'PUT', {availability}, {'X-Agent-Id': id});
const assignedTo = async id => (await api('/chat/agent/conversations', 'GET', undefined, {'X-Agent-Id': id}))[0];
async function assigned(agent) {
    for (let i = 0; i < 40; i++) {
        const conversation = await assignedTo(agent);
        if (conversation) return conversation.id;
        await sleep(250);
    }
    throw new Error(`no conversation assigned to ${agent}`);
}

const first = await start('Contract A');
await agentStatus(A1, 'ONLINE');
const firstId = await assigned(A1);
const second = await start('Contract B');
await agentStatus(A2, 'ONLINE');
const secondId = await assigned(A2);
if (firstId !== first.conversationId || secondId !== second.conversationId) {
    throw new Error('database is not fresh: run setup-db.sh again');
}

const spec = await json(`${APP}/v3/api-docs`);
const serviceId = `${spec.info.title}:${spec.info.version}`;

/** Uploads one APIExamples artifact: operation name -> {parameters, body, status, response}. */
async function upload(operations) {
    const examples = Object.fromEntries(Object.entries(operations).map(([operation, e]) => {
        // Microcks takes only path and query values as parameters; everything else is a header
        const {id, ...headers} = e.parameters;
        return [operation, {chat: {
            request: {
                ...(id && {parameters: {id}}),
                headers: {...headers, ...(e.body && {'Content-Type': 'application/json'})},
                ...(e.body && {body: e.body})
            },
            response: {status: e.status ?? 200, ...(e.status !== 204 && {mediaType: 'application/json', body: ''})}
        }}];
    }));
    // Microcks recognises the artifact by its YAML header; the JSON values are valid YAML
    const yaml = ['apiVersion: mocks.microcks.io/v1alpha1', 'kind: APIExamples',
        `metadata: ${JSON.stringify({name: spec.info.title, version: spec.info.version})}`,
        `operations: ${JSON.stringify(examples)}`].join('\n');
    const form = new FormData();
    form.append('file', new Blob([yaml], {type: 'application/yaml'}), 'chat.apiexamples.yaml');
    const response = await fetch(`${MICROCKS}/api/artifact/upload?mainArtifact=false`, {method: 'POST', body: form});
    if (!response.ok) throw new Error(`upload: ${response.status} ${await response.text()}`);
}

async function contract(operations) {
    const test = await json(`${MICROCKS}/api/tests`, 'POST', {
        serviceId, testEndpoint: process.env.TEST_ENDPOINT ?? 'http://host.docker.internal:8081',
        runnerType: 'OPEN_API_SCHEMA', timeout: 20000, ...(operations && {filteredOperations: operations}),
        operationsHeaders: {globals: Object.entries(CSRF).map(([name, values]) => ({name, values}))}
    });
    let result;
    do {
        await sleep(1000);
        result = await json(`${MICROCKS}/api/tests/${test.id}`);
    } while (result.inProgress);
    return result.testCaseResults;
}

// The spec first, then the examples on top of it
const main = new FormData();
main.append('file', new Blob([JSON.stringify(spec)], {type: 'application/json'}), 'openapi.json');
await fetch(`${MICROCKS}/api/artifact/upload?mainArtifact=true`, {method: 'POST', body: main});

const tenant = {'X-Tenant-Key': 'default-org'};
const agent1 = {...tenant, 'X-Agent-Id': A1};
const visitor = {...tenant, 'X-Visitor-Token': first.visitorToken, id: firstId};
const send = () => ({content: 'Contract message', clientMessageId: randomUUID()});

const chat = {
    'POST /chat/visitor/conversations': {
        parameters: tenant, status: 201,
        body: {inboxId: INBOX, displayName: 'Contract C', message: 'Contract test', clientMessageId: randomUUID()}
    },
    'GET /chat/visitor/conversations/{id}': {parameters: visitor},
    'GET /chat/visitor/conversations/{id}/messages': {parameters: visitor},
    'POST /chat/visitor/conversations/{id}/messages': {parameters: visitor, body: send()},
    'GET /chat/visitor/conversations/{id}/realtime-token': {parameters: visitor},
    'GET /chat/agent/me': {parameters: agent1},
    'PUT /chat/agent/status': {parameters: agent1, body: {availability: 'ONLINE'}},
    'GET /chat/agent/queue': {parameters: agent1},
    'GET /chat/agent/conversations': {parameters: agent1},
    'GET /chat/agent/conversations/{id}/messages': {parameters: {...agent1, id: firstId}},
    'POST /chat/agent/conversations/{id}/messages': {parameters: {...agent1, id: firstId}, body: send()},
    'GET /chat/agent/realtime-token': {parameters: agent1},
    // Frees A2, so that A2 can claim the third conversation afterwards
    'POST /chat/agent/conversations/{id}/resolve': {
        parameters: {...tenant, 'X-Agent-Id': A2, id: secondId}, status: 204
    }
};
await upload(chat);
// Resolve and start change the queue, so they run on their own, after everything else
const ordered = ['POST /chat/agent/conversations/{id}/resolve', 'POST /chat/visitor/conversations'];
const others = Object.entries(spec.paths).flatMap(([path, methods]) =>
    Object.keys(methods).map(method => `${method.toUpperCase()} ${path}`))
    .filter(op => !ordered.includes(op) && op !== 'POST /chat/agent/conversations/{id}/claim');

// A2 goes away before resolving, so the router does not take the free capacity before the claim
await agentStatus(A2, 'AWAY');
const results = await contract(others);
results.push(...await contract([ordered[0]]));
results.push(...await contract([ordered[1]]));

// The conversation the contract test just started is waiting: claim it manually with the freed agent
const waiting = (await api('/chat/agent/queue', 'GET', undefined, {'X-Agent-Id': A1}))[0];
if (!waiting) throw new Error('nothing to claim');
await upload({...chat, 'POST /chat/agent/conversations/{id}/claim':
        {parameters: {...tenant, 'X-Agent-Id': A2, id: waiting.id}}});
results.push(...await contract(['POST /chat/agent/conversations/{id}/claim']));

let failures = 0;
for (const r of results) {
    const ok = r.success && r.testStepResults.length > 0;
    if (!ok) failures++;
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${r.operationName}` +
        (ok ? '' : `  ${r.testStepResults.map(s => s.message).join('; ') || 'no example'}`));
}
console.log(`${results.length - failures} of ${results.length} operations passed`);
process.exit(failures === 0 && results.length === others.length + 3 ? 0 : 1);
