package app.quod.games.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionTokenStoreTest {
    @get:Rule val folder = TemporaryFolder()

    /** A stand-in for the Keystore: XOR with a key, and a check byte so foreign bytes fail to open. */
    private class FakeCipher(private val key: Int = 0x5A) : TokenCipher {
        var opens = 0
        override fun seal(plain: ByteArray): ByteArray = byteArrayOf(key.toByte()) + plain.map { (it.toInt() xor key).toByte() }
        override fun open(sealed: ByteArray): ByteArray {
            opens++
            require(sealed.isNotEmpty() && sealed[0] == key.toByte()) { "Not sealed with this key" }
            return sealed.drop(1).map { (it.toInt() xor key).toByte() }.toByteArray()
        }
    }

    private fun file(): File = SessionTokenStore.file(folder.root)

    @Test fun theTokenLivesInTheFolderTheBackupRulesExclude() {
        assertEquals(File(File(folder.root, "session"), "token"), file())
    }

    @Test fun aWrittenTokenIsSealedOnDiskAndReadsBack() {
        val store = SessionTokenStore(file(), FakeCipher())
        store.write("secret-token")
        assertTrue(file().isFile)
        assertFalse("the token is never on disk in the clear", file().readBytes().decodeToString().contains("secret-token"))
        assertEquals("secret-token", SessionTokenStore(file(), FakeCipher()).read())
    }

    @Test fun signingOutDeletesTheFile() {
        val store = SessionTokenStore(file(), FakeCipher())
        store.write("t")
        store.write(null)
        assertFalse(file().exists())
        assertNull(store.read())
        assertNull(SessionTokenStore(file(), FakeCipher()).read())
    }

    @Test fun aFileAnotherKeySealedReadsAsSignedOutAndIsDeleted() {
        // A restored backup or a new phone: the Keystore key that sealed the token is not there.
        SessionTokenStore(file(), FakeCipher(key = 0x11)).write("from-the-old-phone")
        val restored = SessionTokenStore(file(), FakeCipher(key = 0x5A))
        assertNull(restored.read())
        assertFalse(file().exists())
    }

    @Test fun aTruncatedFileReadsAsSignedOut() {
        file().parentFile!!.mkdirs()
        file().writeBytes(ByteArray(0))
        assertNull(SessionTokenStore(file(), FakeCipher()).read())
    }

    @Test fun theOpenedTokenIsCachedForEveryRequest() {
        SessionTokenStore(file(), FakeCipher()).write("t")
        val cipher = FakeCipher()
        val store = SessionTokenStore(file(), cipher)
        repeat(5) { assertEquals("t", store.read()) }
        assertEquals(1, cipher.opens)
    }

    @Test fun aReplacedTokenReplacesTheFileWhole() {
        val store = SessionTokenStore(file(), FakeCipher())
        store.write("first")
        store.write("second")
        assertEquals("second", SessionTokenStore(file(), FakeCipher()).read())
        assertArrayEquals(arrayOf("token"), file().parentFile!!.list()!!.sortedArray())
    }
}
