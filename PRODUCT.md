# Product

<!-- impeccable:product-schema 1 -->

## Platform

ios

## Stack

- App: native SwiftUI (iOS 17+), Swift package `Packages/QuodKit`, XcodeGen project. Distributed through TestFlight, then the App Store as **Quod Games** (`app.quod.games`).
- Website `quod.app`: static HTML and CSS with no JavaScript, deployed on Cloudflare with Wrangler.
- API `api.quod.app`: Bun + TypeScript + SQLite on the owner's server (optimus) behind Traefik and Cloudflare.

## Users

- **Daily-ritual players** who play NYT-style daily puzzles as a short, satisfying habit, often in a spare moment or before bed.
- **Friends competing**: small groups racing each other on the same daily grids, comparing times and collecting stickers.
- **Casual players unwinding**: a calm puzzle to relax with, often at night (Night appearance exists for this).

The owner plays with a friend on iPhone; their wish list (NYT-like layout, highlights, notes, timer, dim mode, archive, trophies, personal bests, streaks, real difficulty, instant mistake marks, book and pixel looks) is the founding brief.

## Product Purpose

A free, open-source collection of logic puzzles that feels better than the category leaders: Sudoku first, more games later. Success is a daily habit that people enjoy so much they invite their friends.

## Positioning

- **Real difficulty**: every puzzle is graded by the hardest human technique it needs (singles; pairs and pointing; triples, wings and fish), and every puzzle has exactly one solution.
- **The same daily grids for everyone**, composed on the device from the date, with leaderboards that verify each solution server-side.
- **Free and open source**: no ads, no tracking, no upsell; an account is only a username and a password.
- **Native craft**: haptics and motion designed per action, not bolted on.

## Operating Context

- Played one-handed on an iPhone in portrait, in short sessions; also iPad and hardware keyboard.
- Daily trio (Easy, Medium, Hard) plus unlimited numbered practice; archive back to January 2024.
- Friends tab (leaderboards, friend search and requests); Me tab (profile look, accomplishments, sticker book, trophies, account).
- Haptics are central to the feel; VoiceOver and Reduce Motion are honored.

## Capabilities and Constraints

- Styles: Clean, Book and Pixel; appearances Auto, Light, Dark and Night; six accent tints. Their palettes and the overall look are open to redesign.
- Numerals: Inter Display and Libre Baskerville (OFL) are bundled; a 5×7 bitmap face drives Pixel.
- 32 collectible stickers (SF Symbol based, holo variants follow device tilt), ten three-tier accomplishments, 24 trophies.
- The App Store name "Quod" is taken by another developer; the store name is **Quod Games**, the home-screen name **Quod**.
- Multi-game shell: new games plug in through the `QuodGame` protocol and share themes, haptics, fonts and storage.

## Brand Commitments

- Name: **Quod**, store name **Quod Games**, domain **quod.app**.
- References the owner made binding: **Flighty** (polish, dark-first, bold numerals, vivid accent used sparingly) and the owner's own **1Pod** app; **LessWrong** for tone and clarity (minimal, clean, functional). Voice: high-minded but tongue in cheek.
- No green accent. Tangerine is the working default until the icon is settled.
- Interface icons are SF Symbols ("real icons"), not a custom set.
- Wordmark (decided 2026-12-02): **"Quod" in flat pixels**: the icon's 6-row Q, a narrow 4-row lowercase "uod", and only the Q's diagonal tail as 3D voxel cubes in the accent. App: `QuodWordmark` in `Brand.swift`; site: `site/scripts/marks.ts`. Rejected: lowercase Inter "quod" with a flat square ("ugly"), all caps, all voxel.
- Website (decided 2026-12-02): **ultra minimal with a few voxel accents**. One column; the voxel Q landing cube by cube; the end-of-proof square as one tangerine cube; no games shelf, no essay, no playable board. The previous expressive editorial site was rejected ("Hate the website").
- Voxels are an accent, used sparingly and with purpose, in the app, on the site and in new games.
- App icon (decided 2026-12-02): a **voxel Q** — the pixel Q from Quod's 5×7 Pixel face built from ivory cubes, seen straight on with a sliver of depth, its diagonal tail in tangerine, on a near-black ground (`scripts/make-icon.swift`). Rejected before it: tile grids, letter tiles, crossword close-ups, abstract symbols, wordmarks, a pencil, puzzle pieces, an isometric view.

## Evidence on Hand

- A working app on TestFlight, with simulator screenshots possible for every screen and style.
- No testimonials, press, ratings, user counts or App Store listing yet. Do not invent any.
- Repository: `sovware.io/wckdboy/quod` (visibility not confirmed; do not link publicly until it is).

## Product Principles

1. **Feel first**: every touch has a considered visual and haptic response; motion settles, it never bounces for its own sake.
2. **Honest difficulty**: levels mean what they say; hints teach the technique rather than hand over answers.
3. **A daily worth sharing**: the same grids for everyone, and a reason to tell a friend.
4. **Respect**: free, private, no dark patterns; the player's time and attention are the point.
5. **Room to grow**: the identity must work for a family of puzzle games, not only Sudoku.

## Accessibility & Inclusion

- VoiceOver labels for every cell and control; Reduce Motion respected; Dynamic Type where layout allows.
- Mistakes are never signalled by color alone (a gentle shake and haptic accompany the mark).
