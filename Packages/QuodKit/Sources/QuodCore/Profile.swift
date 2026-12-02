import Foundation
import Observation

/// A decorative ring or border around a player's avatar.
public enum AvatarFrame: String, CaseIterable, Codable, Sendable, Identifiable {
    case none, ring, double, gold, holo, pixel

    public var id: String { rawValue }

    public var name: String {
        switch self {
        case .none: "Clean"
        case .ring: "Ring"
        case .double: "Double"
        case .gold: "Gold"
        case .holo: "Holo"
        case .pixel: "Pixel"
        }
    }
}

/// Backdrop style behind a player's profile card.
public enum ProfileBanner: String, CaseIterable, Codable, Sendable, Identifiable {
    case wash, grid, dots, stripes, sunset, aurora

    public var id: String { rawValue }

    public var name: String {
        switch self {
        case .wash: "Wash"
        case .grid: "Grid"
        case .dots: "Dots"
        case .stripes: "Stripes"
        case .sunset: "Sunset"
        case .aurora: "Aurora"
        }
    }
}

/// How you look to other players, and what you have collected. Shared by every game.
public struct ProfileLook: Codable, Equatable, Sendable {
    public var avatarSticker: String
    public var avatarColor: Tint
    public var avatarFrame: AvatarFrame
    public var avatarImageVersion: String?
    public var title: String?
    public var showcase: [String]
    public var banner: ProfileBanner
    public var bio: String?

    public static let `default` = ProfileLook(avatarSticker: "pencil", avatarColor: .tangerine, title: nil, showcase: [])

    public init(
        avatarSticker: String,
        avatarColor: Tint,
        avatarFrame: AvatarFrame = .none,
        avatarImageVersion: String? = nil,
        title: String?,
        showcase: [String],
        banner: ProfileBanner = .wash,
        bio: String? = nil
    ) {
        self.avatarSticker = avatarSticker
        self.avatarColor = avatarColor
        self.avatarFrame = avatarFrame
        self.avatarImageVersion = avatarImageVersion
        self.title = title
        self.showcase = showcase
        self.banner = banner
        self.bio = bio
    }

    enum CodingKeys: String, CodingKey {
        case avatarSticker, avatarColor, avatarFrame, avatarImageVersion, title, showcase, banner, bio
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        avatarSticker = try c.decodeIfPresent(String.self, forKey: .avatarSticker) ?? "pencil"
        avatarColor = try c.decodeIfPresent(Tint.self, forKey: .avatarColor) ?? .tangerine
        avatarFrame = try c.decodeIfPresent(AvatarFrame.self, forKey: .avatarFrame) ?? .none
        avatarImageVersion = try c.decodeIfPresent(String.self, forKey: .avatarImageVersion)
        title = try c.decodeIfPresent(String.self, forKey: .title)
        showcase = try c.decodeIfPresent([String].self, forKey: .showcase) ?? []
        banner = try c.decodeIfPresent(ProfileBanner.self, forKey: .banner) ?? .wash
        bio = try c.decodeIfPresent(String.self, forKey: .bio)
    }

    /// Normalize a bio string to a clean single line up to 80 characters, or nil when blank.
    public static func cleanBio(_ raw: String?) -> String? {
        guard let raw else { return nil }
        let collapsed = raw
            .components(separatedBy: .newlines)
            .joined(separator: " ")
            .replacingOccurrences(of: "\t", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !collapsed.isEmpty else { return nil }
        return String(collapsed.prefix(80))
    }
}

/// The local profile: look, unlocked stickers and titles. Works with or without an account.
@MainActor
@Observable
public final class ProfileStore {
    public static let shared = ProfileStore(root: LaunchOptions.storageRoot)

    public private(set) var look: ProfileLook
    /// Locally stored uploaded photo so your own avatar renders immediately offline too.
    public private(set) var localAvatarData: Data?
    /// Sticker id → when it was unlocked.
    public private(set) var stickers: [String: Date]
    public private(set) var titles: [String: Date]
    /// Stickers unlocked since the sticker book was last opened, for a "new" badge.
    public private(set) var unseen: Set<String>

    @ObservationIgnored private let file: JSONStore<Saved>
    @ObservationIgnored private let avatarFileURL: URL

    struct Saved: Codable {
        var look: ProfileLook
        var stickers: [String: Date]
        var titles: [String: Date]
        var unseen: Set<String>?
    }

    public init(root: URL? = nil) {
        file = JSONStore(namespace: "quod", name: "profile", root: root)
        avatarFileURL = file.url.deletingLastPathComponent().appendingPathComponent("avatar.jpg")
        let saved = file.load()
        look = saved?.look ?? .default
        stickers = saved?.stickers ?? [:]
        titles = saved?.titles ?? [:]
        unseen = saved?.unseen ?? []
        localAvatarData = try? Data(contentsOf: avatarFileURL)
        for starter in StickerCatalog.starters where stickers[starter] == nil {
            stickers[starter] = Date(timeIntervalSince1970: 0)
        }
    }

    public func saveLocalAvatar(_ data: Data?) {
        localAvatarData = data
        if let data {
            try? FileManager.default.createDirectory(at: avatarFileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            try? data.write(to: avatarFileURL, options: [.atomic])
        } else {
            try? FileManager.default.removeItem(at: avatarFileURL)
        }
    }

    public func hasSticker(_ id: String) -> Bool { stickers[id] != nil }

    public var unlockedStickers: [Sticker] { StickerCatalog.all.filter { stickers[$0.id] != nil } }

    public var unlockedTitles: [(id: String, name: String)] { TitleCatalog.all.filter { titles[$0.id] != nil } }

    /// Unlock stickers and titles. Returns the stickers that are new.
    @discardableResult
    public func unlock(stickers ids: [String], titles titleIDs: [String] = []) -> [Sticker] {
        let now = Date()
        var fresh: [Sticker] = []
        for id in ids where stickers[id] == nil {
            guard let sticker = StickerCatalog.sticker(id) else { continue }
            stickers[id] = now
            unseen.insert(id)
            fresh.append(sticker)
        }
        for id in titleIDs where titles[id] == nil && TitleCatalog.name(id) != nil {
            titles[id] = now
        }
        if !fresh.isEmpty || !titleIDs.isEmpty { save() }
        return fresh
    }

    public func markSeen() {
        guard !unseen.isEmpty else { return }
        unseen = []
        save()
    }

    /// Change the look. Ids that are not unlocked are ignored, and the showcase keeps at most three.
    public func update(_ change: (inout ProfileLook) -> Void) {
        var next = look
        change(&next)
        if !hasSticker(next.avatarSticker) { next.avatarSticker = look.avatarSticker }
        if let title = next.title, titles[title] == nil { next.title = look.title }
        var seen = Set<String>()
        next.showcase = next.showcase.filter { hasSticker($0) && seen.insert($0).inserted }.prefix(3).map { $0 }
        next.bio = ProfileLook.cleanBio(next.bio)
        guard next != look else { return }
        look = next
        save()
    }

    /// Replace the look wholesale, as when adopting the one saved on the server.
    public func adopt(_ remote: ProfileLook) {
        update { $0 = remote }
    }

    private func save() {
        file.save(Saved(look: look, stickers: stickers, titles: titles, unseen: unseen))
    }
}
