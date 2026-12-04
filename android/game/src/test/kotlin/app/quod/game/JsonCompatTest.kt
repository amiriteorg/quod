package app.quod.game

import app.quod.engine.Board
import app.quod.engine.Difficulty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Test
import java.time.Instant

/** The Swift probe's `Rec`, field for field. */
@Serializable
private data class Probe(
    val id: String,
    val kind: PuzzleKind,
    val seconds: Double,
    val elapsed: Double,
    @Contextual val finishedAt: Instant,
    val empty: List<Int>,
    val emptyDict: Map<String, @Contextual Instant>,
    val trophies: Map<String, Int>,
    val bio: String,
    val snap: CellSnapshot,
    val selected: Int? = null,
)

/**
 * The JSON the iOS app's `Codable` writes and reads, held byte for byte: field names, Swift's
 * enum-with-payload form, dates as seconds since 2001 (ISO 8601 in exports), nils left out,
 * sorted keys and Foundation's number and pretty-print layout.
 */
class JsonCompatTest {
    private val givens = requireNotNull(Board.parse("000490300201007000040001500850040000069102750010050064008900010000800406000013000"))
    private val solution = requireNotNull(Board.parse("785496321231587649946321587857649132469132758312758964578964213123875496694213875"))

    /** 786,400,000.25 seconds after 2001-01-01T00:00:00Z, the date in the server's sync test fixture. */
    private val stamp = Instant.ofEpochSecond(978_307_200L + 786_400_000L, 250_000_000)

    private fun array(values: List<Int>) = values.joinToString(",", "[", "]")

    /** A saved game shaped like the server's sync fixture (`server/test/sync.test.ts`), keys sorted as iOS writes them. */
    private val iosGame: String
        get() {
            val values = givens.mapIndexed { i, g -> if (g == 0 && i % 2 == 0) 5 else 0 }
            val notes = givens.indices.map { if (it % 3 == 0) 0x1FF else 0 }
            return """{"autoNotes":false,"completed":false,"difficulty":"easy","elapsed":61.5,"givens":${array(givens)},""" +
                """"hintsUsed":0,"history":[],"id":"daily:2026-12-02:easy","kind":{"daily":{"_0":"2026-12-02"}},"mistakes":1,""" +
                """"notes":${array(notes)},"solution":${array(solution)},"updatedAt":786400000.25,"usedNotes":true,"values":${array(values)}}"""
        }

    @Test fun readsAndRewritesASavedGameFromTheIosApp() {
        val game = SwiftJson.storage.decodeFromString(SavedGame.serializer(), iosGame)
        assertEquals("daily:2026-12-02:easy", game.id)
        assertEquals(PuzzleKind.Daily(Day(2026, 12, 2)), game.kind)
        assertEquals(Difficulty.Easy, game.difficulty)
        assertEquals(61.5, game.elapsed, 0.0)
        assertEquals(stamp, game.updatedAt)
        assertEquals(0x1FF, game.notes[0])
        assertNull(game.autoNotesHidden)
        assertNull(game.autoNotesOverlay)
        assertNull(game.selected)
        // Written back, it is the same text: no nulls, no `.0`, the same key order.
        assertEquals(iosGame, SwiftJson.encode(SwiftJson.storage, SavedGame.serializer(), game))
    }

    @Test fun aGameInPlayWritesEveryFieldTheIosAppDoes() {
        val start = SavedGame(PuzzleKind.Practice(14), app.quod.engine.Puzzle(givens, solution, Difficulty.Hard, null, "x"), updatedAt = stamp)
        val game = start.copy(
            autoNotesHidden = List(81) { if (it == 3) 6 else 0 },
            elapsed = 200.0,
            history = listOf(Move(listOf(CellSnapshot(index = 3, value = 0, notes = 64, autoHidden = 0)))),
            selected = 3,
        )
        val text = SwiftJson.encode(SwiftJson.storage, SavedGame.serializer(), game)
        // The parser keeps the text's key order.
        val keys = kotlinx.serialization.json.Json.parseToJsonElement(text).let { it as kotlinx.serialization.json.JsonObject }.keys.toList()
        assertEquals(
            listOf("autoNotes", "autoNotesHidden", "autoNotesOverlay", "completed", "difficulty", "elapsed", "givens", "hintsUsed",
                "history", "id", "kind", "mistakes", "notes", "selected", "solution", "updatedAt", "usedNotes", "values"),
            keys,
        )
        assertTrue(text.contains(""""kind":{"practice":{"_0":14}}"""))
        assertTrue(text.contains(""""elapsed":200,"""))
        assertTrue(text.contains(""""history":[{"cells":[{"autoHidden":0,"index":3,"notes":64,"value":0}]}]"""))
        assertTrue(text.contains(""""updatedAt":786400000.25"""))
        assertTrue(text.contains(""""autoNotesOverlay":true"""))
        assertFalse(text.contains("null"))
    }

    @Test fun aSolveRecordIsWrittenExactlyAsOnIos() {
        val record = SolveRecord(
            id = "daily:2026-12-02:medium", kind = PuzzleKind.Daily(Day(2026, 12, 2)), difficulty = Difficulty.Medium,
            seconds = 402.0, mistakes = 1, hints = 0, usedNotes = true, solvedOn = Day(2026, 12, 2), finishedAt = stamp,
            style = BoardStyle.Clean, appearance = Appearance.Dark,
        )
        val text = SwiftJson.encode(SwiftJson.storage, SolveRecord.serializer(), record)
        assertEquals(
            """{"appearance":"dark","difficulty":"medium","finishedAt":786400000.25,"hints":0,"id":"daily:2026-12-02:medium",""" +
                """"kind":{"daily":{"_0":"2026-12-02"}},"mistakes":1,"seconds":402,"solvedOn":"2026-12-02","style":"clean","usedNotes":true}""",
            text,
        )
        assertEquals(record, SwiftJson.storage.decodeFromString(SolveRecord.serializer(), text))
    }

    @Test fun nilIsLeftOutAndDatesCountFrom2001() {
        assertEquals("""{"index":3,"notes":64,"value":0}""", SwiftJson.encode(SwiftJson.storage, CellSnapshot.serializer(), CellSnapshot(3, 0, 64)))
        assertEquals("-978307200", SwiftJson.encode(SwiftJson.storage, ReferenceDateSerializer, Instant.EPOCH))
        assertEquals("0", SwiftJson.encode(SwiftJson.storage, ReferenceDateSerializer, Instant.parse("2001-01-01T00:00:00Z")))
        // Sub-second times survive the trip through a Double.
        val precise = Instant.parse("2026-12-04T10:11:12.123456Z")
        assertEquals(precise, ReferenceDateSerializer.fromSeconds(ReferenceDateSerializer.toSeconds(precise)))
    }

    @Test fun storageEscapesSlashesAndExportsDoNot() {
        val look = ProfileLook.default.copy(bio = "1/2 done")
        assertTrue(SwiftJson.encode(SwiftJson.storage, ProfileLook.serializer(), look).contains(""""bio":"1\/2 done""""))
        assertTrue(SwiftJson.encode(SwiftJson.export, ProfileLook.serializer(), look, pretty = true, escapeSlashes = false).contains(""""bio" : "1/2 done""""))
        assertEquals(look, SwiftJson.storage.decodeFromString(ProfileLook.serializer(), SwiftJson.encode(SwiftJson.storage, ProfileLook.serializer(), look)))
    }

    /**
     * The same value encoded by Apple's `JSONEncoder` (Swift 6.4, macOS) in a scratch script: compact with
     * `.sortedKeys`, and pretty with `.prettyPrinted, .sortedKeys, .withoutEscapingSlashes` and `.iso8601`.
     * The expected strings are that script's output, verbatim.
     */
    @Test fun matchesAppleJSONEncoderByteForByte() {
        val probe = Probe(
            id = "daily:2026-12-02:medium", kind = PuzzleKind.Daily(Day(2026, 12, 2)), seconds = 402.0, elapsed = 61.5,
            finishedAt = stamp, empty = emptyList(), emptyDict = emptyMap(),
            trophies = linkedMapOf("streak100" to 1, "streak30" to 2, "first" to 3, "streak7" to 4, "Zeta" to 5, "alpha" to 6, "practice:easy:10" to 7, "practice:easy:9" to 8),
            bio = "1/2 done", snap = CellSnapshot(index = 3, value = 0, notes = 64), selected = null,
        )
        assertEquals(
            """{"bio":"1\/2 done","elapsed":61.5,"empty":[],"emptyDict":{},"finishedAt":786400000.25,"id":"daily:2026-12-02:medium",""" +
                """"kind":{"daily":{"_0":"2026-12-02"}},"seconds":402,"snap":{"index":3,"notes":64,"value":0},""" +
                """"trophies":{"Zeta":5,"alpha":6,"first":3,"practice:easy:10":7,"practice:easy:9":8,"streak100":1,"streak30":2,"streak7":4}}""",
            SwiftJson.encode(SwiftJson.storage, Probe.serializer(), probe),
        )
        val pretty = """
            {
              "bio" : "1/2 done",
              "elapsed" : 61.5,
              "empty" : [

              ],
              "emptyDict" : {

              },
              "finishedAt" : "2025-12-02T20:26:40Z",
              "id" : "daily:2026-12-02:medium",
              "kind" : {
                "daily" : {
                  "_0" : "2026-12-02"
                }
              },
              "seconds" : 402,
              "snap" : {
                "index" : 3,
                "notes" : 64,
                "value" : 0
              },
              "trophies" : {
                "Zeta" : 5,
                "alpha" : 6,
                "first" : 3,
                "practice:easy:10" : 7,
                "practice:easy:9" : 8,
                "streak100" : 1,
                "streak30" : 2,
                "streak7" : 4
              }
            }
        """.trimIndent()
        assertEquals(pretty, SwiftJson.encode(SwiftJson.export, Probe.serializer(), probe, pretty = true, escapeSlashes = false))
        // Dates as Apple writes them: whole seconds bare, microseconds in full.
        assertEquals("[-978307200,200]", SwiftJson.encode(SwiftJson.storage, ListSerializer(ReferenceDateSerializer), listOf(Instant.EPOCH, Instant.parse("2001-01-01T00:03:20Z"))))
        assertEquals("[786400000.123456]", SwiftJson.encode(SwiftJson.storage, ListSerializer(ReferenceDateSerializer), listOf(stamp.minusNanos(250_000_000).plusNanos(123_456_000))))
    }

    @Test fun aProfileFromAnOlderAppFillsItsDefaults() {
        val look = SwiftJson.storage.decodeFromString(ProfileLook.serializer(), """{"avatarSticker":"grid","avatarColor":"ocean","showcase":["grid"]}""")
        assertEquals(ProfileLook(avatarSticker = "grid", avatarColor = Tint.Ocean, showcase = listOf("grid")), look)
        assertEquals(AvatarFrame.None, look.avatarFrame)
        assertEquals(ProfileBanner.Wash, look.banner)
    }

    @Test fun anExportIsPrettyPrintedInFoundationsLayout() {
        val record = SolveRecord(
            id = "daily:2026-12-02:medium", kind = PuzzleKind.Daily(Day(2026, 12, 2)), difficulty = Difficulty.Medium,
            seconds = 402.0, mistakes = 1, hints = 0, usedNotes = true, solvedOn = Day(2026, 12, 2),
            finishedAt = Instant.parse("2026-12-02T20:15:30.250Z"), style = BoardStyle.Clean, appearance = Appearance.Dark,
        )
        val export = QuodExport(
            format = QuodExport.FORMAT_NAME,
            version = QuodExport.CURRENT_VERSION,
            exportedAt = Instant.parse("2027-01-26T21:46:40Z"),
            appVersion = "1.1.0",
            sudoku = QuodExport.Sudoku(
                records = listOf(record),
                trophies = mapOf(
                    "streak30" to Instant.parse("2026-12-31T09:00:00Z"),
                    "first" to Instant.parse("2026-12-02T20:15:30Z"),
                    "streak7" to Instant.parse("2026-12-08T09:00:00Z"),
                ),
                nextPractice = mapOf("easy" to 1, "medium" to 1, "hard" to 5),
            ),
            profile = QuodExport.Profile(
                look = ProfileLook.default,
                stickers = mapOf("spark" to Instant.EPOCH, "pencil" to Instant.EPOCH, "grid" to Instant.EPOCH),
                titles = emptyMap(),
            ),
            settings = QuodExport.Settings(
                style = BoardStyle.Clean, appearance = Appearance.System, tint = Tint.Tangerine, haptics = true, showTimer = true,
                checkMistakes = true, highlightConflicts = false, highlightHouse = true, highlightSame = true, autoCleanNotes = true,
                dimFinishedDigits = true, keyCount = KeyCount.Remaining, reminder = QuodExport.Settings.Reminder.default,
            ),
        )
        val expected = """
            {
              "appVersion" : "1.1.0",
              "exportedAt" : "2027-01-26T21:46:40Z",
              "format" : "quod.export",
              "profile" : {
                "look" : {
                  "avatarColor" : "tangerine",
                  "avatarFrame" : "none",
                  "avatarSticker" : "pencil",
                  "banner" : "wash",
                  "showcase" : [

                  ]
                },
                "stickers" : {
                  "grid" : "1970-01-01T00:00:00Z",
                  "pencil" : "1970-01-01T00:00:00Z",
                  "spark" : "1970-01-01T00:00:00Z"
                },
                "titles" : {

                }
              },
              "settings" : {
                "appearance" : "system",
                "autoCleanNotes" : true,
                "checkMistakes" : true,
                "dimFinishedDigits" : true,
                "haptics" : true,
                "highlightConflicts" : false,
                "highlightHouse" : true,
                "highlightSame" : true,
                "keyCount" : "remaining",
                "reminder" : {
                  "hour" : 18,
                  "minute" : 0,
                  "on" : false
                },
                "showTimer" : true,
                "style" : "clean",
                "tint" : "tangerine"
              },
              "sudoku" : {
                "nextPractice" : {
                  "easy" : 1,
                  "hard" : 5,
                  "medium" : 1
                },
                "records" : [
                  {
                    "appearance" : "dark",
                    "difficulty" : "medium",
                    "finishedAt" : "2026-12-02T20:15:30Z",
                    "hints" : 0,
                    "id" : "daily:2026-12-02:medium",
                    "kind" : {
                      "daily" : {
                        "_0" : "2026-12-02"
                      }
                    },
                    "mistakes" : 1,
                    "seconds" : 402,
                    "solvedOn" : "2026-12-02",
                    "style" : "clean",
                    "usedNotes" : true
                  }
                ],
                "trophies" : {
                  "first" : "2026-12-02T20:15:30Z",
                  "streak30" : "2026-12-31T09:00:00Z",
                  "streak7" : "2026-12-08T09:00:00Z"
                }
              },
              "version" : 1
            }
        """.trimIndent()
        assertEquals(expected, export.encoded())
        // ISO 8601 drops fractions of a second, as Foundation's `.iso8601` does.
        assertEquals(Instant.parse("2026-12-02T20:15:30Z"), QuodExport.decode(expected).sudoku.records.single().finishedAt)
    }
}
