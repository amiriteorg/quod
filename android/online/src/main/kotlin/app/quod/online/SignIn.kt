package app.quod.online

import app.quod.game.ProfileStore
import kotlinx.coroutines.CancellationException

/*
 * Signing in with a profile already made on this device: what `SignInView.submit()` in
 * SocialViews.swift does between the account call and closing the sheet. Only the account call
 * itself can fail; the profile steps after it are best effort, as on iOS. After either, call
 * `SudokuSync.syncOnline(account)`; the sign-in itself starts a progress sync through
 * `SudokuSync.followAccount` (or call `syncAccountState`).
 */

/** The server profile was changed from the defaults a new account gets. */
val RemoteProfile.hasCustomLook: Boolean
    get() = avatar.sticker != "pencil" ||
        title != null ||
        showcase.isNotEmpty() ||
        avatar.imageVersion != null ||
        (banner ?: "wash") != "wash" ||
        bio != null

/** Create the account with this device's look, then upload this device's avatar photo, if any. */
suspend fun Account.registerWithProfile(username: String, password: String, profile: ProfileStore) {
    register(username, password, profile.look)
    val photo = profile.localAvatarData ?: return
    val remote = quietly { uploadAvatar(photo) } ?: return
    profile.update { it.copy(avatarImageVersion = remote.avatar.imageVersion) }
}

/**
 * Sign in, then reconcile the look: an account that has its own takes over this device's (and its
 * uploaded photo replaces the local one); a plain one gets this device's look and photo.
 */
suspend fun Account.loginWithProfile(username: String, password: String, profile: ProfileStore) {
    login(username, password)
    val remote = this.profile ?: return
    if (remote.hasCustomLook) {
        profile.adopt(remote.look)
        if (remote.avatar.imageVersion != null) profile.saveLocalAvatar(null)
    } else {
        val photo = profile.localAvatarData
        if (photo != null) {
            quietly { uploadAvatar(photo) }?.let { updated ->
                profile.update { it.copy(avatarImageVersion = updated.avatar.imageVersion) }
            }
        }
        quietly { updateLook(profile.look) }
    }
}

/** Swift's `try?`: the value, or null on any failure but cancellation. */
private suspend fun <T> quietly(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
