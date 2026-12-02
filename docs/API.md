# Quod API v1

Base URL: `https://api.quod.app/v1`. JSON in and out. Authenticated requests send `Authorization: Bearer <token>`.

Errors always look like `{"error": {"code": "username_taken", "message": "That username is taken."}}` with a matching HTTP status. Clients branch on `code`, never on `message`.

Accounts are a username and a password. Nothing else is collected: no email, no phone, no real name. Single sign-on can be added later as another way to obtain the same session token.

## Conventions

- **Username:** 3–20 characters, `a-z`, `0-9`, `_` and `.`; stored and compared lowercased; cannot start or end with `.`; reserved and offensive names are refused (`invalid_username`).
- **Password:** 8–128 characters (`weak_password` otherwise). Hashed with argon2id. Never logged.
- **Token:** 32 random bytes, base64url. Stored server-side only as a SHA-256 hash. Valid 180 days, refreshed on use.
- **Date:** `YYYY-MM-DD`, the player's local calendar day.
- **Difficulty:** `easy` | `medium` | `hard`.
- **Ids for cosmetics** (sticker, title, tint, avatar symbol): `^[a-z0-9-]{1,32}$`. The server checks the format only; the app owns the catalogue.
- **Rate limits:** auth endpoints 10 per minute per IP and 5 failed logins per username per 15 minutes; writes 60 per minute per user. Over the limit: `429 rate_limited` with `Retry-After`.

## Objects

```jsonc
// Profile: everything another player can see about you.
{
  "username": "ada",
  "avatar": { "sticker": "pencil", "color": "tangerine" },
  "title": "purist",            // or null
  "showcase": ["flame", "crown"], // up to 3 sticker ids
  "tint": "ocean",
  "stats": {                    // reported by the app; informational only
    "solved": 42, "streak": 6, "longestStreak": 11,
    "best": { "easy": 151, "medium": 402, "hard": null },
    "trophies": 9, "stickers": 7
  },
  "joined": "2026-12-02"
}
```

`LeaderboardEntry`: `{ "rank": 1, "username": "ada", "avatar": {…}, "tint": "ocean", "seconds": 151, "mistakes": 0 }`.

## Auth

| Method | Path | Body | Success | Errors |
| --- | --- | --- | --- | --- |
| POST | `/auth/register` | `{username, password}` | `201 {token, profile}` | `invalid_username`, `weak_password`, `username_taken` |
| POST | `/auth/login` | `{username, password}` | `200 {token, profile}` | `invalid_credentials`, `rate_limited` |
| POST | `/auth/logout` | none | `204` (revokes this token) | |
| POST | `/auth/password` | `{currentPassword, newPassword}` | `204` (revokes every other token) | `invalid_credentials`, `weak_password` |

## Me

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| GET | `/me` | none | `200 {profile, blocked: [username]}` |
| PATCH | `/me/profile` | any of `{avatar, title, showcase, tint}` | `200 {profile}` (`invalid_profile` on bad ids or more than 3 showcase stickers) |
| PUT | `/me/stats` | the `stats` object | `204` |
| DELETE | `/me` | `{password}` | `204`. Deletes the account, sessions, scores, friendships, blocks and reports filed by the user. |

## Players

| Method | Path | Success |
| --- | --- | --- |
| GET | `/users/:username` | `200 {profile, relation}`. `relation` is `self`, `friends`, `outgoing`, `incoming`, `blocked` or `none`. `404 not_found` if missing or if they blocked you. |
| GET | `/users?q=ad` | `200 {users: [profile]}`. Prefix match, up to 20, excludes blocked in either direction. |

## Scores and leaderboards

`POST /scores`

```json
{ "date": "2026-12-02", "difficulty": "medium", "seconds": 402, "mistakes": 1, "hints": 0,
  "grid": "548961273…81 digits", "solvedOn": "2026-12-02" }
```

The server regenerates that day's puzzle with the same seeded generator as the app and accepts the score only if `grid` is the unique solution and agrees with every given (`invalid_solution` otherwise). `seconds` must be between 10 and 86400 (`implausible_time`). `date` may not be later than one day after the server's UTC date (`future_date`).

A score is **ranked** when it has no hints and `solvedOn == date` and that day is within one day of the server's UTC date (time zones). Unranked scores are kept for the player's own history but never appear on boards. Only each player's best ranked time per puzzle counts.

Response `201 {ranked, rank, total, best}`. `rank` and `total` are on the global board, null when unranked.

`GET /leaderboards/:date/:difficulty?scope=global|friends&limit=50`

`200 {date, difficulty, scope, total, entries: [LeaderboardEntry], me: LeaderboardEntry|null}`. Ordered by seconds, then mistakes, then earliest submission. The friends scope includes you. Players you blocked, or who blocked you, are left out.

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
| POST | `/reports` | `{username, reason}` (`reason` ≤ 500 chars) | `202`. Stored for the operator to review. |

## Health

`GET /health` → `200 {"ok": true, "version": "…"}`. No auth.
