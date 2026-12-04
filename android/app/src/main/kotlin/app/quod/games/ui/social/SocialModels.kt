package app.quod.games.ui.social

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.quod.engine.Difficulty
import app.quod.game.Day
import app.quod.game.ProfileLook
import app.quod.game.ProfileStore
import app.quod.game.Sticker
import app.quod.games.ui.AccountAction
import app.quod.online.APIError
import app.quod.online.Account
import app.quod.online.FriendsList
import app.quod.online.Leaderboard
import app.quod.online.PlayerPage
import app.quod.online.PublicLeaderboard
import app.quod.online.Relation
import app.quod.online.RemoteProfile
import app.quod.online.loginWithProfile
import app.quod.online.publicLeaderboard
import app.quod.online.registerWithProfile
import kotlinx.coroutines.CancellationException

/*
 * What the online screens do, apart from how they look, so it runs in JVM tests against a fake
 * API. Each mirrors the state and actions of an iOS view in SocialViews.swift, ProfileViews.swift
 * or PublicLeaderboardPanel.swift. Compose state, used from the main thread; actions are suspend
 * functions the screens launch.
 */

/** "Something went wrong." for anything that is not an [APIError], as iOS says it. */
private const val SOMETHING_WRONG = "Something went wrong."

/** Run [block]; an [APIError]'s friendly message (or [fallback]) on failure, null on success. Cancellation passes through. */
private suspend fun failureOf(fallback: String = SOMETHING_WRONG, block: suspend () -> Unit): String? = try {
    block()
    null
} catch (e: CancellationException) {
    throw e
} catch (e: APIError) {
    e.friendlyMessage
} catch (_: Exception) {
    fallback
}

/** Swift's `try?`: the value, or null on any failure but cancellation. */
internal suspend fun <T> quietly(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** User-perceived characters, as Swift counts a `String`. */
private val grapheme = Regex("\\X")

fun characterCount(text: String): Int = grapheme.findAll(text).count()

fun prefixCharacters(text: String, count: Int): String = grapheme.findAll(text).take(count).joinToString("") { it.value }

// MARK: Sign in

/** Username and password, nothing else. SudokuGame `SignInView`. */
class SignInForm(
    private val account: Account,
    private val profile: ProfileStore,
    /** Sends queued scores and stats after signing in (iOS `store.syncOnline`). */
    private val afterSignIn: suspend () -> Unit = {},
) {
    var creating by mutableStateOf(true)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    /** The live rule a new account's name or password breaks, for instant feedback. */
    fun liveHint(username: String, password: String): String? {
        if (!creating) return null
        val name = username.trim()
        if (name.isNotEmpty()) Account.usernameProblem(name)?.let { return it }
        if (password.isNotEmpty() && characterCount(password) < 8) return "Passwords need at least 8 characters"
        return null
    }

    fun nameLooksGood(username: String): Boolean = creating && username.trim().isNotEmpty() && Account.usernameProblem(username.trim()) == null

    fun canSubmit(username: String, password: String): Boolean {
        val name = username.trim()
        return if (creating) Account.usernameProblem(name) == null && characterCount(password) >= 8
        else name.isNotEmpty() && password.isNotEmpty()
    }

    /** Create the account or sign in, reconciling this device's look with the account's. True when signed in. */
    suspend fun submit(username: String, password: String): Boolean {
        if (!canSubmit(username, password) || busy) return false
        busy = true
        error = null
        val name = username.trim()
        val failure = try {
            failureOf {
                if (creating) account.registerWithProfile(name, password, profile)
                else account.loginWithProfile(name, password, profile)
            }
        } finally {
            busy = false
        }
        error = failure
        if (failure != null) return false
        quietly { afterSignIn() }
        return true
    }
}

/** Change the password, or delete the account. SudokuGame `AccountActionSheet`. */
class AccountActionForm(private val account: Account, val action: AccountAction) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun canRun(current: String, new: String): Boolean =
        current.isNotEmpty() && (action == AccountAction.Delete || characterCount(new) >= 8)

    /** True when done: the password changed (other devices signed out), or the account is gone and this device signed out. */
    suspend fun run(current: String, new: String): Boolean {
        if (busy || !canRun(current, new)) return false
        busy = true
        error = null
        val failure = try {
            failureOf {
                if (action == AccountAction.Delete) account.deleteAccount(current) else account.changePassword(current, new)
            }
        } finally {
            busy = false
        }
        error = failure
        return failure == null
    }
}

// MARK: Leaderboards

/** A day's board, worldwide or among friends. SudokuGame `LeaderboardPanel`'s loading. */
class LeaderboardModel(private val account: Account) {
    var board by mutableStateOf<Leaderboard?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /**
     * Load [day]'s [difficulty] board. The old board stays on screen while the same one reloads; a
     * different day, level or scope clears it first. A load cancelled by a newer one leaves the
     * spinner to it.
     */
    suspend fun load(day: Day, difficulty: Difficulty, friendsOnly: Boolean) {
        val scope = if (friendsOnly) "friends" else "global"
        val current = board
        if (current == null || current.date != day.key || current.difficulty != difficulty.rawValue || current.scope != scope) board = null
        loading = true
        error = null
        try {
            board = account.leaderboard(day.key, difficulty.rawValue, friendsOnly)
        } catch (e: CancellationException) {
            throw e
        } catch (e: APIError) {
            board = null
            error = e.friendlyMessage
        } catch (_: Exception) {
            board = null
            error = "Couldn’t load the leaderboard."
        }
        loading = false
    }

    companion object {
        /** The first day with boards: the leaderboard can't step before it. */
        val FIRST_DAY = Day(2026, 1, 1)

        /** The day [delta] days from [shown], or null when that leaves the range of boards. */
        fun step(shown: Day, delta: Int, today: Day): Day? {
            val next = shown.adding(delta)
            return if (next > today || next < FIRST_DAY) null else next
        }

        /** The level a board opens on: the first one solved today, else Easy. */
        fun initialDifficulty(solved: Set<Difficulty>): Difficulty = Difficulty.entries.firstOrNull { it in solved } ?: Difficulty.Easy
    }
}

/** Today's worldwide board for someone not signed in. SudokuGame `PublicLeaderboardPanel`'s loading. */
class PublicBoardModel(private val account: Account) {
    var board by mutableStateOf<PublicLeaderboard?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    suspend fun load(day: Day, difficulty: Difficulty) {
        val current = board
        if (current == null || current.date != day.key || current.difficulty != difficulty.rawValue) board = null
        loading = true
        error = null
        try {
            board = account.client.publicLeaderboard(day.key, difficulty.rawValue)
        } catch (e: CancellationException) {
            throw e
        } catch (e: APIError) {
            board = null
            error = e.friendlyMessage
        } catch (_: Exception) {
            board = null
            error = "Couldn’t load the leaderboard."
        }
        loading = false
    }
}

// MARK: Friends

/** Search, requests and friends. SudokuGame `FriendsPanel`. */
class FriendsModel(private val account: Account) {
    var list by mutableStateOf(FriendsList.empty)
        private set
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    var results by mutableStateOf<List<RemoteProfile>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set

    suspend fun reload() {
        try {
            list = account.friends()
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: APIError) {
            error = e.friendlyMessage
        } catch (_: Exception) {
        }
        loaded = true
    }

    /** Search as the query changes; call it after the typing pause. A blank query clears. */
    suspend fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) {
            results = emptyList()
            searchError = null
            searching = false
            return
        }
        searching = true
        try {
            results = account.search(q)
            searchError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            results = emptyList()
            searchError = (e as? APIError)?.friendlyMessage ?: "Search isn’t reachable right now."
        }
        searching = false
    }

    fun clearSearch() {
        results = emptyList()
        searchError = null
        searching = false
    }

    /** Results without yourself. */
    val visibleResults: List<RemoteProfile> get() = results.filter { it.username != account.username }

    fun relation(username: String): Relation = when {
        list.friends.any { it.username == username } -> Relation.Friends
        list.outgoing.any { it.username == username } -> Relation.Outgoing
        list.incoming.any { it.username == username } -> Relation.Incoming
        else -> Relation.None
    }

    /** A friend action from a list row: true when it worked (then the list reloads); the error shows otherwise. */
    suspend fun act(action: suspend Account.() -> Unit): Boolean {
        val failure = failureOf(fallback = SOMETHING_WRONG) { account.action() }
        if (failure != null) {
            error = failure
            return false
        }
        reload()
        return true
    }

    companion object {
        /** A list row's subtitle: their title, else how many they've solved. */
        fun subtitle(p: RemoteProfile): String? {
            app.quod.game.TitleCatalog.name(p.title)?.let { return it }
            val solved = p.stats?.solved ?: 0
            return if (solved > 0) "$solved solved" else null
        }

        fun label(relation: Relation): String = when (relation) {
            Relation.Friends -> "Friends"
            Relation.Outgoing -> "Sent"
            Relation.Incoming -> "Accept"
            else -> "Add"
        }
    }
}

// MARK: Players

/** Another player's card, with friend management, block and report. SudokuGame `PlayerSheet`. */
class PlayerModel(private val account: Account, val username: String) {
    var page by mutableStateOf<PlayerPage?>(null)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    /** What the last action said: why it failed, or the thanks for a report. */
    var note by mutableStateOf<String?>(null)
        private set

    suspend fun fetch() {
        loadError = null
        try {
            page = account.player(username)
        } catch (e: CancellationException) {
            throw e
        } catch (e: APIError) {
            loadError = e.friendlyMessage
        } catch (_: Exception) {
            loadError = "Couldn’t load this profile."
        }
    }

    /** Runs a friend, block or report action: true on success; a failure says why in [note]. */
    suspend fun act(action: suspend Account.() -> Unit): Boolean {
        note = null
        val failure = failureOf { account.action() }
        note = failure
        return failure == null
    }

    // Inside `act` the receiver is the Account, whose own `username` is yours: name theirs explicitly.
    private val them: String get() = username

    suspend fun addFriend(): Boolean = act { addFriend(them) }.also { fetch() }

    suspend fun removeFriend(): Boolean = act { removeFriend(them) }.also { fetch() }

    /** True when blocked: the card closes. */
    suspend fun block(): Boolean = act { block(them) }

    suspend fun unblock(): Boolean = act { unblock(them) }.also { fetch() }

    suspend fun report(reason: String): Boolean {
        val sent = act { report(them, reason) }
        if (sent) note = "Thanks. We’ll take a look."
        return sent
    }
}

// MARK: Profile

/** Photo or sticker avatar, frame, banner, color, bio, title and showcase. SudokuGame `ProfileEditor`. */
class ProfileEditorModel(
    private val profile: ProfileStore,
    private val account: Account,
    /** Your own photo, just uploaded: shown under its new URL at once (iOS `AvatarImageCache.store`). */
    private val onUploaded: suspend (url: String, data: ByteArray) -> Unit = { _, _ -> },
) {
    var look by mutableStateOf(profile.look)
    var bio by mutableStateOf(profile.look.bio ?: "")
        private set
    var pendingPhoto by mutableStateOf<ByteArray?>(null)
        private set
    var removedPhoto by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var saveError by mutableStateOf<String?>(null)

    val previewLocalData: ByteArray? get() = if (removedPhoto) null else pendingPhoto ?: profile.localAvatarData

    val hasCustomPhoto: Boolean
        get() = !removedPhoto && (pendingPhoto != null || profile.localAvatarData != null || look.avatarImageVersion != null)

    val previewLook: ProfileLook get() = look.copy(bio = ProfileLook.cleanBio(bio))

    /** Whose uploaded photo the preview may show: none once it is being removed. */
    val previewUsername: String? get() = if (removedPhoto) null else account.username

    fun editBio(text: String) {
        bio = if (characterCount(text) > BIO_LIMIT) prefixCharacters(text, BIO_LIMIT) else text
    }

    fun usePhoto(jpeg: ByteArray) {
        pendingPhoto = jpeg
        removedPhoto = false
        saveError = null
    }

    fun photoUnreadable() {
        saveError = "Couldn’t read that photo. Try another image."
    }

    /** Back to a sticker avatar. */
    fun removePhoto() {
        pendingPhoto = null
        removedPhoto = true
        look = look.copy(avatarImageVersion = null)
    }

    fun pickSticker(id: String) {
        look = look.copy(avatarSticker = id)
        if (hasCustomPhoto) removePhoto()
    }

    /** Add or remove from the showcase; false when it is full (three). */
    fun toggleShowcase(id: String): Boolean {
        val showcase = look.showcase
        return when {
            id in showcase -> { look = look.copy(showcase = showcase - id); true }
            showcase.size < 3 -> { look = look.copy(showcase = showcase + id); true }
            else -> false
        }
    }

    /** Save here, then send it when signed in. True when done (close); false keeps the editor open with [saveError]. */
    suspend fun save(): Boolean {
        saving = true
        saveError = null
        var next = previewLook
        val photo = pendingPhoto
        if (photo != null) {
            profile.saveLocalAvatar(photo)
        } else if (removedPhoto) {
            profile.saveLocalAvatar(null)
            next = next.copy(avatarImageVersion = null)
        }
        profile.update { next }
        if (!account.isSignedIn) {
            saving = false
            return true
        }
        val deletePhoto = removedPhoto && account.profile?.avatar?.imageVersion != null
        val saved = profile.look
        val failure = failureOf(fallback = "") {
            if (photo != null) {
                val remote = account.uploadAvatar(photo)
                remote.avatar.imageVersion?.let { version ->
                    profile.update { it.copy(avatarImageVersion = version) }
                    account.avatarURL(remote.username, version)?.let { url -> quietly { onUploaded(url, photo) } }
                }
            } else if (deletePhoto) {
                account.deleteAvatar()
                profile.update { it.copy(avatarImageVersion = null) }
            }
            account.updateLook(saved)
        }
        saving = false
        if (failure != null) {
            saveError = if (failure.isEmpty()) "Saved on this device, but couldn’t sync." else "Saved on this device, but couldn’t sync: $failure"
            return false
        }
        return true
    }

    companion object {
        const val BIO_LIMIT = 80
    }
}

/** Equip a sticker from its card. SudokuGame `StickerDetailSheet`'s buttons. */
class StickerActions(private val profile: ProfileStore, private val account: Account) {
    fun isAvatar(sticker: Sticker): Boolean =
        profile.look.avatarSticker == sticker.id && profile.localAvatarData == null && profile.look.avatarImageVersion == null

    fun inShowcase(sticker: Sticker): Boolean = sticker.id in profile.look.showcase

    /** Use it as your avatar: the photo goes, here and on the account. */
    suspend fun useAsAvatar(sticker: Sticker) {
        profile.saveLocalAvatar(null)
        profile.update { it.copy(avatarSticker = sticker.id, avatarImageVersion = null) }
        val updated = profile.look
        if (account.isSignedIn) {
            if (account.profile?.avatar?.imageVersion != null) quietly { account.deleteAvatar() }
            quietly { account.updateLook(updated) }
        }
    }

    /** In or out of the showcase; a fourth pushes out the oldest. */
    suspend fun toggleShowcase(sticker: Sticker) {
        profile.update { look ->
            val showcase = look.showcase.toMutableList()
            if (!showcase.remove(sticker.id)) {
                if (showcase.size >= 3) showcase.removeAt(0)
                showcase.add(sticker.id)
            }
            look.copy(showcase = showcase)
        }
        val updated = profile.look
        quietly { account.updateLook(updated) }
    }
}
