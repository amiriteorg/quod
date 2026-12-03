import Foundation
import Testing
@testable import QuodCore

private func temporaryRoot() -> URL {
    FileManager.default.temporaryDirectory.appendingPathComponent("quod-core-tests-\(UUID().uuidString)", isDirectory: true)
}

private struct Sample: Codable, Equatable {
    var name: String
    var count: Int
}

@Suite struct JSONStoreTests {
    @Test func savesAndLoadsUnderItsNamespace() throws {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = JSONStore<Sample>(namespace: "games", name: "box", root: root)
        #expect(store.url == root.appendingPathComponent("games/box.json"))
        #expect(store.load() == nil)

        store.save(Sample(name: "a", count: 1))
        #expect(store.load() == Sample(name: "a", count: 1))
        store.save(Sample(name: "b", count: 2))
        #expect(JSONStore<Sample>(namespace: "games", name: "box", root: root).load() == Sample(name: "b", count: 2))
        // Sorted keys keep the files diffable.
        let text = try String(contentsOf: store.url, encoding: .utf8)
        #expect(text == #"{"count":2,"name":"b"}"#)
    }

    @Test func anUnreadableFileIsMovedAside() throws {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = JSONStore<Sample>(namespace: "games", name: "box", root: root)
        let folder = store.url.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        func setAside() throws -> [String] {
            try FileManager.default.contentsOfDirectory(atPath: folder.path).filter { $0.hasPrefix("box.unreadable-") }.sorted()
        }

        try Data("not json".utf8).write(to: store.url)
        #expect(store.load() == nil)
        #expect(!FileManager.default.fileExists(atPath: store.url.path))
        let first = try setAside()
        #expect(first.count == 1)
        #expect(try String(contentsOf: folder.appendingPathComponent(first[0]), encoding: .utf8) == "not json")

        // A second bad file is kept beside the first; it used to replace it, losing the only copy.
        try Data(#"{"name":"x"}"#.utf8).write(to: store.url)
        #expect(store.load() == nil)
        let both = try setAside()
        #expect(both.count == 2)
        let texts = try Set(both.map { try String(contentsOf: folder.appendingPathComponent($0), encoding: .utf8) })
        #expect(texts == ["not json", #"{"name":"x"}"#])

        // Saving again starts clean.
        store.save(Sample(name: "fresh", count: 0))
        #expect(store.load() == Sample(name: "fresh", count: 0))
    }
}

@MainActor
@Suite struct ProfileStoreTests {
    @Test func startersAreUnlocked() {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let profile = ProfileStore(root: root)
        #expect(Set(profile.stickers.keys) == StickerCatalog.starters)
        #expect(Set(profile.unlockedStickers.map(\.id)) == StickerCatalog.starters)
        #expect(profile.look == .default)
        #expect(profile.titles.isEmpty)
        #expect(profile.unseen.isEmpty, "Starters are not news")
    }

    @Test func unlockReturnsOnlyNewStickers() {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let profile = ProfileStore(root: root)
        let fresh = profile.unlock(stickers: ["solver", "pencil", "no-such-sticker", "solver"])
        #expect(fresh.map(\.id) == ["solver"])
        #expect(profile.hasSticker("solver"))
        #expect(!profile.hasSticker("no-such-sticker"))
        #expect(profile.unseen == ["solver"])
        #expect(profile.unlock(stickers: ["solver"]).isEmpty)

        profile.unlock(stickers: [], titles: ["purist", "no-such-title"])
        #expect(Set(profile.titles.keys) == ["purist"])
        #expect(profile.unlockedTitles.map(\.id) == ["purist"])

        profile.markSeen()
        #expect(profile.unseen.isEmpty)
    }

    @Test func updateIgnoresLockedStickersAndTitles() {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let profile = ProfileStore(root: root)
        profile.update {
            $0.avatarSticker = "solver"
            $0.title = "purist"
            $0.avatarColor = .mint
        }
        #expect(profile.look.avatarSticker == "pencil")
        #expect(profile.look.title == nil)
        #expect(profile.look.avatarColor == .mint, "The unlocked part of a change still applies")

        profile.unlock(stickers: ["solver"], titles: ["purist"])
        profile.update {
            $0.avatarSticker = "solver"
            $0.title = "purist"
        }
        #expect(profile.look.avatarSticker == "solver")
        #expect(profile.look.title == "purist")
    }

    @Test func showcaseKeepsThreeUnlockedStickersOnce() {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let profile = ProfileStore(root: root)
        profile.update { $0.showcase = ["grid", "grid", "solver", "spark", "grid", "pencil", "spark"] }
        #expect(profile.look.showcase == ["grid", "spark", "pencil"])
        profile.unlock(stickers: ["solver"])
        profile.update { $0.showcase = ["solver", "grid", "spark", "pencil"] }
        #expect(profile.look.showcase == ["solver", "grid", "spark"])
    }

    @Test func adoptFiltersARemoteLookTheSameWay() {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let profile = ProfileStore(root: root)
        profile.adopt(ProfileLook(avatarSticker: "crown", avatarColor: .iris, title: "deep", showcase: ["crown", "spark"]))
        #expect(profile.look == ProfileLook(avatarSticker: "pencil", avatarColor: .iris, title: nil, showcase: ["spark"]))
    }

    @Test func persistsAcrossInstances() {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let first = ProfileStore(root: root)
        first.unlock(stickers: ["solver", "owl"], titles: ["owl"])
        first.update {
            $0.avatarSticker = "owl"
            $0.avatarColor = .rose
            $0.title = "owl"
            $0.showcase = ["solver", "grid"]
        }

        let second = ProfileStore(root: root)
        #expect(second.look == first.look)
        #expect(Set(second.stickers.keys) == StickerCatalog.starters.union(["solver", "owl"]))
        #expect(Set(second.titles.keys) == ["owl"])
        #expect(second.unseen == ["solver", "owl"])
        #expect(second.stickers["solver"] == first.stickers["solver"])
    }

    @Test func frameBannerBioAndLocalAvatarPersist() {
        let root = temporaryRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = ProfileStore(root: root)
        store.update {
            $0.avatarColor = .amber
            $0.avatarFrame = .holo
            $0.banner = .aurora
            $0.bio = "  No hints,\n  ever.  "
        }
        let sample = Data([0xFF, 0xD8, 0xFF, 0xD9])
        store.saveLocalAvatar(sample)

        let reloaded = ProfileStore(root: root)
        #expect(reloaded.look.avatarColor == .amber)
        #expect(reloaded.look.avatarFrame == .holo)
        #expect(reloaded.look.banner == .aurora)
        #expect(reloaded.look.bio == "No hints,   ever.")
        #expect(reloaded.localAvatarData == sample)

        reloaded.saveLocalAvatar(nil)
        #expect(ProfileStore(root: root).localAvatarData == nil)
    }
}

/// A file that will not decode in full must not take the player's history with it.
@Suite struct LossyStorageTests {
    struct Item: Codable, Equatable { var name: String; var score: Int }

    private func store() -> (JSONStore<[Item]>, URL) {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-lossy-\(UUID())")
        let store = JSONStore<[Item]>(namespace: "t", name: "items", root: root)
        return (store, store.url.deletingLastPathComponent())
    }

    @Test func oneBadElementCostsOnlyThatElement() throws {
        let (store, folder) = store()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try Data(#"[{"name":"a","score":1},{"name":"b","score":"oops"},{"name":"c","score":3}]"#.utf8).write(to: store.url)
        #expect(store.loadLossy() == [Item(name: "a", score: 1), Item(name: "c", score: 3)])
        let copies = try FileManager.default.contentsOfDirectory(atPath: folder.path).filter { $0.contains("unreadable") }
        #expect(copies.count == 1, "The original is kept for inspection")
    }

    @Test func aReadableFileIsLeftAlone() throws {
        let (store, folder) = store()
        store.save([Item(name: "a", score: 1)])
        #expect(store.loadLossy() == [Item(name: "a", score: 1)])
        #expect(try FileManager.default.contentsOfDirectory(atPath: folder.path) == ["items.json"])
    }

    @Test func secondFailureKeepsTheFirstCopy() throws {
        let (store, folder) = store()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try Data("not json".utf8).write(to: store.url)
        #expect(store.load() == nil)
        try Data("still not json".utf8).write(to: store.url)
        #expect(store.load() == nil)
        let copies = try FileManager.default.contentsOfDirectory(atPath: folder.path).filter { $0.contains("unreadable") }
        #expect(copies.count == 2, "Same-second failures get distinct names")
    }
}
