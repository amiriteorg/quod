package app.quod.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Serializable
private data class Sample(val name: String, val count: Int)

/** Port of `StorageProfileTests.swift`: JSONStoreTests. */
class JSONStoreTest {
    @Test fun savesAndLoadsUnderItsNamespace() {
        val storage = InMemoryStorage()
        val store = JSONStore(storage, "games", "box", Sample.serializer())
        assertEquals("games/box.json", store.path)
        assertNull(store.load())

        store.save(Sample("a", 1))
        assertEquals(Sample("a", 1), store.load())
        store.save(Sample("b", 2))
        assertEquals(Sample("b", 2), JSONStore(storage, "games", "box", Sample.serializer()).load())
        // Sorted keys keep the files diffable.
        assertEquals("""{"count":2,"name":"b"}""", storage.read(store.path)?.decodeToString())
    }

    @Test fun anUnreadableFileIsMovedAside() {
        val storage = InMemoryStorage()
        val clock = TestClock()
        val store = JSONStore(storage, "games", "box", Sample.serializer(), clock)
        fun setAside() = storage.list("games").filter { it.startsWith("box.unreadable-") }.sorted()

        storage.write(store.path, "not json".encodeToByteArray())
        assertNull(store.load())
        assertFalse(storage.exists(store.path))
        val first = setAside()
        assertEquals(listOf("box.unreadable-2026-12-02T09-00-00Z.json"), first)
        assertEquals("not json", storage.read("games/${first[0]}")?.decodeToString())

        // A second bad file in the same second is kept beside the first; it used to replace it, losing the only copy.
        storage.write(store.path, """{"name":"x"}""".encodeToByteArray())
        assertNull(store.load())
        val both = setAside()
        assertEquals(2, both.size)
        assertEquals(setOf("not json", """{"name":"x"}"""), both.map { storage.read("games/$it")?.decodeToString() }.toSet())

        // Saving again starts clean.
        store.save(Sample("fresh", 0))
        assertEquals(Sample("fresh", 0), store.load())
    }
}

/** A file that will not decode in full must not take the player's history with it. Port of LossyStorageTests. */
class LossyStorageTest {
    @Test fun oneBadElementCostsOnlyThatElement() {
        val storage = InMemoryStorage()
        val store = listStore(storage, "t", "items", Sample.serializer())
        storage.write(store.path, """[{"name":"a","count":1},{"name":"b","count":"oops"},{"name":"c","count":3}]""".encodeToByteArray())
        assertEquals(listOf(Sample("a", 1), Sample("c", 3)), store.loadLossy(Sample.serializer()))
        assertEquals("The original is kept for inspection", 1, storage.list("t").count { "unreadable" in it })
    }

    @Test fun aReadableFileIsLeftAlone() {
        val storage = InMemoryStorage()
        val store = listStore(storage, "t", "items", Sample.serializer())
        store.save(listOf(Sample("a", 1)))
        assertEquals(listOf(Sample("a", 1)), store.loadLossy(Sample.serializer()))
        assertEquals(listOf("items.json"), storage.list("t"))
    }

    @Test fun secondFailureKeepsTheFirstCopy() {
        val storage = InMemoryStorage()
        val store = JSONStore(storage, "t", "items", ListSerializer(Sample.serializer()), TestClock())
        storage.write(store.path, "not json".encodeToByteArray())
        assertNull(store.load())
        storage.write(store.path, "still not json".encodeToByteArray())
        assertNull(store.load())
        assertEquals("Same-second failures get distinct names", 2, storage.list("t").count { "unreadable" in it })
    }

    @Test fun aDictionaryLosesOnlyItsBadValues() {
        val storage = InMemoryStorage()
        val store = mapStore(storage, "t", "named", Sample.serializer())
        storage.write(store.path, """{"one":{"name":"a","count":1},"two":{"name":"b"}}""".encodeToByteArray())
        assertEquals(mapOf("one" to Sample("a", 1)), store.loadLossy(Sample.serializer()))
    }
}

/** Port of `StorageProfileTests.swift`: ProfileStoreTests. */
class ProfileStoreTest {
    @Test fun startersAreUnlocked() {
        val profile = ProfileStore(InMemoryStorage())
        assertEquals(StickerCatalog.starters, profile.stickers.keys)
        assertEquals(StickerCatalog.starters, profile.unlockedStickers.map { it.id }.toSet())
        assertEquals(ProfileLook.default, profile.look)
        assertTrue(profile.titles.isEmpty())
        assertTrue("Starters are not news", profile.unseen.isEmpty())
    }

    @Test fun unlockReturnsOnlyNewStickers() {
        val profile = ProfileStore(InMemoryStorage())
        val fresh = profile.unlock(stickers = listOf("solver", "pencil", "no-such-sticker", "solver"))
        assertEquals(listOf("solver"), fresh.map { it.id })
        assertTrue(profile.hasSticker("solver"))
        assertFalse(profile.hasSticker("no-such-sticker"))
        assertEquals(setOf("solver"), profile.unseen)
        assertTrue(profile.unlock(stickers = listOf("solver")).isEmpty())

        profile.unlock(stickers = emptyList(), titles = listOf("purist", "no-such-title"))
        assertEquals(setOf("purist"), profile.titles.keys)
        assertEquals(listOf("purist"), profile.unlockedTitles.map { it.id })

        profile.markSeen()
        assertTrue(profile.unseen.isEmpty())
        assertTrue(profile.state.value.unseen.isEmpty())
    }

    @Test fun updateIgnoresLockedStickersAndTitles() {
        val profile = ProfileStore(InMemoryStorage())
        profile.update { it.copy(avatarSticker = "solver", title = "purist", avatarColor = Tint.Mint) }
        assertEquals("pencil", profile.look.avatarSticker)
        assertNull(profile.look.title)
        assertEquals("The unlocked part of a change still applies", Tint.Mint, profile.look.avatarColor)

        profile.unlock(stickers = listOf("solver"), titles = listOf("purist"))
        profile.update { it.copy(avatarSticker = "solver", title = "purist") }
        assertEquals("solver", profile.look.avatarSticker)
        assertEquals("purist", profile.look.title)
    }

    @Test fun showcaseKeepsThreeUnlockedStickersOnce() {
        val profile = ProfileStore(InMemoryStorage())
        profile.update { it.copy(showcase = listOf("grid", "grid", "solver", "spark", "grid", "pencil", "spark")) }
        assertEquals(listOf("grid", "spark", "pencil"), profile.look.showcase)
        profile.unlock(stickers = listOf("solver"))
        profile.update { it.copy(showcase = listOf("solver", "grid", "spark", "pencil")) }
        assertEquals(listOf("solver", "grid", "spark"), profile.look.showcase)
    }

    @Test fun adoptFiltersARemoteLookTheSameWay() {
        val profile = ProfileStore(InMemoryStorage())
        profile.adopt(ProfileLook(avatarSticker = "crown", avatarColor = Tint.Iris, title = "deep", showcase = listOf("crown", "spark")))
        assertEquals(ProfileLook(avatarSticker = "pencil", avatarColor = Tint.Iris, title = null, showcase = listOf("spark")), profile.look)
    }

    @Test fun persistsAcrossInstances() {
        val storage = InMemoryStorage()
        val first = ProfileStore(storage)
        first.unlock(stickers = listOf("solver", "owl"), titles = listOf("owl"))
        first.update { it.copy(avatarSticker = "owl", avatarColor = Tint.Rose, title = "owl", showcase = listOf("solver", "grid")) }

        val second = ProfileStore(storage)
        assertEquals(first.look, second.look)
        assertEquals(StickerCatalog.starters + setOf("solver", "owl"), second.stickers.keys)
        assertEquals(setOf("owl"), second.titles.keys)
        assertEquals(setOf("solver", "owl"), second.unseen)
        assertEquals(first.stickers["solver"], second.stickers["solver"])
    }

    @Test fun frameBannerBioAndLocalAvatarPersist() {
        val storage = InMemoryStorage()
        val store = ProfileStore(storage)
        store.update { it.copy(avatarColor = Tint.Amber, avatarFrame = AvatarFrame.Holo, banner = ProfileBanner.Aurora, bio = "  No hints,\n  ever.  ") }
        val sample = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        store.saveLocalAvatar(sample)

        val reloaded = ProfileStore(storage)
        assertEquals(Tint.Amber, reloaded.look.avatarColor)
        assertEquals(AvatarFrame.Holo, reloaded.look.avatarFrame)
        assertEquals(ProfileBanner.Aurora, reloaded.look.banner)
        assertEquals("No hints,   ever.", reloaded.look.bio)
        assertArrayEquals(sample, reloaded.localAvatarData)

        reloaded.saveLocalAvatar(null)
        assertNull(ProfileStore(storage).localAvatarData)
    }

    @Test fun bioIsOneLineOfAtMostEightyCharacters() {
        assertNull(ProfileLook.cleanBio("  \n\t "))
        assertEquals("a  b", ProfileLook.cleanBio("a\r\nb"))
        // 80 user-perceived characters, even when each is several UTF-16 units.
        val flags = "🇩🇰".repeat(90)
        assertEquals("🇩🇰".repeat(80), ProfileLook.cleanBio(flags))
    }
}

/** Port of `QuodSettings` defaults and keys, which the export and the app read. */
class SettingsTest {
    @Test fun defaultsAndKeysMatchTheIosApp() {
        val defaults = InMemoryKeyValueStore()
        val settings = QuodSettings(defaults)
        assertEquals(BoardStyle.Clean, settings.style)
        assertEquals(Appearance.System, settings.appearance)
        assertEquals(Tint.Tangerine, settings.tint)
        assertTrue(settings.haptics)
        assertNull(settings.prefersDark)
        settings.style = BoardStyle.Book
        settings.appearance = Appearance.Night
        settings.tint = Tint.Ocean
        settings.haptics = false
        assertEquals("book", defaults.getString("quod.style"))
        assertEquals("night", defaults.getString("quod.appearance"))
        assertEquals("ocean", defaults.getString("quod.tint"))
        assertEquals(false, defaults.getBoolean("quod.haptics"))
        assertEquals(true, settings.prefersDark)
        assertEquals(QuodSettings.State(BoardStyle.Book, Appearance.Night, Tint.Ocean, false), QuodSettings(defaults).state.value)

        val prefs = SudokuPreferences(defaults)
        assertFalse(prefs.numberFirst)
        assertTrue(prefs.showTimer && prefs.checkMistakes && prefs.highlightHouse && prefs.highlightSame && prefs.autoCleanNotes && prefs.dimFinishedDigits)
        prefs.showTimer = false
        assertEquals(false, defaults.getBoolean("sudoku.showTimer"))
        assertEquals(false, SudokuPreferences(defaults).state.value.showTimer)
    }
}
