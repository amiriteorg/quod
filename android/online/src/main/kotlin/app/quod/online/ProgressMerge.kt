package app.quod.online

import app.quod.engine.Difficulty
import app.quod.game.Appearance
import app.quod.game.BoardStyle
import app.quod.game.Day
import app.quod.game.PuzzleKind
import app.quod.game.PuzzleSeed
import app.quod.game.ReferenceDateSerializer
import app.quod.game.SavedGame
import app.quod.game.SolveRecord
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.Instant

/**
 * What this device knows about syncing with an account, kept in its own small file
 * (`sudoku/sync.json`) beside the games and records it describes. Port of `SyncLedger`.
 *
 * Mutable, as the engine updates it in place; [ProgressMerge.apply] works on a [deepCopy].
 * Every field but the account may be missing from the file, as in one written by an earlier version.
 */
@Serializable
data class SyncLedger(
    /** The account these stamps belong to. Null until the device first syncs. */
    var account: String? = null,
    /** Sent as `since` on the next pull. Null until the first pull for [account] succeeds. */
    var cursor: Long? = null,
    /**
     * Per game: the server stamp of the latest copy (or tombstone) this device sent or received.
     * Each upload names it as its `base`, so it never lands over a copy this device has not seen.
     */
    var synced: MutableMap<String, Long> = LinkedHashMap(),
    /** Per game: the board of that copy, the common ancestor when both devices have moved since. */
    var boards: MutableMap<String, SyncedBoard> = LinkedHashMap(),
    /** Games changed here since they were last synced. */
    var dirty: MutableSet<String> = LinkedHashSet(),
    /** Games finished or abandoned here whose tombstone has not reached the server, and when. */
    var removed: MutableMap<String, @Contextual Instant> = LinkedHashMap(),
    /** Solves the server has not got yet. */
    var unsent: MutableSet<String> = LinkedHashSet(),
) {
    fun deepCopy(): SyncLedger = SyncLedger(
        account, cursor, LinkedHashMap(synced), LinkedHashMap(boards), LinkedHashSet(dirty), LinkedHashMap(removed), LinkedHashSet(unsent),
    )
}

/** The digits and notes of a game: what a three-way merge compares cell by cell. */
@Serializable
data class SyncedBoard(val values: List<Int>, val notes: List<Int>) {
    constructor(game: SavedGame) : this(game.values, game.notes)
}

/** The kind and level of a puzzle id, or null unless `id(kind, difficulty)` gives back exactly it. */
fun PuzzleSeed.parse(id: String): Pair<PuzzleKind, Difficulty>? {
    val parts = id.split(":")
    if (parts.size != 3) return null
    val parsed: Pair<PuzzleKind, Difficulty> = when (parts[0]) {
        "daily" -> Day.parse(parts[1])?.takeIf { it.isOnTheCalendar }?.let { day ->
            Difficulty.of(parts[2])?.let { PuzzleKind.Daily(day) to it }
        }
        "practice" -> Difficulty.of(parts[1])?.let { level ->
            parts[2].toIntOrNull()?.takeIf { it >= 1 }?.let { PuzzleKind.Practice(it) to level }
        }
        else -> null
    } ?: return null
    return if (id(parsed.first, parsed.second) == id) parsed else null
}

/** A date that exists: `Day.parse("2026-13-02")` parses, but no calendar has that day. */
private val Day.isOnTheCalendar: Boolean
    get() = month in 1..12 && runCatching { Day.of(toLocalDate()) == this }.getOrDefault(false)

/** Milliseconds since 1970, as the sync API counts time: Swift's `Date.syncMilliseconds`, double arithmetic and all. */
val Instant.syncMilliseconds: Long
    get() {
        val millis = (ReferenceDateSerializer.toSeconds(this) + REFERENCE_DATE_1970) * 1000.0
        return if (millis < 0) -Math.round(-millis) else Math.round(millis)
    }

/** The instant of a sync stamp or `finishedAt` (Swift's `Date(syncMilliseconds:)`). */
fun instantOfSyncMilliseconds(ms: Long): Instant = Instant.ofEpochMilli(ms)

private const val REFERENCE_DATE_1970 = 978_307_200.0

/** The record as the sync API carries it. */
val SolveRecord.syncRecord: SyncRecord
    get() = SyncRecord(
        id = id, seconds = seconds, mistakes = mistakes, hints = hints, usedNotes = usedNotes,
        solvedOn = solvedOn.key, finishedAt = finishedAt.syncMilliseconds,
        style = style.rawValue, appearance = appearance.rawValue,
    )

/**
 * A record from the server, or null when its id or day does not parse (Swift's `SolveRecord.init?(_:)`).
 * A look this version does not know falls back to the default one.
 */
val SyncRecord.solveRecord: SolveRecord?
    get() {
        val (kind, difficulty) = PuzzleSeed.parse(id) ?: return null
        val day = Day.parse(solvedOn) ?: return null
        if (!seconds.isFinite() || seconds < 0) return null
        return SolveRecord(
            id = id, kind = kind, difficulty = difficulty, seconds = seconds,
            mistakes = maxOf(0, mistakes), hints = maxOf(0, hints), usedNotes = usedNotes,
            solvedOn = day, finishedAt = instantOfSyncMilliseconds(finishedAt),
            style = BoardStyle.of(style) ?: BoardStyle.Clean,
            appearance = Appearance.of(appearance) ?: Appearance.System,
        )
    }

/** The copy another device receives: no undo history or solve log, which stay where they were made. */
val SavedGame.syncCopy: SavedGame get() = copy(history = emptyList(), log = null)

/** Safe to put in play: 81 cells everywhere the board reads. */
val SavedGame.isWellFormed: Boolean
    get() = listOf(givens.size, solution.size, values.size, notes.size).all { it == 81 } &&
        (autoNotesHidden?.size ?: 81) == 81 &&
        PuzzleSeed.parse(id)?.let { it.first == kind && it.second == difficulty } == true

/**
 * How the server's changes fold into this device's games and solves. Pure, so every rule has a test.
 * Port of `ProgressMerge.swift`.
 *
 * - **Solves:** union by id; for one puzzle the earliest `finishedAt` wins, the first solve, as
 *   `SudokuStore.finish` keeps it on a replay. Compared in whole milliseconds, the API's unit.
 * - **Games:** a remote copy no newer than the one this device last synced leaves the local one
 *   alone. A newer one is merged cell by cell against the board both last shared (an empty
 *   board if this device never synced the game): a cell changed on one side only takes that
 *   side's digit and notes; one changed on both takes the open board's, or else the board
 *   further along (the remote one on a tie). The clock, mistakes and hints take the larger of
 *   the two. A moved clock alone never outweighs moves made elsewhere. The merge rebases on the
 *   remote stamp, and goes up only if its board differs from the remote one.
 * - **Tombstones** remove the local game, unless it has unsynced changes made after the server
 *   stamped the tombstone (by this device's clock); then the local copy stays and is pushed.
 * - **Finished elsewhere:** a game whose puzzle gains a solve in the merge is dropped, and a
 *   live server copy of a solved puzzle gets a tombstone. A game whose puzzle was already solved
 *   here is a replay: it stays on this device and is never synced.
 * - **Open games** (a live play screen) are never yanked: they are not dropped, nothing on them
 *   is lost, and a play screen takes a merged board only when the merge brought in a change.
 * - **Full answers** (first sync, or a cursor the server could not vouch for) list everything
 *   the server has, so anything here it lacks is uploaded: games marked dirty, solves unsent.
 */
object ProgressMerge {
    data class Local(
        val games: Map<String, SavedGame>,
        val records: List<SolveRecord>,
        val ledger: SyncLedger,
        /** Games with a live play screen. */
        val open: Set<String> = emptySet(),
    )

    class Outcome internal constructor(games: Map<String, SavedGame>, records: List<SolveRecord>, val ledger: SyncLedger) {
        private val gameMap = LinkedHashMap(games)
        private val recordList = ArrayList(records)
        private val adoptedList = ArrayList<String>()

        val games: Map<String, SavedGame> get() = gameMap
        val records: List<SolveRecord> get() = recordList
        /** Open games whose play screen should take the newer remote copy now in [games]. */
        val adopted: List<String> get() = adoptedList
        var gamesChanged = false
            internal set
        var recordsChanged = false
            internal set

        internal fun gamesMut() = gameMap
        internal fun recordsMut() = recordList
        internal fun adoptedMut() = adoptedList
    }

    /** [now] dates the tombstones this merge decides to send. */
    fun apply(page: SyncPage<SavedGame>, local: Local, now: Instant = Instant.now()): Outcome {
        val out = Outcome(local.games, local.records, local.ledger.deepCopy())
        val solvedBefore = local.records.map { it.id }.toSet()
        mergeRecords(page, out)
        val solved = out.records.map { it.id }.toSet()
        val newlySolved = solved - solvedBefore

        val seen = HashSet<String>()
        for (remote in page.games) {
            seen.add(remote.id)
            val state = remote.state
            if (remote.id in solved) {
                finishedElsewhere(remote, newly = remote.id in newlySolved, open = local.open, out = out, now = now)
            } else if (remote.deleted) {
                applyTombstone(remote, local.open, out)
            } else if (state != null && state.id == remote.id && state.isWellFormed) {
                applyCopy(state.syncCopy, remote.updatedAt, local.open, out)
            } else if (remote.updatedAt > (out.ledger.synced[remote.id] ?: Long.MIN_VALUE)) {
                // An unreadable copy (from a newer version, say) leaves the local one as it is, and
                // stays on the server: this device does not push over a copy it cannot merge.
                out.ledger.dirty.remove(remote.id)
            }
        }

        // Solved elsewhere, with no word on the game itself in this page.
        for (id in newlySolved) {
            if (id in seen || out.games[id] == null || id in local.open) continue
            if (out.ledger.synced[id] != null) out.ledger.removed[id] = out.ledger.removed[id] ?: now
            drop(id, out)
        }

        if (page.full) {
            val held = page.records.map { it.id }.toSet()
            out.ledger.unsent.addAll(solved - held)
            out.ledger.dirty.addAll(out.games.keys.filter { it !in seen })
        }
        // Replays stay here; tombstones for games that came back to life are moot.
        out.ledger.dirty.removeAll(solved)
        out.ledger.dirty.retainAll(out.games.keys)
        out.ledger.cursor = page.cursor
        return out
    }

    private fun mergeRecords(page: SyncPage<SavedGame>, out: Outcome) {
        val records = out.recordsMut()
        val index = HashMap<String, Int>()
        records.forEachIndexed { at, record -> index.putIfAbsent(record.id, at) }
        for (remote in page.records.mapNotNull { it.solveRecord }) {
            val at = index[remote.id]
            if (at == null) {
                index[remote.id] = records.size
                records.add(remote)
                out.ledger.unsent.remove(remote.id)
                out.recordsChanged = true
                continue
            }
            val mine = records[at].finishedAt.syncMilliseconds
            val theirs = remote.finishedAt.syncMilliseconds
            if (theirs < mine) {
                records[at] = remote
                out.ledger.unsent.remove(remote.id)
                out.recordsChanged = true
            } else if (theirs > mine) {
                // Ours came first: the server keeps the earliest, so send it.
                out.ledger.unsent.add(remote.id)
            }
        }
        if (out.recordsChanged) records.sortBy { it.finishedAt }
    }

    private fun finishedElsewhere(remote: SyncGame<SavedGame>, newly: Boolean, open: Set<String>, out: Outcome, now: Instant) {
        val id = remote.id
        if (remote.deleted) {
            out.ledger.removed.remove(id)
        } else {
            // A live copy of a solved puzzle on the server is stale: tombstone it.
            out.ledger.removed[id] = out.ledger.removed[id] ?: now
        }
        if (newly && out.games[id] != null && id !in open) drop(id, out)
    }

    private fun applyTombstone(remote: SyncGame<SavedGame>, open: Set<String>, out: Outcome) {
        val id = remote.id
        out.ledger.removed.remove(id)
        // The tombstone is the server's copy now: a later upload of this game names it.
        out.ledger.synced[id] = remote.updatedAt
        out.ledger.boards.remove(id)
        val local = out.games[id] ?: return
        val changedSince = id in out.ledger.dirty && local.updatedAt.isAfter(instantOfSyncMilliseconds(remote.updatedAt))
        if (id in open || changedSince) {
            // Kept, and pushed when it next changes (or now, if it already has).
            return
        }
        drop(id, out)
    }

    private fun applyCopy(remote: SavedGame, stamp: Long, open: Set<String>, out: Outcome) {
        val id = remote.id
        val known = out.ledger.synced[id] ?: Long.MIN_VALUE
        if (stamp <= known) return
        // The board both devices last shared, read before this copy becomes the shared one.
        val shared = out.ledger.boards[id]
        out.ledger.synced[id] = stamp
        out.ledger.boards[id] = SyncedBoard(remote)
        out.gamesChanged = true
        val local = out.games[id]
        if (out.ledger.removed[id] != null || local == null || !local.isWellFormed) {
            // New here, or finished or abandoned here and changed elsewhere since (or unreadable
            // here): the remote copy.
            out.ledger.removed.remove(id)
            out.gamesMut()[id] = remote
            out.ledger.dirty.remove(id)
            return
        }
        val merged = merge(local, remote, shared, preferLocal = id in open || filled(local) > filled(remote))
        out.gamesMut()[id] = merged
        if (SyncedBoard(merged) == SyncedBoard(remote)) out.ledger.dirty.remove(id) else out.ledger.dirty.add(id)
        if (id in open && SyncedBoard(merged) != SyncedBoard(local)) out.adoptedMut().add(id)
    }

    private fun filled(game: SavedGame): Int = game.values.indices.count { game.givens[it] == 0 && game.values[it] != 0 }

    /** Three-way merge of two copies of one game against the board they last shared. */
    internal fun merge(local: SavedGame, remote: SavedGame, shared: SyncedBoard?, preferLocal: Boolean): SavedGame {
        val base = shared?.takeIf { it.values.size == 81 && it.notes.size == 81 } ?: SyncedBoard(List(81) { 0 }, List(81) { 0 })
        fun <T> pick(mine: T, theirs: T, ancestor: T): T = when {
            mine == theirs -> mine
            mine == ancestor -> theirs
            theirs == ancestor -> mine
            else -> if (preferLocal) mine else theirs
        }
        val start = if (preferLocal) local else remote
        val values = start.values.toMutableList()
        val notes = start.notes.toMutableList()
        for (cell in 0 until 81) {
            // A digit and its notes travel together: a cell is one change.
            val chosen = pick(
                Cell(local.values[cell], local.notes[cell]),
                Cell(remote.values[cell], remote.notes[cell]),
                Cell(base.values[cell], base.notes[cell]),
            )
            values[cell] = chosen.value
            notes[cell] = chosen.notes
        }
        val merged = start.copy(
            values = values,
            notes = notes,
            elapsed = maxOf(local.elapsed, remote.elapsed),
            mistakes = maxOf(local.mistakes, remote.mistakes),
            hintsUsed = maxOf(local.hintsUsed, remote.hintsUsed),
            usedNotes = local.usedNotes || remote.usedNotes,
            selected = local.selected,
            updatedAt = maxOf(local.updatedAt, remote.updatedAt),
            log = local.log,
        )
        // The undo stack is this device's own, and still true only if its board did not change.
        return merged.copy(history = if (SyncedBoard(merged) == SyncedBoard(local)) local.history else emptyList())
    }

    private data class Cell(val value: Int, val notes: Int)

    private fun drop(id: String, out: Outcome) {
        out.gamesMut().remove(id)
        out.ledger.dirty.remove(id)
        out.ledger.boards.remove(id)
        out.gamesChanged = true
    }
}
