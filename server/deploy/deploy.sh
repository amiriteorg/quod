#!/usr/bin/env bash
# Ship the API to optimus and (re)start it. The SQLite database in /opt/quod-api/deploy/data is kept.
set -euo pipefail
cd "$(dirname "$0")/.."
HOST="${QUOD_HOST:-root@optimus}"
VERSION="${VERSION:-$(git rev-parse --short HEAD)}"
rsync -az --delete --exclude node_modules --exclude 'deploy/data' --exclude data --exclude .DS_Store ./ "$HOST:/opt/quod-api/"
ssh "$HOST" "mkdir -p /opt/quod-api/deploy/data && chown 1000:1000 /opt/quod-api/deploy/data && cd /opt/quod-api/deploy && VERSION=$VERSION docker compose up -d --build && docker compose ps"
