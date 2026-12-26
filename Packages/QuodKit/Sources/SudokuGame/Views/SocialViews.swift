#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI
import UIKit

// MARK: - Sign in (Bitwarden / AutoFill optimized)

/// Username and password, nothing else. Configured for iOS AutoFill, Bitwarden, 1Password and iCloud Keychain.
struct SignInView: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let account: Account
    let profile: ProfileStore
    let store: SudokuStore

    @State private var creating = true
    @State private var username = ""
    @State private var password = ""
    @State private var revealPassword = false
    @State private var busy = false
    @State private var error: String?
    @FocusState private var field: Field?

    enum Field { case username, password }

    private var trimmedUsername: String {
        username.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 22) {
                    AvatarView(look: profile.look, size: 84, localData: profile.localAvatarData)
                        .padding(.top, 12)

                    Picker("", selection: $creating) {
                        Text("Create account").tag(true)
                        Text("Sign in").tag(false)
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: creating) {
                        error = nil
                        Haptics.shared.play(.toggle)
                    }

                    VStack(spacing: 0) {
                        HStack(spacing: 10) {
                            TextField("Username", text: $username)
                                .textContentType(.username)
                                .keyboardType(.asciiCapable)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .focused($field, equals: .username)
                                .submitLabel(.next)
                                .onSubmit { field = .password }
                                .accessibilityIdentifier("username")
                            if creating && !trimmedUsername.isEmpty && Account.usernameProblem(trimmedUsername) == nil {
                                Image(systemName: "checkmark.circle.fill")
                                    .font(.system(size: 16))
                                    .foregroundStyle(theme.palette.accent)
                                    .transition(.scale.combined(with: .opacity))
                            }
                        }
                        .padding(16)

                        Rectangle().fill(theme.palette.hairline).frame(height: 0.5)

                        HStack(spacing: 10) {
                            Group {
                                if revealPassword {
                                    TextField("Password", text: $password)
                                        .textContentType(creating ? .newPassword : .password)
                                        .textInputAutocapitalization(.never)
                                        .autocorrectionDisabled()
                                } else {
                                    // Distinct identity per mode ensures UIKit refreshes UITextInputTraits
                                    // (.newPassword vs .password) for Bitwarden & iOS AutoFill.
                                    SecureField("Password", text: $password)
                                        .textContentType(creating ? .newPassword : .password)
                                        .id(creating)
                                }
                            }
                            .focused($field, equals: .password)
                            .submitLabel(.go)
                            .onSubmit(submit)
                            .accessibilityIdentifier("password")

                            if !password.isEmpty {
                                Button {
                                    revealPassword.toggle()
                                    Haptics.shared.play(.tick)
                                } label: {
                                    Image(systemName: revealPassword ? "eye.slash" : "eye")
                                        .font(.system(size: 15, weight: .medium))
                                        .foregroundStyle(theme.palette.inkFaint)
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel(revealPassword ? "Hide password" : "Show password")
                            }
                        }
                        .padding(16)
                    }
                    .font(theme.uiFont(17, weight: .regular))
                    .foregroundStyle(theme.palette.ink)
                    .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(theme.palette.surface))
                    .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(theme.palette.hairline, lineWidth: 0.5))

                    if let hint = liveHint {
                        Text(hint)
                            .font(theme.uiFont(13))
                            .foregroundStyle(theme.palette.inkSoft)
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

                    VStack(spacing: 8) {
                        Text(creating
                             ? "Just a username and a password. Your puzzles and solves sync to it, so your other devices have them. Works with Bitwarden, 1Password and iCloud Keychain. Keep usernames, bios and avatars respectful."
                             : "The puzzles and solves on this device join the account’s. Forgot your password? There’s no email on file, so it can’t be reset. Create a new account if needed.")
                            .font(theme.uiFont(12))
                            .foregroundStyle(theme.palette.inkSoft)
                            .multilineTextAlignment(.center)
                        HStack(spacing: 14) {
                            Link("Privacy Policy", destination: URL(string: "https://quod.app/privacy/")!)
                            Text("·").foregroundStyle(theme.palette.inkFaint)
                            Link("Terms of Use", destination: URL(string: "https://quod.app/terms/")!)
                        }
                        .font(theme.uiFont(12, weight: .medium))
                        .foregroundStyle(theme.palette.accent)
                    }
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
        if !trimmedUsername.isEmpty, let problem = Account.usernameProblem(trimmedUsername) { return problem }
        if !password.isEmpty && password.count < 8 { return "Passwords need at least 8 characters" }
        return nil
    }

    private var canSubmit: Bool {
        if creating { return Account.usernameProblem(trimmedUsername) == nil && password.count >= 8 }
        return !trimmedUsername.isEmpty && !password.isEmpty
    }

    private func submit() {
        guard canSubmit, !busy else { return }
        // Resigning focus before auth lets iOS / Bitwarden capture the credentials and offer to save them.
        field = nil
        busy = true
        error = nil
        let cleanUser = trimmedUsername
        Task {
            do {
                if creating {
                    try await account.register(username: cleanUser, password: password, look: profile.look)
                    if let photo = profile.localAvatarData {
                        if let remote = try? await account.uploadAvatar(photo) {
                            profile.update { $0.avatarImageVersion = remote.avatar.imageVersion }
                        }
                    }
                } else {
                    try await account.login(username: cleanUser, password: password)
                    if let remote = account.profile {
                        let hasCustomRemote = remote.avatar.sticker != "pencil"
                            || remote.title != nil
                            || !remote.showcase.isEmpty
                            || remote.avatar.imageVersion != nil
                            || (remote.banner ?? "wash") != "wash"
                            || remote.bio != nil
                        if hasCustomRemote {
                            profile.adopt(remote.look)
                            if remote.avatar.imageVersion != nil {
                                profile.saveLocalAvatar(nil)
                            }
                        } else {
                            if let photo = profile.localAvatarData,
                               let updated = try? await account.uploadAvatar(photo) {
                                profile.update { $0.avatarImageVersion = updated.avatar.imageVersion }
                            }
                            try? await account.updateLook(profile.look)
                        }
                    }
                }
                await store.syncOnline(using: account)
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
    @FocusState private var field: Field?

    enum Field { case current, new }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 18) {
                Text(action == .delete
                     ? "This deletes your account, your daily times, friends, profile and synced puzzles and solves from the server. Your puzzles and stickers on this device stay."
                     : "Other devices signed in to this account will be signed out.")
                    .font(theme.uiFont(14))
                    .foregroundStyle(theme.palette.inkSoft)
                SecureField("Current password", text: $current)
                    .textContentType(.password)
                    .focused($field, equals: .current)
                    .submitLabel(action == .password ? .next : .done)
                    .onSubmit { if action == .password { field = .new } else { run() } }
                    .padding(14)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(theme.palette.hairline, lineWidth: 0.5))
                if action == .password {
                    SecureField("New password (8+ characters)", text: $new)
                        .textContentType(.newPassword)
                        .focused($field, equals: .new)
                        .submitLabel(.done)
                        .onSubmit(run)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
                        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(theme.palette.hairline, lineWidth: 0.5))
                }
                if let error {
                    Label(error, systemImage: "exclamationmark.circle")
                        .font(theme.uiFont(14, weight: .medium))
                        .foregroundStyle(theme.palette.error)
                }
                Button(role: action == .delete ? .destructive : nil, action: run) {
                    ZStack {
                        Text(action == .delete ? "Delete account" : "Change password").opacity(busy ? 0 : 1)
                        if busy { ProgressView().tint(action == .delete ? .white : theme.palette.accentInk) }
                    }
                    .font(theme.uiFont(17, weight: .semibold))
                    .foregroundStyle(action == .delete ? theme.palette.errorInk : theme.palette.accentInk)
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
            .onAppear { field = .current }
        }
        .presentationDetents([.medium])
    }

    private func run() {
        guard !busy, !current.isEmpty, action == .delete || new.count >= 8 else { return }
        field = nil
        busy = true
        error = nil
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
    @State private var refreshNonce = 0
    private let account: Account = .shared
    private let store: SudokuStore = .shared

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    HStack(alignment: .firstTextBaseline) {
                        ThemedTitle("Friends", size: 40)
                        Spacer()
                        if account.isSignedIn, let handle = account.username {
                            Text("@\(handle)")
                                .font(theme.uiFont(13, weight: .semibold))
                                .foregroundStyle(theme.palette.inkSoft)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(Capsule().fill(theme.palette.surface))
                                .overlay(Capsule().strokeBorder(theme.palette.hairline, lineWidth: 0.5))
                        }
                    }
                    .padding(.top, 12)

                    if account.isSignedIn {
                        Picker("", selection: $section) {
                            Text("Leaderboard").tag(0)
                            Text(account.incomingRequests > 0 ? "Friends (\(account.incomingRequests))" : "Friends").tag(1)
                        }
                        .pickerStyle(.segmented)
                        .onChange(of: section) { Haptics.shared.play(.toggle) }

                        if section == 0 {
                            LeaderboardPanel(account: account, store: store, refreshNonce: refreshNonce)
                        } else {
                            FriendsPanel(account: account, refreshNonce: refreshNonce)
                        }
                    } else {
                        signedOut
                        PublicLeaderboardPanel(account: account, store: store, refreshNonce: refreshNonce)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 32)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .refreshable {
                store.refreshDay()
                guard account.isSignedIn else { refreshNonce += 1; return }
                await account.refresh()
                await store.syncOnline(using: account)
                refreshNonce += 1
            }
            .scrollIndicators(.hidden)
            .background(ThemedBackground())
            .toolbar(.hidden, for: .navigationBar)
            .statusBarBacking()
            .sheet(isPresented: $signingIn) { SignInView(account: account, profile: store.profile, store: store) }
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
            Text("Same three grids for everyone, every day. Upload your own avatar, see who was fastest, add friends by username, and show off your stickers.")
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

// MARK: - Leaderboard

/// Today's (or any day's) times for one level, worldwide or among friends.
struct LeaderboardPanel: View {
    @Environment(\.theme) private var theme
    let account: Account
    let store: SudokuStore
    let refreshNonce: Int

    @State private var day: Day?
    @State private var difficulty: Difficulty = .easy
    @State private var pickedInitialDifficulty = false
    @State private var friendsOnly = false
    @State private var board: Leaderboard?
    @State private var loading = false
    @State private var error: String?
    @State private var player: String?

    private var today: Day { store.currentDay }

    var body: some View {
        let shown = day ?? today
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Button { step(-1) } label: {
                    Image(systemName: "chevron.left")
                        .frame(width: 34, height: 34)
                        .background(Circle().fill(theme.palette.surface))
                        .overlay(Circle().strokeBorder(theme.palette.hairline, lineWidth: 0.5))
                }
                .buttonStyle(.press(haptic: .tick))
                .accessibilityLabel("Previous day")

                Spacer()

                VStack(spacing: 2) {
                    Text(shown == today ? "Today" : shown.longTitle)
                        .font(theme.uiFont(16, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                        .contentTransition(.opacity)
                    if shown < today {
                        Button("Back to today") {
                            Haptics.shared.play(.tick)
                            withAnimation(.easeOut(duration: 0.2)) { day = today }
                        }
                        .font(theme.uiFont(11, weight: .semibold))
                        .foregroundStyle(theme.palette.accent)
                    }
                }

                Spacer()

                Button { step(1) } label: {
                    Image(systemName: "chevron.right")
                        .frame(width: 34, height: 34)
                        .background(Circle().fill(theme.palette.surface))
                        .overlay(Circle().strokeBorder(theme.palette.hairline, lineWidth: 0.5))
                }
                .buttonStyle(.press(haptic: .tick))
                .disabled(shown >= today)
                .opacity(shown >= today ? 0.35 : 1)
                .accessibilityLabel("Next day")
            }
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(theme.palette.accent)

            DifficultyPicker(selected: $difficulty) { diff in
                store.status(.daily(shown), diff)
            }

            Picker("", selection: $friendsOnly) {
                Text("Everyone").tag(false)
                Text("Friends").tag(true)
            }
            .pickerStyle(.segmented)
            .onChange(of: friendsOnly) { Haptics.shared.play(.toggle) }

            if let board {
                summaryStrip(board: board, shown: shown)
            }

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
                            .font(.system(size: 28))
                            .foregroundStyle(theme.palette.inkFaint)
                        Text(error)
                            .font(theme.uiFont(14))
                            .foregroundStyle(theme.palette.inkSoft)
                            .multilineTextAlignment(.center)
                        Button("Try again") {
                            Task { await load(shown, clearFirst: true) }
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
                            LeaderRow(entry: entry, isMe: entry.username == account.username) {
                                player = entry.username
                            }
                            if entry.id != board.entries.last?.id {
                                Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 60)
                            }
                        }
                        if let me = board.me, !board.entries.contains(where: { $0.username == me.username }) {
                            Rectangle().fill(theme.palette.hairline).frame(height: 1)
                            LeaderRow(entry: me, isMe: true) { player = me.username }
                        }
                    }
                    .card(padding: 6)
                    .overlay(alignment: .topTrailing) {
                        if loading { ProgressView().scaleEffect(0.75).padding(12) }
                    }
                    Text("\(board.total) \(board.total == 1 ? "player" : "players") · unassisted solves on the day")
                        .font(theme.uiFont(12))
                        .foregroundStyle(theme.palette.inkSoft)
                        .padding(.leading, 4)
                } else {
                    VStack(spacing: 10) {
                        Image(systemName: "flag.checkered")
                            .font(.system(size: 28))
                            .foregroundStyle(theme.palette.inkFaint)
                        Text(friendsOnly ? "None of your friends have solved this one yet." : "No times yet. Be the first on the board.")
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
            if !pickedInitialDifficulty {
                pickedInitialDifficulty = true
                let solved = store.dailiesSolved(on: today)
                difficulty = Difficulty.allCases.first { solved.contains($0) } ?? .easy
            }
        }
        .task(id: "\(shown.key)|\(difficulty.rawValue)|\(friendsOnly)|\(refreshNonce)|\(store.records.count)|\(store.syncRevision)") {
            await load(shown, clearFirst: board?.date != shown.key || board?.difficulty != difficulty.rawValue || board?.scope != (friendsOnly ? "friends" : "global"))
        }
        .sheet(item: Binding(get: { player.map(PlayerID.init) }, set: { player = $0?.id })) { p in
            PlayerSheet(username: p.id, account: account, store: store)
        }
    }

    @ViewBuilder
    private func summaryStrip(board: Leaderboard, shown: Day) -> some View {
        if let me = board.me {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("YOUR RANK")
                        .font(theme.uiFont(10, weight: .bold))
                        .tracking(1)
                        .foregroundStyle(theme.palette.accent)
                    Text("#\(me.rank) of \(board.total)")
                        .font(theme.uiFont(16, weight: .bold))
                        .foregroundStyle(theme.palette.ink)
                }
                Spacer()
                HStack(spacing: 8) {
                    if me.mistakes == 0 {
                        Label("Clean", systemImage: "sparkles")
                            .font(theme.uiFont(12, weight: .semibold))
                            .foregroundStyle(theme.palette.accent)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Capsule().fill(theme.palette.accent.opacity(0.14)))
                    }
                    Text(Clock.format(TimeInterval(me.seconds)))
                        .font(theme.clockFont(18, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                }
            }
            .card(padding: 14)
        } else if shown == today {
            HStack(spacing: 10) {
                Image(systemName: "trophy")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(theme.palette.accent)
                Text("Solve today’s \(difficulty.title) without hints to join this board.")
                    .font(theme.uiFont(13))
                    .foregroundStyle(theme.palette.inkSoft)
                Spacer(minLength: 0)
            }
            .card(padding: 13)
        }
    }

    private func step(_ delta: Int) {
        let next = (day ?? today).adding(days: delta)
        guard next <= today, next >= Day(year: 2026, month: 1, day: 1) else { return }
        withAnimation(.easeOut(duration: 0.2)) { day = next }
    }

    private func load(_ shown: Day, clearFirst: Bool) async {
        if clearFirst { board = nil }
        loading = true
        error = nil
        do {
            board = try await account.leaderboard(date: shown.key, difficulty: difficulty.rawValue, friendsOnly: friendsOnly)
        } catch let failure as APIError {
            board = nil
            error = failure.friendlyMessage
        } catch {
            if !Task.isCancelled {
                board = nil
                self.error = "Couldn’t load the leaderboard."
            }
        }
        // A newer load replaced this one: leave the spinner to it, rather than flashing "No times yet".
        guard !Task.isCancelled else { return }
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
                rankBadge
                AvatarView(look: entry.avatar.look, size: 38, username: entry.username)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(entry.username)
                            .font(theme.uiFont(16, weight: isMe ? .bold : .semibold))
                            .foregroundStyle(theme.palette.ink)
                            .lineLimit(1)
                        if isMe {
                            Text("you")
                                .font(theme.uiFont(10, weight: .bold))
                                .foregroundStyle(theme.palette.accentInk)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Capsule().fill(theme.palette.accent))
                        }
                    }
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
                    if entry.mistakes == 0 {
                        HStack(spacing: 3) {
                            Image(systemName: "sparkles").font(.system(size: 9))
                            Text("clean").font(theme.uiFont(10, weight: .medium))
                        }
                        .foregroundStyle(theme.palette.inkFaint)
                    } else {
                        Text("\(entry.mistakes) \(entry.mistakes == 1 ? "mistake" : "mistakes")")
                            .font(theme.uiFont(10, weight: .medium))
                            .foregroundStyle(theme.palette.inkSoft)
                    }
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 9)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(isMe ? theme.palette.accent.opacity(0.09) : .clear))
            .contentShape(Rectangle())
        }
        .buttonStyle(.press(scale: 0.98))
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

// MARK: - Friends list & search

/// Find people by username, answer requests, see your friends.
struct FriendsPanel: View {
    @Environment(\.theme) private var theme
    let account: Account
    let refreshNonce: Int

    @State private var query = ""
    @State private var searching = false
    @State private var results: [RemoteProfile] = []
    @State private var searchError: String?
    @State private var list: FriendsList = .empty
    @State private var loaded = false
    @State private var player: String?
    @State private var error: String?
    @State private var copiedHandle = false

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(theme.palette.inkFaint)
                TextField("Find a player by username", text: $query)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.asciiCapable)
                    .foregroundStyle(theme.palette.ink)
                if searching {
                    ProgressView().scaleEffect(0.75)
                } else if !query.isEmpty {
                    Button {
                        query = ""
                        results = []
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(theme.palette.inkFaint)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Clear search")
                }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(theme.palette.hairline, lineWidth: 0.5))
            .task(id: query) {
                let q = trimmedQuery
                guard !q.isEmpty else { results = []; searchError = nil; searching = false; return }
                searching = true
                try? await Task.sleep(for: .milliseconds(250))
                guard !Task.isCancelled else { return }
                do {
                    results = try await account.search(q)
                    searchError = nil
                } catch {
                    // Typing on cancels the request; only a real failure is worth saying.
                    guard !Task.isCancelled else { return }
                    results = []
                    searchError = (error as? APIError)?.friendlyMessage ?? "Search isn’t reachable right now."
                }
                searching = false
            }

            if !trimmedQuery.isEmpty {
                let filtered = results.filter { $0.username != account.username }
                if filtered.isEmpty && !searching {
                    Text(searchError ?? "No players found matching “\(trimmedQuery)”.")
                        .font(theme.uiFont(13))
                        .foregroundStyle(theme.palette.inkSoft)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .card(padding: 16)
                } else if !filtered.isEmpty {
                    group("Results", people: filtered) { p in
                        let rel = relationFor(p.username)
                        if rel == .outgoing {
                            quietButton("Cancel") { try await account.removeFriend(p.username) }
                        } else {
                            actionButton(rel == .none ? "Add" : label(rel)) {
                                try await account.addFriend(p.username)
                            }
                            .disabled(rel == .friends)
                            .opacity(rel == .friends ? 0.5 : 1)
                        }
                    }
                }
            }

            if !list.incoming.isEmpty {
                group("Requests · \(list.incoming.count)", people: list.incoming) { p in
                    HStack(spacing: 8) {
                        actionButton("Accept") { try await account.addFriend(p.username) }
                        Button {
                            Task {
                                do {
                                    try await account.removeFriend(p.username)
                                    Haptics.shared.play(.erase)
                                } catch let failure as APIError {
                                    error = failure.friendlyMessage
                                    Haptics.shared.play(.deny)
                                } catch {}
                                await reload()
                            }
                        } label: {
                            Image(systemName: "xmark")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundStyle(theme.palette.inkSoft)
                                .frame(width: 32, height: 32)
                                .background(Circle().fill(theme.palette.surfaceHigh))
                        }
                        .buttonStyle(.press(scale: 0.9, haptic: nil))
                        .accessibilityLabel("Decline")
                    }
                }
            }

            if !list.friends.isEmpty {
                group("Friends · \(list.friends.count)", people: list.friends) { p in
                    HStack(spacing: 8) {
                        if let streak = p.stats?.streak, streak > 0 {
                            Label("\(streak)", systemImage: "flame.fill")
                                .font(theme.clockFont(14, weight: .semibold))
                                .foregroundStyle(theme.palette.accent)
                        }
                        Image(systemName: "chevron.right")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(theme.palette.inkFaint)
                    }
                }
            } else if loaded && list.incoming.isEmpty && list.outgoing.isEmpty && trimmedQuery.isEmpty {
                emptyFriendsCard
            }

            if !list.outgoing.isEmpty {
                group("Waiting for them", people: list.outgoing) { p in
                    quietButton("Cancel") { try await account.removeFriend(p.username) }
                }
            }

            if let error {
                HStack {
                    Label(error, systemImage: "exclamationmark.triangle")
                        .font(theme.uiFont(13))
                        .foregroundStyle(theme.palette.error)
                    Spacer()
                    Button("Retry") { Task { await reload() } }
                        .font(theme.uiFont(13, weight: .semibold))
                        .foregroundStyle(theme.palette.accent)
                }
                .card(padding: 14)
            }
        }
        .task(id: refreshNonce) { await reload() }
        .sheet(item: Binding(get: { player.map(PlayerID.init) }, set: { player = $0?.id })) { p in
            PlayerSheet(username: p.id, account: account, store: .shared)
                .onDisappear { Task { await reload() } }
        }
    }

    private var emptyFriendsCard: some View {
        VStack(spacing: 12) {
            Image(systemName: "person.2")
                .font(.system(size: 28))
                .foregroundStyle(theme.palette.inkFaint)
            Text("No friends yet")
                .font(theme.uiFont(17, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
            Text("Search by username above, or share your handle so friends can add you.")
                .font(theme.uiFont(14))
                .foregroundStyle(theme.palette.inkSoft)
                .multilineTextAlignment(.center)
            if let handle = account.username {
                HStack(spacing: 10) {
                    Button {
                        UIPasteboard.general.string = handle
                        Haptics.shared.play(.tick)
                        copiedHandle = true
                        Task {
                            try? await Task.sleep(for: .seconds(1.6))
                            copiedHandle = false
                        }
                    } label: {
                        Label(copiedHandle ? "Copied @\(handle)" : "Copy @\(handle)", systemImage: copiedHandle ? "checkmark" : "doc.on.doc")
                            .font(theme.uiFont(14, weight: .semibold))
                            .foregroundStyle(theme.palette.accentInk)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .background(Capsule().fill(theme.palette.accent))
                    }
                    .buttonStyle(.press(scale: 0.96, haptic: nil))

                    ShareLink(item: "Add me on Quod: @\(handle) — https://quod.app") {
                        Image(systemName: "square.and.arrow.up")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(theme.palette.ink)
                            .frame(width: 40, height: 40)
                            .background(Circle().fill(theme.palette.surfaceHigh))
                    }
                    .buttonStyle(.press(scale: 0.94))
                    .accessibilityLabel("Share username")
                }
                .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity)
        .card(padding: 22)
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
        do {
            list = try await account.friends()
            error = nil
        } catch let failure as APIError {
            error = failure.friendlyMessage
        } catch {}
        loaded = true
    }

    private func group<Trailing: View>(_ title: String, people: [RemoteProfile], @ViewBuilder trailing: @escaping (RemoteProfile) -> Trailing) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionLabel(title)
            VStack(spacing: 0) {
                ForEach(people) { p in
                    HStack(spacing: 12) {
                        Button { player = p.username } label: {
                            HStack(spacing: 12) {
                                AvatarView(look: p.look, size: 42, username: p.username)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(p.username)
                                        .font(theme.uiFont(16, weight: .semibold))
                                        .foregroundStyle(theme.palette.ink)
                                    if let subtitle = personSubtitle(p) {
                                        Text(subtitle)
                                            .font(theme.uiFont(12))
                                            .foregroundStyle(theme.palette.inkSoft)
                                            .lineLimit(1)
                                    }
                                }
                                Spacer(minLength: 4)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.press(scale: 0.98))
                        trailing(p)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)

                    if p.id != people.last?.id {
                        Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 66)
                    }
                }
            }
            .card(padding: 2)
        }
    }

    private func personSubtitle(_ p: RemoteProfile) -> String? {
        if let title = TitleCatalog.name(p.title) { return title }
        if let solved = p.stats?.solved, solved > 0 { return "\(solved) solved" }
        return nil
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
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(Capsule().fill(theme.palette.accent))
        }
        .buttonStyle(.press(scale: 0.94, haptic: nil))
    }

    private func quietButton(_ title: String, run: @escaping () async throws -> Void) -> some View {
        Button {
            Task {
                do { try await run(); Haptics.shared.play(.erase); await reload() }
                catch let failure as APIError { error = failure.friendlyMessage; Haptics.shared.play(.deny) }
                catch {}
            }
        } label: {
            Text(title)
                .font(theme.uiFont(13, weight: .semibold))
                .foregroundStyle(theme.palette.inkSoft)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(Capsule().fill(theme.palette.surfaceHigh))
        }
        .buttonStyle(.press(scale: 0.94, haptic: nil))
    }
}

// MARK: - Player Sheet

/// Another player's card, with showcase inspection, friend management, block and report.
struct PlayerSheet: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let username: String
    let account: Account
    let store: SudokuStore

    @State private var page: PlayerPage?
    @State private var loadError: String?
    @State private var reporting = false
    @State private var confirmingRemove = false
    @State private var confirmingBlock = false
    @State private var reason = ""
    @State private var note: String?
    @State private var inspectedSticker: Sticker?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    if let page {
                        ProfileHeader(
                            look: page.profile.look,
                            name: page.profile.username,
                            username: page.profile.username,
                            localAvatarData: page.relation == .self ? store.profile.localAvatarData : nil,
                            subtitle: page.profile.joined.flatMap(Day.init).map { "Joined \($0.shortTitle)" },
                            onSelectSticker: { inspectedSticker = $0 }
                        )
                        if let stats = page.profile.stats {
                            VStack(spacing: 10) {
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
                        }
                        relationButton(page.relation)
                        if let note {
                            Text(note)
                                .font(theme.uiFont(13))
                                .foregroundStyle(theme.palette.inkSoft)
                        }
                    } else if let loadError {
                        VStack(spacing: 12) {
                            Image(systemName: "person.crop.circle.badge.exclamationmark")
                                .font(.system(size: 32))
                                .foregroundStyle(theme.palette.inkFaint)
                            Text(loadError)
                                .font(theme.uiFont(14))
                                .foregroundStyle(theme.palette.inkSoft)
                                .multilineTextAlignment(.center)
                            Button("Try again") { Task { await fetch() } }
                                .font(theme.uiFont(14, weight: .semibold))
                                .foregroundStyle(theme.palette.accentInk)
                                .padding(.horizontal, 18)
                                .padding(.vertical, 9)
                                .background(Capsule().fill(theme.palette.accent))
                                .buttonStyle(.press(scale: 0.95))
                        }
                        .padding(.top, 60)
                    } else {
                        ProgressView().padding(60)
                    }
                }
                .padding(20)
            }
            .background(ThemedBackground())
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() }.keyboardShortcut(.cancelAction) }
                if let page, page.relation != .self {
                    ToolbarItem(placement: .primaryAction) {
                        Menu {
                            Button(role: .destructive) { confirmingBlock = true } label: {
                                Label("Block \(username)", systemImage: "hand.raised")
                            }
                            Button { reporting = true } label: { Label("Report", systemImage: "exclamationmark.bubble") }
                        } label: { Image(systemName: "ellipsis.circle") }
                    }
                }
            }
            .confirmationDialog("Remove \(username) from friends?", isPresented: $confirmingRemove, titleVisibility: .visible) {
                Button("Remove friend", role: .destructive) {
                    Task {
                        await act(.erase) { try await account.removeFriend(username) }
                        await fetch()
                    }
                }
            }
            .confirmationDialog("Block \(username)?", isPresented: $confirmingBlock, titleVisibility: .visible) {
                Button("Block", role: .destructive) {
                    Task {
                        if await act(.erase, { try await account.block(username) }) { dismiss() }
                    }
                }
            } message: {
                Text("They won’t see you on leaderboards or search, and any friendship will end.")
            }
            .alert("Report \(username)", isPresented: $reporting) {
                TextField("What’s wrong?", text: $reason)
                Button("Send") {
                    Task {
                        if await act(.place, { try await account.report(username, reason: reason) }) {
                            reason = ""
                            note = "Thanks. We’ll take a look."
                        }
                    }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Reports go to the people who run Quod.")
            }
            .sheet(item: $inspectedSticker) { sticker in
                StickerDetailSheet(sticker: sticker, profile: store.profile, account: account, allowEquip: false)
            }
            .task { await fetch() }
        }
        .presentationDetents([.large])
    }

    /// Runs a friend, block or report action. Success plays `haptic`; a failure says why in the
    /// sheet and plays the deny haptic, rather than looking as if it worked.
    @discardableResult
    private func act(_ haptic: Haptics.Event, _ run: () async throws -> Void) async -> Bool {
        note = nil
        do {
            try await run()
            Haptics.shared.play(haptic)
            return true
        } catch let failure as APIError {
            note = failure.friendlyMessage
        } catch {
            note = "Something went wrong."
        }
        Haptics.shared.play(.deny)
        return false
    }

    private func fetch() async {
        loadError = nil
        do {
            page = try await account.player(username)
        } catch let failure as APIError {
            loadError = failure.friendlyMessage
        } catch {
            loadError = "Couldn’t load this profile."
        }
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
        case .self:
            EmptyView()
        case .blocked:
            Button {
                Task {
                    await act(.place) { try await account.unblock(username) }
                    await fetch()
                }
            } label: {
                Text("Unblock \(username)")
                    .font(theme.uiFont(15, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background(Capsule().fill(theme.palette.surfaceHigh))
            }
            .buttonStyle(.press(scale: 0.97))
        case .friends:
            Button { confirmingRemove = true } label: {
                Text("Remove friend")
                    .font(theme.uiFont(15, weight: .semibold))
                    .foregroundStyle(theme.palette.error)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background(Capsule().fill(theme.palette.surfaceHigh))
            }
            .buttonStyle(.press(scale: 0.97))
        case .outgoing:
            Button {
                Task {
                    await act(.erase) { try await account.removeFriend(username) }
                    await fetch()
                }
            } label: {
                Text("Cancel friend request")
                    .font(theme.uiFont(15, weight: .semibold))
                    .foregroundStyle(theme.palette.inkSoft)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background(Capsule().fill(theme.palette.surfaceHigh))
            }
            .buttonStyle(.press(scale: 0.97))
        case .incoming:
            HStack(spacing: 10) {
                Button {
                    Task {
                        await act(.erase) { try await account.removeFriend(username) }
                        await fetch()
                    }
                } label: {
                    Text("Decline")
                        .font(theme.uiFont(16, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                        .frame(maxWidth: .infinity, minHeight: 50)
                        .background(Capsule().fill(theme.palette.surfaceHigh))
                }
                .buttonStyle(.press(scale: 0.97))

                Button {
                    Task {
                        await act(.place) { try await account.addFriend(username) }
                        await fetch()
                    }
                } label: {
                    Text("Accept request")
                        .font(theme.uiFont(16, weight: .semibold))
                        .foregroundStyle(theme.palette.accentInk)
                        .frame(maxWidth: .infinity, minHeight: 50)
                        .background(Capsule().fill(theme.palette.accent))
                }
                .buttonStyle(.press(scale: 0.97))
            }
        case .none:
            Button {
                Task {
                    await act(.place) { try await account.addFriend(username) }
                    await fetch()
                }
            } label: {
                Text("Add friend")
                    .font(theme.uiFont(17, weight: .semibold))
                    .foregroundStyle(theme.palette.accentInk)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(Capsule().fill(theme.palette.accent))
            }
            .buttonStyle(.press(scale: 0.97))
        }
    }
}

/// View and unblock players you've blocked.
struct BlockedAccountsSheet: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let account: Account
    @State private var failure: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                let names = account.blocked.sorted()
                if names.isEmpty {
                    Text("You haven’t blocked anyone.")
                        .font(theme.uiFont(14))
                        .foregroundStyle(theme.palette.inkSoft)
                        .padding(40)
                } else {
                    VStack(spacing: 0) {
                        ForEach(names, id: \.self) { name in
                            HStack {
                                Text(name)
                                    .font(theme.uiFont(16, weight: .medium))
                                    .foregroundStyle(theme.palette.ink)
                                Spacer()
                                Button("Unblock") {
                                    Task {
                                        do {
                                            try await account.unblock(name)
                                            Haptics.shared.play(.place)
                                            failure = nil
                                        } catch {
                                            failure = (error as? APIError)?.friendlyMessage ?? "Something went wrong."
                                            Haptics.shared.play(.deny)
                                        }
                                    }
                                }
                                .font(theme.uiFont(14, weight: .semibold))
                                .foregroundStyle(theme.palette.accent)
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 12)
                            if name != names.last {
                                Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 16)
                            }
                        }
                    }
                    .card(padding: 4)
                    .padding(20)
                }
                if let failure {
                    Text(failure)
                        .font(theme.uiFont(13))
                        .foregroundStyle(theme.palette.error)
                        .padding(.horizontal, 20)
                }
            }
            .background(ThemedBackground())
            .navigationTitle("Blocked accounts")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() }.keyboardShortcut(.cancelAction) } }
        }
        .presentationDetents([.medium, .large])
    }
}
#endif
