#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI

/// You: profile, accomplishments, stickers, streak, bests, trophies and account.
struct MeView: View {
    @Environment(\.theme) private var theme
    @State private var selectedTrophy: Trophy?
    @State private var selectedAccomplishment: Accomplishment?
    @State private var selectedSticker: Sticker?
    @State private var editing = false
    @State private var signingIn = false
    @State private var showBlocked = false
    @State private var confirmSignOut = false
    @State private var accountAction: AccountAction?
    private let store: SudokuStore = .shared
    private let account: Account = .shared
    private var profile: ProfileStore { store.profile }

    enum AccountAction: String, Identifiable {
        case password, delete
        var id: String { rawValue }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 28) {
                    ProfileHeader(look: profile.look,
                                  name: account.username ?? "Guest",
                                  username: account.username,
                                  localAvatarData: profile.localAvatarData,
                                  subtitle: account.isSignedIn ? nil : "Sign in to keep a name and play with friends",
                                  copyableHandle: account.username,
                                  onEdit: { editing = true },
                                  onSelectSticker: { selectedSticker = $0 })
                        .padding(.top, 8)
                    accomplishments
                    stickers
                    streakCard
                    if !store.records.isEmpty {
                        YearCard(year: PlayYear(store.records, ending: store.currentDay), today: store.currentDay)
                    }
                    bests
                    trophies
                    accountSection
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 32)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .refreshable {
                store.refreshDay()
                store.publishWidgetSnapshot()
                guard account.isSignedIn else { return }
                await account.refresh()
                await store.syncProgress()
                await store.syncOnline(using: account)
            }
            .scrollIndicators(.hidden)
            .background(ThemedBackground())
            .navigationTitle("Me")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar(.hidden, for: .navigationBar)
            .statusBarBacking()
            .sheet(isPresented: $editing) { ProfileEditor(profile: profile, account: account) }
            .sheet(isPresented: $signingIn) { SignInView(account: account, profile: profile, store: store) }
            .sheet(isPresented: $showBlocked) { BlockedAccountsSheet(account: account) }
            .sheet(item: $accountAction) { action in
                AccountActionSheet(action: action, account: account)
            }
            .sheet(item: $selectedAccomplishment) { item in
                AccomplishmentDetailSheet(accomplishment: item, value: Accomplishments.value(item, in: store.summary))
            }
            .sheet(item: $selectedSticker) { sticker in
                StickerDetailSheet(sticker: sticker, profile: profile, account: account, allowEquip: true)
            }
            .confirmationDialog("Sign out of \(account.username ?? "Quod")?", isPresented: $confirmSignOut, titleVisibility: .visible) {
                Button("Sign out", role: .destructive) { Task { await account.logout() } }
            } message: {
                Text("Your puzzles, stats and stickers stay on this device, and stop syncing until you sign in again.")
            }
            .navigationDestination(for: String.self) { _ in StickerBookView(profile: profile, account: account) }
            .navigationDestination(for: HistoryRoute.self) { _ in HistoryView(store: store) }
        }
    }

    // MARK: Accomplishments

    private var accomplishments: some View {
        let summary = store.summary
        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                SectionLabel("Accomplishments")
                Spacer()
                let reached = Accomplishments.all.reduce(0) { $0 + $1.tier(for: Accomplishments.value($1, in: summary)) }
                Text("\(reached) of \(Accomplishments.all.count * 3)")
                    .font(theme.clockFont(13, weight: .medium))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            VStack(spacing: 4) {
                ForEach(Accomplishments.all) { a in
                    AccomplishmentRow(accomplishment: a, value: Accomplishments.value(a, in: summary)) {
                        selectedAccomplishment = a
                    }
                    if a.id != Accomplishments.all.last?.id {
                        Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 58)
                    }
                }
            }
            .card(padding: 14)
        }
    }

    // MARK: Stickers

    private var stickers: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                SectionLabel("Stickers")
                Spacer()
                NavigationLink(value: "stickers") {
                    HStack(spacing: 4) {
                        Text("\(profile.stickers.count) of \(StickerCatalog.all.count)")
                        Image(systemName: "chevron.right").font(.system(size: 11, weight: .bold))
                    }
                    .font(theme.uiFont(13, weight: .semibold))
                    .foregroundStyle(theme.palette.accent)
                }
            }
            ScrollView(.horizontal) {
                HStack(spacing: 16) {
                    ForEach(profile.unlockedStickers.sorted { (profile.stickers[$0.id] ?? .distantPast) > (profile.stickers[$1.id] ?? .distantPast) }) { sticker in
                        Button {
                            Haptics.shared.play(.tick)
                            selectedSticker = sticker
                        } label: {
                            StickerView(sticker, size: 58)
                                .overlay(alignment: .topTrailing) {
                                    if profile.unseen.contains(sticker.id) {
                                        Circle().fill(theme.palette.accent).frame(width: 10, height: 10)
                                    }
                                }
                        }
                        .buttonStyle(.press(scale: 0.94, haptic: nil))
                    }
                }
                .padding(.vertical, 10)
                .padding(.horizontal, 4)
            }
            .scrollIndicators(.hidden)
        }
    }

    // MARK: Account

    private var accountSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionLabel("Account")
            VStack(spacing: 0) {
                if account.isSignedIn {
                    row("Signed in as \(account.username ?? "")", symbol: "person.crop.circle", tint: theme.palette.ink) {}
                        .disabled(true)
                    divider
                    if !account.blocked.isEmpty {
                        row("Blocked accounts (\(account.blocked.count))", symbol: "hand.raised") { showBlocked = true }
                        divider
                    }
                    row("Change password", symbol: "key") { accountAction = .password }
                    divider
                    row("Sign out", symbol: "rectangle.portrait.and.arrow.right") { confirmSignOut = true }
                    divider
                    row("Delete account", symbol: "trash", tint: theme.palette.error) { accountAction = .delete }
                } else {
                    row("Sign in or create an account", symbol: "person.crop.circle.badge.plus", tint: theme.palette.accent) {
                        signingIn = true
                    }
                }
                divider
                linkRow("Privacy policy", symbol: "hand.raised.square", url: URL(string: "https://quod.app/privacy/")!)
                divider
                linkRow("Terms of use", symbol: "doc.text", url: URL(string: "https://quod.app/terms/")!)
                divider
                linkRow("Support", symbol: "questionmark.circle", url: URL(string: "https://quod.app/support/")!)
            }
            .background(RoundedRectangle(cornerRadius: theme.isPixel ? 4 : theme.cornerRadius + 8, style: .continuous).fill(theme.palette.surface))
            .overlay(RoundedRectangle(cornerRadius: theme.isPixel ? 4 : theme.cornerRadius + 8, style: .continuous)
                .strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5))
            Text(account.isSignedIn
                 ? "Your username, look, stats and daily times, and your puzzles in progress and finished solves, are stored on api.quod.app, so every device you sign in on has them. Deleting the account deletes them there."
                 : "Without an account, your puzzles and progress stay on this device. Signed in, your username, look, stats, daily times, puzzles in progress and finished solves are stored on api.quod.app to keep your devices in step.")
                .font(theme.uiFont(12))
                .foregroundStyle(theme.palette.inkSoft)
                .padding(.leading, 4)
        }
    }

    private var divider: some View {
        Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 48)
    }

    private func row(_ title: String, symbol: String, tint: Color? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: symbol).frame(width: 22)
                Text(title)
                Spacer()
            }
            .font(theme.uiFont(16))
            .foregroundStyle(tint ?? theme.palette.ink)
            .padding(.horizontal, 16)
            .frame(minHeight: 50)
            .contentShape(Rectangle())
        }
        .buttonStyle(.press(scale: 0.98))
    }

    private func linkRow(_ title: String, symbol: String, url: URL) -> some View {
        Link(destination: url) {
            HStack(spacing: 14) {
                Image(systemName: symbol).frame(width: 22)
                Text(title)
                Spacer()
                Image(systemName: "arrow.up.right")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(theme.palette.inkFaint)
            }
            .font(theme.uiFont(16))
            .foregroundStyle(theme.palette.ink)
            .padding(.horizontal, 16)
            .frame(minHeight: 50)
            .contentShape(Rectangle())
        }
    }

    // MARK: Streak

    private var streakCard: some View {
        let today = store.currentDay
        let days = store.streakDays
        return VStack(alignment: .leading, spacing: 18) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Image(systemName: "flame.fill")
                    .font(.system(size: 30))
                    .foregroundStyle(store.currentStreak > 0 ? theme.palette.accent : theme.palette.inkFaint)
                Text("\(store.currentStreak)")
                    .font(theme.clockFont(48, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Text("day streak")
                    .font(theme.uiFont(17, weight: .medium))
                    .foregroundStyle(theme.palette.inkSoft)
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text("\(store.longestStreak)")
                        .font(theme.clockFont(20, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    Text("Longest")
                        .font(theme.uiFont(12))
                        .foregroundStyle(theme.palette.inkSoft)
                }
            }
            // The last two weeks, oldest first.
            HStack(spacing: 5) {
                ForEach((0..<14).reversed(), id: \.self) { back in
                    let day = today.adding(days: -back)
                    let done = days.contains(day)
                    VStack(spacing: 5) {
                        RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 4, style: .continuous)
                            .fill(done ? theme.palette.accent : theme.palette.hairline.opacity(0.7))
                            .frame(height: 26)
                            .overlay {
                                if day == today && !done {
                                    RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 4, style: .continuous)
                                        .strokeBorder(theme.palette.accent, style: StrokeStyle(lineWidth: 1.5, dash: [3, 2]))
                                }
                            }
                        Text(day.date().formatted(.dateTime.weekday(.narrow)))
                            .font(theme.uiFont(10, weight: .medium))
                            .foregroundStyle(day == today ? theme.palette.ink : theme.palette.inkFaint)
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            Text("Solve any daily on its own day to keep the flame lit.")
                .font(theme.uiFont(12))
                .foregroundStyle(theme.palette.inkSoft)
        }
        .card()
    }

    // MARK: Bests

    private var bests: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                SectionLabel("Personal bests")
                Spacer()
                NavigationLink(value: HistoryRoute()) {
                    HStack(spacing: 4) {
                        Text("History")
                        Image(systemName: "chevron.right").font(theme.uiFont(11, weight: .bold))
                    }
                    .font(theme.uiFont(13, weight: .semibold))
                    .foregroundStyle(theme.palette.accent)
                }
            }
            // Three cards side by side when they fit; otherwise (small screens, large text) one row
            // per level, rather than breaking "Medium" and "Average" mid-word.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 10) {
                    ForEach(Difficulty.allCases) { bestCard($0) }
                }
                VStack(spacing: 10) {
                    ForEach(Difficulty.allCases) { bestRow($0) }
                }
            }
            Text("Solves with hints don’t count toward bests or averages.")
                .font(theme.uiFont(12))
                .foregroundStyle(theme.palette.inkSoft)
                .padding(.leading, 4)
        }
    }

    private func bestCard(_ difficulty: Difficulty) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 6) {
                DifficultyDots(difficulty: difficulty)
                Text(difficulty.title)
                    .font(theme.uiFont(14, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                    .lineLimit(1)
            }
            Text(store.best(difficulty).map(Clock.format) ?? "—")
                .font(theme.clockFont(26, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            VStack(alignment: .leading, spacing: 3) {
                row("Average", store.average(difficulty).map(Clock.format) ?? "—")
                row("Solved", "\(store.solvedCount(difficulty))")
            }
        }
        .card(padding: 14)
    }

    private func bestRow(_ difficulty: Difficulty) -> some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    DifficultyDots(difficulty: difficulty)
                    Text(difficulty.title)
                        .font(theme.uiFont(14, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                }
                Text("Average \(store.average(difficulty).map(Clock.format) ?? "—") · Solved \(store.solvedCount(difficulty))")
                    .font(theme.uiFont(12))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            Spacer(minLength: 8)
            Text(store.best(difficulty).map(Clock.format) ?? "—")
                .font(theme.clockFont(24, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .lineLimit(1)
        }
        .card(padding: 14)
        .accessibilityElement(children: .combine)
    }

    private func row(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label).font(theme.uiFont(12)).foregroundStyle(theme.palette.inkSoft).lineLimit(1)
            Spacer(minLength: 4)
            Text(value).font(theme.clockFont(12, weight: .medium)).foregroundStyle(theme.palette.ink)
        }
    }

    // MARK: Trophies

    private var trophies: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                SectionLabel("Trophies")
                Spacer()
                Text("\(store.trophies.count) of \(Trophies.all.count)")
                    .font(theme.clockFont(13, weight: .medium))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                ForEach(Trophies.all) { trophy in
                    TrophyTile(trophy: trophy, earned: store.trophies[trophy.id]) {
                        Haptics.shared.play(.tick)
                        selectedTrophy = trophy
                    }
                }
            }
        }
        .sheet(item: $selectedTrophy) { trophy in
            TrophyDetail(trophy: trophy, earned: store.trophies[trophy.id])
                .frame(maxWidth: .infinity)
                .sheetCloseButton()
                .presentationDetents([.height(300)])
                .presentationCornerRadius(theme.isPixel ? 4 : 28)
        }
    }
}

private struct TrophyTile: View {
    @Environment(\.theme) private var theme
    let trophy: Trophy
    let earned: Date?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 10) {
                Medallion(symbol: trophy.symbol, earned: earned != nil, size: 52)
                Text(trophy.name)
                    .font(theme.uiFont(12, weight: .semibold))
                    .foregroundStyle(earned != nil ? theme.palette.ink : theme.palette.inkFaint)
                    .multilineTextAlignment(.center)
                    .lineLimit(2, reservesSpace: true)
            }
            .padding(.vertical, 14)
            .padding(.horizontal, 6)
            .frame(maxWidth: .infinity)
            .background(RoundedRectangle(cornerRadius: theme.isPixel ? 3 : 18, style: .continuous).fill(theme.palette.surface))
            .overlay(RoundedRectangle(cornerRadius: theme.isPixel ? 3 : 18, style: .continuous)
                .strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5))
        }
        .buttonStyle(.press(scale: 0.95, haptic: nil))
        .accessibilityLabel("\(trophy.name), \(earned == nil ? "locked" : "earned")")
    }
}

/// A struck coin: accent rim and face when earned, a quiet outline when not.
struct Medallion: View {
    @Environment(\.theme) private var theme
    let symbol: String
    let earned: Bool
    let size: CGFloat

    var body: some View {
        ZStack {
            if theme.isPixel {
                Rectangle().fill(earned ? theme.palette.accent : theme.palette.background)
                Rectangle().strokeBorder(earned ? theme.palette.accentInk.opacity(0.3) : theme.palette.hairline, lineWidth: 3)
            } else {
                Circle().fill(earned
                    ? AnyShapeStyle(LinearGradient(colors: [theme.palette.accent.mix(with: .white, by: 0.25), theme.palette.accent],
                                                   startPoint: .topLeading, endPoint: .bottomTrailing))
                    : AnyShapeStyle(theme.palette.background))
                Circle().strokeBorder(earned ? Color.white.opacity(0.35) : theme.palette.hairline, lineWidth: earned ? 2 : 1)
                    .padding(earned ? 3 : 0)
            }
            RewardGlyph(symbol: earned ? symbol : "lock.fill", size: size * (earned ? 0.38 : 0.28))
                .foregroundStyle(earned ? theme.palette.accentInk : theme.palette.inkFaint)
        }
        .frame(width: size, height: size)
        .shadow(color: earned ? theme.palette.accent.opacity(0.35) : .clear, radius: 8, y: 3)
    }
}

/// A reward's symbol, or its number struck as text: "100.circle" is not in SF Symbols.
struct RewardGlyph: View {
    @Environment(\.theme) private var theme
    let symbol: String
    let size: CGFloat

    var body: some View {
        if let numeral = Trophy.numeral(symbol) {
            Text(numeral)
                .font(theme.clockFont(size * (numeral.count > 2 ? 0.86 : 1.05), weight: .bold))
        } else {
            Image(systemName: symbol).font(.system(size: size, weight: .semibold))
        }
    }
}

private struct TrophyDetail: View {
    @Environment(\.theme) private var theme
    let trophy: Trophy
    let earned: Date?

    var body: some View {
        VStack(spacing: 14) {
            Medallion(symbol: trophy.symbol, earned: earned != nil, size: 84)
                .padding(.top, 8)
            Text(trophy.name)
                .font(theme.uiFont(22, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
            Text(trophy.detail)
                .font(theme.uiFont(15))
                .foregroundStyle(theme.palette.inkSoft)
            if let earned {
                Text("Earned \(earned.formatted(date: .abbreviated, time: .omitted))")
                    .font(theme.uiFont(13, weight: .medium))
                    .foregroundStyle(theme.palette.accent)
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(ThemedBackground())
    }
}
#endif
