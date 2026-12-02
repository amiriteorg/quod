#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI

// MARK: - Sign in

/// Username and password, nothing else.
struct SignInView: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let account: Account
    let profile: ProfileStore
    let stats: RemoteProfile.Stats

    @State private var creating = true
    @State private var username = ""
    @State private var password = ""
    @State private var busy = false
    @State private var error: String?
    @FocusState private var field: Field?

    enum Field { case username, password }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 22) {
                    AvatarView(look: profile.look, size: 84).padding(.top, 12)
                    Picker("", selection: $creating) {
                        Text("Create account").tag(true)
                        Text("Sign in").tag(false)
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: creating) { error = nil; Haptics.shared.play(.toggle) }

                    VStack(spacing: 0) {
                        TextField("Username", text: $username)
                            .textContentType(.username)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .focused($field, equals: .username)
                            .submitLabel(.next)
                            .onSubmit { field = .password }
                            .padding(16)
                            .accessibilityIdentifier("username")
                        Rectangle().fill(theme.palette.hairline).frame(height: 0.5)
                        SecureField("Password", text: $password)
                            .textContentType(creating ? .newPassword : .password)
                            .focused($field, equals: .password)
                            .submitLabel(.go)
                            .onSubmit(submit)
                            .padding(16)
                            .accessibilityIdentifier("password")
                    }
                    .font(theme.uiFont(17, weight: .regular))
                    .foregroundStyle(theme.palette.ink)
                    .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(theme.palette.surface))
                    .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(theme.palette.hairline, lineWidth: 0.5))

                    if let hint = liveHint {
                        Text(hint).font(theme.uiFont(13)).foregroundStyle(theme.palette.inkSoft)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    if let error {
                        Label(error, systemImage: "exclamationmark.circle")
                            .font(theme.uiFont(14, weight: .medium))
                            .foregroundStyle(theme.palette.error)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .transition(.opacity)
                            .accessibilityIdentifier("signInError")
                    }

                    Button(action: submit) {
                        ZStack {
                            Text(creating ? "Create account" : "Sign in").opacity(busy ? 0 : 1)
                            if busy { ProgressView().tint(theme.palette.accentInk) }
                        }
                        .font(theme.uiFont(17, weight: .semibold))
                        .foregroundStyle(theme.palette.accentInk)
                        .frame(maxWidth: .infinity, minHeight: 52)
                        .background(Capsule().fill(theme.palette.accent.opacity(canSubmit ? 1 : 0.45)))
                    }
                    .buttonStyle(.press(scale: 0.97))
                    .disabled(!canSubmit || busy)
                    .accessibilityIdentifier("submit")

                    Text(creating
                         ? "Just a username and a password. No email, no tracking. You can delete the account at any time."
                         : "Forgot your password? There’s no email on file, so it can’t be reset. Create a new account if needed.")
                        .font(theme.uiFont(12))
                        .foregroundStyle(theme.palette.inkFaint)
                        .multilineTextAlignment(.center)
                }
                .padding(24)
                .animation(.easeOut(duration: 0.2), value: error)
            }
            .background(ThemedBackground())
            .navigationTitle(creating ? "Create account" : "Sign in")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
            .onAppear { field = .username }
        }
    }

    private var liveHint: String? {
        guard creating else { return nil }
        if !username.isEmpty, let problem = Account.usernameProblem(username) { return problem }
        if !password.isEmpty && password.count < 8 { return "Passwords need at least 8 characters" }
        return nil
    }

    private var canSubmit: Bool {
        if creating { return Account.usernameProblem(username) == nil && password.count >= 8 }
        return !username.isEmpty && !password.isEmpty
    }

    private func submit() {
        guard canSubmit, !busy else { return }
        busy = true
        error = nil
        Task {
            do {
                if creating {
                    try await account.register(username: username, password: password, look: profile.look)
                } else {
                    try await account.login(username: username, password: password)
                    if let remote = account.profile, remote.avatar.sticker != "pencil" || remote.title != nil || !remote.showcase.isEmpty {
                        profile.adopt(remote.look)
                    } else {
                        try? await account.updateLook(profile.look)
                    }
                }
                await account.pushStats(stats)
                Haptics.shared.play(.unitComplete)
                dismiss()
            } catch let failure as APIError {
                error = failure.friendlyMessage
                Haptics.shared.play(.mistake)
            } catch {
                self.error = "Something went wrong."
            }
            busy = false
        }
    }
}

/// Change password, or delete the account. Both ask for the current password.
struct AccountActionSheet: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let action: MeView.AccountAction
    let account: Account
    @State private var current = ""
    @State private var new = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 18) {
                Text(action == .delete
                     ? "This deletes your account, your daily times, friends and profile from the server. Your puzzles and stickers on this phone stay."
                     : "Other devices signed in to this account will be signed out.")
                    .font(theme.uiFont(14))
                    .foregroundStyle(theme.palette.inkSoft)
                SecureField("Current password", text: $current)
                    .textContentType(.password)
                    .padding(14)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
                if action == .password {
                    SecureField("New password", text: $new)
                        .textContentType(.newPassword)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
                }
                if let error {
                    Text(error).font(theme.uiFont(14, weight: .medium)).foregroundStyle(theme.palette.error)
                }
                Button(role: action == .delete ? .destructive : nil, action: run) {
                    Text(action == .delete ? "Delete account" : "Change password")
                        .font(theme.uiFont(17, weight: .semibold))
                        .foregroundStyle(action == .delete ? Color.white : theme.palette.accentInk)
                        .frame(maxWidth: .infinity, minHeight: 50)
                        .background(Capsule().fill(action == .delete ? theme.palette.error : theme.palette.accent))
                }
                .buttonStyle(.press(scale: 0.97))
                .disabled(busy || current.isEmpty || (action == .password && new.count < 8))
                Spacer()
            }
            .padding(24)
            .background(ThemedBackground())
            .navigationTitle(action == .delete ? "Delete account" : "Change password")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }
        .presentationDetents([.medium])
    }

    private func run() {
        busy = true
        Task {
            do {
                if action == .delete { try await account.deleteAccount(password: current) }
                else { try await account.changePassword(current: current, new: new) }
                Haptics.shared.play(.place)
                dismiss()
            } catch let failure as APIError {
                error = failure.friendlyMessage
                Haptics.shared.play(.mistake)
            } catch {
                self.error = "Something went wrong."
            }
            busy = false
        }
    }
}

// MARK: - Friends tab

struct SocialView: View {
    @Environment(\.theme) private var theme
    @State private var section = 0
    @State private var signingIn = false
    private let account: Account = .shared
    private let store: SudokuStore = .shared

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    ThemedTitle("Friends", size: 40).padding(.top, 12)
                    if account.isSignedIn {
                        Picker("", selection: $section) {
                            Text("Leaderboard").tag(0)
                            Text("Friends").tag(1)
                        }
                        .pickerStyle(.segmented)
                        .onChange(of: section) { Haptics.shared.play(.toggle) }
                        if section == 0 { LeaderboardPanel(account: account, today: store.currentDay) }
                        else { FriendsPanel(account: account) }
                    } else {
                        signedOut
                    }
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 32)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .scrollIndicators(.hidden)
            .background(ThemedBackground())
            .toolbar(.hidden, for: .navigationBar)
            .sheet(isPresented: $signingIn) { SignInView(account: account, profile: store.profile, stats: store.remoteStats) }
        }
    }

    private var signedOut: some View {
        VStack(spacing: 18) {
            HStack(spacing: -14) {
                ForEach(["habit", "deep", "star"], id: \.self) { id in
                    if let s = StickerCatalog.sticker(id) { StickerView(s, size: 70) }
                }
            }
            .padding(.top, 10)
            Text("Race your friends on the daily")
                .font(theme.uiFont(20, weight: .bold))
                .foregroundStyle(theme.palette.ink)
            Text("Same three grids for everyone, every day. See who was fastest, add friends by username, and show off your stickers.")
                .font(theme.uiFont(15))
                .foregroundStyle(theme.palette.inkSoft)
                .multilineTextAlignment(.center)
            Button { signingIn = true } label: {
                Text("Create account or sign in")
                    .font(theme.uiFont(17, weight: .semibold))
                    .foregroundStyle(theme.palette.accentInk)
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .background(Capsule().fill(theme.palette.accent))
            }
            .buttonStyle(.press(scale: 0.97))
            .accessibilityIdentifier("openSignIn")
        }
        .card(padding: 22)
    }
}

/// Today's (or any day's) times for one level, worldwide or among friends.
struct LeaderboardPanel: View {
    @Environment(\.theme) private var theme
    let account: Account
    let today: Day
    @State private var day: Day?
    @State private var difficulty: Difficulty = .medium
    @State private var friendsOnly = false
    @State private var board: Leaderboard?
    @State private var loading = false
    @State private var error: String?
    @State private var player: String?

    var body: some View {
        let shown = day ?? today
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Button { step(-1) } label: { Image(systemName: "chevron.left") }
                    .buttonStyle(.press(haptic: .tick))
                Spacer()
                Text(shown == today ? "Today" : shown.longTitle)
                    .font(theme.uiFont(16, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                    .contentTransition(.opacity)
                Spacer()
                Button { step(1) } label: { Image(systemName: "chevron.right") }
                    .buttonStyle(.press(haptic: .tick))
                    .disabled(shown >= today)
            }
            .font(.system(size: 16, weight: .semibold))
            .foregroundStyle(theme.palette.accent)

            DifficultyPicker(selected: $difficulty) { _ in .fresh }
            Picker("", selection: $friendsOnly) {
                Text("Everyone").tag(false)
                Text("Friends").tag(true)
            }
            .pickerStyle(.segmented)

            Group {
                if let board, !board.entries.isEmpty {
                    VStack(spacing: 0) {
                        ForEach(board.entries) { entry in
                            LeaderRow(entry: entry, isMe: entry.username == account.username) { player = entry.username }
                            if entry.id != board.entries.last?.id {
                                Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 60)
                            }
                        }
                        if let me = board.me, !board.entries.contains(where: { $0.username == me.username }) {
                            Rectangle().fill(theme.palette.hairline).frame(height: 1)
                            LeaderRow(entry: me, isMe: true) {}
                        }
                    }
                    .card(padding: 6)
                    Text("\(board.total) \(board.total == 1 ? "player" : "players") · solves without hints, on the day")
                        .font(theme.uiFont(12)).foregroundStyle(theme.palette.inkFaint)
                } else if loading {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 120)
                } else {
                    VStack(spacing: 8) {
                        Image(systemName: error == nil ? "flag.checkered" : "wifi.slash")
                            .font(.system(size: 28)).foregroundStyle(theme.palette.inkFaint)
                        Text(error ?? (friendsOnly ? "None of your friends have solved this one yet." : "No times yet. Be the first."))
                            .font(theme.uiFont(14)).foregroundStyle(theme.palette.inkSoft).multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity, minHeight: 140)
                }
            }
            .animation(.easeOut(duration: 0.2), value: board?.entries.map(\.id))
        }
        .task(id: "\(shown.key)|\(difficulty.rawValue)|\(friendsOnly)") { await load(shown) }
        .refreshable { await load(shown) }
        .sheet(item: Binding(get: { player.map(PlayerID.init) }, set: { player = $0?.id })) { p in
            PlayerSheet(username: p.id, account: account)
        }
    }

    private func step(_ delta: Int) {
        let next = (day ?? today).adding(days: delta)
        guard next <= today, next >= Day(year: 2026, month: 1, day: 1) else { return }
        withAnimation(.easeOut(duration: 0.2)) { day = next }
    }

    private func load(_ shown: Day) async {
        loading = true
        error = nil
        do {
            board = try await account.leaderboard(date: shown.key, difficulty: difficulty.rawValue, friendsOnly: friendsOnly)
        } catch let failure as APIError {
            board = nil
            error = failure.friendlyMessage
        } catch {
            board = nil
        }
        loading = false
    }
}

struct PlayerID: Identifiable { let id: String }

private struct LeaderRow: View {
    @Environment(\.theme) private var theme
    let entry: LeaderboardEntry
    let isMe: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Text("\(entry.rank)")
                    .font(theme.clockFont(15, weight: .semibold))
                    .foregroundStyle(entry.rank <= 3 ? medal : theme.palette.inkSoft)
                    .frame(width: 30)
                AvatarView(look: entry.avatar.look, size: 34)
                Text(entry.username)
                    .font(theme.uiFont(16, weight: isMe ? .bold : .medium))
                    .foregroundStyle(theme.palette.ink)
                    .lineLimit(1)
                if isMe {
                    Text("you").font(theme.uiFont(11, weight: .bold)).foregroundStyle(theme.palette.accentInk)
                        .padding(.horizontal, 6).padding(.vertical, 2)
                        .background(Capsule().fill(theme.palette.accent))
                }
                Spacer()
                Text(Clock.format(TimeInterval(entry.seconds)))
                    .font(theme.clockFont(16, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 9)
            .background(isMe ? theme.palette.accent.opacity(0.08) : .clear)
            .contentShape(Rectangle())
        }
        .buttonStyle(.press(scale: 0.98))
    }

    private var medal: Color { [Color(hex: 0xE0A800), Color(hex: 0x9AA6B4), Color(hex: 0xC27A45)][entry.rank - 1] }
}

/// Find people by username, answer requests, see your friends.
struct FriendsPanel: View {
    @Environment(\.theme) private var theme
    let account: Account
    @State private var query = ""
    @State private var results: [RemoteProfile] = []
    @State private var list: FriendsList = .empty
    @State private var player: String?
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(theme.palette.inkFaint)
                TextField("Add a friend by username", text: $query)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .foregroundStyle(theme.palette.ink)
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(theme.palette.hairline, lineWidth: 0.5))
            .task(id: query) {
                try? await Task.sleep(for: .milliseconds(250))
                results = (try? await account.search(query)) ?? []
            }

            if !query.isEmpty {
                group("Results", people: results.filter { $0.username != account.username }) { p in
                    actionButton(relationFor(p.username) == .none ? "Add" : label(relationFor(p.username))) {
                        try await account.addFriend(p.username)
                    }
                    .disabled(relationFor(p.username) != .none && relationFor(p.username) != .incoming)
                }
            }
            if !list.incoming.isEmpty {
                group("Requests", people: list.incoming) { p in
                    HStack(spacing: 8) {
                        actionButton("Accept") { try await account.addFriend(p.username) }
                        Button { Task { try? await account.removeFriend(p.username); await reload() } } label: {
                            Image(systemName: "xmark").font(.system(size: 13, weight: .bold))
                                .foregroundStyle(theme.palette.inkSoft)
                                .frame(width: 32, height: 32).background(Circle().fill(theme.palette.surfaceHigh))
                        }
                        .buttonStyle(.press(scale: 0.9))
                        .accessibilityLabel("Decline")
                    }
                }
            }
            group(list.friends.isEmpty ? "No friends yet" : "Friends", people: list.friends) { p in
                if let streak = p.stats?.streak, streak > 0 {
                    Label("\(streak)", systemImage: "flame.fill")
                        .font(theme.clockFont(14, weight: .semibold))
                        .foregroundStyle(theme.palette.accent)
                }
            }
            if !list.outgoing.isEmpty {
                group("Waiting for them", people: list.outgoing) { _ in
                    Text("Sent").font(theme.uiFont(13)).foregroundStyle(theme.palette.inkFaint)
                }
            }
            if let error {
                Text(error).font(theme.uiFont(13)).foregroundStyle(theme.palette.error)
            }
        }
        .task { await reload() }
        .refreshable { await reload() }
        .sheet(item: Binding(get: { player.map(PlayerID.init) }, set: { player = $0?.id })) { p in
            PlayerSheet(username: p.id, account: account)
                .onDisappear { Task { await reload() } }
        }
    }

    private func relationFor(_ username: String) -> Relation {
        if list.friends.contains(where: { $0.username == username }) { return .friends }
        if list.outgoing.contains(where: { $0.username == username }) { return .outgoing }
        if list.incoming.contains(where: { $0.username == username }) { return .incoming }
        return .none
    }

    private func label(_ relation: Relation) -> String {
        switch relation {
        case .friends: "Friends"
        case .outgoing: "Sent"
        case .incoming: "Accept"
        default: "Add"
        }
    }

    private func reload() async {
        do { list = try await account.friends(); error = nil }
        catch let failure as APIError { error = failure.friendlyMessage }
        catch {}
    }

    private func group<Trailing: View>(_ title: String, people: [RemoteProfile], @ViewBuilder trailing: @escaping (RemoteProfile) -> Trailing) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionLabel(title)
            if !people.isEmpty {
                VStack(spacing: 0) {
                    ForEach(people) { p in
                        HStack(spacing: 12) {
                            Button { player = p.username } label: {
                                HStack(spacing: 12) {
                                    AvatarView(look: p.look, size: 40)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(p.username).font(theme.uiFont(16, weight: .semibold)).foregroundStyle(theme.palette.ink)
                                        if let title = TitleCatalog.name(p.title) {
                                            Text(title).font(theme.uiFont(12)).foregroundStyle(theme.palette.inkSoft)
                                        }
                                    }
                                    Spacer()
                                }
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.press(scale: 0.98))
                            trailing(p)
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 10)
                    }
                }
                .card(padding: 2)
            }
        }
    }

    private func actionButton(_ title: String, run: @escaping () async throws -> Void) -> some View {
        Button {
            Task {
                do { try await run(); Haptics.shared.play(.place); await reload() }
                catch let failure as APIError { error = failure.friendlyMessage; Haptics.shared.play(.deny) }
                catch {}
            }
        } label: {
            Text(title)
                .font(theme.uiFont(14, weight: .semibold))
                .foregroundStyle(theme.palette.accentInk)
                .padding(.horizontal, 14).padding(.vertical, 7)
                .background(Capsule().fill(theme.palette.accent))
        }
        .buttonStyle(.press(scale: 0.94, haptic: nil))
    }
}

/// Another player's card, with friend, block and report.
struct PlayerSheet: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let username: String
    let account: Account
    @State private var page: PlayerPage?
    @State private var reporting = false
    @State private var reason = ""
    @State private var note: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    if let page {
                        ProfileHeader(look: page.profile.look, name: page.profile.username,
                                      subtitle: page.profile.joined.flatMap(Day.init).map { "Joined \($0.shortTitle)" })
                        if let stats = page.profile.stats {
                            HStack(spacing: 10) {
                                tile("\(stats.streak)", "Streak", symbol: "flame.fill")
                                tile("\(stats.solved)", "Solved", symbol: "checkmark.seal.fill")
                                tile("\(stats.stickers)", "Stickers", symbol: "seal.fill")
                            }
                            HStack(spacing: 10) {
                                tile(stats.best.easy.map { Clock.format(TimeInterval($0)) } ?? "—", "Easy best", symbol: nil)
                                tile(stats.best.medium.map { Clock.format(TimeInterval($0)) } ?? "—", "Medium best", symbol: nil)
                                tile(stats.best.hard.map { Clock.format(TimeInterval($0)) } ?? "—", "Hard best", symbol: nil)
                            }
                        }
                        relationButton(page.relation)
                        if let note { Text(note).font(theme.uiFont(13)).foregroundStyle(theme.palette.inkSoft) }
                    } else {
                        ProgressView().padding(60)
                    }
                }
                .padding(20)
            }
            .background(ThemedBackground())
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
                if page?.relation != .self {
                    ToolbarItem(placement: .primaryAction) {
                        Menu {
                            Button(role: .destructive) { Task { try? await account.block(username); dismiss() } } label: {
                                Label("Block \(username)", systemImage: "hand.raised")
                            }
                            Button { reporting = true } label: { Label("Report", systemImage: "exclamationmark.bubble") }
                        } label: { Image(systemName: "ellipsis.circle") }
                    }
                }
            }
            .alert("Report \(username)", isPresented: $reporting) {
                TextField("What’s wrong?", text: $reason)
                Button("Send") { Task { try? await account.report(username, reason: reason); note = "Thanks. We’ll take a look." } }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Reports go to the people who run Quod.")
            }
            .task { page = try? await account.player(username) }
        }
        .presentationDetents([.large])
    }

    private func tile(_ value: String, _ label: String, symbol: String?) -> some View {
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                if let symbol { Image(systemName: symbol).font(.system(size: 12)).foregroundStyle(theme.palette.accent) }
                Text(value).font(theme.clockFont(18, weight: .semibold)).foregroundStyle(theme.palette.ink)
            }
            Text(label).font(theme.uiFont(11)).foregroundStyle(theme.palette.inkSoft)
        }
        .frame(maxWidth: .infinity)
        .card(padding: 12)
    }

    @ViewBuilder
    private func relationButton(_ relation: Relation) -> some View {
        switch relation {
        case .self, .blocked:
            EmptyView()
        case .friends:
            Button { Task { try? await account.removeFriend(username); page = try? await account.player(username) } } label: {
                Text("Remove friend").font(theme.uiFont(15, weight: .semibold)).foregroundStyle(theme.palette.error)
            }
        case .outgoing:
            Text("Friend request sent").font(theme.uiFont(15)).foregroundStyle(theme.palette.inkSoft)
        case .incoming, .none:
            Button {
                Task { try? await account.addFriend(username); Haptics.shared.play(.place); page = try? await account.player(username) }
            } label: {
                Text(relation == .incoming ? "Accept friend request" : "Add friend")
                    .font(theme.uiFont(17, weight: .semibold))
                    .foregroundStyle(theme.palette.accentInk)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(Capsule().fill(theme.palette.accent))
            }
            .buttonStyle(.press(scale: 0.97))
        }
    }
}
#endif
