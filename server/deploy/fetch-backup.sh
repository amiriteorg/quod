#!/usr/bin/env bash
# Download a nightly backup and the newest erasure notes from R2, decrypt them and check them: the
# first step of a restore (server/README.md, "Backups"). Run it on the machine that holds the backup
# key, not on optimus.
#
#   CLOUDFLARE_ACCOUNT_ID=… deploy/fetch-backup.sh [object key] [output directory]
#
# With no key it takes the newest backup. It writes quod-restore.sqlite and erasures.json in the
# output directory (default: the current one) and never overwrites either. Reads a Cloudflare API
# token that can read the quod-backups bucket from QUOD_R2_TOKEN_FILE (default
# ~/.config/quod/cloudflare-r2-token) and the backup key from QUOD_BACKUP_KEY (default
# ~/.config/quod/backup-age-key.txt). Needs curl, shasum, age, gunzip and sqlite3.
set -euo pipefail
umask 077

: "${CLOUDFLARE_ACCOUNT_ID:?set CLOUDFLARE_ACCOUNT_ID to the Cloudflare account that holds quod-backups}"
token_file="${QUOD_R2_TOKEN_FILE:-$HOME/.config/quod/cloudflare-r2-token}"
identity="${QUOD_BACKUP_KEY:-$HOME/.config/quod/backup-age-key.txt}"
key="${1:-}"
out_dir="${2:-.}"
endpoint="https://$CLOUDFLARE_ACCOUNT_ID.r2.cloudflarestorage.com/quod-backups"

for file in quod-restore.sqlite erasures.json; do
  if [[ -e "$out_dir/$file" ]]; then
    echo "fetch-backup: $out_dir/$file already exists; move it away or name another directory" >&2
    exit 1
  fi
done

# R2's S3 API takes a Cloudflare API token as a key pair: the token's id, and the SHA-256 of its value.
token="$(tr -d '\n' < "$token_file")"
key_id="$(printf 'header = "Authorization: Bearer %s"\n' "$token" \
  | curl -sS --fail-with-body -K - "https://api.cloudflare.com/client/v4/accounts/$CLOUDFLARE_ACCOUNT_ID/tokens/verify" \
  | sed -n 's/.*"id":"\([0-9a-f]*\)".*/\1/p')"
secret="$(printf '%s' "$token" | shasum -a 256 | cut -d' ' -f1)"
unset token
[[ -n "$key_id" ]] || { echo "fetch-backup: Cloudflare did not accept the token in $token_file" >&2; exit 1; }
# Send the key to curl on stdin, so it never appears in a process list.
r2() { printf 'user = "%s:%s"\n' "$key_id" "$secret" | curl -sS --fail-with-body -K - --aws-sigv4 "aws:amz:auto:s3" "$@"; }

# Keys carry a UTC timestamp, so the newest sorts last. (One listing holds up to 1,000 keys; R2
# keeps 30 days of copies, about 30 nightly backups and a few erasure uploads a day.)
newest() { r2 "$endpoint?list-type=2&prefix=$1" | grep -o '<Key>[^<]*</Key>' | sed 's/<[^>]*>//g' | sort | tail -1; }

if [[ -z "$key" ]]; then
  key="$(newest daily/)"
  [[ -n "$key" ]] || { echo "fetch-backup: no backups in quod-backups" >&2; exit 1; }
fi
erasures_key="$(newest erasures/)"
[[ -n "$erasures_key" ]] || { echo "fetch-backup: no erasure notes in quod-backups" >&2; exit 1; }
echo "fetch-backup: $key"
echo "fetch-backup: $erasures_key"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
r2 -o "$work/backup.age" "$endpoint/$key"
r2 -o "$work/erasures.age" "$endpoint/$erasures_key"
age -d -i "$identity" "$work/backup.age" | gunzip > "$work/quod-restore.sqlite"
age -d -i "$identity" "$work/erasures.age" | gunzip > "$work/erasures.json"

check="$(sqlite3 "$work/quod-restore.sqlite" 'PRAGMA integrity_check' | paste -sd ';' -)"
if [[ "$check" != "ok" ]]; then
  echo "fetch-backup: integrity check failed: $check" >&2
  exit 1
fi
schema="$(sqlite3 "$work/quod-restore.sqlite" 'SELECT MAX(version) FROM schema_version')"
notes="$(grep -c . "$work/erasures.json" || true)"
mv "$work/quod-restore.sqlite" "$work/erasures.json" "$out_dir/"
echo "fetch-backup: wrote $out_dir/quod-restore.sqlite (schema $schema, integrity ok) and $out_dir/erasures.json ($notes notes)"
