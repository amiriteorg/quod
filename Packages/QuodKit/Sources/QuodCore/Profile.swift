import Foundation
import Observation

/// How you look to other players, and what you have collected. Shared by every game.
public struct ProfileLook: Codable, Equatable, Sendable {
    public var avatarSticker: String
    public var avatarColor: Tint
    public var title: String?
    public var showcase: [String]

    public static let `default` = ProfileLook(avatarSticker: "pencil", avatarColor: .tangerine, title: nil, showcase: [])

    public init(avatarSticker: String, avatarColor: Tint, title: String?, showcase: [String]) {
        self.avatarSticker = avatarSticker
        self.avatarColor = avatarColor
        self.title = title
        self.showcase = showcase
    }
}

/// The local profile: look, unlocked stickers and titles. Works with or without an account.
@MainActor
@Observable
public final class ProfileStore {
    public static let shared = ProfileStore(root: LaunchOptions.storageRoot)

    public private(set) var look: ProfileLook
    /// Sticker id → when it was unlocked.
    public private(set) var stickers: [String: Date]
    public private(set) var titles: [String: Date]
    /// Stickers unlocked since the sticker book was last opened, for a "new" badge.
    public private(set) var unseen: Set<String>

    @ObservationIgnored private let file: JSONStore<Saved>

    struct Saved: Codable {
        var look: ProfileLook
        var stickers: [String: Date]
        var titles: [String: Date]
        var unseen: Set<String>?
    }

    public init(root: URL? = nil) {
        file = JSONStore(namespace: "quod", name: "profile", root: root)
        let saved = file.load()
        look = saved?.look ?? .default
        stickers = saved?.stickers ?? [:]
        titles = saved?.titles ?? [:]
        unseen = saved?.unseen ?? []
        for starter in StickerCatalog.starters where stickers[starter] == nil {
            stickers[starter] = Date(timeIntervalSince1970: 0)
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
