# Quod API v1

Base URL: `https://api.quod.app/v1`. JSON in and out, except avatar images (raw bytes). Authenticated requests send `Authorization: Bearer <token>`.

Errors always look like `{"error": {"code": "username_taken", "message": "That username is taken."}}` with a matching HTTP status. Clients branch on `code`, never on `message`.

Accounts are a username and a password. Nothing else is collected: no email, no phone, no real name. Single sign-on can be added later as another way to obtain the same session token.

## Conventions

- **Username:** 3–20 characters, `a-z`, `0-9`, `_` and `.`; stored and compared lowercased; cannot start or end with `.`. Refused with `invalid_username`: reserved names (`root`, `system`, `api`, …), offensive words anywhere in the name, and `quod`, `admin`, `support`, `official` or `moderator` anywhere in the name. The word checks ignore `.` and `_` and read common digit swaps as letters (`qu0d`, `4dmin`). They apply to new names only; existing accounts keep theirs.
- **Password:** 8–128 characters (`weak_password` otherwise). Hashed with argon2id. Never logged.
- **Token:** 32 random bytes, base64url. Stored server-side only as a SHA-256 hash. Valid 180 days, refreshed on use.
- **Date:** `YYYY-MM-DD`, the player's local calendar day.
- **Difficulty:** `easy` | `medium` | `hard`.
- **Ids for cosmetics** (sticker, title, tint, banner, avatar color and frame): `^[a-z0-9-]{1,32}$`. The server checks the format only; the app owns the catalogue.
- **Free text** (bio, report reason): line breaks and tabs become a space; other control and format characters (Unicode Cc and Cf, such as escape codes, bidi overrides and zero-width spaces) are removed, except the zero-width joiner emoji need; the result is NFC and trimmed. Length limits apply after cleaning.
- **Body size:** JSON bodies up to 16 KB, avatar images up to 256 KB; larger is `413 payload_too_large`.
- **Rate limits** (over a limit: `429 rate_limited` with `Retry-After` in seconds):
  - auth endpoints (`/auth/*`): 10 per minute per client address;
  - password attempts on login: 5 per 15 minutes per username and client address (a success clears it), and 50 per hour per username from all addresses together;
  - current-password checks (`POST /auth/password`, `DELETE /me`): 5 per 15 minutes per session, never affected by other people's failed logins;
  - writes (every authenticated non-GET request): 60 per minute per user;
  - password hashing is capped server-wide: when it is saturated, login, sign-up, password change and account deletion answer `429 rate_limited` with `Retry-After: 1`, and the attempt does not count against the limits above.

  The client address is Cloudflare's `CF-Connecting-IP`; IPv6 clients are limited per /64.

## Objects

```jsonc
// Profile: everything another player can see about you.
{
  "username": "ada",
  "avatar": {
    "sticker": "pencil", "color": "tangerine",
    "frame": "none",              // cosmetic id
    "imageVersion": "Xk3_9aQ2"    // or null: no uploaded photo; see GET /users/:username/avatar
  },
  "title": "purist",              // or null
  "showcase": ["flame", "crown"], // up to 3 sticker ids
  "tint": "ocean",
  "banner": "wash",               // cosmetic id
  "bio": "No hints, ever.",       // or null; up to 80 characters
  "stats": {                      // see "Stats" below
    "solved": 42, "streak": 6, "longestStreak": 11,
    "best": { "easy": 151, "medium": 402, "hard": null },
    "trophies": 9, "stickers": 7
  },
  "joined": "2026-12-02"
}
```

`LeaderboardEntry`: `{ "rank": 1, "username": "ada", "avatar": {…}, "title": "purist", "tint": "ocean", "seconds": 151, "mistakes": 0 }`.

### Stats

- **Signed-in views** (`/me`, `/users/*`, `/friends`, search, login and sign-up) show the app's reported stats merged with the server's verified ones: the higher count, the faster best. Reported values are bounded on arrival: a best is never faster than its difficulty's time floor (16, 22 and 25 seconds for easy, medium and hard), a streak never longer than the days since 2024-01-01, and `solved` never more than 500 for each day since the account was created. A current streak decays to 0 once no update has arrived for two UTC days and 48 hours.
- **Public views** (`/public/players`) show only stats the server computed from verified daily scores, and rank by them. `solved` and the streaks count only dailies submitted while that day was current: from 14 hours before its UTC midnight to 84 hours after (every time zone, plus the 48 hours the app's offline queue holds a solve). A streak ends once the following day has ended in every time zone. `best` comes from hint-free verified scores. `trophies` and `stickers` cannot be verified and are 0.

## Auth

| Method | Path | Body | Success | Errors |
| --- | --- | --- | --- | --- |
| POST | `/auth/register` | `{username, password}` | `201 {token, profile}` | `invalid_username`, `weak_password`, `username_taken`, `rate_limited` |
| POST | `/auth/login` | `{username, password}` | `200 {token, profile}` | `invalid_credentials`, `suspended`, `rate_limited`, `bad_request` |
| POST | `/auth/logout` | none | `204` (revokes this token) | |
| POST | `/auth/password` | `{currentPassword, newPassword}` | `204` (revokes every other token) | `invalid_credentials`, `weak_password`, `rate_limited`, `bad_request` |

## Me

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| GET | `/me` | none | `200 {profile, blocked: [username], incomingRequests: number}` |
| PATCH | `/me/profile` | any of `{avatar: {sticker, color, frame?}, title, showcase, tint, banner, bio}` | `200 {profile}`. `invalid_profile` on a bad id, more than 3 showcase stickers, or a bio over 80 characters or with an offensive word. A `null` title or an empty bio clears it. |
| PUT | `/me/avatar` | the image bytes | `200 {profile}` with a new `avatar.imageVersion`. JPEG, PNG or WebP, judged by its bytes (not `Content-Type`), well formed, at most 1024 pixels a side; otherwise `400 invalid_image`. Over 256 KB: `413 payload_too_large`. |
| DELETE | `/me/avatar` | none | `200 {profile}`; the image is deleted at once. |
| PUT | `/me/stats` | the `stats` object | `204`. All six fields are required non-negative integers (a `best` value may be `null` or left out), else `bad_request`; so is a `streak` longer than `longestStreak`. Impossible values are bounded (see Stats). |
| DELETE | `/me` | `{password}` | `204`. Deletes the account, avatar, sessions, scores, synced games and solve records, friendships, requests, blocks and reports filed by the user. `invalid_credentials`, `rate_limited`, `bad_request`. |

## Sync

A signed-in player's puzzles in progress and finished solves, so every device they sign in on has the same ones. Guests sync nothing. Deleting the account deletes all of it.

- **Puzzle id:** `daily:YYYY-MM-DD:<difficulty>` or `practice:<difficulty>:<n>` (`n` from 1, no leading zero), as the app's `PuzzleSeed.id` writes it. Anything else is `400 bad_request`.
- **Change stamp:** every write gets an `updatedAt`, the server's time in milliseconds, raised to one past the player's latest stamp when the clock has not moved on. Stamps only grow, per player. A game write names the stamp it was based on, so it never lands over a copy its device has not seen.
- **Cursor:** the latest stamp the server holds for the player (0 when nothing is stored). A sync answers everything stamped after `since` and a new cursor to send next time.
- **Limits per account:** 200 games in progress, 500 tombstones and 20,000 solve records. A new game or new solves past the limit are `bad_request` (a known game still updates, and a known solve can still move earlier); past 500 tombstones the oldest go early, as if pruned.

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| GET | `/me/sync?since=<cursor>` | none | `200 {cursor, full, games: [{id, state, deleted, updatedAt}], records: [record]}`, oldest change first. `full` is `true` when the answer is everything the server holds: `since` was absent, or is older than a pruned tombstone, or is ahead of the server (another account's cursor, or a database restored from backup). After a full answer, the app uploads whatever it has that the server lacks. A `since` that is not 1–16 digits is `bad_request`. |
| PUT | `/me/games/:id` | `{state, base}` | `200 {id, updatedAt}`. `base` is the `updatedAt` of the server's copy this one was based on (live or tombstone), or `null` (or absent) if the device has seen none. When the server holds a copy with any other stamp, another device wrote in between: `409 conflict`, and nothing is stored, so no device overwrites a copy it has not seen. The app then pulls, merges cell by cell, and writes again on the new stamp. A `base` that is not a non-negative integer is `bad_request`. Stores `state`, the app's saved game without its undo history, as opaque JSON. The server checks only its basic shape: `state.id` equals `:id`; `givens` and `values` are 81 integers 0–9 and `notes` 81 integers 0–511 (candidate bits); `solution` (81 integers 1–9) and `autoNotesHidden` (like `notes`, or `null`) when present; `elapsed` a non-negative number and `mistakes`, `hintsUsed` non-negative integers when present. Otherwise `bad_request`. The body, and so the state, is at most 16 KB (`payload_too_large`). A write naming a tombstone's stamp brings the game back. |
| DELETE | `/me/games/:id` | none | `200 {id, updatedAt}`. Replaces the game with a tombstone (`state: null`, `deleted: true`), whether or not the server had it, so a game finished or abandoned on one device disappears from the others. Tombstones are pruned 30 days after they were written; a cursor from before a pruned tombstone gets a `full` answer. |
| POST | `/me/records` | `{records: [record]}` | `204`. 1–50 records, else `bad_request`, as is a batch with any malformed record (none of it is stored). Union by `id`: a new id is added; for a known id the earliest `finishedAt` is kept, the first solve, as the app keeps it on a replay. Only a record that changes is sent again by `GET /me/sync`. |

```jsonc
// Record: one finished puzzle. Unknown extra keys are kept and returned as sent.
{
  "id": "daily:2026-12-02:medium", // a puzzle id
  "seconds": 402,                 // number, 0 to 10,000,000
  "mistakes": 1, "hints": 0,      // integers, 0 to 1,000,000
  "usedNotes": true,
  "solvedOn": "2026-12-02",       // the player's local day
  "finishedAt": 1764676800000,    // integer milliseconds since 1970
  "style": "clean", "appearance": "dark" // cosmetic ids
}
```

A record is at most 1 KB of JSON. Every `PUT`, `DELETE` and `POST` here counts against the 60 writes per minute.

## Players

| Method | Path | Success |
| --- | --- | --- |
| GET | `/users/:username` | `200 {profile, relation}`. `relation` is `self`, `friends`, `outgoing`, `incoming`, `blocked` or `none`. `404 not_found` if missing, suspended, or if they blocked you. |
| GET | `/users?q=ad` | `200 {users: [profile]}`. Prefix match, up to 20, excludes blocked in either direction and suspended players. A query that cannot match a username returns no users; a missing `q` is `bad_request`. |
| GET | `/users/:username/avatar?v=<imageVersion>` | No auth. `200` with the image and its type, or `404 not_found` (also for a suspended player). When `v` is the current `imageVersion` the response is cacheable for a year (`immutable`); otherwise `no-store`. `Access-Control-Allow-Origin: *`. |

## Scores and leaderboards

`POST /scores`

```json
{ "date": "2026-12-02", "difficulty": "medium", "seconds": 402, "mistakes": 1, "hints": 0,
  "grid": "548961273…81 digits", "solvedOn": "2026-12-02" }
```

The server regenerates that day's puzzle with the same seeded generator as the app and accepts the score only if `grid` is the unique solution and agrees with every given (`invalid_solution` otherwise). `seconds` must be at most 86400 and at least half a second per blank cell of that puzzle, rounded up (16 to 30 seconds; `implausible_time` otherwise). `date` may not be later than one day after the server's UTC date (`future_date`), nor earlier than 2026-01-01 (`bad_request`).

A score is **ranked** when it has no hints, `solvedOn == date`, and the server's clock is within that date's real time-zone envelope: from 14 hours before its UTC midnight (UTC+14) to 36 hours after (UTC−12), plus 12 hours for the app's offline queue. Tomorrow's daily is never ranked before it is tomorrow somewhere. Unranked scores are kept for the player's own history but never appear on boards. Only each player's best ranked time per puzzle counts.

Response `201 {ranked, rank, total, best}`. `rank` and `total` are on the global board, null when unranked; `rank` is also null when the operator hid that score (see Moderation). `best` is the player's best time of the same kind (ranked or not) for that puzzle.

`GET /leaderboards/:date/:difficulty?scope=global|friends&limit=50`

`200 {date, difficulty, scope, total, entries: [LeaderboardEntry], me: LeaderboardEntry|null}`. Ordered by seconds, then mistakes, then earliest submission. The friends scope includes you. Players you blocked, or who blocked you, are left out, as are scores the operator hid and suspended players; ranks are positions on the board you see. `limit` defaults to 50 and is clamped to 1–100.

### Public (no auth)

For quod.app. `Access-Control-Allow-Origin: *`, `Cache-Control: public, max-age=15`.

| Method | Path | Success |
| --- | --- | --- |
| GET | `/public/leaderboards/:date/:difficulty?limit=50` | `200 {date, difficulty, total, entries: [LeaderboardEntry]}`. `date` may be `today` (the server's UTC date). Same order as above, with no blocks applied; hidden scores and suspended players are left out. |
| GET | `/public/players?limit=50` | `200 {total, players: [profile]}`. Ranked by verified dailies solved, then current and longest verified streak; `stats` are the public, verified ones (see Stats). `total` counts every account that is not suspended. |

## Friends

Friendship is mutual. Asking someone who already asked you makes you friends at once.

| Method | Path | Success |
| --- | --- | --- |
| GET | `/friends` | `200 {friends: [profile], incoming: [profile], outgoing: [profile]}` |
| POST | `/friends/:username` | `201 {relation: "outgoing" \| "friends"}`. `404` if unknown or blocked; `400 self` for yourself. |
| DELETE | `/friends/:username` | `204`. Unfriends, cancels or declines. |

## Safety

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| POST | `/blocks/:username` | none | `204`. Also removes any friendship or request between you. |
| DELETE | `/blocks/:username` | none | `204` |
| POST | `/reports` | `{username, reason}` (`reason` 1–500 characters after cleaning) | `202`. Stored for the operator to review. `400 self` for yourself, `404` for an unknown user. |

### Moderation

The operator acts on reports with a command-line tool on the server (`server/README.md`, "Moderation"); there is no moderation endpoint.

- **Hidden score.** Left out of every board (ranks close up) and of verified stats and streaks. It stays hidden when the player later beats its time; `POST /scores` then answers with `rank: null`.
- **Suspended account.** Treated as a missing one by everyone else: left out of boards, `/public/players` and its `total`, search, friend lists, incoming requests and block lists, and `404 not_found` for its profile, its avatar, and friend, block and report requests that name it. Nothing is deleted, so all of it returns when the suspension is lifted, and the username stays taken (`register` answers `409 username_taken`).
- Suspending deletes the account's sessions; a token it still holds is `401 unauthorized`. Signing in with its right password is **`403 suspended`**, whose message players see as is: "This account is suspended. If you think that is a mistake, write to hello@quod.app." A wrong password is still `invalid_credentials`, so a guess never learns that an account is suspended.

## Health

`GET /health` → `200 {"ok": true, "version": "…"}`. No auth.

## Error codes

| Status | Codes |
| --- | --- |
| 400 | `bad_request`, `invalid_username`, `weak_password`, `invalid_profile`, `invalid_image`, `self`, `invalid_solution`, `implausible_time`, `future_date` |
| 401 | `unauthorized` (missing, invalid or expired token), `invalid_credentials` |
| 403 | `suspended` (signing in to a suspended account) |
| 404 | `not_found` |
| 405 | `method_not_allowed` (with `Allow`) |
| 409 | `username_taken`, `conflict` |
| 413 | `payload_too_large` |
| 429 | `rate_limited` (with `Retry-After`) |
| 500 | `internal` |
