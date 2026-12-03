/** SQLite connection, pragmas and forward-only migrations tracked in `schema_version`. */

import { Database } from 'bun:sqlite'

/**
 * Append new migrations; never edit a shipped one. Every row that belongs to a user references
 * `users(id) ON DELETE CASCADE`, so deleting the user row deletes the account's data.
 * Reports *about* a user survive their deletion (for the operator), with the id nulled.
 */
const MIGRATIONS: readonly string[] = [
  `
  CREATE TABLE users (
    id INTEGER PRIMARY KEY,
    username TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    joined TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    avatar_sticker TEXT NOT NULL,
    avatar_color TEXT NOT NULL,
    title TEXT,
    showcase TEXT NOT NULL,
    tint TEXT NOT NULL,
    stats TEXT NOT NULL
  );

  CREATE TABLE sessions (
    token_hash TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at INTEGER NOT NULL,
    refreshed_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL
  ) WITHOUT ROWID;
  CREATE INDEX sessions_user ON sessions(user_id);
  CREATE INDEX sessions_expiry ON sessions(expires_at);

  -- One row per player, puzzle and rankedness: the best time of that kind.
  CREATE TABLE scores (
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    date TEXT NOT NULL,
    difficulty TEXT NOT NULL CHECK (difficulty IN ('easy', 'medium', 'hard')),
    ranked INTEGER NOT NULL CHECK (ranked IN (0, 1)),
    seconds INTEGER NOT NULL,
    mistakes INTEGER NOT NULL,
    hints INTEGER NOT NULL,
    solved_on TEXT NOT NULL,
    submitted_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, date, difficulty, ranked)
  ) WITHOUT ROWID;
  CREATE INDEX scores_board ON scores(date, difficulty, ranked, seconds, mistakes, submitted_at);

  CREATE TABLE friend_requests (
    from_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    to_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (from_id, to_id)
  ) WITHOUT ROWID;
  CREATE INDEX friend_requests_to ON friend_requests(to_id);

  -- Stored in both directions so "my friends" is a single index range.
  CREATE TABLE friendships (
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    friend_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, friend_id)
  ) WITHOUT ROWID;
  CREATE INDEX friendships_friend ON friendships(friend_id);

  CREATE TABLE blocks (
    blocker_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    blocked_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (blocker_id, blocked_id)
  ) WITHOUT ROWID;
  CREATE INDEX blocks_blocked ON blocks(blocked_id);

  CREATE TABLE reports (
    id INTEGER PRIMARY KEY,
    reporter_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reported_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
    reported_username TEXT NOT NULL,
    reason TEXT NOT NULL,
    created_at INTEGER NOT NULL
  );
  CREATE INDEX reports_reporter ON reports(reporter_id);
  CREATE INDEX reports_reported ON reports(reported_id);
  `,
  `
  ALTER TABLE users ADD COLUMN avatar_image BLOB;
  ALTER TABLE users ADD COLUMN avatar_image_type TEXT;
  ALTER TABLE users ADD COLUMN avatar_version TEXT;
  ALTER TABLE users ADD COLUMN avatar_frame TEXT NOT NULL DEFAULT 'none';
  ALTER TABLE users ADD COLUMN banner TEXT NOT NULL DEFAULT 'wash';
  ALTER TABLE users ADD COLUMN bio TEXT;
  `,
  `
  ALTER TABLE users ADD COLUMN stats_updated_at INTEGER;
  `,
  // Avatar images out of users: SQLite stores a large BLOB on overflow pages, so every query
  // reading a users column stored after it walked the whole image. The version stays on users.
  `
  CREATE TABLE avatars (
    user_id INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    type TEXT NOT NULL,
    image BLOB NOT NULL
  );
  INSERT INTO avatars (user_id, type, image)
    SELECT id, avatar_image_type, avatar_image FROM users
    WHERE avatar_image IS NOT NULL AND avatar_image_type IS NOT NULL;
  ALTER TABLE users DROP COLUMN avatar_image;
  ALTER TABLE users DROP COLUMN avatar_image_type;
  `,
  // What anonymous viewers see, and what /public/players ranks by: stats computed from verified
  // scores only (stats.ts), never the client-reported ones in users.stats. The streak is stored as
  // its latest day (days since 1970-01-01) and the run of days ending there, and ends on reading.
  `
  ALTER TABLE users ADD COLUMN verified_solved INTEGER NOT NULL DEFAULT 0;
  ALTER TABLE users ADD COLUMN verified_streak_day INTEGER;
  ALTER TABLE users ADD COLUMN verified_streak_run INTEGER NOT NULL DEFAULT 0;
  ALTER TABLE users ADD COLUMN verified_longest_streak INTEGER NOT NULL DEFAULT 0;
  ALTER TABLE users ADD COLUMN verified_best TEXT;
  `,
  // Moderation (src/tools/admin.ts), times in epoch milliseconds. A suspended account keeps its row,
  // so its name stays taken, but other players never see it. A hidden score stays in the table
  // (and hidden if the player later beats it) but is off every board and out of verified stats.
  `
  ALTER TABLE users ADD COLUMN suspended_at INTEGER;
  ALTER TABLE users ADD COLUMN suspension_note TEXT;
  ALTER TABLE scores ADD COLUMN hidden_at INTEGER;
  ALTER TABLE reports ADD COLUMN resolved_at INTEGER;
  ALTER TABLE reports ADD COLUMN resolution TEXT;
  `,
  // Cross-device sync (sync.ts): each signed-in player's puzzles in progress and finished solves.
  // `updated_at` is the server's change stamp, increasing per user, which the sync cursor counts
  // in. A finished or abandoned game stays as a tombstone (state NULL, deleted 1) so other devices
  // drop it too; tombstones are pruned after 30 days, and `sync_horizons` remembers the newest
  // stamp pruned per user, so a cursor from before it gets everything again.
  `
  CREATE TABLE game_states (
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    puzzle_id TEXT NOT NULL,
    state TEXT,
    updated_at INTEGER NOT NULL,
    deleted INTEGER NOT NULL DEFAULT 0 CHECK (deleted IN (0, 1)),
    PRIMARY KEY (user_id, puzzle_id)
  ) WITHOUT ROWID;
  CREATE INDEX game_states_changes ON game_states(user_id, updated_at);
  CREATE INDEX game_states_tombstones ON game_states(updated_at) WHERE deleted = 1;

  CREATE TABLE solve_records (
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    record_id TEXT NOT NULL,
    record TEXT NOT NULL,
    finished_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, record_id)
  ) WITHOUT ROWID;
  CREATE INDEX solve_records_changes ON solve_records(user_id, updated_at);

  CREATE TABLE sync_horizons (
    user_id INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    pruned_through INTEGER NOT NULL
  );
  `,
  // 8: erasures (src/erasures.ts). A note of each deleted account and each removed or replaced
  // avatar image, kept 35 days, so a restored backup can be made to forget them again. No foreign
  // key: the account it names is gone. `detail` is the account's created_at, or the avatar version.
  `
  CREATE TABLE erasures (
    kind TEXT NOT NULL CHECK (kind IN ('account', 'avatar')),
    user_id INTEGER NOT NULL,
    detail TEXT NOT NULL,
    at INTEGER NOT NULL,
    PRIMARY KEY (kind, user_id, detail)
  ) WITHOUT ROWID;
  CREATE INDEX erasures_age ON erasures(at);
  `,
]

export const SCHEMA_VERSION = MIGRATIONS.length

/**
 * A migration's statements, one per entry. bun:sqlite's multi-statement `run()` ignores a runtime
 * error in any statement but the last and carries on, which would commit a failed migration
 * half-applied. Statements end with `;` at the end of a line (no triggers or `;` in literals).
 */
export function statementsOf(sql: string): string[] {
  return sql
    .split(/;[ \t]*$/m)
    .map((statement) => statement.trim())
    .filter((statement) => statement.replace(/--[^\n]*/g, '').trim().length > 0)
}

function currentVersion(db: Database): number {
  const row = db.query<{ version: number | null }, []>('SELECT MAX(version) AS version FROM schema_version').get()
  return row?.version ?? 0
}

/**
 * Apply pending migrations, each in its own transaction, so a crash or error part-way leaves the
 * database at the previous version. `to` stops early (for migration tests). Returns the version.
 */
export function migrate(db: Database, to: number = MIGRATIONS.length): number {
  db.run('CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL PRIMARY KEY, applied_at INTEGER NOT NULL)')
  const from = currentVersion(db)
  if (from > MIGRATIONS.length) {
    throw new Error(`Database schema ${from} is newer than this server (${MIGRATIONS.length})`)
  }
  for (let index = from; index < Math.min(to, MIGRATIONS.length); index++) {
    const sql = MIGRATIONS[index] ?? ''
    db.transaction(() => {
      for (const statement of statementsOf(sql)) db.run(statement)
      db.query('INSERT INTO schema_version (version, applied_at) VALUES (?, ?)').run(index + 1, Date.now())
    })()
  }
  return currentVersion(db)
}

/** Open (creating if needed) and migrate. Use ':memory:' for tests. */
export function openDatabase(path: string): Database {
  const db = new Database(path, { create: true, strict: true })
  db.run('PRAGMA journal_mode = WAL')
  db.run('PRAGMA synchronous = NORMAL')
  db.run('PRAGMA foreign_keys = ON')
  db.run('PRAGMA busy_timeout = 5000')
  // Overwrite deleted content with zeros, so a deleted account or avatar does not linger in free
  // pages of the file (the privacy page promises deletion is immediate). The Linux build defaults
  // to off. Set before migrating, so pages freed by a migration are wiped too.
  db.run('PRAGMA secure_delete = ON')
  migrate(db)
  return db
}
