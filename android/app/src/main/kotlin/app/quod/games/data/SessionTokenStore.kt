package app.quod.games.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.quod.online.TokenStore
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Seals and opens the session token. The Keystore in the app; a stand-in in tests. */
interface TokenCipher {
    /** The sealed bytes, carrying whatever the cipher needs to open them (the IV). */
    fun seal(plain: ByteArray): ByteArray

    /** Throws when the bytes cannot be opened: tampered, truncated, or sealed by a key that is gone. */
    fun open(sealed: ByteArray): ByteArray
}

/**
 * The session token, sealed by [cipher] and kept in one app-private [file]: the Android side of
 * iOS's Keychain item (`TokenStore.swift`).
 *
 * The file sits in `filesDir/session/`, which both backup rule files exclude, and the key that
 * seals it lives in the Keystore and never leaves the device, so neither a backup nor a transfer to
 * a new phone carries a session. A file that cannot be opened (a restore that slipped through, a
 * reset Keystore) reads as signed out and is deleted.
 *
 * [Account] reads the token before every request, so the opened token is cached in memory.
 */
class SessionTokenStore(private val file: File, private val cipher: TokenCipher) : TokenStore {
    private var loaded = false
    private var token: String? = null

    @Synchronized
    override fun read(): String? {
        if (!loaded) {
            token = load()
            loaded = true
        }
        return token
    }

    @Synchronized
    override fun write(token: String?) {
        this.token = token
        loaded = true
        if (token == null) {
            file.delete()
            return
        }
        try {
            val sealed = cipher.seal(token.encodeToByteArray())
            val folder = file.parentFile ?: throw IOException("No folder for $file")
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create $folder")
            val temp = File(folder, ".${file.name}.tmp")
            temp.outputStream().use { out ->
                out.write(sealed)
                out.fd.sync()
            }
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) throw IOException("Cannot replace $file")
            }
        } catch (_: Exception) {
            // The session still works for as long as the app runs; it just will not outlive it.
            file.delete()
        }
    }

    private fun load(): String? {
        if (!file.isFile) return null
        return try {
            cipher.open(file.readBytes()).decodeToString().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            file.delete()
            null
        }
    }

    companion object {
        /** `filesDir/session/token`: the folder both backup rule files exclude. */
        fun file(filesDir: File): File = File(File(filesDir, "session"), "token")
    }
}

/**
 * AES-256-GCM with a key generated inside the Android Keystore: it cannot be exported, is never
 * backed up, and is gone with the app's data. Sealed bytes are the 12-byte IV, then the
 * ciphertext and its tag.
 */
class KeystoreTokenCipher(private val alias: String = ALIAS) : TokenCipher {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        require(iv.size == IV_BYTES) { "Unexpected IV size ${iv.size}" }
        return iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        require(sealed.size > IV_BYTES) { "Sealed token too short" }
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        val key = store.getKey(alias, null) as? SecretKey ?: throw IllegalStateException("No session key")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, IV_BYTES))
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "quod.session"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
