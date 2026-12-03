#!/usr/bin/env bash
# Backups of the Quod database to Cloudflare R2, run on optimus by systemd (deploy/systemd/), with
# settings and the R2 key in /etc/quod-backup.env (root only, never in git): R2_ENDPOINT, R2_BUCKET,
# R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY (a key for this bucket only) and AGE_RECIPIENT (the public
# half of the backup key).
#
#   backup.sh            nightly, from quod-backup.timer: the database and the erasure notes
#   backup.sh erasures   from quod-erasures.path, within a minute of each change: the notes only
#
# The database: the API container copies it with VACUUM INTO (a consistent copy, no downtime) and
# checks the copy's integrity. The erasure notes (src/erasures.ts): erasures.json, which the server
# rewrites after every account deletion and avatar removal; a restore applies them again, so the
# backup cannot bring those back. Each file is compressed and encrypted on this host with age to
# AGE_RECIPIENT. The private key is not on this server, so neither Cloudflare nor anyone holding this
# R2 key can read a backup. curl uploads it (SigV4, with the file's SHA-256, which R2 checks) and the
# stored size is checked.
#
# The bucket deletes each object after 30 days and locks it against deletion for its first 28 (R2
# lifecycle and lock rules, set in Cloudflare, not here). The nightly run also deletes pre-deploy
# copies (backup-*.sqlite) in the data directory after 30 days, so a deleted account is gone from
# every copy within 30 days, as the privacy page says. Restoring: server/README.md, "Backups".
set -euo pipefail
umask 077

: "${R2_ENDPOINT:?}" "${R2_BUCKET:?}" "${R2_ACCESS_KEY_ID:?}" "${R2_SECRET_ACCESS_KEY:?}" "${AGE_RECIPIENT:?}"
deploy_dir=/opt/quod-api/deploy
data_dir="$deploy_dir/data"
erasures="$data_dir/erasures.json"
# The unencrypted copy is written in the data directory, the only place the container can write.
snapshot=.nightly-snapshot.sqlite
work="$(mktemp -d)"
cleanup() { rm -rf "$work"; rm -f "$data_dir/$snapshot"; }
trap cleanup EXIT

# Send the R2 key to curl on stdin, so it never appears in a process list.
r2() { printf 'user = "%s:%s"\n' "$R2_ACCESS_KEY_ID" "$R2_SECRET_ACCESS_KEY" | curl -sS -K - --aws-sigv4 "aws:amz:auto:s3" "$@"; }

# Compress and encrypt file $1, upload it as $2, and check what R2 stored.
upload() {
  local source="$1" key="$2"
  gzip -9 -c "$source" | age -r "$AGE_RECIPIENT" -o "$work/upload.age"
  local size sha stored
  size="$(stat -c %s "$work/upload.age")"
  sha="$(sha256sum "$work/upload.age" | cut -d' ' -f1)"
  r2 --fail-with-body -o /dev/null -H "x-amz-content-sha256: $sha" -T "$work/upload.age" "$R2_ENDPOINT/$R2_BUCKET/$key"
  stored="$(r2 --fail -I "$R2_ENDPOINT/$R2_BUCKET/$key" | tr -d '\r' | awk 'tolower($1) == "content-length:" { print $2 }')"
  if [[ "$stored" != "$size" ]]; then
    echo "quod-backup: $key is $stored bytes in R2, expected $size" >&2
    return 1
  fi
  rm -f "$work/upload.age"
  echo "quod-backup: uploaded $key ($size bytes)"
}

stamp() { date -u +%Y%m%dT%H%M%SZ; }

upload_erasures() {
  if [[ ! -f "$erasures" ]]; then
    echo "quod-backup: $erasures is missing; the server writes it at startup" >&2
    return 1
  fi
  upload "$erasures" "erasures/quod-erasures-$(stamp).json.gz.age"
}

if [[ "${1:-}" == "erasures" ]]; then
  # Upload, wait a minute, and upload again if the notes changed meanwhile (a change while this
  # runs does not start it again): at most one upload a minute, and the last change always goes.
  uploaded=""
  while :; do
    [[ -f "$erasures" ]] || { echo "quod-backup: $erasures is missing; the server writes it at startup" >&2; exit 1; }
    current="$(sha256sum "$erasures" | cut -d' ' -f1)"
    [[ "$current" != "$uploaded" ]] || break
    upload_erasures
    uploaded="$current"
    sleep 60
  done
  exit 0
fi
[[ $# -eq 0 ]] || { echo "usage: backup.sh [erasures]" >&2; exit 2; }

rm -f "$data_dir/$snapshot"
(cd "$deploy_dir" && docker compose exec -T api bun -e '
  const { Database } = require("bun:sqlite")
  const { exportErasures } = require("/app/src/erasures.ts")
  const path = "/data/'"$snapshot"'"
  const live = new Database("/data/quod.sqlite", { readwrite: true, create: false, strict: true })
  live.run("PRAGMA busy_timeout = 5000")
  // Refresh the notes export too, in case the server could not write it after a change.
  exportErasures(live, "/data/erasures.json")
  live.query("VACUUM INTO ?").run(path)
  live.close()
  const copy = new Database(path, { readonly: true })
  const check = copy.query("PRAGMA integrity_check").all().map((row) => row.integrity_check).join("; ")
  const schema = copy.query("SELECT MAX(version) AS v FROM schema_version").get().v
  copy.close()
  if (check !== "ok") { console.error("quod-backup: integrity check failed: " + check); process.exit(1) }
  console.log("quod-backup: copied the database, schema " + schema + ", integrity ok")
')

upload "$data_dir/$snapshot" "daily/quod-$(stamp).sqlite.gz.age"
rm -f "$data_dir/$snapshot"
upload_erasures

find "$data_dir" -maxdepth 1 -type f -name 'backup-*.sqlite' -mtime +29 -print -delete \
  | sed 's|^|quod-backup: deleted old pre-deploy copy |'
