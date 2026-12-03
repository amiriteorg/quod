#!/usr/bin/env bash
# Nightly backup of the Quod database to Cloudflare R2. Runs on optimus from quod-backup.timer
# (deploy/systemd/), with its settings and R2 key in /etc/quod-backup.env (root only, never in git):
# R2_ENDPOINT, R2_BUCKET, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY (a key for this bucket only) and
# AGE_RECIPIENT (the public half of the backup key).
#
# 1. The API container copies the live database with VACUUM INTO (a consistent copy, no downtime)
#    and checks the copy's integrity.
# 2. This host compresses the copy and encrypts it with age to AGE_RECIPIENT. The private key is not
#    on this server, so neither Cloudflare nor anyone holding this R2 key can read a backup.
# 3. curl uploads it (SigV4, with the file's SHA-256, which R2 checks) and the stored size is checked.
#
# The bucket itself deletes each object after 30 days and locks it against deletion for its first
# 28 (R2 lifecycle and lock rules, set in Cloudflare, not here). This script also deletes the
# pre-deploy copies (backup-*.sqlite) in the data directory after 30 days, so a deleted account is
# gone from every copy within 30 days, as the privacy page says. Restoring: server/README.md.
set -euo pipefail
umask 077

: "${R2_ENDPOINT:?}" "${R2_BUCKET:?}" "${R2_ACCESS_KEY_ID:?}" "${R2_SECRET_ACCESS_KEY:?}" "${AGE_RECIPIENT:?}"
deploy_dir=/opt/quod-api/deploy
data_dir="$deploy_dir/data"
# The unencrypted copy is written in the data directory, the only place the container can write.
snapshot=.nightly-snapshot.sqlite
key="daily/quod-$(date -u +%Y%m%dT%H%M%SZ).sqlite.gz.age"
work="$(mktemp -d)"
cleanup() { rm -rf "$work"; rm -f "$data_dir/$snapshot"; }
trap cleanup EXIT

# Send the R2 key to curl on stdin, so it never appears in a process list.
r2() { printf 'user = "%s:%s"\n' "$R2_ACCESS_KEY_ID" "$R2_SECRET_ACCESS_KEY" | curl -sS -K - --aws-sigv4 "aws:amz:auto:s3" "$@"; }

rm -f "$data_dir/$snapshot"
(cd "$deploy_dir" && docker compose exec -T api bun -e '
  const { Database } = require("bun:sqlite")
  const path = "/data/'"$snapshot"'"
  const live = new Database("/data/quod.sqlite", { readwrite: true, create: false })
  live.run("PRAGMA busy_timeout = 5000")
  live.query("VACUUM INTO ?").run(path)
  live.close()
  const copy = new Database(path, { readonly: true })
  const check = copy.query("PRAGMA integrity_check").all().map((row) => row.integrity_check).join("; ")
  const schema = copy.query("SELECT MAX(version) AS v FROM schema_version").get().v
  copy.close()
  if (check !== "ok") { console.error("quod-backup: integrity check failed: " + check); process.exit(1) }
  console.log("quod-backup: copied the database, schema " + schema + ", integrity ok")
')

gzip -9 -c "$data_dir/$snapshot" | age -r "$AGE_RECIPIENT" -o "$work/backup.age"
rm -f "$data_dir/$snapshot"
size="$(stat -c %s "$work/backup.age")"
sha="$(sha256sum "$work/backup.age" | cut -d' ' -f1)"

r2 --fail-with-body -o /dev/null -H "x-amz-content-sha256: $sha" -T "$work/backup.age" "$R2_ENDPOINT/$R2_BUCKET/$key"
stored="$(r2 --fail -I "$R2_ENDPOINT/$R2_BUCKET/$key" | tr -d '\r' | awk 'tolower($1) == "content-length:" { print $2 }')"
if [[ "$stored" != "$size" ]]; then
  echo "quod-backup: $key is $stored bytes in R2, expected $size" >&2
  exit 1
fi
echo "quod-backup: uploaded $key ($size bytes)"

find "$data_dir" -maxdepth 1 -type f -name 'backup-*.sqlite' -mtime +29 -print -delete \
  | sed 's|^|quod-backup: deleted old pre-deploy copy |'
