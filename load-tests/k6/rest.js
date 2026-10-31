import http from 'k6/http';
import { check } from 'k6';
import { REST_URL, CATEGORIES, buildOptions, loadProductIds, randomItem, newIdempotencyKey } from './config.js';

export const options = buildOptions('http_req_duration');

export function setup() {
    return loadProductIds();
}

export function getProduct(data) {
    const res = http.get(`${REST_URL}/api/products/${randomItem(data.ids)}`, { timeout: '2s' });
    check(res, { 'status is 200': (r) => r.status === 200 });
}

export function listProducts() {
    const res = http.get(`${REST_URL}/api/products?category=${randomItem(CATEGORIES)}&page=0&size=20`, { timeout: '2s' });
    check(res, { 'status is 200': (r) => r.status === 200 });
}

export function createProduct() {
    const body = JSON.stringify({
        name: `k6 product ${Math.floor(Math.random() * 1e6)}`,
        description: 'Created by k6',
        category: 'k6',
        priceCents: 1000 + Math.floor(Math.random() * 9000),
        stock: 10,
    });
    const res = http.post(`${REST_URL}/api/products`, body, {
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': newIdempotencyKey() },
        timeout: '2s',
    });
    check(res, { 'status is 201': (r) => r.status === 201 });
}
