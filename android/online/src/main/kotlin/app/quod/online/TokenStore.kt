package app.quod.online

/**
 * Where the session token lives. Port of `TokenStore.swift`: the Keychain on iOS; on Android the
 * app implements it over the Keystore (an encrypted value only this install can read), and tests
 * use [MemoryTokenStore].
 *
 * [read] runs before every request, on the caller's thread, so keep it cheap (cache the decrypted
 * token). Writing null removes it.
 */
interface TokenStore {
    fun read(): String?
    fun write(token: String?)
}

/** A token in memory: for tests, previews, and a session that should leave no trace. */
class MemoryTokenStore(private var token: String? = null) : TokenStore {
    @Synchronized override fun read(): String? = token

    @Synchronized override fun write(token: String?) {
        this.token = token
    }
}
