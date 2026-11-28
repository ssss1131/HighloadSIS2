// Database benchmark (SIS #3). Runs over REST with the Redis cache disabled,
// so every request really goes to PostgreSQL.
//   docker compose run --rm -e STEP=baseline k6 run load-tests/k6/db.js
import http from 'k6/http';
import { check } from 'k6';

const REST_URL = __ENV.REST_URL || 'http://localhost:8080';
const STEP = __ENV.STEP || 'run';
const VUS = Number(__ENV.VUS || 20);
const DURATION = __ENV.DURATION || '20s';

const CATEGORIES = Array.from({ length: 50 }, (_, i) => `cat_${String(i).padStart(2, '0')}`);
const BIG_CATEGORIES = CATEGORIES.slice(0, 5);
const DEEP_PAGE = 2500; // offset 50 000 rows
const PAGINATION = __ENV.PAGINATION || 'keyset'; // 'offset' = old way, for comparison

const ALL_SCENARIOS = ['get_product', 'list_category', 'list_all', 'list_deep', 'create_product'];
// ONLY=create_product,get_product runs just these scenarios
const SCENARIOS = __ENV.ONLY ? __ENV.ONLY.split(',') : ALL_SCENARIOS;

// MODE=mixed: all scenarios run at the same time (reads and writes together), otherwise one after another
const MIXED = __ENV.MODE === 'mixed';

function scenarios() {
    const seconds = parseInt(DURATION, 10);
    const result = {};
    SCENARIOS.forEach((name, index) => {
        result[name] = {
            executor: 'constant-vus',
            exec: name,
            vus: VUS,
            duration: DURATION,
            startTime: MIXED ? '0s' : `${index * (seconds + 2)}s`,
        };
    });
    return result;
}

function thresholds() {
    // a threshold per scenario makes k6 keep separate stats for it
    const result = {};
    for (const name of SCENARIOS) {
        result[`http_req_duration{scenario:${name}}`] = ['p(99)<60000'];
        result[`http_reqs{scenario:${name}}`] = ['count>=0'];
        result[`http_req_failed{scenario:${name}}`] = ['rate>=0'];
    }
    return result;
}

export const options = {
    scenarios: scenarios(),
    thresholds: thresholds(),
    summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
    setupTimeout: '5m',
};

const randomItem = (array) => array[Math.floor(Math.random() * array.length)];

export function setup() {
    const ids = [];
    for (const category of CATEGORIES) {
        const res = http.get(`${REST_URL}/api/products?category=${category}&size=100`, { timeout: '60s' });
        if (res.status !== 200) {
            throw new Error(`Server is not available at ${REST_URL}: HTTP ${res.status}`);
        }
        res.json().forEach((p) => ids.push(p.id));
    }
    // cursors pointing at the same deep position (row 50 000) as the OFFSET variant
    const deepTokens = {};
    if (PAGINATION === 'keyset') {
        for (const category of BIG_CATEGORIES) {
            const res = http.get(`${REST_URL}/api/products?category=${category}&page=${DEEP_PAGE - 1}&size=20`, { timeout: '60s' });
            deepTokens[category] = res.headers['X-Next-Page-Token'];
        }
    }
    return { ids, deepTokens };
}

function get(url) {
    const res = http.get(url, { timeout: '10s' });
    check(res, { 'status is 200': (r) => r.status === 200 });
}

export function get_product(data) {
    get(`${REST_URL}/api/products/${randomItem(data.ids)}`);
}

export function list_category() {
    get(`${REST_URL}/api/products?category=${randomItem(CATEGORIES)}&page=0&size=20`);
}

export function list_all() {
    get(`${REST_URL}/api/products?page=0&size=20`);
}

export function list_deep(data) {
    const category = randomItem(BIG_CATEGORIES);
    if (PAGINATION === 'keyset') {
        get(`${REST_URL}/api/products?category=${category}&pageToken=${data.deepTokens[category]}&size=20`);
    } else {
        get(`${REST_URL}/api/products?category=${category}&page=${DEEP_PAGE}&size=20`);
    }
}

export function create_product() {
    const body = JSON.stringify({
        name: `k6 product ${Math.floor(Math.random() * 1e9)}`,
        description: 'Created by k6',
        category: randomItem(CATEGORIES),
        priceCents: 1000 + Math.floor(Math.random() * 9000),
        stock: 10,
    });
    const res = http.post(`${REST_URL}/api/products`, body, {
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `k6-${__VU}-${__ITER}-${Date.now()}-${Math.random()}` },
        timeout: '10s',
    });
    check(res, { 'status is 201': (r) => r.status === 201 });
}

export function handleSummary(data) {
    const seconds = parseInt(DURATION, 10);
    const mode = MIXED ? `all scenarios at the same time, ${VUS} users each` : `${VUS} virtual users, one scenario after another`;
    const fmt = (v) => (v === undefined ? '-' : v.toFixed(2));
    let md = `### ${STEP}\n\n${mode}, ${DURATION} per scenario, ${PAGINATION} pagination for list_deep\n\n`;
    md += '| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |\n|---|---:|---:|---:|---:|---:|---:|\n';
    for (const name of SCENARIOS) {
        const d = data.metrics[`http_req_duration{scenario:${name}}`].values;
        const count = data.metrics[`http_reqs{scenario:${name}}`].values.count;
        const failed = data.metrics[`http_req_failed{scenario:${name}}`].values.rate;
        md += `| ${name} | ${(count / seconds).toFixed(0)} | ${fmt(d.med)} | ${fmt(d['p(95)'])} | ${fmt(d['p(99)'])} | ${fmt(d.max)} | ${(failed * 100).toFixed(1)}% |\n`;
    }
    return { stdout: md + '\n', [`results/db/${STEP}.md`]: md };
}
