package app.quod.game

import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/** A decorative ring or border around a player's avatar. */
@Serializable
enum class AvatarFrame(val rawValue: String) {
    @SerialName("none") None("none"),
    @SerialName("ring") Ring("ring"),
    @SerialName("double") Double("double"),
    @SerialName("gold") Gold("gold"),
    @SerialName("holo") Holo("holo"),
    @SerialName("pixel") Pixel("pixel");

    val id: String get() = rawValue
    val title: String
        get() = when (this) {
            None -> "Clean"
            Ring -> "Ring"
            Double -> "Double"
            Gold -> "Gold"
            Holo -> "Holo"
            Pixel -> "Pixel"
        }
}

/** Backdrop style behind a player's profile card. */
@Serializable
enum class ProfileBanner(val rawValue: String) {
    @SerialName("wash") Wash("wash"),
    @SerialName("grid") Grid("grid"),
    @SerialName("dots") Dots("dots"),
    @SerialName("stripes") Stripes("stripes"),
    @SerialName("sunset") Sunset("sunset"),
    @SerialName("aurora") Aurora("aurora");

    val id: String get() = rawValue
    val title: String get() = rawValue.replaceFirstChar { it.uppercaseChar() }
}

/**
 * How you look to other players, and what you have collected. Shared by every game.
 * Missing fields decode to their defaults, as Swift's custom `init(from:)` does.
 */
@Serializable
data class ProfileLook(
    val avatarSticker: String = "pencil",
    val avatarColor: Tint = Tint.Tangerine,
    val avatarFrame: AvatarFrame = AvatarFrame.None,
    val avatarImageVersion: String? = null,
    val title: String? = null,
    val showcase: List<String> = emptyList(),
    val banner: ProfileBanner = ProfileBanner.Wash,
    val bio: String? = null,
) {
    companion object {
        val default = ProfileLook(avatarSticker = "pencil", avatarColor = Tint.Tangerine, title = null, showcase = emptyList())

        /** Normalize a bio string to a clean single line up to 80 characters, or null when blank. */
        fun cleanBio(raw: String?): String? {
            if (raw == null) return null
            // Each newline character is its own separator, as with Foundation's `.newlines` set.
            val collapsed = raw.split(newlines)
                .joinToString(" ")
                .replace("\t", " ")
                .trim()
            if (collapsed.isEmpty()) return null
            return prefixCharacters(collapsed, 80)
        }

        private val newlines = Regex("[\\n\\u000B\\u000C\\r\\u0085\\u2028\\u2029]")

        /** One user-perceived character (Swift's `Character`): an extended grapheme cluster. */
        private val grapheme = Regex("\\X")

        /** The first [count] user-perceived characters, not UTF-16 units. */
        private fun prefixCharacters(text: String, count: Int): String {
            var end = 0
            for ((seen, match) in grapheme.findAll(text).withIndex()) {
                if (seen == count) break
                end = match.range.last + 1
            }
            return text.substring(0, end)
        }
    }
}

/**
 * The local profile: look, unlocked stickers and titles. Works with or without an account.
 *
 * Port of `ProfileStore` in `QuodCore/Profile.swift`, saved to `quod/profile.json` (plus
 * `quod/avatar.jpg`) in the same JSON shape. Collect [state] to observe it; call it from one thread.
 */
class ProfileStore(storage: QuodStorage, private val clock: QuodClock = QuodClock.system) {
    @Serializable
    internal data class Saved(
        val look: ProfileLook,
        val stickers: Map<String, @Contextual Instant>,
        val titles: Map<String, @Contextual Instant>,
        val unseen: Set<String>? = null,
    )

    /** Everything a profile screen shows. */
    data class State(
        val look: ProfileLook,
        /** Sticker id → when it was unlocked. */
        val stickers: Map<String, Instant>,
        val titles: Map<String, Instant>,
        /** Stickers unlocked since the sticker book was last opened, for a "new" badge. */
        val unseen: Set<String>,
        /** Locally stored uploaded photo so your own avatar renders immediately offline too. */
        val hasLocalAvatar: Boolean,
    )

    private val file = JSONStore(storage, "quod", "profile", Saved.serializer(), clock)
    private val avatarPath = "quod/avatar.jpg"
    private val files = storage

    var look: ProfileLook private set
    var localAvatarData: ByteArray? private set
    var stickers: Map<String, Instant> private set
    var titles: Map<String, Instant> private set
    var unseen: Set<String> private set

    init {
        val saved = file.load()
        look = saved?.look ?: ProfileLook.default
        val owned = LinkedHashMap(saved?.stickers ?: emptyMap())
        titles = saved?.titles ?: emptyMap()
        unseen = saved?.unseen ?: emptySet()
        localAvatarData = storage.read(avatarPath)
        for (starter in StickerCatalog.starters) if (owned[starter] == null) owned[starter] = Instant.EPOCH
        stickers = owned
    }

    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<State> = _state.asStateFlow()

    private fun snapshot() = State(look, stickers, titles, unseen, localAvatarData != null)

    private fun publish() {
        _state.value = snapshot()
    }

    fun saveLocalAvatar(data: ByteArray?) {
        localAvatarData = data
        if (data != null) files.write(avatarPath, data) else files.delete(avatarPath)
        publish()
    }

    fun hasSticker(id: String): Boolean = stickers[id] != null

    val unlockedStickers: List<Sticker> get() = StickerCatalog.all.filter { stickers[it.id] != null }

    val unlockedTitles: List<TitleCatalog.Title> get() = TitleCatalog.all.filter { titles[it.id] != null }

    /** Unlock stickers and titles. Returns the stickers that are new. */
    fun unlock(stickers: List<String>, titles: List<String> = emptyList()): List<Sticker> {
        val now = clock.now()
        val fresh = ArrayList<Sticker>()
        val owned = LinkedHashMap(this.stickers)
        val newUnseen = LinkedHashSet(unseen)
        for (id in stickers) {
            if (owned[id] != null) continue
            val sticker = StickerCatalog.sticker(id) ?: continue
            owned[id] = now
            newUnseen.add(id)
            fresh.add(sticker)
        }
        val ownedTitles = LinkedHashMap(this.titles)
        for (id in titles) {
            if (ownedTitles[id] == null && TitleCatalog.name(id) != null) ownedTitles[id] = now
        }
        this.stickers = owned
        this.titles = ownedTitles
        unseen = newUnseen
        if (fresh.isNotEmpty() || titles.isNotEmpty()) save()
        publish()
        return fresh
    }

    fun markSeen() {
        if (unseen.isEmpty()) return
        unseen = emptySet()
        save()
        publish()
    }

    /** Change the look. Ids that are not unlocked are ignored, and the showcase keeps at most three. */
    fun update(change: (ProfileLook) -> ProfileLook) {
        var next = change(look)
        if (!hasSticker(next.avatarSticker)) next = next.copy(avatarSticker = look.avatarSticker)
        val title = next.title
        if (title != null && titles[title] == null) next = next.copy(title = look.title)
        val seen = HashSet<String>()
        next = next.copy(
            showcase = next.showcase.filter { hasSticker(it) && seen.add(it) }.take(3),
            bio = ProfileLook.cleanBio(next.bio),
        )
        if (next == look) return
        look = next
        save()
        publish()
    }

    /** Replace the look wholesale, as when adopting the one saved on the server. */
    fun adopt(remote: ProfileLook) = update { remote }

    private fun save() {
        file.save(Saved(look, stickers, titles, unseen))
    }
}
