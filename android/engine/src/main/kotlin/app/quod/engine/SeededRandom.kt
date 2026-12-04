package app.quod.engine

/**
 * A deterministic random stream so a date string always yields the same puzzle on every device.
 *
 * FNV-1a seeding and mulberry32 output match the iOS app (`SeededRandom.swift`) and the server
 * (`server/src/engine/rng.ts`) bit for bit, which keeps daily puzzles identical everywhere.
 * Arithmetic runs on a 32-bit `Int`, whose wrapping multiply and `ushr` give the same bits as
 * Swift's `UInt32` `&*` and `>>`.
 */
class SeededRandom(state: UInt) {
    private var state: Int = state.toInt()

    constructor(seed: String) : this(fnv1a(seed))

    /** A value in [0, 1). */
    fun next(): Double {
        state += 0x6D2B79F5
        var t = (state xor (state ushr 15)) * (1 or state)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        val out = t xor (t ushr 14)
        return (out.toLong() and 0xFFFF_FFFFL).toDouble() / 4_294_967_296.0
    }

    fun <T> shuffle(items: MutableList<T>) {
        if (items.size <= 1) return
        for (i in items.size - 1 downTo 1) {
            val j = (next() * (i + 1)).toInt()
            val swap = items[i]
            items[i] = items[j]
            items[j] = swap
        }
    }

    fun <T> shuffled(items: List<T>): List<T> {
        val copy = items.toMutableList()
        shuffle(copy)
        return copy
    }

    companion object {
        /** FNV-1a over UTF-16 code units, unsigned 32-bit. */
        fun fnv1a(value: String): UInt {
            var hash = 2_166_136_261u.toInt()
            for (unit in value) {
                hash = hash xor unit.code
                hash *= 16_777_619
            }
            return hash.toUInt()
        }
    }
}
