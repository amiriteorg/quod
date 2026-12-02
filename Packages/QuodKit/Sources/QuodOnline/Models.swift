import Foundation
import QuodCore

/// What another player can see about you. Mirrors `Profile` in docs/API.md.
public struct RemoteProfile: Codable, Equatable, Sendable, Identifiable {
    public struct Avatar: Codable, Equatable, Sendable {
        public var sticker: String
        public var color: String
        public var frame: String?
        public var imageVersion: String?

        public init(sticker: String, color: String, frame: String? = nil, imageVersion: String? = nil) {
            self.sticker = sticker
            self.color = color
            self.frame = frame
            self.imageVersion = imageVersion
        }
    }

    public struct Stats: Codable, Equatable, Sendable {
        public struct Best: Codable, Equatable, Sendable {
            public var easy: Int?
            public var medium: Int?
            public var hard: Int?
            public init(easy: Int?, medium: Int?, hard: Int?) { self.easy = easy; self.medium = medium; self.hard = hard }
        }
        public var solved: Int
        public var streak: Int
        public var longestStreak: Int
        public var best: Best
        public var trophies: Int
        public var stickers: Int

        public init(solved: Int, streak: Int, longestStreak: Int, best: Best, trophies: Int, stickers: Int) {
            self.solved = solved; self.streak = streak; self.longestStreak = longestStreak
            self.best = best; self.trophies = trophies; self.stickers = stickers
        }

        public static let empty = Stats(solved: 0, streak: 0, longestStreak: 0, best: .init(easy: nil, medium: nil, hard: nil), trophies: 0, stickers: 0)
    }

    public var username: String
    public var avatar: Avatar
    public var title: String?
    public var showcase: [String]
    public var tint: String
    public var banner: String?
    public var bio: String?
    public var stats: Stats?
    public var joined: String?

    public var id: String { username }

    /// The look in app terms, falling back to defaults for anything unknown.
    public var look: ProfileLook {
        ProfileLook(avatarSticker: StickerCatalog.sticker(avatar.sticker) != nil ? avatar.sticker : "pencil",
                    avatarColor: Tint(rawValue: avatar.color) ?? .tangerine,
                    avatarFrame: avatar.frame.flatMap(AvatarFrame.init) ?? .none,
                    avatarImageVersion: avatar.imageVersion,
                    title: title,
                    showcase: showcase.filter { StickerCatalog.sticker($0) != nil },
                    banner: banner.flatMap(ProfileBanner.init) ?? .wash,
                    bio: ProfileLook.cleanBio(bio))
    }
}

public enum Relation: String, Codable, Sendable {
    case `self`, friends, outgoing, incoming, blocked, none
}

public struct PlayerPage: Codable, Sendable {
    public var profile: RemoteProfile
    public var relation: Relation
}

public struct LeaderboardEntry: Codable, Equatable, Sendable, Identifiable {
    public var rank: Int
    public var username: String
    public var avatar: RemoteProfile.Avatar
    public var title: String?
    public var tint: String
    public var seconds: Int
    public var mistakes: Int

    public var id: String { username }
}

public struct Leaderboard: Codable, Sendable {
    public var date: String
    public var difficulty: String
    public var scope: String
    public var total: Int
    public var entries: [LeaderboardEntry]
    public var me: LeaderboardEntry?
}

public struct FriendsList: Codable, Sendable {
    public var friends: [RemoteProfile]
    public var incoming: [RemoteProfile]
    public var outgoing: [RemoteProfile]

    public static let empty = FriendsList(friends: [], incoming: [], outgoing: [])
}

public struct ScoreSubmission: Codable, Equatable, Sendable {
    public var date: String
    public var difficulty: String
    public var seconds: Int
    public var mistakes: Int
    public var hints: Int
    public var grid: String
    public var solvedOn: String

    public init(date: String, difficulty: String, seconds: Int, mistakes: Int, hints: Int, grid: String, solvedOn: String) {
        self.date = date; self.difficulty = difficulty; self.seconds = seconds; self.mistakes = mistakes
        self.hints = hints; self.grid = grid; self.solvedOn = solvedOn
    }
}

public struct ScoreResult: Codable, Sendable, Equatable {
    public var ranked: Bool
    public var rank: Int?
    public var total: Int?
    public var best: Int?
}

struct Credentials: Codable { var username: String; var password: String }
struct SessionResponse: Codable { var token: String; var profile: RemoteProfile }
struct MeResponse: Codable { var profile: RemoteProfile; var blocked: [String]; var incomingRequests: Int? }
struct ProfileResponse: Codable { var profile: RemoteProfile }
struct UsersResponse: Codable { var users: [RemoteProfile] }
struct RelationResponse: Codable { var relation: Relation }
struct PasswordChange: Codable { var currentPassword: String; var newPassword: String }
struct PasswordOnly: Codable { var password: String }
struct ReportBody: Codable { var username: String; var reason: String }
struct ProfilePatch: Encodable {
    var avatar: AvatarPatch
    var title: String?
    var showcase: [String]
    var tint: String
    var banner: String
    var bio: String?

    struct AvatarPatch: Encodable {
        var sticker: String
        var color: String
        var frame: String
    }

    enum CodingKeys: String, CodingKey { case avatar, title, showcase, tint, banner, bio }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(avatar, forKey: .avatar)
        try c.encode(title, forKey: .title)
        try c.encode(showcase, forKey: .showcase)
        try c.encode(tint, forKey: .tint)
        try c.encode(banner, forKey: .banner)
        try c.encode(bio, forKey: .bio)
    }
}
