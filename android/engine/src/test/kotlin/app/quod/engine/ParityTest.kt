package app.quod.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Exact parity with the server's TypeScript engine, which `server/test/engine.test.ts` holds to the
 * iOS app's Swift engine. The fixtures come from `android/engine/fixtures/make-fixtures.ts`;
 * regenerate them with `bun run android/engine/fixtures/make-fixtures.ts` from the repository root.
 */
internal object Fixtures {
    fun entries(name: String): List<JsonObject> {
        val text = requireNotNull(Fixtures::class.java.getResource("/fixtures/$name")) { "Missing fixture $name" }.readText()
        return Json.parseToJsonElement(text).jsonObject.getValue("entries").jsonArray.map { it.jsonObject }
    }
}

private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content
private fun JsonObject.stringOrNull(key: String): String? = get(key)?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
private fun JsonElement.ints(): List<Int> = jsonArray.map { it.jsonPrimitive.int }

/** Collects every mismatch, so one run shows all of them rather than the first. */
private class Mismatches {
    private val found = ArrayList<String>()
    fun check(label: String, expected: Any?, actual: Any?) {
        if (expected != actual) found.add("$label: expected <$expected> but was <$actual>")
    }
    fun assertNone(what: String) {
        if (found.isNotEmpty()) fail("${found.size} $what mismatches:\n" + found.take(25).joinToString("\n"))
    }
}

class SeededRandomParityTest {
    @Test fun hashesValuesAndShufflesMatchTheServerForSeedStrings() {
        val entries = Fixtures.entries("rng-seeds.json")
        assertTrue(entries.size >= 9)
        val m = Mismatches()
        for (entry in entries) {
            val seed = entry.string("seed")
            m.check("fnv1a('$seed')", entry.getValue("hash").jsonPrimitive.long.toUInt(), SeededRandom.fnv1a(seed))
            val rng = SeededRandom(seed)
            val values = entry.getValue("values").jsonArray.map { it.jsonPrimitive.double }
            val raw = entry.getValue("raw").jsonArray.map { it.jsonPrimitive.long }
            assertEquals(64, values.size)
            for ((i, expected) in values.withIndex()) {
                val actual = rng.next()
                m.check("'$seed' value $i", expected, actual)
                m.check("'$seed' raw $i", raw[i], (actual * 4_294_967_296.0).toLong())
            }
            val shuffler = SeededRandom(seed)
            val shuffles = entry.getValue("shuffles").jsonArray.map { it.ints() }
            m.check("'$seed' shuffle 0...9", shuffles[0], shuffler.shuffled((0..9).toList()))
            m.check("'$seed' shuffle 0...2 (1)", shuffles[1], shuffler.shuffled(listOf(0, 1, 2)))
            m.check("'$seed' shuffle 0...2 (2)", shuffles[2], shuffler.shuffled(listOf(0, 1, 2)))
        }
        m.assertNone("random stream")
    }

    @Test fun valuesMatchTheServerForRawStates() {
        val entries = Fixtures.entries("rng-states.json")
        assertTrue(entries.size >= 6)
        val m = Mismatches()
        for (entry in entries) {
            val state = entry.getValue("state").jsonPrimitive.long
            val rng = SeededRandom(state.toUInt())
            for ((i, element) in entry.getValue("values").jsonArray.withIndex()) {
                m.check("state $state value $i", element.jsonPrimitive.double, rng.next())
            }
        }
        m.assertNone("random state")
    }
}

class GeneratorParityTest {
    /**
     * The TS proof step, `rank:cells[:cell=digit]`, written from a Kotlin step. For X-Wing and
     * Swordfish the TS step lists only the cells it clears, so the pattern cells are dropped.
     */
    private fun code(step: Step): String {
        val cells = when (step.technique) {
            Technique.XWing, Technique.Swordfish -> step.cells.drop(step.patternCells.size)
            else -> step.cells
        }
        val head = "${step.technique.rank}:${cells.joinToString(".")}"
        val placement = step.placement ?: return head
        return "$head:${placement.cell}=${placement.digit}"
    }

    private fun checkPuzzles(fixture: String, m: Mismatches): Int {
        val entries = Fixtures.entries(fixture)
        for (entry in entries) {
            val seed = entry.string("seed")
            val difficulty = requireNotNull(Difficulty.of(entry.string("difficulty")))
            val label = "$fixture '$seed' ($difficulty)"
            val puzzle = Generator.generate(seed, difficulty)
            m.check("$label puzzle", entry.string("puzzle"), Board.string(puzzle.givens))
            m.check("$label solution", entry.string("solution"), Board.string(puzzle.solution))
            m.check("$label clues", entry.getValue("clues").jsonPrimitive.int, puzzle.clueCount)
            m.check("$label hardest", entry.stringOrNull("hardest"), puzzle.hardest?.rawValue)
            m.check("$label seed", seed, puzzle.seed)

            val grade = Grader.grade(puzzle.givens)
            val expected = entry.getValue("grade").jsonObject
            m.check("$label grade.solved", expected.getValue("solved").jsonPrimitive.boolean, grade.solved)
            m.check("$label grade.difficulty", expected.stringOrNull("difficulty"), grade.difficulty?.rawValue)
            m.check("$label grade.hardest", expected.stringOrNull("hardest"), grade.hardest?.rawValue)
            m.check("$label grade.values", expected.stringOrNull("values"), grade.values?.let(Board::string))

            val (steps, solved) = Grader.proof(puzzle.givens)
            m.check("$label proof solved", entry.getValue("proofSolved").jsonPrimitive.boolean, solved)
            val expectedSteps = entry.getValue("proof").jsonArray.map { it.jsonPrimitive.content }
            m.check("$label proof", expectedSteps, steps.map(::code))
            // The placements replay to the solution, and every step explains itself.
            val board = puzzle.givens.toMutableList()
            for (step in steps) {
                step.placement?.let { board[it.cell] = it.digit }
                if (step.text.isEmpty()) m.check("$label step text", "non-empty", step.text)
            }
            m.check("$label proof replay", puzzle.solution, board)
        }
        return entries.size
    }

    /** At least 60 consecutive days of dailies at every level, as the server generates them. */
    @Test fun everyDailyMatchesTheServer() {
        val m = Mismatches()
        val count = checkPuzzles("dailies.json", m)
        m.assertNone("daily")
        val days = Fixtures.entries("dailies.json").map { it.string("date") }.distinct()
        assertTrue("Fixtures cover ${days.size} days", days.size >= 60)
        assertEquals(days.size * 3, count)
        // Consecutive: each date is the day after the one before it.
        val dates = days.map { java.time.LocalDate.parse(it) }
        for (i in 1 until dates.size) assertEquals(dates[i - 1].plusDays(1), dates[i])
    }

    @Test fun practicePuzzlesMatchTheServer() {
        val m = Mismatches()
        val count = checkPuzzles("practice.json", m)
        m.assertNone("practice")
        assertEquals(30, count)
    }

    @Test fun theDailySeedsFollowTheServerAndTheApp() {
        // Medium is bare (the original web build's seed); easy and hard are suffixed.
        for (entry in Fixtures.entries("dailies.json")) {
            val date = entry.string("date")
            val difficulty = entry.string("difficulty")
            val expected = if (difficulty == "medium") "daily:$date" else "daily:$date:$difficulty"
            assertEquals(expected, entry.string("seed"))
        }
    }
}
