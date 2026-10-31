import grpc from 'k6/net/grpc';
import { check } from 'k6';
import { GRPC_ADDR, CATEGORIES, buildOptions, loadProductIds, randomItem, newIdempotencyKey } from './config.js';

export const options = buildOptions('grpc_req_duration');

const client = new grpc.Client();
client.load(['../../catalog-api/src/main/proto'], 'catalog.proto');

let connected = false;
function connect() {
    if (!connected) {
        client.connect(GRPC_ADDR, { plaintext: true });
        connected = true;
    }
}

export function setup() {
    return loadProductIds();
}

export function getProduct(data) {
    connect();
    const res = client.invoke('catalog.v1.CatalogService/GetProduct',
        { id: randomItem(data.ids) }, { timeout: '2s' });
    check(res, { 'status is OK': (r) => r && r.status === grpc.StatusOK });
}

export function listProducts() {
    connect();
    const res = client.invoke('catalog.v1.CatalogService/ListProducts',
        { category: randomItem(CATEGORIES), page: 0, page_size: 20 }, { timeout: '2s' });
    check(res, { 'status is OK': (r) => r && r.status === grpc.StatusOK });
}

export function createProduct() {
    connect();
    const res = client.invoke('catalog.v1.CatalogService/CreateProduct', {
        idempotency_key: newIdempotencyKey(),
        name: `k6 product ${Math.floor(Math.random() * 1e6)}`,
        description: 'Created by k6',
        category: 'k6',
        price_cents: 1000 + Math.floor(Math.random() * 9000),
        stock: 10,
    }, { timeout: '2s' });
    check(res, { 'status is OK': (r) => r && r.status === grpc.StatusOK });
}
