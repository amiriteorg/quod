package app.quod.game

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Wall-clock time and the player's time zone, injected so the game, the store and the tests never
 * read the system clock directly. The iOS app reads `Date()` and `Calendar.current`; everything that
 * did so here takes a [QuodClock].
 *
 * The zone is read each time, so a player who travels gets the new local day on the next read.
 */
interface QuodClock {
    fun now(): Instant
    fun zone(): ZoneId

    companion object {
        /**
         * The device clock and its current default time zone. Times are cut to the microsecond, the
         * finest a saved date keeps (see [ReferenceDateSerializer]), so they read back exactly.
         */
        val system: QuodClock = object : QuodClock {
            override fun now(): Instant = Instant.now().truncatedTo(ChronoUnit.MICROS)
            override fun zone(): ZoneId = ZoneId.systemDefault()
        }
    }
}

/** The player's local calendar day right now. */
fun QuodClock.today(): Day = Day.of(now(), zone())

/** Seconds from [from] to [to], as Swift's `to.timeIntervalSince(from)`. */
internal fun secondsBetween(from: Instant, to: Instant): Double = Duration.between(from, to).toNanos() / 1e9
