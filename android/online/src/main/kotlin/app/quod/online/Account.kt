package app.quod.online

import app.quod.game.KeyValueStore
import app.quod.game.ProfileLook
import app.quod.game.SavedGame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Your Quod account: sign-in state, your profile on the server, and every call that needs you.
 * Port of `Account.swift`. Signing in is a username and a password.
 *
 * Collect [state]. A cached copy of your profile is kept in [defaults] (`quod.account.profile`), so
 * a launch with a token starts signed in before any network call; [refresh] then checks the token.
 *
 * Call it from the main thread, as iOS does (`@MainActor`): requests run on the transport's
 * dispatcher and every state change happens back on the caller's.
 *
 * Every call throws [APIError] for an error answer or no connection; show [APIError.friendlyMessage].
 *
 * @param tokens where the session token is kept (the Keystore in the app).
 * @param defaults small settings; holds the cached profile.
 * @param base the API root; `https://api.quod.app/v1` unless a test or debug build points elsewhere.
 */
class Account(
    private val tokens: TokenStore,
    private val defaults: KeyValueStore,
    base: String = APIClient.DEFAULT_BASE,
    transport: HttpTransport = UrlConnectionTransport(),
) : ProgressServer {
    /** Everything a screen shows about the account, as one value. */
    data class State(
        /** Null when signed out. */
        val profile: RemoteProfile? = null,
        /** Usernames you blocked. */
        val blocked: Set<String> = emptySet(),
        /** Friend requests waiting for you. */
        val incomingRequests: Int = 0,
    ) {
        val isSignedIn: Boolean get() = profile != null
        val username: String? get() = profile?.username
    }

    /** The JSON client, signed with this account's token: for calls without an account method, such as [publicLeaderboard]. */
    val client: APIClient = APIClient(base, transport, token = { tokens.read() })

    private val _state = MutableStateFlow(State(profile = cachedProfile()))
    val state: StateFlow<State> = _state.asStateFlow()

    val profile: RemoteProfile? get() = _state.value.profile
    val blocked: Set<String> get() = _state.value.blocked
    val incomingRequests: Int get() = _state.value.incomingRequests
    val isSignedIn: Boolean get() = _state.value.isSignedIn
    val username: String? get() = _state.value.username

    private fun cachedProfile(): RemoteProfile? {
        val cached = defaults.getString(CACHE_KEY) ?: return null
        if (tokens.read() == null) return null
        return runCatching { APIClient.json.decodeFromString(RemoteProfile.serializer(), cached) }.getOrNull()
    }

    // Session

    /** Restore the session at launch and refresh the profile. Signs out if the token is no longer valid. */
    suspend fun refresh() {
        if (tokens.read() == null) {
            setProfile(null)
            return
        }
        try {
            val me = client.send("GET", "me", MeResponse.serializer())
            setProfile(me.profile)
            _state.update { it.copy(blocked = me.blocked.toSet(), incomingRequests = me.incomingRequests ?: it.incomingRequests) }
        } catch (e: APIError) {
            if (e.code == "unauthorized") {
                tokens.write(null)
                setProfile(null)
                _state.update { it.copy(incomingRequests = 0) }
            }
            // Offline or server trouble: keep the cached profile.
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline: keep the cached profile.
        }
    }

    /** Create an account, sign in, and send the local look (a failure to send it is not fatal). */
    suspend fun register(username: String, password: String, look: ProfileLook) {
        val session = client.send(
            "POST", "auth/register", Credentials(username.lowercase(), password), Credentials.serializer(), SessionResponse.serializer(),
        )
        tokens.write(session.token)
        setProfile(session.profile)
        try {
            updateLook(look)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Sign in, then [refresh] for the block list and requests. A suspended account is `APIError` `suspended`. */
    suspend fun login(username: String, password: String) {
        val session = client.send(
            "POST", "auth/login", Credentials(username.lowercase(), password), Credentials.serializer(), SessionResponse.serializer(),
        )
        tokens.write(session.token)
        setProfile(session.profile)
        refresh()
    }

    /** Sign out here, whatever the server says. */
    suspend fun logout() {
        try {
            client.send("POST", "auth/logout", Empty.serializer())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        tokens.write(null)
        setProfile(null)
        _state.update { it.copy(blocked = emptySet(), incomingRequests = 0) }
    }

    /** Signs out every other device. */
    suspend fun changePassword(current: String, new: String) {
        client.send("POST", "auth/password", PasswordChange(current, new), PasswordChange.serializer(), Empty.serializer())
    }

    /** Deletes the account and everything stored with it on the server, then signs out here. */
    suspend fun deleteAccount(password: String) {
        client.send("DELETE", "me", PasswordOnly(password), PasswordOnly.serializer(), Empty.serializer())
        tokens.write(null)
        setProfile(null)
        _state.update { it.copy(blocked = emptySet(), incomingRequests = 0) }
    }

    // Profile

    /** Send the look. Does nothing signed out. */
    suspend fun updateLook(look: ProfileLook) {
        if (!isSignedIn) return
        val response = client.send("PATCH", "me/profile", ProfileResponse.serializer(), profilePatch(look))
        setProfile(response.profile)
    }

    /** Upload a compressed avatar photo (JPEG, PNG or WebP up to 256 KB) and return the updated profile. */
    suspend fun uploadAvatar(data: ByteArray, contentType: String = "image/jpeg"): RemoteProfile {
        val response = client.sendBinary("PUT", "me/avatar", data, contentType, ProfileResponse.serializer())
        setProfile(response.profile)
        return response.profile
    }

    /** Remove the uploaded avatar photo, returning to a sticker avatar. */
    suspend fun deleteAvatar(): RemoteProfile {
        val response = client.send("DELETE", "me/avatar", ProfileResponse.serializer())
        setProfile(response.profile)
        return response.profile
    }

    /** Public cacheable URL for a player's uploaded avatar photo, or null when they use a sticker. */
    fun avatarURL(username: String, version: String?): String? {
        if (version.isNullOrEmpty()) return null
        val root = if (client.base.endsWith("/")) client.base.dropLast(1) else client.base
        return "$root/users/${username.pathSegment}/avatar?v=${version.queryValue}"
    }

    /** Push your stats for your profile. False when signed out, held back, or it failed. */
    suspend fun pushStats(stats: RemoteProfile.Stats, force: Boolean = false): Boolean {
        if (!isSignedIn) return false
        if (!force && !shouldPushStats(local = stats, remote = profile?.stats)) return false
        return try {
            client.send("PUT", "me/stats", stats, RemoteProfile.Stats.serializer(), Empty.serializer())
            profile?.let { setProfile(it.copy(stats = stats)) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    // Scores

    suspend fun submit(score: ScoreSubmission): ScoreResult =
        client.send("POST", "scores", score, ScoreSubmission.serializer(), ScoreResult.serializer())

    /** A day's board, global or among your friends (you included). */
    suspend fun leaderboard(date: String, difficulty: String, friendsOnly: Boolean, limit: Int = 50): Leaderboard =
        client.send("GET", "leaderboards/$date/$difficulty?scope=${if (friendsOnly) "friends" else "global"}&limit=$limit", Leaderboard.serializer())

    // Players and friends

    /** `not_found` if missing, suspended, or if they blocked you. */
    suspend fun player(username: String): PlayerPage = client.send("GET", "users/${username.pathSegment}", PlayerPage.serializer())

    /** Players whose username starts with [prefix], up to 20; none for a blank prefix. */
    suspend fun search(prefix: String): List<RemoteProfile> {
        val q = prefix.trim().lowercase().alphanumericEscaped
        if (q.isEmpty()) return emptyList()
        return client.send("GET", "users?q=$q", UsersResponse.serializer()).users
    }

    /** Friends and requests both ways; updates [State.incomingRequests]. */
    suspend fun friends(): FriendsList {
        val list = client.send("GET", "friends", FriendsList.serializer())
        _state.update { it.copy(incomingRequests = list.incoming.size) }
        return list
    }

    /** Ask, or accept a request: [Relation.Outgoing] or [Relation.Friends]. */
    suspend fun addFriend(username: String): Relation =
        client.send("POST", "friends/${username.pathSegment}", RelationResponse.serializer()).relation

    /** Unfriend, cancel or decline. */
    suspend fun removeFriend(username: String) {
        client.send("DELETE", "friends/${username.pathSegment}", Empty.serializer())
    }

    /** Also removes any friendship or request between you. */
    suspend fun block(username: String) {
        client.send("POST", "blocks/${username.pathSegment}", Empty.serializer())
        _state.update { it.copy(blocked = it.blocked + username) }
    }

    suspend fun unblock(username: String) {
        client.send("DELETE", "blocks/${username.pathSegment}", Empty.serializer())
        _state.update { it.copy(blocked = it.blocked - username) }
    }

    /** Reasons are cut to 500 characters. */
    suspend fun report(username: String, reason: String) {
        client.send("POST", "reports", ReportBody(username, prefixCharacters(reason, 500)), ReportBody.serializer(), Empty.serializer())
    }

    // ProgressServer: sync for SudokuSync (`extension Account: ProgressServer`).

    override val syncAccount: String? get() = if (isSignedIn) username else null

    override suspend fun pullProgress(since: Long?): SyncPage<SavedGame> = syncChanges(since, SavedGame.serializer())

    override suspend fun pushGame(game: SavedGame, base: Long?): Long = uploadGame(game.id, game, SavedGame.serializer(), base)

    override suspend fun pushTombstone(id: String): Long = deleteGame(id)

    override suspend fun pushRecords(records: List<SyncRecord>) = uploadRecords(records)

    // Plumbing

    private fun setProfile(profile: RemoteProfile?) {
        _state.update { it.copy(profile = profile) }
        if (profile != null) {
            defaults.putString(CACHE_KEY, APIClient.encodeBody(APIClient.json.encodeToJsonElement(RemoteProfile.serializer(), profile)))
        } else {
            defaults.putString(CACHE_KEY, null)
        }
    }

    companion object {
        /** The same key as iOS's `UserDefaults` entry. */
        const val CACHE_KEY = "quod.account.profile"

        /** Avoid letting a fresh install with 0 local solves wipe a signed-in account's remote stats. */
        fun shouldPushStats(local: RemoteProfile.Stats, remote: RemoteProfile.Stats?): Boolean =
            local.solved > 0 || (remote?.solved ?: 0) == 0

        /** Local username rules, matching the server's, for instant feedback while typing. Null when fine. */
        fun usernameProblem(name: String): String? {
            val n = name.lowercase()
            val characters = graphemes(n)
            if (characters.size < 3 || characters.size > 20) return "3–20 characters"
            if (characters.any { it.length != 1 || !(it[0] in 'a'..'z' || it[0] in '0'..'9' || it[0] == '_' || it[0] == '.') }) {
                return "Letters, numbers, _ and . only"
            }
            if (n.startsWith(".") || n.endsWith(".")) return "Can’t start or end with ."
            return null
        }

        private val grapheme = Regex("\\X")

        /** User-perceived characters (Swift's `Character`s). */
        internal fun graphemes(text: String): List<String> = grapheme.findAll(text).map { it.value }.toList()

        /** The first [count] user-perceived characters, as Swift's `String(text.prefix(count))`. */
        internal fun prefixCharacters(text: String, count: Int): String = graphemes(text).take(count).joinToString("")
    }
}
