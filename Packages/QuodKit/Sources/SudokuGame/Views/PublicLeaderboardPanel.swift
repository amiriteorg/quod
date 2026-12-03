#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI

/// Today's worldwide board for someone who hasn't signed in: read-only, one level at a time.
/// The signed-in `LeaderboardPanel` adds other days, friends, your rank and player pages.
struct PublicLeaderboardPanel: View {
    @Environment(\.theme) private var theme
    let account: Account
    let store: SudokuStore
    let refreshNonce: Int

    @State private var difficulty: Difficulty = .easy
    @State private var pickedInitialDifficulty = false
    @State private var board: PublicLeaderboard?
    @State private var loading = false
    @State private var error: String?

    private var today: Day { store.currentDay }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionLabel("Today’s board")
                .padding(.leading, 4)

            DifficultyPicker(selected: $difficulty) { diff in
                store.status(.daily(today), diff)
            }

            yourTime

            Group {
                if loading && board == nil {
                    VStack(spacing: 10) {
                        ProgressView()
                        Text("Loading times…")
                            .font(theme.uiFont(13))
                            .foregroundStyle(theme.palette.inkFaint)
                    }
                    .frame(maxWidth: .infinity, minHeight: 150)
                } else if let error, board == nil {
                    VStack(spacing: 12) {
                        Image(systemName: "wifi.slash")
                            .font(theme.uiFont(28, weight: .regular))
                            .foregroundStyle(theme.palette.inkFaint)
                        Text(error)
                            .font(theme.uiFont(14))
                            .foregroundStyle(theme.palette.inkSoft)
                            .multilineTextAlignment(.center)
                        Button("Try again") {
                            Task { await load(clearFirst: true) }
                        }
                        .font(theme.uiFont(14, weight: .semibold))
                        .foregroundStyle(theme.palette.accentInk)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 9)
                        .background(Capsule().fill(theme.palette.accent))
                        .buttonStyle(.press(scale: 0.95))
                    }
                    .frame(maxWidth: .infinity, minHeight: 160)
                    .card(padding: 20)
                } else if let board, !board.entries.isEmpty {
                    VStack(spacing: 0) {
                        ForEach(board.entries) { entry in
                            PublicLeaderRow(entry: entry)
                            if entry.id != board.entries.last?.id {
                                Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 60)
                            }
                        }
                    }
                    .card(padding: 6)
                    .overlay(alignment: .topTrailing) {
                        if loading { ProgressView().scaleEffect(0.75).padding(12) }
                    }
                    Text("\(board.total) \(board.total == 1 ? "player" : "players") · unassisted solves on the day")
                        .font(theme.uiFont(12))
                        .foregroundStyle(theme.palette.inkFaint)
                        .padding(.leading, 4)
                } else {
                    VStack(spacing: 10) {
                        Image(systemName: "flag.checkered")
                            .font(theme.uiFont(28, weight: .regular))
                            .foregroundStyle(theme.palette.inkFaint)
                        Text("No times yet today. The podium is open.")
                            .font(theme.uiFont(14))
                            .foregroundStyle(theme.palette.inkSoft)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity, minHeight: 150)
                    .card(padding: 20)
                }
            }
            .animation(.easeOut(duration: 0.2), value: board?.entries.map(\.id))
        }
        .onAppear {
            guard !pickedInitialDifficulty else { return }
            pickedInitialDifficulty = true
            let solved = store.dailiesSolved(on: today)
            difficulty = Difficulty.allCases.first { solved.contains($0) } ?? .easy
        }
        .task(id: "\(today.key)|\(difficulty.rawValue)|\(refreshNonce)|\(store.records.count)") {
            await load(clearFirst: board?.date != today.key || board?.difficulty != difficulty.rawValue)
        }
    }

    /// Your own time for this level today, which joins the board once you sign in.
    @ViewBuilder
    private var yourTime: some View {
        let id = PuzzleSeed.id(.daily(today), difficulty)
        let record = store.records.last { $0.id == id && $0.countsForStreak }
        HStack(spacing: 10) {
            Image(systemName: "trophy")
                .font(theme.uiFont(16, weight: .semibold))
                .foregroundStyle(theme.palette.accent)
            if let record, record.countsForBest {
                Text("You solved it in \(Clock.format(record.seconds)). Sign in to put it on the board.")
            } else if record != nil {
                Text("Solves with hints stay off the board. Tomorrow is another grid.")
            } else {
                Text("Solve today’s \(difficulty.title) without hints, then sign in to join this board.")
            }
            Spacer(minLength: 0)
        }
        .font(theme.uiFont(13))
        .foregroundStyle(theme.palette.inkSoft)
        .card(padding: 13)
    }

    private func load(clearFirst: Bool) async {
        let day = today, level = difficulty
        if clearFirst { board = nil }
        loading = true
        error = nil
        do {
            let fresh = try await account.client.publicLeaderboard(date: day.key, difficulty: level.rawValue)
            // A newer load (another level or day) owns the panel now.
            guard !Task.isCancelled else { return }
            board = fresh
        } catch let failure as APIError {
            guard !Task.isCancelled else { return }
            board = nil
            error = failure.friendlyMessage
        } catch {
            guard !Task.isCancelled else { return }
            board = nil
            self.error = "Couldn’t load the leaderboard."
        }
        loading = false
    }
}

/// One line of the public board. Read-only: player pages need an account.
private struct PublicLeaderRow: View {
    @Environment(\.theme) private var theme
    let entry: LeaderboardEntry

    var body: some View {
        HStack(spacing: 12) {
            rankBadge
            AvatarView(look: entry.avatar.look, size: 38, username: entry.username)
            VStack(alignment: .leading, spacing: 2) {
                Text(entry.username)
                    .font(theme.uiFont(16, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                    .lineLimit(1)
                if let title = TitleCatalog.name(entry.title) {
                    Text(title)
                        .font(theme.uiFont(11, weight: .medium))
                        .foregroundStyle(theme.palette.inkSoft)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 8)
            VStack(alignment: .trailing, spacing: 2) {
                Text(Clock.format(TimeInterval(entry.seconds)))
                    .font(theme.clockFont(16, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Group {
                    if entry.mistakes == 0 {
                        HStack(spacing: 3) {
                            Image(systemName: "sparkles").font(theme.uiFont(9))
                            Text("clean")
                        }
                    } else {
                        Text("\(entry.mistakes) \(entry.mistakes == 1 ? "mistake" : "mistakes")")
                    }
                }
                .font(theme.uiFont(10, weight: .medium))
                .foregroundStyle(theme.palette.inkFaint)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 9)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
    }

    private var accessibilityText: String {
        let mistakes = entry.mistakes == 0 ? "clean" : "\(entry.mistakes) \(entry.mistakes == 1 ? "mistake" : "mistakes")"
        return "Number \(entry.rank), \(entry.username), \(Clock.spoken(TimeInterval(entry.seconds))), \(mistakes)"
    }

    @ViewBuilder
    private var rankBadge: some View {
        if entry.rank <= 3 {
            let color = [Color(hex: 0xE0A800), Color(hex: 0x9AA6B4), Color(hex: 0xC27A45)][entry.rank - 1]
            ZStack {
                Circle().fill(color.opacity(0.18))
                Text("\(entry.rank)")
                    .font(theme.clockFont(14, weight: .bold))
                    .foregroundStyle(color)
            }
            .frame(width: 28, height: 28)
        } else {
            Text("\(entry.rank)")
                .font(theme.clockFont(14, weight: .semibold))
                .foregroundStyle(theme.palette.inkSoft)
                .frame(width: 28)
        }
    }
}
#endif
