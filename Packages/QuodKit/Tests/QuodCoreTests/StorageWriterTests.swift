import Foundation
import Testing
@testable import QuodCore

@Suite struct StorageWriterTests {
    @Test func aValueSavedSoonIsThereToRead() {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("soon-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: root) }
        let store = JSONStore<[Int]>(namespace: "test", name: "numbers", root: root)
        for n in 1...50 { store.saveSoon(Array(0..<n)) }
        #expect(store.load() == Array(0..<50), "The last write wins, and a read waits for it")
        store.saveSoon([1])
        store.save([2])
        #expect(store.load() == [2], "Writes land in the order they were asked for")
    }

    @Test func flushingPutsItOnDisk() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("flush-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: root) }
        let store = JSONStore<[Int]>(namespace: "test", name: "numbers", root: root)
        store.saveSoon([7])
        JSONStoreWriter.flush()
        #expect(try JSONDecoder().decode([Int].self, from: Data(contentsOf: store.url)) == [7])
    }
}
