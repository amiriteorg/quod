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
        let aside = root.appendingPathComponent("games/box.unreadable.json")
        try FileManager.default.createDirectory(at: store.url.deletingLastPathComponent(), withIntermediateDirectories: true)

        try Data("not json".utf8).write(to: store.url)
        #expect(store.load() == nil)
        #expect(!FileManager.default.fileExists(atPath: store.url.path))
        #expect(try String(contentsOf: aside, encoding: .utf8) == "not json")

        // A second bad file replaces the first one set aside.
        try Data(#"{"name":"x"}"#.utf8).write(to: store.url)
        #expect(store.load() == nil)
        #expect(try String(contentsOf: aside, encoding: .utf8) == #"{"name":"x"}"#)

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
