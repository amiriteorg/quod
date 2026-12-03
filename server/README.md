# Quod API

The online service behind Quod: accounts (username and password only), player profiles, daily
scores and leaderboards, friends, blocks and reports. The contract is
[`docs/API.md`](../docs/API.md); this server implements it under `/v1`.

Bun + TypeScript, `bun:sqlite`, no web framework and no runtime dependencies.

## Run

```sh
bun install          # dev tools only (types, tsc)
bun run dev          # watch mode on :8787, database in ./data/quod.sqlite
bun run start        # same, without watching
```

```sh
curl localhost:8787/v1/health
curl -X POST localhost:8787/v1/auth/register -d '{"username":"ada","password":"correct horse"}'
```

## Test

```sh
bun test             # every test uses a fresh in-memory database and a fake clock
bun run typecheck    # tsc --noEmit, strict
```

## Environment

| Variable | Default | Meaning |
| --- | --- | --- |
| `PORT` | `8787` | Listen port. |
| `DATABASE_PATH` | `./data/quod.sqlite` (`/data/quod.sqlite` in Docker) | SQLite file. Its directory is created if missing. WAL mode, so keep the `-wal` and `-shm` files with it. |
| `VERSION` | `dev` | Reported by `GET /v1/health`. Docker: `--build-arg VERSION=…`. |
| `TRUST_PROXY` | unset | Where rate limits find the client's address. Unset: the TCP peer. `cloudflare`: `CF-Connecting-IP`, which Cloudflare overwrites on every request; use it only when nothing but Cloudflare can reach the proxy (the compose file's Cloudflare IP allowlist), since anyone connecting directly could set it. `1`: the first `X-Forwarded-For` entry; only right when a single proxy *replaces* the client's header, so not behind Cloudflare (which appends to it: the first entry is then client-chosen, or a Cloudflare edge address shared by a whole region). A header value that is not one valid IP falls back to the TCP peer. IPv6 addresses are limited per /64. Any other value stops the server at startup. |
| `ARGON2_CONCURRENCY` | half the cores | How many argon2id hashes run at once (each takes a core and 64 MiB for about 65 ms); up to 32 more wait, and any further login, sign-up or password check gets `429 rate_limited` with `Retry-After: 1`. Set it to match a container CPU limit, which the core count does not see. |

## Docker

```sh
docker build -t quod-api --build-arg VERSION=$(git rev-parse --short HEAD) .
docker run -d --name quod-api -p 8787:8787 -v quod-data:/data quod-api
```

The image runs as the unprivileged `bun` user, stores the database on the `/data` volume and has
a `HEALTHCHECK` on `/v1/health`. It stops cleanly on `SIGTERM`. `deploy/compose.yml` runs it with a
read-only root filesystem (only `/data` and a 64 MB `/tmp` are writable), no Linux capabilities,
`no-new-privileges`, and limits of 512 MB, 1.5 CPUs and 128 processes; Traefik lets only
Cloudflare's published ranges reach it. `deploy/deploy.sh` refuses a tree with uncommitted changes,
so what runs is always the commit `/v1/health` reports. Copying the database files is only safe with
the container stopped; for a copy while it runs, see Backups.

## Backups

Every night at 04:30 UTC (up to 15 minutes later), `quod-backup.timer` on optimus runs
`deploy/backup.sh`:

1. The API container copies the live database with `VACUUM INTO` and checks the copy's integrity.
2. The host compresses the copy and encrypts it with [age](https://age-encryption.org) to the
   backup key's public half (post-quantum, ML-KEM-768 + X25519). The private half is not on the
   server.
3. The host uploads the copy to the Cloudflare R2 bucket `quod-backups` as
   `daily/quod-<UTC time>.sqlite.gz.age`, and checks the stored size.
4. It uploads the erasure notes (below) the same way, as `erasures/quod-erasures-<UTC time>.json.gz.age`.

A failed run is retried every 10 minutes, up to 4 times; `systemctl status quod-backup` and
`journalctl -u quod-backup` show what happened.

**Alerts.** The Worker in `watch/` (`quod-watch`, on Cloudflare, so it also notices when optimus
is down) checks the bucket every day at 07:00 UTC. It emails the owner from alerts@quod.app when
last night's backup or erasure notes are missing, more than 6 hours old, or implausibly small. It
writes only when something is wrong. The address is the Worker secret `TO`, a verified Email
Routing destination.

To test the alert path, run the check by hand. A temporary schedule is no use: Cloudflare can take
up to 15 minutes to roll out a new one.

1. Deploy once with `"workers_dev": true`.
2. Send `POST /?test=yes` to its workers.dev URL with `Authorization: Bearer <TRIGGER_KEY>`.
   The key is a Worker secret; the owner's copy is in `~/.config/quod/watch-trigger-key`.
3. Read the answer: `{"problems": [...], "emailed": true}`, or the send error.
4. Deploy normally again, which removes the URL.

Tested this way on 2026-12-04: the email reached the owner's inbox.

**Deleted accounts stay deleted** (`src/erasures.ts`). Deleting an account, or removing or
replacing an avatar image, writes a note in the same transaction:

- an account's note holds its internal id and creation time;
- an avatar's note holds the user id and the erased image version.

The server rewrites `erasures.json` next to the database after each change.
`quod-erasures.path` uploads it within a minute, and the nightly run uploads it too. Every server
start imports that file and applies every note again, so a restored copy forgets what was deleted
after it was made before it serves a request. Notes are kept 35 days, longer than any copy lives.

The bucket's rules are set in Cloudflare, not in this repository:

- Each object is deleted after 30 days.
- Each object is locked for its first 28 days, so even the server's own R2 key cannot delete or
  overwrite it.

The server's R2 key can reach this bucket only. The nightly run deletes pre-deploy copies
(`backup-*.sqlite` in the data directory) after 30 days. A deleted account is therefore gone from
every copy within 30 days, as the privacy page says.

**Where the pieces are**

- `/etc/quod-backup.env` on optimus, root only: `R2_ENDPOINT`, `R2_BUCKET`, `R2_ACCESS_KEY_ID`,
  `R2_SECRET_ACCESS_KEY` and `AGE_RECIPIENT`.
- On the owner's Mac:
  - the backup key: `~/.config/quod/backup-age-key.txt`. It holds two identities: the
    post-quantum one, and the X25519 one that reads copies made before 2026-12-04, which expire on
    2027-01-03.
  - a Cloudflare API token that can only read `quod-backups`: `~/.config/quod/cloudflare-r2-token`.

  Keep a copy of the key somewhere off that Mac: without it no backup can be read.

**Installing on a new host**

1. Install age 1.3 or later; Debian 13 ships 1.2.1, which cannot encrypt to post-quantum keys.
   Build it from source on any machine with Go; the module checksums are verified against
   sum.golang.org:

   ```sh
   GOOS=linux GOARCH=amd64 CGO_ENABLED=0 go install -trimpath filippo.io/age/cmd/age@v1.4.0
   ```

   Then copy `age` to `/usr/local/bin/`.
2. Write `/etc/quod-backup.env` with mode 600.
3. Deploy.
4. Install and start the units:

```sh
install -m 644 /opt/quod-api/deploy/systemd/quod-backup.* /opt/quod-api/deploy/systemd/quod-erasures.* /etc/systemd/system/
systemctl daemon-reload && systemctl enable --now quod-backup.timer quod-erasures.path
systemctl start quod-backup.service    # one backup now, to check
```

**Restoring**

1. On the machine with the backup key, fetch, decrypt and check the newest copy (or name an
   object key), together with the newest erasure notes:

   ```sh
   CLOUDFLARE_ACCOUNT_ID=… server/deploy/fetch-backup.sh    # writes quod-restore.sqlite and erasures.json
   ```

2. Copy the files to optimus, then swap the database in with the container stopped. Keep the old
   files until the restore is confirmed.

   If optimus still has its own `data/erasures.json`, keep it: it is at least as new as the one in
   R2. Otherwise use the fetched one.

   ```sh
   scp quod-restore.sqlite erasures.json root@optimus:/root/
   # then, on optimus:
   cd /opt/quod-api/deploy && docker compose stop api
   mkdir data/replaced && mv data/quod.sqlite* data/replaced/
   mv /root/quod-restore.sqlite data/quod.sqlite
   [ -e data/erasures.json ] || mv /root/erasures.json data/
   chown 1000:1000 data/quod.sqlite data/erasures.json
   docker compose start api && curl -s https://api.quod.app/v1/health
   ```

At startup the server migrates an older schema forward and applies the erasure notes again. Its
log says how many accounts and images that removed. A restored database is behind the devices, so
each app's next sync gets a `full` answer and uploads what the server lacks.

Rehearsed on 2026-12-03, and again on 2026-12-04 with the erasure notes, from the read-only token
and post-quantum key. The copy decrypted, passed its integrity check, matched the live row counts
and served requests from a local server.

## Moderation

The Terms let the operator remove avatars, clear bios, hide scores and suspend or delete accounts.
`src/tools/admin.ts` does each without hand-written SQL. Run it inside the container, next to the
running server:

```sh
docker compose exec api bun run src/tools/admin.ts <command>
```

| Command | What it does |
| --- | --- |
| `reports [--all]` | Open reports, oldest first: id, date, reporter, reported player, reason. `--all` adds resolved ones. |
| `resolve <reportId> <note>` | Marks a report resolved. Again on a resolved one, it replaces the note. |
| `user <username>` | Status, profile, bio, avatar image, stats, sessions, friends, recent scores with their ids, open reports about them. |
| `hide-score <scoreId>`, `unhide-score <scoreId>` | Takes one score off every board and out of verified stats, or puts it back. A score id is `username/date/difficulty/ranked` (or `unranked`), as `user` prints it. |
| `hide-scores <username> [--date D] --yes` | Hides all of a player's shown scores, or those of one date. |
| `clear-bio <username>` | Removes the bio. |
| `clear-avatar <username>` | Deletes the uploaded image and sets the version to null, as `DELETE /me/avatar` does, so the apps show the sticker. Prints the old versioned URL: Cloudflare may serve a cached copy for up to a year unless it is purged. |
| `suspend <username> <note> --yes` | Deletes the player's sessions and hides them everywhere; sign-in answers `403 suspended`. The name stays taken. |
| `unsuspend <username>` | Lifts the suspension; everything comes back as it was. |
| `delete-account <username> --yes` | Deletes the account with the same cascade as `DELETE /me`. Reports about them stay, unlinked. The name becomes free again; suspend instead to keep it taken. |

Every command prints what it changed. `suspend`, `hide-scores` and `delete-account` without `--yes`
print what they would do and change nothing. Notes may be several words, quoted or not. Reasons,
bios and notes are printed with control and format characters escaped (`\u{1b}`); password hashes and
tokens are never printed. Exit status: 0 done or nothing to change, 1 not found or not confirmed,
2 a usage error or a database at another schema version (run the tool from the matching image).
It opens `DATABASE_PATH` without creating or migrating it and writes only to that database, so it
works on the read-only root filesystem.

It shares the database with the running server through SQLite's file locks, which work on the host's
local disk (the compose file's `./data`). They do not work across processes on Docker Desktop's
macOS file sharing or a network filesystem: there the tool can delete the write-ahead log under the
running server, losing what the server writes afterwards (seen with a bind mount on Docker Desktop;
a Docker volume was fine). On such a setup, stop the server before running the tool.

## Behaviour the contract leaves open

- **Status codes.** One status per error code: 400 for `bad_request`, `invalid_username`,
  `weak_password`, `invalid_profile`, `invalid_image`, `self`, `invalid_solution`,
  `implausible_time`, `future_date`; 401 `unauthorized`, `invalid_credentials`; 403 `suspended`; 404 `not_found`;
  405 `method_not_allowed` (with `Allow`); 409 `username_taken`; 413 `payload_too_large`
  (JSON bodies over 16 KB, avatars over 256 KB); 429 `rate_limited` (with `Retry-After`);
  500 `internal`.
- **Defaults.** A new profile has avatar `{sticker: "pencil", color: "tangerine"}`, tint
  `tangerine`, no title, an empty showcase and zeroed stats.
- **Rate limits** are in memory and reset on restart. Auth endpoints (`/v1/auth/*`) count per
  IP. Password attempts on login count per username and client address (5 per 15 minutes; a
  success clears it) and per username across all addresses (50 per hour), so an outsider's
  guesses lock only their own address out. Each attempt is counted before argon2 runs, so a
  parallel burst cannot outrun the limit. Current-password checks on `POST /auth/password` and
  `DELETE /me` count per session (5 per 15 minutes) and are never blocked by failed logins.
  Writes are every authenticated non-GET request.
- **Scores.** `seconds` below half a second per blank cell of that puzzle (16 to 30 s) is
  `implausible_time`. A daily is ranked only while the server's clock is within that date's real
  time-zone envelope, from 14 h before to 36 h after its UTC midnight, plus 12 h for the app's
  offline queue; tomorrow's daily is never ranked before it is tomorrow somewhere.
  The server keeps each player's best ranked and best unranked result per puzzle.
  `best` in the response is the best time of the same kind as the submission. Dates before
  `2026-01-01` are refused with `bad_request`, which bounds how many puzzles a client can make the
  server generate. Ranks are positions on the board the viewer sees (blocked players removed),
  so `rank` from `POST /scores` matches `me.rank` from the global leaderboard.
- **Leaderboard `limit`** defaults to 50 and is clamped to 1 to 100.
- **Search** returns `{users: []}` for a query that cannot match a username; a missing `q` is a
  `bad_request`. The viewer can appear in their own results.
- **Reports** return `202` with an empty body. Reporting yourself is `400 self`; a report about a
  player who later deletes their account is kept, without the account link.
- **Blocks.** You may block someone who blocked you, so they stay blocked if they unblock.

## Daily puzzle engine

`src/engine/` (`bits.ts`, `rng.ts`, `solver.ts`, `grader.ts`, `generate.ts`) is the original
TypeScript engine the iOS app's Swift port was written from, copied byte for byte. The server
regenerates each daily from the same seeds the app uses (`daily:YYYY-MM-DD` for medium,
`daily:YYYY-MM-DD:easy` and `daily:YYYY-MM-DD:hard`) and accepts a score only when the
submitted grid is that puzzle's solution.

**Keep it identical to the app.** Any change to the engine, in either place, changes which
puzzle a seed produces and makes every honest submission fail as `invalid_solution`.
`test/engine.test.ts` holds the app's own parity fixtures (from
`Packages/QuodKit/Tests/SudokuEngineTests/EngineTests.swift`); both suites must agree.
