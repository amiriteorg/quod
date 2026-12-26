package app.quod.game

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * The look-and-feel values that solve records, exports and settings carry: the data half of
 * `QuodCore/Theme.swift`, `Stickers.swift` and `Haptics.swift`. Colors, fonts and rendering are UI.
 * `symbol` fields are SF Symbol names from the iOS app, for the UI to map to its own icons.
 */

/** How the board and its numerals are drawn. */
@Serializable
enum class BoardStyle(val rawValue: String) {
    /** Crisp, native, the default. */
    @SerialName("clean") Clean("clean"),
    /** A printed puzzle book: warm paper, serif numerals, fountain-pen entries. */
    @SerialName("book") Book("book"),
    /** Block numerals on graph paper. */
    @SerialName("pixel") Pixel("pixel");

    val id: String get() = rawValue
    val title: String
        get() = when (this) {
            Clean -> "Clean"
            Book -> "Book"
            Pixel -> "Pixel"
        }

    companion object {
        fun of(rawValue: String?): BoardStyle? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

/** Light, dark, or night. Night is a low-luminance warm dark for playing in bed. */
@Serializable
enum class Appearance(val rawValue: String) {
    @SerialName("system") System("system"),
    @SerialName("light") Light("light"),
    @SerialName("dark") Dark("dark"),
    @SerialName("night") Night("night");

    val id: String get() = rawValue
    val title: String
        get() = when (this) {
            System -> "Auto"
            Light -> "Light"
            Dark -> "Dark"
            Night -> "Night"
        }
    val symbol: String
        get() = when (this) {
            System -> "circle.lefthalf.filled"
            Light -> "sun.max"
            Dark -> "moon"
            Night -> "moon.zzz"
        }

    companion object {
        fun of(rawValue: String?): Appearance? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

/** The accent: selection, highlights, the streak flame. */
@Serializable
enum class Tint(val rawValue: String) {
    @SerialName("tangerine") Tangerine("tangerine"),
    @SerialName("amber") Amber("amber"),
    @SerialName("coral") Coral("coral"),
    @SerialName("rose") Rose("rose"),
    @SerialName("iris") Iris("iris"),
    @SerialName("ocean") Ocean("ocean"),
    @SerialName("mint") Mint("mint"),
    @SerialName("graphite") Graphite("graphite");

    val id: String get() = rawValue

    /** "Tangerine". */
    val title: String get() = rawValue.replaceFirstChar { it.uppercaseChar() }

    companion object {
        /** The accents offered in app-look pickers (each has its own home-screen icon on iOS). */
        val selectable: List<Tint> = listOf(Tangerine, Ocean, Iris, Rose, Graphite)

        /** Richer palette for profile avatars and banners. */
        val profileColors: List<Tint> = listOf(Tangerine, Amber, Coral, Rose, Iris, Ocean, Mint, Graphite)

        fun of(rawValue: String?): Tint? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

/** Feedback moments the game emits; the app turns them into haptics (`Haptics.Event` on iOS). */
object Haptics {
    enum class Event {
        /** Selection moved. */
        Tick,
        /** A button such as hint. */
        Press,
        /** A digit written. */
        Place,
        Note,
        Erase,
        Undo,
        /** Not allowed here. */
        Deny,
        /** A wrong digit, or a full grid that is not right. */
        Mistake,
        /** A row, column or box closed. */
        UnitComplete,
        /** All nine of a digit placed. */
        DigitComplete,
        Solved,
        Toggle,
    }
}

/**
 * A collectible sticker. Stickers are rewards: a few to start, the rest earned through
 * accomplishments and trophies. Any unlocked sticker can be your avatar or sit in your showcase.
 */
data class Sticker(
    val id: String,
    val name: String,
    val symbol: String,
    /** Gradient colors as 0xRRGGBB. */
    val colors: List<Int>,
    val shape: Shape,
    val rarity: Rarity,
    /** How to earn it, in a few words. */
    val hint: String,
) {
    enum class Shape { Circle, Squircle, Hexagon, Seal }

    /** Ordered: common < rare < holo. */
    enum class Rarity { Common, Rare, Holo }
}

object StickerCatalog {
    /** Everyone starts with these, so there is always something to pick. */
    val starters: Set<String> = linkedSetOf("pencil", "grid", "spark")

    private fun s(id: String, name: String, symbol: String, a: Int, b: Int, shape: Sticker.Shape, rarity: Sticker.Rarity, hint: String) =
        Sticker(id, name, symbol, listOf(a, b), shape, rarity, hint)

    val all: List<Sticker> = listOf(
        // Starters
        s("pencil", "Pencil", "pencil", 0xFFB45E, 0xF0782A, Sticker.Shape.Circle, Sticker.Rarity.Common, "A starter"),
        s("grid", "Grid", "square.grid.3x3.fill", 0x6CB8FF, 0x1F7AE0, Sticker.Shape.Squircle, Sticker.Rarity.Common, "A starter"),
        s("spark", "Spark", "sparkle", 0xB7A8FF, 0x6A55D6, Sticker.Shape.Hexagon, Sticker.Rarity.Common, "A starter"),

        // Accomplishments: the first tier gives the sticker, the third its holo edition.
        s("solver", "Solver", "checkmark.seal.fill", 0x5BE3B5, 0x0E9C78, Sticker.Shape.Seal, Sticker.Rarity.Common, "Solve 10 puzzles"),
        s("solver-holo", "Solver, holo", "checkmark.seal.fill", 0x5BE3B5, 0x0E9C78, Sticker.Shape.Seal, Sticker.Rarity.Holo, "Solve 250 puzzles"),
        s("habit", "Flame", "flame.fill", 0xFFB347, 0xE8461F, Sticker.Shape.Circle, Sticker.Rarity.Common, "Reach a 3-day streak"),
        s("habit-holo", "Flame, holo", "flame.fill", 0xFFB347, 0xE8461F, Sticker.Shape.Circle, Sticker.Rarity.Holo, "Reach a 30-day streak"),
        s("purist", "Unlit", "lightbulb.slash.fill", 0xFFE27A, 0xD9A400, Sticker.Shape.Squircle, Sticker.Rarity.Common, "5 solves with no hints"),
        s("purist-holo", "Unlit, holo", "lightbulb.slash.fill", 0xFFE27A, 0xD9A400, Sticker.Shape.Squircle, Sticker.Rarity.Holo, "100 solves with no hints"),
        s("clean", "Clean Hands", "sparkles", 0x9FE8FF, 0x2BA8D9, Sticker.Shape.Hexagon, Sticker.Rarity.Common, "5 perfect solves"),
        s("clean-holo", "Clean Hands, holo", "sparkles", 0x9FE8FF, 0x2BA8D9, Sticker.Shape.Hexagon, Sticker.Rarity.Holo, "100 perfect solves"),
        s("deep", "Swordfish", "fish.fill", 0x6FA8FF, 0x2B3FA8, Sticker.Shape.Circle, Sticker.Rarity.Common, "Solve a hard puzzle"),
        s("deep-holo", "Swordfish, holo", "fish.fill", 0x6FA8FF, 0x2B3FA8, Sticker.Shape.Circle, Sticker.Rarity.Holo, "Solve 50 hard puzzles"),
        s("quick", "Hare", "hare.fill", 0xFFD1A8, 0xE88A4F, Sticker.Shape.Seal, Sticker.Rarity.Common, "Easy under 5 minutes"),
        s("quick-holo", "Hare, holo", "hare.fill", 0xFFD1A8, 0xE88A4F, Sticker.Shape.Seal, Sticker.Rarity.Holo, "Easy under 90 seconds"),
        s("traveller", "Time Traveller", "clock.arrow.circlepath", 0xC9A8FF, 0x7B4FD9, Sticker.Shape.Squircle, Sticker.Rarity.Common, "Solve an archive daily"),
        s("traveller-holo", "Time Traveller, holo", "clock.arrow.circlepath", 0xC9A8FF, 0x7B4FD9, Sticker.Shape.Squircle, Sticker.Rarity.Holo, "Solve 50 archive dailies"),
        s("completionist", "Full Set", "square.stack.3d.up.fill", 0xFF9EC4, 0xE0457B, Sticker.Shape.Hexagon, Sticker.Rarity.Common, "All three dailies of one day"),
        s("completionist-holo", "Full Set, holo", "square.stack.3d.up.fill", 0xFF9EC4, 0xE0457B, Sticker.Shape.Hexagon, Sticker.Rarity.Holo, "30 full days"),
        s("owl", "Night Owl", "moon.stars.fill", 0x8A8FFF, 0x2A2F7A, Sticker.Shape.Circle, Sticker.Rarity.Common, "Solve in Night mode"),
        s("owl-holo", "Night Owl, holo", "moon.stars.fill", 0x8A8FFF, 0x2A2F7A, Sticker.Shape.Circle, Sticker.Rarity.Holo, "50 solves in Night mode"),
        s("ink", "Inkslinger", "signature", 0x8FB3E0, 0x24468A, Sticker.Shape.Squircle, Sticker.Rarity.Common, "Medium or hard, no notes"),
        s("ink-holo", "Inkslinger, holo", "signature", 0x8FB3E0, 0x24468A, Sticker.Shape.Squircle, Sticker.Rarity.Holo, "25 solves with no notes"),

        // Trophies
        s("star", "Gold Star", "star.fill", 0xFFE07A, 0xF0A500, Sticker.Shape.Seal, Sticker.Rarity.Common, "Finish your first puzzle"),
        s("crown", "Crown", "crown.fill", 0xFFD27A, 0xD98A00, Sticker.Shape.Circle, Sticker.Rarity.Rare, "Beat a personal best"),
        s("calendar", "A Full Week", "calendar", 0xFF8A7A, 0xD63C35, Sticker.Shape.Squircle, Sticker.Rarity.Rare, "A 7-day streak"),
        s("sun", "Morning Sun", "sun.max.fill", 0xFFE27A, 0xFF9B48, Sticker.Shape.Seal, Sticker.Rarity.Rare, "A 30-day streak"),
        s("trophy-holo", "Hundred", "trophy.fill", 0xFFE07A, 0xC98A00, Sticker.Shape.Hexagon, Sticker.Rarity.Holo, "A 100-day streak"),
        s("rosette", "Rosette", "rosette", 0xFF9EC4, 0xB0306A, Sticker.Shape.Circle, Sticker.Rarity.Rare, "All three dailies of one day"),
        s("bolt", "Lightning", "bolt.fill", 0xFFF07A, 0xF0B800, Sticker.Shape.Hexagon, Sticker.Rarity.Rare, "Hard in under 10 minutes, no hints"),
        s("controller", "Sprite", "gamecontroller.fill", 0xE6A4B8, 0x7B4F8A, Sticker.Shape.Squircle, Sticker.Rarity.Common, "Finish in the Pixel style"),
        s("book", "Margins", "book.closed.fill", 0xE8D2A8, 0xA8783C, Sticker.Shape.Squircle, Sticker.Rarity.Common, "Finish in the Book style"),
    )

    private val byID: Map<String, Sticker> = all.associateBy { it.id }

    fun sticker(id: String): Sticker? = byID[id]

    /** Stickers granted by one-off trophies. */
    val trophyStickers: Map<String, String> = linkedMapOf(
        "first" to "star", "best" to "crown", "streak7" to "calendar", "streak30" to "sun",
        "streak100" to "trophy-holo", "trio" to "rosette", "lightning" to "bolt", "pixel" to "controller", "book" to "book",
    )
}

/** Titles shown under a name. Earned at an accomplishment's second tier. */
object TitleCatalog {
    data class Title(val id: String, val name: String)

    val all: List<Title> = listOf(
        Title("solver", "Solver"), Title("habit", "Regular"), Title("purist", "Purist"), Title("clean", "Clean Hands"),
        Title("deep", "Deep Diver"), Title("quick", "Quickdraw"), Title("traveller", "Time Traveller"),
        Title("completionist", "Completionist"), Title("owl", "Night Owl"), Title("ink", "Inkslinger"),
    )

    fun name(id: String?): String? {
        if (id == null) return null
        return all.firstOrNull { it.id == id }?.name
    }
}
