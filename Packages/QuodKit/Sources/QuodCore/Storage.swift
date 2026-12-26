import Foundation

/// A small JSON file per value, under Application Support/Quod/<namespace>/.
///
/// Files on the device only. Syncing a signed-in player's games is the Sudoku store's business
/// (`SudokuStore+Sync.swift`); nothing here talks to a server.
public struct JSONStore<Value: Codable>: Sendable {
    public let url: URL

    /// Every write, in order. Reads wait for the writes before them, so a value is there once saved.
    private var writer: DispatchQueue { JSONStoreWriter.queue }

    public init(namespace: String, name: String, root: URL? = nil) {
        let base = root ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Quod", isDirectory: true)
        url = base.appendingPathComponent(namespace, isDirectory: true).appendingPathComponent("\(name).json")
    }

    private func read() -> Data? {
        writer.sync { try? Data(contentsOf: url) }
    }

    public func load() -> Value? {
        guard let data = read() else { return nil }
        do {
            return try JSONDecoder().decode(Value.self, from: data)
        } catch {
            setAside(moving: true)
            return nil
        }
    }

    /// Keep a file that could not be read in full, rather than losing it to the next save. Each copy
    /// gets its own timestamp, so a second failure never deletes the first. A file that yielded
    /// nothing moves aside; one that was partly read is copied, since the next save replaces it.
    func setAside(moving: Bool) {
        let stamp = ISO8601DateFormatter().string(from: Date()).replacingOccurrences(of: ":", with: "-")
        var aside = url.deletingPathExtension().appendingPathExtension("unreadable-\(stamp).json")
        var n = 2
        while FileManager.default.fileExists(atPath: aside.path) {
            aside = url.deletingPathExtension().appendingPathExtension("unreadable-\(stamp)-\(n).json")
            n += 1
        }
        if moving {
            try? FileManager.default.moveItem(at: url, to: aside)
        } else {
            try? FileManager.default.copyItem(at: url, to: aside)
        }
    }

    /// One element that will not decode (after a downgrade, say) costs that element, not the file.
    public func loadLossy<Element: Codable>() -> [Element]? where Value == [Element] {
        guard let data = read() else { return nil }
        if let whole = try? JSONDecoder().decode(Value.self, from: data) { return whole }
        setAside(moving: false)
        return (try? JSONDecoder().decode([Lossy<Element>].self, from: data))?.compactMap(\.value)
    }

    /// As `loadLossy`, for a dictionary keyed by string.
    public func loadLossy<Element: Codable>() -> [String: Element]? where Value == [String: Element] {
        guard let data = read() else { return nil }
        if let whole = try? JSONDecoder().decode(Value.self, from: data) { return whole }
        setAside(moving: false)
        return (try? JSONDecoder().decode([String: Lossy<Element>].self, from: data))?.compactMapValues(\.value)
    }

    public func save(_ value: Value) {
        writer.sync { write(value) }
    }

    /// As `save`, without making the caller wait for the encoding or the disk: for something saved on
    /// every tap. `JSONStoreWriter.flush()` waits for it, before the app goes to the background.
    public func saveSoon(_ value: Value) where Value: Sendable {
        writer.async { write(value) }
    }

    /// Delete this file and every other in its namespace.
    public func removeFolder() {
        writer.sync { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    }

    private func write(_ value: Value) {
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.sortedKeys]
            try encoder.encode(value).write(to: url, options: [.atomic])
        } catch {
            assertionFailure("Could not save \(url.lastPathComponent): \(error)")
        }
    }
}

public enum JSONStoreWriter {
    static let queue = DispatchQueue(label: "app.quod.storage", qos: .userInitiated)

    /// Returns once everything saved so far is on disk.
    public static func flush() { queue.sync {} }
}

/// Decodes to nil instead of throwing, so one bad element does not fail its whole container.
struct Lossy<Wrapped: Decodable>: Decodable {
    let value: Wrapped?
    init(from decoder: Decoder) throws {
        value = try? Wrapped(from: decoder)
    }
}
