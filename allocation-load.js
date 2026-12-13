// k6 load test for the allocation API.
//
// Run (app must be running, and the tenant must have an inbox with agents and conversations):
//   k6 run allocation-load.js
//
// Options (environment variables):
//   BASE_URL    default http://api.platform.localhost
//   TENANT_KEY  default default-org (sent as the X-Tenant-Key header)
//   INBOX_ID    default 11111111-1111-4111-8111-111111111111 (same id as the OpenAPI examples)
//   PROFILE     smoke | load (default) | stress
//   AGENT_IDS   comma separated agent ids to use for update-status.
//               If empty, the script discovers them from /allocation/available-agents.

import http from 'k6/http';
import { check, group, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://api.platform.localhost';
const INBOX_ID = __ENV.INBOX_ID || '11111111-1111-4111-8111-111111111111';
const HEADERS = { 'X-Tenant-Key': __ENV.TENANT_KEY || 'default-org' };
const PROFILE = __ENV.PROFILE || 'load';

const PROFILES = {
    smoke: {
        executor: 'constant-vus',
        vus: 1,
        duration: '30s',
    },
    load: {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: [
            { duration: '30s', target: 20 },
            { duration: '1m', target: 20 },
            { duration: '15s', target: 0 },
        ],
    },
    stress: {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: [
            { duration: '30s', target: 50 },
            { duration: '1m', target: 100 },
            { duration: '30s', target: 100 },
            { duration: '30s', target: 0 },
        ],
    },
};

export const options = {
    scenarios: { allocation: PROFILES[PROFILE] || PROFILES.load },
    thresholds: {
        http_req_failed: ['rate<0.01'],
        http_req_duration: ['p(95)<500', 'p(99)<1000'],
        checks: ['rate>0.99'],
        'http_req_duration{endpoint:available-agents}': ['p(95)<400'],
        'http_req_duration{endpoint:queue}': ['p(95)<400'],
        'http_req_duration{endpoint:bulk-assign}': ['p(95)<800'],
    },
};

// Every request below is expected to return 200
http.setResponseCallback(http.expectedStatuses(200));

function parseIds(value) {
    return (value || '').split(',').map((id) => id.trim()).filter((id) => id.length > 0);
}

export function setup() {
    const health = http.get(`${BASE_URL}/actuator/health`);
    if (health.status !== 200) {
        throw new Error(`App is not healthy at ${BASE_URL} (status ${health.status}). Start it first.`);
    }

    const csrf = health.cookies['XSRF-TOKEN'][0].value;

    let agentIds = parseIds(__ENV.AGENT_IDS);
    if (agentIds.length === 0) {
        const res = http.get(`${BASE_URL}/allocation/available-agents?inboxId=${INBOX_ID}`, { headers: HEADERS });
        if (res.status === 200) {
            agentIds = res.json('agents').map((agent) => String(agent.id));
        }
    }

    console.log(`Profile: ${PROFILE}, inbox: ${INBOX_ID}, agents used for write calls: ${agentIds.length}`);
    if (agentIds.length === 0) {
        console.warn('No agents found: update-status calls are skipped. Set AGENT_IDS to include them.');
    }
    return { agentIds, csrf };
}

// A write sends the CSRF token both as the cookie and as a header
function write(csrf, endpoint) {
    return { headers: { ...HEADERS, 'X-XSRF-TOKEN': csrf }, cookies: { 'XSRF-TOKEN': csrf }, tags: { endpoint } };
}

function pick(list) {
    return list[Math.floor(Math.random() * list.length)];
}

function getAvailableAgents() {
    const res = http.get(`${BASE_URL}/allocation/available-agents?inboxId=${INBOX_ID}`,
        { headers: HEADERS, tags: { endpoint: 'available-agents' } });
    check(res, { 'available-agents is 200': (r) => r.status === 200 });
}

function getQueue() {
    const res = http.get(`${BASE_URL}/allocation/queue?inboxId=${INBOX_ID}`,
        { headers: HEADERS, tags: { endpoint: 'queue' } });
    check(res, { 'queue is 200': (r) => r.status === 200 });
}

function updateStatus(agentId, csrf) {
    const status = pick(['ONLINE', 'BUSY']);
    const res = http.post(
        `${BASE_URL}/allocation/update-status?agentId=${agentId}&status=${status}`, null,
        write(csrf, 'update-status'));
    check(res, { 'update-status is 200': (r) => r.status === 200 });
}

function bulkAssign(csrf) {
    const res = http.post(`${BASE_URL}/allocation/bulk-assign?inboxId=${INBOX_ID}&maxAssignments=10`, null,
        write(csrf, 'bulk-assign'));
    check(res, { 'bulk-assign is 200': (r) => r.status === 200 });
}

export default function (data) {
    const roll = Math.random();
    const hasAgents = data.agentIds.length > 0;

    if (roll < 0.40) {
        group('read available agents', getAvailableAgents);
    } else if (roll < 0.65) {
        group('read queue', getQueue);
    } else if (roll < 0.90 && hasAgents) {
        group('agent status change', () => updateStatus(pick(data.agentIds), data.csrf));
    } else {
        group('bulk assign', () => bulkAssign(data.csrf));
    }

    sleep(Math.random() * 0.5 + 0.1);
}