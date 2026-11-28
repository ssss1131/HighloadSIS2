#!/bin/sh
# Read replica: on first start copies the whole primary (pg_basebackup), then follows it.
# -R writes the replication settings (primary_conninfo + standby.signal), so postgres starts as a read-only standby.
set -e
DATA=/var/lib/postgresql/replica
export PGPASSWORD=replicator
if [ ! -s "$DATA/PG_VERSION" ]; then
    until pg_basebackup -h postgres -U replicator -D "$DATA" -X stream -R; do
        echo "primary is not ready yet, retrying..."
        rm -rf "$DATA"
        sleep 2
    done
fi
exec postgres -D "$DATA"
