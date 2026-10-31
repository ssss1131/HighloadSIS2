import http from 'k6/http';

export const REST_URL = __ENV.REST_URL || 'http://localhost:8080';
export const GRPC_ADDR = __ENV.GRPC_ADDR || 'localhost:9090';

const VUS = Number(__ENV.VUS || 10);
const DURATION = __ENV.DURATION || '20s';

export const CATEGORIES = ['electronics', 'books', 'clothing', 'home', 'sports', 'toys'];

export function buildOptions(metricName) {
    const seconds = parseInt(DURATION, 10);
    const scenario = (exec, index) => ({
        executor: 'constant-vus',
        exec,
        vus: VUS,
        duration: DURATION,
        startTime: `${index * (seconds + 2)}s`,
    });

    return {
        scenarios: {
            get_product: scenario('getProduct', 0),
            list_products: scenario('listProducts', 1),
            create_product: scenario('createProduct', 2),
        },
        thresholds: {
            [`${metricName}{scenario:get_product}`]: ['p(95)<500'],
            [`${metricName}{scenario:list_products}`]: ['p(95)<500'],
            [`${metricName}{scenario:create_product}`]: ['p(95)<1000'],
            checks: ['rate>0.99'],
        },
        summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
    };
}

export function loadProductIds() {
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

export function randomItem(array) {
    return array[Math.floor(Math.random() * array.length)];
}

export function newIdempotencyKey() {
    return `k6-${__VU}-${__ITER}-${Date.now()}-${Math.random().toString(36).slice(2)}`;
}
