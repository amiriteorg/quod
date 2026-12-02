import Foundation

/// A small JSON file per value, under Application Support/Quod/<namespace>/.
///
/// Everything stays on the device. There is no account and no server.
public struct JSONStore<Value: Codable>: Sendable {
    public let url: URL

    public init(namespace: String, name: String, root: URL? = nil) {
        let base = root ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Quod", isDirectory: true)
        url = base.appendingPathComponent(namespace, isDirectory: true).appendingPathComponent("\(name).json")
    }

    public func load() -> Value? {
        guard let data = try? Data(contentsOf: url) else { return nil }
        do {
            return try JSONDecoder().decode(Value.self, from: data)
        } catch {
            // Keep the unreadable file for inspection rather than overwriting it silently.
            let aside = url.deletingPathExtension().appendingPathExtension("unreadable.json")
            try? FileManager.default.removeItem(at: aside)
            try? FileManager.default.moveItem(at: url, to: aside)
            return nil
        }
    }

    public func save(_ value: Value) {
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
