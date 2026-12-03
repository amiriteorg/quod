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
so what runs is always the commit `/v1/health` reports. To back up while it runs, use
SQLite's online backup from a host or sidecar that has `sqlite3`
(`sqlite3 quod.sqlite ".backup backup.sqlite"`); the image itself does not ship `sqlite3`.
Copying the files is only safe with the container stopped.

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
