package app.quod.game

import app.quod.engine.Difficulty
import app.quod.engine.Technique
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.modules.SerializersModule
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * JSON as the iOS app's `Codable` writes it, so saved games, solve records and exports move between
 * the platforms (and, in phase 2, through the server's sync API) unchanged.
 *
 * What matches Swift's synthesized `Codable` with `JSONEncoder`:
 * - Field names are the Swift property names. A nil optional is left out, never written as `null`.
 * - [Instant]s are seconds since 2001-01-01T00:00:00Z as a number (`.deferredToDate`) in [storage];
 *   ISO 8601 strings without fractional seconds (`.iso8601`) in [export].
 * - `Day` is its `YYYY-MM-DD` key; enums are their raw values (`"easy"`, `"naked-pair"`, `"night"`).
 * - `PuzzleKind` is Swift's enum-with-payload form: `{"daily":{"_0":"2026-12-02"}}`, `{"practice":{"_0":14}}`.
 * - Keys are sorted by code unit (`.sortedKeys`: `Zeta` < `alpha`, `streak100` < `streak30`), whole
 *   doubles print without `.0` (`200`, not `200.0`), and the storage form escapes `/` as `\/` while
 *   the export form does not (`.withoutEscapingSlashes`). Pretty output follows Foundation's layout
 *   (two-space indent, `"key" : value`, an empty array as `[`, a blank line, `]`).
 *
 * `JsonCompatTest` holds all of this to output captured from Apple's `JSONEncoder` (Swift 6.4).
 *
 * Decoding is more lenient than Swift's: unknown keys are ignored, and a missing field that has a
 * default takes it (Swift would reject the value).
 */
object SwiftJson {
    private fun configured(dates: KSerializer<Instant>): Json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
        serializersModule = SerializersModule { contextual(Instant::class, dates) }
    }

    /** The app's own files (`JSONStore`): dates as seconds since 2001. */
    val storage: Json = configured(ReferenceDateSerializer)

    /** "Export my data": ISO 8601 dates. */
    val export: Json = configured(Iso8601DateSerializer)

    /** Encode the way Swift's `JSONEncoder` with `.sortedKeys` does (plus `.prettyPrinted`, `.withoutEscapingSlashes` when asked). */
    fun <T> encode(
        json: Json,
        serializer: SerializationStrategy<T>,
        value: T,
        pretty: Boolean = false,
        escapeSlashes: Boolean = !pretty,
    ): String = SwiftJsonWriter(pretty, escapeSlashes).write(json.encodeToJsonElement(serializer, value))
}

/** Foundation's `JSONEncoder` text layout over a [JsonElement]. */
internal class SwiftJsonWriter(private val pretty: Boolean, private val escapeSlashes: Boolean) {
    fun write(element: JsonElement): String = StringBuilder().also { write(element, 0, it) }.toString()

    private fun write(element: JsonElement, depth: Int, out: StringBuilder) {
        when (element) {
            is JsonObject -> {
                out.append('{')
                if (pretty) out.append('\n')
                var first = true
                for (key in element.keys.sorted()) {
                    if (!first) out.append(if (pretty) ",\n" else ",")
                    first = false
                    if (pretty) indent(depth + 1, out)
                    string(key, out)
                    out.append(if (pretty) " : " else ":")
                    write(element.getValue(key), depth + 1, out)
                }
                if (pretty) {
                    out.append('\n')
                    indent(depth, out)
                }
                out.append('}')
            }
            is JsonArray -> {
                out.append('[')
                if (pretty) out.append('\n')
                for ((i, item) in element.withIndex()) {
                    if (i > 0) out.append(if (pretty) ",\n" else ",")
                    if (pretty) indent(depth + 1, out)
                    write(item, depth + 1, out)
                }
                if (pretty) {
                    out.append('\n')
                    indent(depth, out)
                }
                out.append(']')
            }
            JsonNull -> out.append("null")
            is JsonPrimitive -> if (element.isString) string(element.content, out) else out.append(number(element.content))
        }
    }

    private fun indent(depth: Int, out: StringBuilder) {
        repeat(depth) { out.append("  ") }
    }

    private fun string(value: String, out: StringBuilder) {
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '/' -> out.append(if (escapeSlashes) "\\/" else "/")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (ch < ' ') out.append(String.format(java.util.Locale.ROOT, "\\u%04x", ch.code)) else out.append(ch)
            }
        }
        out.append('"')
    }

    /** `200.0` as `200`, `7.864E8` as `786400000`: Swift writes doubles in plain decimal, whole ones without a point. */
    private fun number(content: String): String {
        if (content == "true" || content == "false") return content
        if (content.none { it == '.' || it == 'e' || it == 'E' }) return content
        val decimal = content.toBigDecimalOrNull() ?: return content
        return if (decimal.signum() == 0) "0" else decimal.stripTrailingZeros().toPlainString()
    }
}

/** Seconds between 1970 and Foundation's reference date, 2001-01-01T00:00:00Z. */
internal const val REFERENCE_DATE_EPOCH_SECONDS = 978_307_200L

/** Swift's default `Date` coding (`.deferredToDate`): a Double of seconds since 2001, read to the microsecond. */
object ReferenceDateSerializer : KSerializer<Instant> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.quod.game.ReferenceDate", PrimitiveKind.DOUBLE)

    fun toSeconds(value: Instant): Double = (value.epochSecond - REFERENCE_DATE_EPOCH_SECONDS).toDouble() + value.nano / 1e9

    /**
     * The instant to the nearest microsecond. A Double of seconds near today resolves about a tenth of
     * a microsecond, so finer digits are noise; rounding them off makes a time written here read back
     * exactly, and moves one written by iOS by less than a microsecond.
     */
    fun fromSeconds(seconds: Double): Instant {
        require(seconds.isFinite()) { "Not a date: $seconds" }
        var whole = Math.floor(seconds).toLong()
        var micros = Math.round((seconds - Math.floor(seconds)) * 1e6)
        if (micros >= 1_000_000L) {
            whole += 1
            micros -= 1_000_000L
        }
        return Instant.ofEpochSecond(whole + REFERENCE_DATE_EPOCH_SECONDS, micros * 1_000L)
    }

    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeDouble(toSeconds(value))
    override fun deserialize(decoder: Decoder): Instant = fromSeconds(decoder.decodeDouble())
}

/** Swift's `.iso8601` date coding: `2027-01-26T21:46:40Z`, whole seconds, in UTC. */
object Iso8601DateSerializer : KSerializer<Instant> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.quod.game.Iso8601Date", PrimitiveKind.STRING)
    private val format = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    fun format(value: Instant): String = format.format(value.truncatedTo(ChronoUnit.SECONDS))

    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(format(value))
    override fun deserialize(decoder: Decoder): Instant = OffsetDateTime.parse(decoder.decodeString()).toInstant()
}

/** A `Day` is its key string, and a key that does not parse is an error, as in Swift. */
object DaySerializer : KSerializer<Day> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.quod.game.Day", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Day) = encoder.encodeString(value.key)
    override fun deserialize(decoder: Decoder): Day {
        val key = decoder.decodeString()
        return Day.parse(key) ?: throw SerializationException("Bad day $key")
    }
}

object DifficultySerializer : KSerializer<Difficulty> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.quod.engine.Difficulty", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Difficulty) = encoder.encodeString(value.rawValue)
    override fun deserialize(decoder: Decoder): Difficulty {
        val raw = decoder.decodeString()
        return Difficulty.of(raw) ?: throw SerializationException("Unknown difficulty $raw")
    }
}

object TechniqueSerializer : KSerializer<Technique> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.quod.engine.Technique", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Technique) = encoder.encodeString(value.rawValue)
    override fun deserialize(decoder: Decoder): Technique {
        val raw = decoder.decodeString()
        return Technique.of(raw) ?: throw SerializationException("Unknown technique $raw")
    }
}

/** Swift's synthesized coding for `enum PuzzleKind { case daily(Day), practice(Int) }`. JSON only. */
object PuzzleKindSerializer : KSerializer<PuzzleKind> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun serialize(encoder: Encoder, value: PuzzleKind) {
        val json = encoder as? JsonEncoder ?: throw SerializationException("PuzzleKind is JSON only")
        val element = buildJsonObject {
            when (value) {
                is PuzzleKind.Daily -> put("daily", buildJsonObject { put("_0", JsonPrimitive(value.day.key)) })
                is PuzzleKind.Practice -> put("practice", buildJsonObject { put("_0", JsonPrimitive(value.number)) })
            }
        }
        json.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): PuzzleKind {
        val json = decoder as? JsonDecoder ?: throw SerializationException("PuzzleKind is JSON only")
        val element = json.decodeJsonElement().jsonObject
        if (element.size != 1) throw SerializationException("A puzzle kind has exactly one case, not ${element.keys}")
        val (case, payload) = element.entries.first()
        val value = payload.jsonObject["_0"]?.jsonPrimitive ?: throw SerializationException("No _0 in $case")
        return when (case) {
            "daily" -> PuzzleKind.Daily(Day.parse(value.content) ?: throw SerializationException("Bad day ${value.content}"))
            "practice" -> PuzzleKind.Practice(value.int)
            else -> throw SerializationException("Unknown puzzle kind $case")
        }
    }
}
