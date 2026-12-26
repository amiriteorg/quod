package app.quod.game

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/**
 * Everything Quod keeps about you on this device, as one JSON file you can take with you.
 *
 * Version 1 holds solve records, trophies and practice numbering, the profile look with its stickers
 * and titles, and every setting. Games in progress are left out: they carry their solutions.
 *
 * Port of `QuodExport.swift`: the same fields, pretty-printed with sorted keys and ISO 8601 dates,
 * so an export from either platform reads on the other. Sharing the file is the app's job: write
 * [encoded] to a cache folder under [fileName] and share it through a FileProvider.
 */
@Serializable
data class QuodExport(
    val format: String,
    val version: Int,
    @Contextual val exportedAt: Instant,
    val appVersion: String? = null,
    val sudoku: Sudoku,
    val profile: Profile,
    val settings: Settings,
) {
    @Serializable
    data class Sudoku(
        val records: List<SolveRecord>,
        val trophies: Map<String, @Contextual Instant>,
        /** The next practice number per level. */
        val nextPractice: Map<String, Int>,
    )

    @Serializable
    data class Profile(
        val look: ProfileLook,
        val stickers: Map<String, @Contextual Instant>,
        val titles: Map<String, @Contextual Instant>,
    )

    @Serializable
    data class Settings(
        val style: BoardStyle,
        val appearance: Appearance,
        val tint: Tint,
        val haptics: Boolean,
        val showTimer: Boolean,
        val checkMistakes: Boolean,
        val highlightConflicts: Boolean,
        val highlightHouse: Boolean,
        val highlightSame: Boolean,
        val autoCleanNotes: Boolean,
        val dimFinishedDigits: Boolean,
        val keyCount: KeyCount,
        /** Missing from exports made before number-first input. */
        val numberFirst: Boolean? = null,
        val reminder: Reminder,
    ) {
        @Serializable
        data class Reminder(val on: Boolean, val hour: Int, val minute: Int) {
            companion object {
                /** Off at 18:00: the iOS defaults (`ReminderPlan.defaultHour`, `defaultMinute`). */
                val default = Reminder(on = false, hour = 18, minute = 0)
            }
        }
    }

    /** Pretty, key-sorted JSON with ISO 8601 dates, so the file reads well and diffs cleanly. */
    fun encoded(): String = SwiftJson.encode(SwiftJson.export, serializer(), this, pretty = true, escapeSlashes = false)

    /** `Quod data 2026-12-03.json`, for the day of [exportedAt] in [zone]. */
    fun fileName(zone: ZoneId = ZoneId.systemDefault()): String = "Quod data ${Day.of(exportedAt, zone).key}.json"

    companion object {
        const val FORMAT_NAME = "quod.export"
        const val CURRENT_VERSION = 1

        fun decode(text: String): QuodExport = SwiftJson.export.decodeFromString(serializer(), text)
    }
}
