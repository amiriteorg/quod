package app.quod.online

import app.quod.game.Day
import app.quod.game.QuodClock
import app.quod.game.QuodStorage
import app.quod.game.listStore
import kotlinx.coroutines.CancellationException

/**
 * Daily scores that could not be sent yet (offline, a transient error, or solved as a guest), kept
 * in `online/pending-scores.json` and retried once signed in and online. Port of `PendingScoreQueue.swift`.
 * Call it from the main thread.
 */
class PendingScoreQueue(storage: QuodStorage, clock: QuodClock = QuodClock.system) {
    private val file = listStore(storage, "online", "pending-scores", ScoreSubmission.serializer(), clock)

    var items: List<ScoreSubmission> = file.load() ?: emptyList()
        private set

    /** Add or replace a pending score for `(date, difficulty)`, keeping the better attempt. */
    fun enqueue(score: ScoreSubmission) {
        val index = items.indexOfFirst { it.date == score.date && it.difficulty == score.difficulty }
        if (index >= 0) {
            if (isBetter(score, items[index])) {
                items = items.toMutableList().also { it[index] = score }
                save()
            }
            return
        }
        items = items + score
        save()
    }

    fun remove(date: String, difficulty: String) {
        val before = items.size
        items = items.filterNot { it.date == date && it.difficulty == difficulty }
        if (items.size != before) save()
    }

    /** Drop entries older than [maxAgeDays] before [today] so old unranked scores don't linger forever. */
    fun prune(today: Day, maxAgeDays: Int = 2) {
        val cutoff = today.adding(-maxAgeDays)
        val before = items.size
        items = items.filterNot { entry ->
            val day = Day.parse(entry.date) ?: return@filterNot true
            day < cutoff
        }
        if (items.size != before) save()
    }

    /** Attempt to upload all queued scores. Returns how many succeeded. */
    suspend fun flush(account: Account, today: Day): Int {
        prune(today)
        if (!account.isSignedIn || items.isEmpty()) return 0
        val settled = ArrayList<ScoreSubmission>()
        var submitted = 0
        for (entry in items.toList()) {
            try {
                account.submit(entry)
                submitted += 1
                settled.add(entry)
            } catch (e: APIError) {
                // Server permanently rejected this submission; don't retry forever.
                if (e.code in PERMANENT_ERRORS) settled.add(entry)
                // Offline, unauthorized, rate-limited, or server 5xx: keep for retry.
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep for retry.
            }
        }
        // Remove only what this flush settled. A score queued or improved while it was awaiting the
        // network stays; replacing the list wholesale would lose it.
        items = items.filterNot { it in settled }
        save()
        return submitted
    }

    private fun isBetter(candidate: ScoreSubmission, existing: ScoreSubmission): Boolean {
        if (candidate.hints != existing.hints) return candidate.hints < existing.hints
        if (candidate.seconds != existing.seconds) return candidate.seconds < existing.seconds
        return candidate.mistakes < existing.mistakes
    }

    private fun save() {
        file.save(items)
    }

    companion object {
        /** Codes for a score the server will never take. */
        val PERMANENT_ERRORS = setOf("invalid_solution", "implausible_time", "bad_request", "future_date")
    }
}
