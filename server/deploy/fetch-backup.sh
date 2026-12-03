#!/usr/bin/env bash
# Download a nightly backup from R2, decrypt it and check it: the first step of a restore
# (server/README.md, "Backups"). Run it on the machine that holds the backup key, not on optimus.
#
#   CLOUDFLARE_ACCOUNT_ID=… deploy/fetch-backup.sh [object key] [output file]
#
# With no key it takes the newest backup; the output defaults to quod-restore.sqlite and is never
# overwritten. Reads an R2 API token from QUOD_R2_TOKEN_FILE (default
# ~/.config/quod/cloudflare-r2-token) and the backup key's private half from QUOD_BACKUP_KEY
# (default ~/.config/quod/backup-age-key.txt). Needs curl, age, gunzip and sqlite3.
set -euo pipefail
umask 077

: "${CLOUDFLARE_ACCOUNT_ID:?set CLOUDFLARE_ACCOUNT_ID to the Cloudflare account that holds quod-backups}"
token_file="${QUOD_R2_TOKEN_FILE:-$HOME/.config/quod/cloudflare-r2-token}"
identity="${QUOD_BACKUP_KEY:-$HOME/.config/quod/backup-age-key.txt}"
key="${1:-}"
out="${2:-quod-restore.sqlite}"
objects="https://api.cloudflare.com/client/v4/accounts/$CLOUDFLARE_ACCOUNT_ID/r2/buckets/quod-backups/objects"

if [[ -e "$out" ]]; then
  echo "fetch-backup: $out already exists; move it away or name another output file" >&2
  exit 1
fi
# Send the token to curl on stdin, so it never appears in a process list.
cf() { printf 'header = "Authorization: Bearer %s"\n' "$(tr -d '\n' < "$token_file")" | curl -sS --fail-with-body -K - "$@"; }

if [[ -z "$key" ]]; then
  # Keys carry a UTC timestamp, so the newest sorts last.
  key="$(cf "$objects?prefix=daily/&per_page=1000" | grep -o '"key":"daily/[^"]*"' | cut -d'"' -f4 | sort | tail -1)"
  [[ -n "$key" ]] || { echo "fetch-backup: no backups in quod-backups" >&2; exit 1; }
fi
echo "fetch-backup: $key"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cf -o "$work/backup.age" "$objects/$key"
age -d -i "$identity" "$work/backup.age" | gunzip > "$work/restore.sqlite"
check="$(sqlite3 "$work/restore.sqlite" 'PRAGMA integrity_check' | paste -sd ';' -)"
if [[ "$check" != "ok" ]]; then
  echo "fetch-backup: integrity check failed: $check" >&2
  exit 1
fi
schema="$(sqlite3 "$work/restore.sqlite" 'SELECT MAX(version) FROM schema_version')"
mv "$work/restore.sqlite" "$out"
echo "fetch-backup: wrote $out (schema $schema, integrity ok)"
