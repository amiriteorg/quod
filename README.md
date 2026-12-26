<img src="assets/app-icon.png" width="96" height="96" alt="">

# Quod

A free, open-source puzzle app for iPhone and Mac, with an Android port in [`android/`](android/README.md). Sudoku comes first; the app is built so more games can join it.

No ads, no tracking. An account is optional; without one, everything stays on the device. Signed in, your puzzles in progress and finished solves sync across your devices through api.quod.app.

## Sudoku

- **Daily puzzles.** Easy, Medium and Hard every day, composed on the device from the date. Every player gets the same grids with no server.
- **Real difficulty.** Each puzzle is graded by the hardest technique a person needs to solve it, not by how many clues it has. Every puzzle has exactly one solution.
  - Easy: naked and hidden singles
  - Medium: pairs, hidden pairs, pointing, box claims
  - Hard: triples, X-Wing, Y-Wing, swordfish
- **Unlimited practice** at each level, numbered so friends can compare the same puzzle (`Practice #14`).
- **Hints that teach.** A hint names the technique, highlights the cells, and walks from any eliminations to the digit they unlock. A misplaced digit is pointed out first. Hints skip what your notes already rule out, and reading the same one again is free.
- **Techniques.** All eleven, taught on positions from real puzzles: spot the pattern, then say what follows. A hint's **?** opens the lesson for its technique.
- **Look back on a solve.** Every digit is logged with its time, on the device only. Replay a finished puzzle, drag along its pace, and see the longest pause and what there was to find. Sharing sends a picture of the order the grid was filled in, with no digits to spoil.
- **Instant mistake marks** (optional). Mistakes are counted either way.
- **Pencil marks**, optional auto notes, and notes that tidy themselves when you write a digit.
- **Number first** (optional). Pick a digit, then tap every cell it goes in.
- **Highlights** for the selected row, column and box, and for every matching digit, pencil marks included.
- **Archive.** Play any earlier daily from January 2024 on.
- **Streaks, personal bests and 24 trophies.** Only unassisted solves set a best. Only dailies solved on their own day extend the streak. The Me tab draws the last year of play, a pixel a day.
- **Timer** that can be hidden, pauses itself in the background, and hides the board while paused.

### Look and feel

- **Styles:** Clean (Inter Display numerals), Book (paper texture, Libre Baskerville numerals, fountain-pen entries), Pixel (5×7 bitmap numerals on graph paper).
- **Appearance:** Auto, Light, Dark, and Night, a low-glow warm dark for playing in bed.
- **Accents:** tangerine, ocean, iris, rose, graphite. Each has its own app icon.
- **Haptics:** each action has its own signature. A tick when the selection moves (drag across the grid to glide through cells), a soft knock when you write, a double pulse when a row, column or box closes, a triple tap when the ninth copy of a digit goes in, and a rising swell when the grid is solved. Haptics can be turned off.
- **Motion:** the selection glides between cells, digits spring in, completed lines ripple outward, and the solved grid washes over in a wave. Reduce Motion is respected.
- VoiceOver labels for every cell, and hardware-keyboard play (arrows, 1–9, delete, `N` notes, `U` undo, `H` hint, space to pause).

## Build

Requires Xcode 16 or later and [XcodeGen](https://github.com/yonaskolb/XcodeGen).

```bash
xcodegen generate        # writes Quod.xcodeproj from project.yml
open Quod.xcodeproj      # run the Quod scheme on a simulator or device
```

To run on a device, set your team under Signing & Capabilities. The bundle identifier is `app.quod.games` in `project.yml`. The App Store name is Quod Games.

### TestFlight

```bash
scripts/testflight.sh            # archive, sign and upload; build number defaults to the UTC time
```

To run it without the Xcode account (for example in CI), use an App Store Connect API key with the Developer or App Manager role. Keep the `.p8` outside the repository:

```bash
ASC_KEY_ID=ABC123DEFG ASC_ISSUER_ID=<issuer-uuid> scripts/testflight.sh
# reads ~/.appstoreconnect/private_keys/AuthKey_ABC123DEFG.p8 unless ASC_KEY_PATH is set
```

Or put `ASC_KEY_ID=…` and `ASC_ISSUER_ID=…` in `~/.appstoreconnect/quod.env` and the script picks them up.

The first upload needs an App Store Connect app record for `app.quod.games`. Create it in App Store Connect, or upload the first archive from Xcode's Organizer (Distribute App, then App Store Connect), which offers to create it.

The app icon is drawn by `scripts/make-icon.swift`:

```bash
swift scripts/make-icon.swift App/Quod/Assets.xcassets/AppIcon.appiconset
```

## Tests

Unit tests cover the engine, the game rules, rewards, storage and the API client. They run on the Mac without a simulator in about ten seconds:

```bash
cd Packages/QuodKit && swift test
```

The API client is tested against a stub `URLProtocol`, so no test touches the network.

UI tests (`App/QuodUITests`) drive the app on a simulator: play and undo, hints through to the solve screen, a solve's replay, notes, a technique's lesson, settings that survive a relaunch, the archive, widget links, the sign-in checks and the profile. Each test launches with its own empty storage folder, a fixed day and an API address nothing listens on (see `LaunchOptions`). Run them on a simulator of their own, because a settings test changes the simulator's stored preferences:

```bash
xcodegen generate
UDID=$(xcrun simctl create "Quod UITest" "iPhone 17 Pro")
xcodebuild test -project Quod.xcodeproj -scheme Quod \
  -destination "platform=iOS Simulator,id=$UDID" -derivedDataPath build/DerivedData-uitest
xcrun simctl delete "$UDID"
```

The server has its own tests:

```bash
cd server && bun test
```

## Layout

```
App/Quod/                 the app target: entry point and game library
App/QuodUITests/          UI tests that drive the app on a simulator
Packages/QuodKit/
  Sources/QuodCore/       shared by every game: themes, haptics, fonts, storage, days and streaks
  Sources/SudokuEngine/   pure Sudoku logic: solver, technique grader, seeded generator
  Sources/SudokuGame/     the Sudoku module: session, records, trophies and SwiftUI screens
  Tests/                  engine, game, core and online tests
project.yml               XcodeGen spec
```

### Adding a game

A game is a type that conforms to `QuodGame` (in `QuodCore`) and returns its root view. Add it to the `games` list in `App/Quod/QuodApp.swift`. With one game the app opens straight into it. With more, it shows a library. New games get themes, haptics, fonts, storage and streak arithmetic from `QuodCore`.

## How dailies work

The seed for a daily is its local date. A deterministic generator (FNV-1a seeding into mulberry32) morphs a valid grid, removes clues in symmetric pairs while the solution stays unique, and keeps a grid only when the human-technique grader rates it at the requested level. The medium daily uses the same seed and algorithm as the earlier web prototype and produces identical grids; a test pins this.

Changing `Generator.version` or the generator changes every puzzle, so treat both as a contract.

## Credits

- Numerals: [Inter](https://rsms.me/inter/) by Rasmus Andersson and [Libre Baskerville](https://github.com/impallari/Libre-Baskerville) by Pablo Impallari, both under the SIL Open Font License 1.1. Found through [Open Foundry](https://open-foundry.com/).
- Code: MIT. See [LICENSE](LICENSE).
