// Checks what the running API actually answered against docs/openapi.yaml.
//   bru run <folder> -r --env "Local Gateway" --reporter-json <report.json>     (keep reports outside the repo:
//   node dev-tools/verification/contract-check.mjs <report.json> ...            they hold tokens)
// For every API call: the operation must be in the contract, the status declared for it (401 comes with the
// bearer security scheme), and an error must be an RFC 9457 problem detail. Run from the repository root.
import { readFileSync } from 'node:fs';

const operations = [];
let path = null, operation = null;
for (const line of readFileSync('docs/openapi.yaml', 'utf8').split(/\r?\n/)) {
  if (/^  \/\S+:$/.test(line)) path = line.trim().slice(0, -1);
  else if (/^\S/.test(line)) path = null;
  const method = line.match(/^    (get|post|put|patch|delete):/);
  if (path && method) {
    operation = { method: method[1].toUpperCase(), path, statuses: new Set(), inResponses: false,
      pattern: new RegExp(`^${path.replace(/\{[^}]+\}/g, '[^/]+')}$`) };
    operations.push(operation);
  }
  if (!path || !operation) continue;
  if (/^      responses:/.test(line)) operation.inResponses = true;
  else if (/^      \S/.test(line)) operation.inResponses = false;
  if (operation.inResponses) for (const m of line.matchAll(/"(\d{3})":/g)) operation.statuses.add(Number(m[1]));
}

let checked = 0;
const problems = new Map();
const report = (key) => problems.set(key, (problems.get(key) ?? 0) + 1);
const walk = node => {
  if (Array.isArray(node)) return node.forEach(walk);
  if (!node || typeof node !== 'object') return;
  if (node.request?.url && node.response) check(node.request, node.response);
  else Object.values(node).forEach(walk);
};
function check(request, response) {
  const url = new URL(request.url);
  if (!url.pathname.startsWith('/api/v1/')) return; // the Features folder also calls Unleash's own /api/admin
  checked++;
  const method = request.method.toUpperCase();
  // a fixed segment wins over a variable one, as in the server
  const match = operations.filter(o => o.method === method && o.pattern.test(url.pathname))
    .sort((a, b) => a.path.split('{').length - b.path.split('{').length)[0];
  const status = response.status;
  if (!match) return report(`not in the contract: ${method} ${url.pathname.replace(/[0-9a-f-]{36}/g, '{id}')}`);
  if (status !== 401 && !match.statuses.has(status)) report(`undeclared status ${status}: ${method} ${match.path}`);
  if (status >= 400) {
    const headers = Object.fromEntries(Object.entries(response.headers ?? {}).map(([k, v]) => [k.toLowerCase(), v]));
    const body = response.data;
    if (!String(headers['content-type']).includes('application/problem+json') || body?.status !== status || !body?.title) {
      report(`not a problem detail: ${status} ${method} ${match.path}`);
    }
  }
}
process.argv.slice(2).forEach(file => walk(JSON.parse(readFileSync(file, 'utf8'))));

for (const [problem, times] of [...problems].sort()) console.log(`${problem}  (${times}x)`);
console.log(`${checked} API calls checked against ${operations.length} operations: ${problems.size} kinds of deviation`);
process.exit(problems.size || !checked ? 1 : 0);
