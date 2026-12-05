#!/bin/sh
# Writes what the HPA and the pods are doing every 10 s, for the given number of seconds (default 480).
#   sh k8s/watch.sh 480 > results/sis4/timeline.txt
END=$(( $(date +%s) + ${1:-480} ))
while [ "$(date +%s)" -lt "$END" ]; do
    echo "=== $(date +%H:%M:%S)"
    kubectl -n catalog get hpa catalog-server --no-headers
    kubectl -n catalog top pods --no-headers 2>/dev/null
    sleep 10
done
