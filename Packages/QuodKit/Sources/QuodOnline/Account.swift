import Foundation
import Observation
import QuodCore

/// Your Quod account: sign-in state, your profile on the server, and every call that needs you.
///
/// Signing in is a username and a password. Single sign-on can later return the same token.
@MainActor
@Observable
public final class Account {
    public static let shared = Account()

    public private(set) var profile: RemoteProfile?
    public private(set) var blocked: Set<String> = []
    public var isSignedIn: Bool { profile != nil }
    public var username: String? { profile?.username }

    @ObservationIgnored private let tokens: TokenStore
    @ObservationIgnored private var api: APIClient

    public init(tokens: TokenStore = KeychainTokenStore(), base: URL? = nil, session: URLSession = .shared) {
        self.tokens = tokens
        let store = tokens
        api = APIClient(base: base ?? LaunchOptions.apiBase ?? APIClient.defaultBase, session: session, token: { store.read() })
        if let cached = UserDefaults.standard.data(forKey: Self.cacheKey),
           tokens.read() != nil,
           let profile = try? APIClient.decoder.decode(RemoteProfile.self, from: cached) {
            self.profile = profile
        }
    }

    private static let cacheKey = "quod.account.profile"

    public var client: APIClient { api }

    // MARK: Session

    /// Restore the session at launch and refresh the profile. Signs out if the token is no longer valid.
    public func refresh() async {
        guard tokens.read() != nil else { setProfile(nil); return }
        do {
            let me: MeResponse = try await api.send("GET", "me")
            setProfile(me.profile)
            blocked = Set(me.blocked)
        } catch let error as APIError where error.code == "unauthorized" {
            tokens.write(nil)
            setProfile(nil)
        } catch {
            // Offline: keep the cached profile.
        }
    }

    public func register(username: String, password: String, look: ProfileLook) async throws {
        let session: SessionResponse = try await api.send("POST", "auth/register",
                                                          body: Credentials(username: username.lowercased(), password: password))
        tokens.write(session.token)
        setProfile(session.profile)
        try? await updateLook(look)
    }

    public func login(username: String, password: String) async throws {
        let session: SessionResponse = try await api.send("POST", "auth/login",
                                                          body: Credentials(username: username.lowercased(), password: password))
        tokens.write(session.token)
        setProfile(session.profile)
        await refresh()
    }

    public func logout() async {
        _ = try? await api.send("POST", "auth/logout", as: Empty.self)
        tokens.write(nil)
        setProfile(nil)
        blocked = []
    }

    public func changePassword(current: String, new: String) async throws {
        _ = try await api.send("POST", "auth/password", body: PasswordChange(currentPassword: current, newPassword: new), as: Empty.self)
    }

    /// Deletes the account and everything stored with it on the server.
    public func deleteAccount(password: String) async throws {
        _ = try await api.send("DELETE", "me", body: PasswordOnly(password: password), as: Empty.self)
        tokens.write(nil)
        setProfile(nil)
        blocked = []
    }

    // MARK: Profile

    public func updateLook(_ look: ProfileLook) async throws {
        guard isSignedIn else { return }
        let patch = ProfilePatch(avatar: .init(sticker: look.avatarSticker, color: look.avatarColor.rawValue),
                                 title: look.title, showcase: look.showcase, tint: look.avatarColor.rawValue)
        let response: ProfileResponse = try await api.send("PATCH", "me/profile", body: patch)
        setProfile(response.profile)
    }

    public func pushStats(_ stats: RemoteProfile.Stats) async {
        guard isSignedIn else { return }
        _ = try? await api.send("PUT", "me/stats", body: stats, as: Empty.self)
    }

    // MARK: Scores

    public func submit(_ score: ScoreSubmission) async throws -> ScoreResult {
        try await api.send("POST", "scores", body: score)
    }

    public func leaderboard(date: String, difficulty: String, friendsOnly: Bool, limit: Int = 50) async throws -> Leaderboard {
        try await api.send("GET", "leaderboards/\(date)/\(difficulty)?scope=\(friendsOnly ? "friends" : "global")&limit=\(limit)")
    }

    // MARK: Players and friends

    public func player(_ username: String) async throws -> PlayerPage {
        try await api.send("GET", "users/\(username.pathSegment)")
    }

    public func search(_ prefix: String) async throws -> [RemoteProfile] {
        let q = prefix.lowercased().addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        guard !q.isEmpty else { return [] }
        let response: UsersResponse = try await api.send("GET", "users?q=\(q)")
        return response.users
    }

    public func friends() async throws -> FriendsList {
        try await api.send("GET", "friends")
    }

    @discardableResult
    public func addFriend(_ username: String) async throws -> Relation {
        let response: RelationResponse = try await api.send("POST", "friends/\(username.pathSegment)")
        return response.relation
    }

    public func removeFriend(_ username: String) async throws {
        _ = try await api.send("DELETE", "friends/\(username.pathSegment)", as: Empty.self)
    }

    public func block(_ username: String) async throws {
        _ = try await api.send("POST", "blocks/\(username.pathSegment)", as: Empty.self)
        blocked.insert(username)
    }

    public func unblock(_ username: String) async throws {
        _ = try await api.send("DELETE", "blocks/\(username.pathSegment)", as: Empty.self)
        blocked.remove(username)
    }

    public func report(_ username: String, reason: String) async throws {
        _ = try await api.send("POST", "reports", body: ReportBody(username: username, reason: String(reason.prefix(500))), as: Empty.self)
    }

    // MARK: Plumbing

    private func setProfile(_ profile: RemoteProfile?) {
        self.profile = profile
        if let profile, let data = try? APIClient.encoder.encode(profile) {
            UserDefaults.standard.set(data, forKey: Self.cacheKey)
        } else {
            UserDefaults.standard.removeObject(forKey: Self.cacheKey)
        }
    }

    /// Local username rules, matching the server's, for instant feedback while typing.
    public static func usernameProblem(_ name: String) -> String? {
        let n = name.lowercased()
        if n.count < 3 || n.count > 20 { return "3–20 characters" }
        if n.contains(where: { !("a"..."z").contains($0) && !("0"..."9").contains($0) && $0 != "_" && $0 != "." }) {
            return "Letters, numbers, _ and . only"
        }
        if n.hasPrefix(".") || n.hasSuffix(".") { return "Can’t start or end with ." }
        return nil
    }
}
