/// A deterministic random stream so a date string always yields the same puzzle on every device.
///
/// FNV-1a seeding and mulberry32 output match the original web build bit for bit,
/// which keeps daily puzzles identical across versions.
public struct SeededRandom: Sendable {
    private var state: UInt32

    public init(seed: String) { state = SeededRandom.fnv1a(seed) }
    public init(state: UInt32) { self.state = state }

    /// FNV-1a over UTF-16 code units, unsigned 32-bit.
    public static func fnv1a(_ value: String) -> UInt32 {
        var hash: UInt32 = 2_166_136_261
        for unit in value.utf16 {
            hash ^= UInt32(unit)
            hash = hash &* 16_777_619
        }
        return hash
    }

    /// A value in [0, 1).
    public mutating func next() -> Double {
        state = state &+ 0x6D2B_79F5
        var t = (state ^ (state >> 15)) &* (1 | state)
        t = (t &+ ((t ^ (t >> 7)) &* (61 | t))) ^ t
        return Double(t ^ (t >> 14)) / 4_294_967_296
    }

    public mutating func shuffle<T>(_ items: inout [T]) {
        guard items.count > 1 else { return }
        for i in stride(from: items.count - 1, to: 0, by: -1) {
            let j = Int(next() * Double(i + 1))
            items.swapAt(i, j)
        }
    }

    public mutating func shuffled<T>(_ items: [T]) -> [T] {
        var copy = items
        shuffle(&copy)
        return copy
    }
}
