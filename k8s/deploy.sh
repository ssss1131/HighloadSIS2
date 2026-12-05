#!/bin/sh
# Deploys everything to the current kubectl context (Docker Desktop Kubernetes).
#   sh k8s/deploy.sh
set -e
cd "$(dirname "$0")/.."

mvn -q clean package -DskipTests
docker compose build catalog-server   # image highload-sis2-catalog-server:latest

kubectl apply -f k8s/metrics-server.yaml   # needed by the HPA (CPU usage of pods)
kubectl apply -f k8s/infra.yaml
# schema, seed and indexes from SIS #3 (00-replication.sh is not needed: no replica in k8s)
kubectl -n catalog create configmap postgres-init \
    --from-file=db/init/01-schema.sql --from-file=db/init/02-seed.sh --from-file=db/init/03-indexes.sql \
    --dry-run=client -o yaml | kubectl apply -f -
kubectl -n catalog rollout status deploy/postgres --timeout=10m
kubectl -n catalog rollout status deploy/kafka --timeout=5m

kubectl apply -f k8s/catalog-server.yaml
kubectl -n catalog rollout status deploy/catalog-server --timeout=5m
kubectl -n catalog get pods,svc,hpa
