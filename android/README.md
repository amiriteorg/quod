# Quod for Android

A native Kotlin + Jetpack Compose port of the iPhone app (`../Packages/QuodKit`). This is phase 1, the
offline game:
- daily puzzles, the same grids as iPhone and the server;
- practice by difficulty;
- notes, hints from the real grader, and mistakes; cell first or number first;
- lessons on all eleven techniques, from Today or from a hint;
- looking back on a solve: the replay, its pace and its longest pause, and a picture of it to share;
- stats, streaks, bests, trophies, history, the last year and the archive;
- themes and Night, haptics, export and reset.

Phase 2 adds the online features, against the same `api.quod.app` as iPhone so one account works
on both: accounts (sign up, sign in, change password, delete), profiles (photo or sticker avatar,
frame, banner, color, bio, title, showcase, stickers), daily leaderboards, friends, report and block,
and cross-device sync of puzzles and solves. The core is `:online`; the screens are in
`app/…/ui/social` and `ui/profile`, wired up in `data/AppGraph.kt`. Widgets and reminders come next.

| Module | What | Ported from |
|---|---|---|
| `engine` | solver, human-technique grader, seeded generator (plain JVM) | `SudokuEngine` |
| `game` | sessions, rules, hints, saves, stats, rewards, preferences, export (plain JVM) | `SudokuGame/Model`, parts of `QuodCore` |
| `online` | API client, account, scores, leaderboards, friends, sync engine (plain JVM; depends on `game`) | `QuodOnline`, `ProgressMerge.swift`, `SudokuStore+Sync.swift` |
| `app` | Compose screens, theme, fonts, haptics, Android storage | `SudokuGame/Views`, `QuodCore` |

## Build and test

```sh
./gradlew :engine:test :game:test :online:test :app:testDebugUnitTest   # unit tests
./gradlew :app:assembleDebug                                            # debug APK
./gradlew :app:assembleRelease                                          # signed, shrunk release APK
```

JDK 17 and the Android SDK (`local.properties` → `sdk.dir`) are needed.

**Daily puzzles must match the server's generator exactly.** `engine/fixtures/make-fixtures.ts`
regenerates the parity fixtures from `server/src/engine`: run
`bun run android/engine/fixtures/make-fixtures.ts` from the repository root.

**Saved games, records and exports must encode exactly as the Swift app's.** Always encode
through `SwiftJson`; `JsonCompatTest` pins the format.

Files are written on a thread of their own (`WriteBehindStorage`). How a puzzle was solved
(`sudoku/solves/`) and the lessons found (`sudoku/learn.json`) are never sent to the server; only
the phone's own backup carries them.

## Online

One account works on both platforms, so `:online` sends and reads exactly what the iOS client
does: request bodies go through `SwiftJson` (sorted keys, no nils except where Swift writes an
explicit `null`), the sync `state` is the `SavedGame` JSON, and solves travel as `SyncRecord`s
(milliseconds). docs/API.md is the contract.

The app wires it up once, beside the store, on the main thread:

```kotlin
val account = Account(tokens = keystoreTokens, defaults = keyValues, base = APIClient.DEFAULT_BASE)
val sync = SudokuSync(store, storage, server = account, scope = appScope) // appScope: main thread
sync.followAccount(account)                                // sign-in syncs, sign-out stops
// launch and foreground: sync.syncAccountState(account); background: sync.pushInBackground(account)
// a play screen: sync.attach(session) on entry, sync.detach(session) on exit
```

The base URL is `https://api.quod.app/v1`. Release builds always use it. A debug build can be
pointed at a test server with a launch extra, remembered until a launch passes an empty one; only
debug builds allow cleartext HTTP, and only to `10.0.2.2`, `localhost` and `127.0.0.1`
(`src/debug/res/xml/network_security_config.xml`):

```sh
adb shell am start -n app.quod.games/.MainActivity -e apiBase http://10.0.2.2:8787/v1   # the host's :8787
```

The session token is sealed with an AES-GCM key in the Android Keystore and kept in
`files/session/`, which both backup rule files exclude: a restored or transferred phone starts
signed out. `SignInAutofillTest` (`./gradlew :app:connectedDebugAndroidTest`, on a device) checks
the autofill hints password managers read.

On a desktop JVM, `HttpURLConnection` refuses PATCH, so `UrlConnectionTransport` sets it by
reflection, which needs `--add-opens java.base/java.net=ALL-UNNAMED` (the `:online` test tasks pass
it). Android's connection takes PATCH as it is.

### Against a live server

`LiveServerTest` runs the whole client over real HTTP: two accounts, profile and avatar, a verified
daily score on the day's and the public board, friends, block and report, stats, two-device sync
with a 409 merge, and account deletion. It is opt-in and never part of `test`:

```sh
# from the repository root: a local API on a fresh database
cd server && PORT=8787 DATABASE_PATH=/tmp/quod-e2e/quod.sqlite VERSION=android-e2e bun run src/index.ts
# in another shell
cd android && ./gradlew :online:integrationTest -PquodApi=http://localhost:8787/v1
# afterwards: stop the server, then rm -rf /tmp/quod-e2e
```

Each step prints what the server answered. Run it on a fresh database: the leaderboard steps expect
only this run's two players on today's (UTC) boards.

## Release signing

The release key is not in the repository. `app/build.gradle.kts` reads it from a properties file
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`): `QUOD_SIGNING`, or
`~/.config/quod/android/release.properties`. Without that file, release builds come out unsigned.

Losing the key means updates can no longer install over earlier installs. Keep a copy of the
`.jks` and its properties file somewhere safe. On Google Play the key can serve as the upload key
(Play App Signing).
