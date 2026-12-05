// SIS #4 load test against the service in Kubernetes (NodePort 30080).
// Load grows, stays high, goes down - the HPA should add pods and then remove them.
//   docker compose run --rm -e REST_URL=http://host.docker.internal:30080 k6 run load-tests/k6/scale.js
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const REST_URL = __ENV.REST_URL || 'http://localhost:30080';
const MAX_VUS = Number(__ENV.MAX_VUS || 50);
const CATEGORIES = Array.from({ length: 50 }, (_, i) => `cat_${String(i).padStart(2, '0')}`);

export const options = {
    stages: [
        { duration: '1m', target: MAX_VUS }, // ramp up
        { duration: '4m', target: MAX_VUS }, // high load: HPA scales out
        { duration: '1m', target: 0 },       // ramp down
    ],
    thresholds: {
        'http_req_duration{op:get}': ['p(95)<500'],
        'http_req_duration{op:list}': ['p(95)<500'],
        'http_req_duration{op:create}': ['p(95)<1000'],
        http_req_failed: ['rate<0.01'],
    },
    summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
    setupTimeout: '2m',
};

// what kind of errors: no response in time / 503 from the bulkhead / anything else
const errorsTimeout = new Counter('errors_timeout');
const errors503 = new Counter('errors_503');
const errorsOther = new Counter('errors_other');

function countError(res, okStatus) {
    if (res.status === okStatus) return;
    if (res.status === 0) errorsTimeout.add(1);
    else if (res.status === 503) errors503.add(1);
    else errorsOther.add(1);
}

const randomItem = (array) => array[Math.floor(Math.random() * array.length)];

export function setup() {
    const ids = [];
    for (const category of CATEGORIES) {
        const res = http.get(`${REST_URL}/api/products?category=${category}&size=100`);
        if (res.status !== 200) {
            throw new Error(`Server is not available at ${REST_URL}: HTTP ${res.status}`);
        }
        res.json().forEach((p) => ids.push(p.id));
    }
    return { ids };
}

// kube-proxy balances TCP connections, not requests: with kept-alive connections opened when only
// one pod existed, new pods would get no traffic. So every 20th request closes its connection and
// the next one is opened to a (maybe new) pod. A new connection for every request is not an option:
// ~1700 connections/s ran out of ports in Docker Desktop's port forwarding ("connection refused").
const reconnect = () => (__ITER % 20 === 0 ? { Connection: 'close' } : {});

export default function (data) {
    const r = Math.random();
    if (r < 0.6) {
        const res = http.get(`${REST_URL}/api/products/${randomItem(data.ids)}`, { headers: reconnect(), tags: { op: 'get' }, timeout: '5s' });
        check(res, { 'get 200': (x) => x.status === 200 });
        countError(res, 200);
    } else if (r < 0.9) {
        const res = http.get(`${REST_URL}/api/products?category=${randomItem(CATEGORIES)}&size=20`, { headers: reconnect(), tags: { op: 'list' }, timeout: '5s' });
        check(res, { 'list 200': (x) => x.status === 200 });
        countError(res, 200);
    } else {
        const body = JSON.stringify({
            name: `k6 product ${Math.floor(Math.random() * 1e9)}`,
            description: 'Created by k6',
            category: randomItem(CATEGORIES),
            priceCents: 1000 + Math.floor(Math.random() * 9000),
            stock: 10,
        });
        const res = http.post(`${REST_URL}/api/products`, body, {
            headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `k6-${__VU}-${__ITER}-${Date.now()}-${Math.random()}` },
            tags: { op: 'create' },
            timeout: '5s',
        });
        check(res, { 'create 201': (x) => x.status === 201 });
        countError(res, 201);
    }
}

export function handleSummary(data) {
    const fmt = (v) => (v === undefined ? '-' : v.toFixed(1));
    const seconds = data.state.testRunDurationMs / 1000;
    let md = `### k6 in Kubernetes: up to ${MAX_VUS} users, ${seconds.toFixed(0)} s\n\n`;
    md += `Total: ${data.metrics.http_reqs.values.count} requests, ${(data.metrics.http_reqs.values.rate).toFixed(0)} RPS on average, `;
    const count = (name) => (data.metrics[name] ? data.metrics[name].values.count : 0);
    md += `errors ${(data.metrics.http_req_failed.values.rate * 100).toFixed(2)}% `;
    md += `(timeouts: ${count('errors_timeout')}, 503 from bulkhead: ${count('errors_503')}, other: ${count('errors_other')})\n\n`;
    md += '| Operation | p50 ms | p95 ms | p99 ms | max ms |\n|---|---:|---:|---:|---:|\n';
    for (const op of ['get', 'list', 'create']) {
        const d = data.metrics[`http_req_duration{op:${op}}`].values;
        md += `| ${op} | ${fmt(d.med)} | ${fmt(d['p(95)'])} | ${fmt(d['p(99)'])} | ${fmt(d.max)} |\n`;
    }
    return { stdout: md + '\n', [`results/sis4/${__ENV.STEP || 'k6-k8s'}.md`]: md };
}
