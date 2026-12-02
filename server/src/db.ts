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
]

export const SCHEMA_VERSION = MIGRATIONS.length

function currentVersion(db: Database): number {
  const row = db.query<{ version: number | null }, []>('SELECT MAX(version) AS version FROM schema_version').get()
  return row?.version ?? 0
}

/** Apply pending migrations, each in its own transaction. Returns the resulting version. */
export function migrate(db: Database): number {
  db.run('CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL PRIMARY KEY, applied_at INTEGER NOT NULL)')
  const from = currentVersion(db)
  if (from > MIGRATIONS.length) {
    throw new Error(`Database schema ${from} is newer than this server (${MIGRATIONS.length})`)
  }
  for (let index = from; index < MIGRATIONS.length; index++) {
    const sql = MIGRATIONS[index] ?? ''
    db.transaction(() => {
      db.run(sql)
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
  migrate(db)
  return db
}
