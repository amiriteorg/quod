# Quod for Android

A native Kotlin + Jetpack Compose port of the iPhone app (`../Packages/QuodKit`). This is phase 1, the
offline game:
- daily puzzles, the same grids as iPhone and the server;
- practice by difficulty;
- notes, hints from the real grader, and mistakes;
- stats, streaks, bests, trophies, history and the archive;
- themes and Night, haptics, export and reset.

Accounts, leaderboards, friends, sync, widgets and reminders come next.

| Module | What | Ported from |
|---|---|---|
| `engine` | solver, human-technique grader, seeded generator (plain JVM) | `SudokuEngine` |
| `game` | sessions, rules, hints, saves, stats, rewards, preferences, export (plain JVM) | `SudokuGame/Model`, parts of `QuodCore` |
| `app` | Compose screens, theme, fonts, haptics, Android storage | `SudokuGame/Views`, `QuodCore` |

## Build and test

```sh
./gradlew :engine:test :game:test :app:testDebugUnitTest   # unit tests
./gradlew :app:assembleDebug                               # debug APK
./gradlew :app:assembleRelease                             # signed, shrunk release APK
```

JDK 17 and the Android SDK (`local.properties` → `sdk.dir`) are needed.

**Daily puzzles must match the server's generator exactly.** `engine/fixtures/make-fixtures.ts`
regenerates the parity fixtures from `server/src/engine`: run
`bun run android/engine/fixtures/make-fixtures.ts` from the repository root.

**Saved games, records and exports must encode exactly as the Swift app's.** Always encode
through `SwiftJson`; `JsonCompatTest` pins the format.

## Release signing

The release key is not in the repository. `app/build.gradle.kts` reads it from a properties file
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`): `QUOD_SIGNING`, or
`~/.config/quod/android/release.properties`. Without that file, release builds come out unsigned.

Losing the key means updates can no longer install over earlier installs. Keep a copy of the
`.jks` and its properties file somewhere safe. On Google Play the key can serve as the upload key
(Play App Signing).
