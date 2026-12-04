package app.quod.online

import app.quod.game.AvatarFrame
import app.quod.game.ProfileBanner
import app.quod.game.ProfileLook
import app.quod.game.StickerCatalog
import app.quod.game.Tint
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray

/*
 * The API's objects, field for field as `Models.swift` decodes and encodes them (docs/API.md
 * "Objects"). A Swift optional is a nullable with a null default here: it may be missing or null.
 * A non-optional field is required, so an answer without it fails to decode, as in Swift.
 */

/** What another player can see about you. Mirrors `Profile` in docs/API.md. */
@Serializable
data class RemoteProfile(
    val username: String,
    val avatar: Avatar,
    val title: String? = null,
    val showcase: List<String>,
    val tint: String,
    val banner: String? = null,
    val bio: String? = null,
    val stats: Stats? = null,
    /** `YYYY-MM-DD`. */
    val joined: String? = null,
) {
    @Serializable
    data class Avatar(
        val sticker: String,
        val color: String,
        val frame: String? = null,
        /** Null without an uploaded photo; see [Account.avatarURL]. */
        val imageVersion: String? = null,
    )

    @Serializable
    data class Stats(
        val solved: Int,
        val streak: Int,
        val longestStreak: Int,
        val best: Best,
        val trophies: Int,
        val stickers: Int,
    ) {
        /** Fastest unassisted seconds per level. A null best is left out of the JSON, as Swift does. */
        @Serializable
        data class Best(val easy: Int? = null, val medium: Int? = null, val hard: Int? = null)

        companion object {
            val empty = Stats(solved = 0, streak = 0, longestStreak = 0, best = Best(null, null, null), trophies = 0, stickers = 0)
        }
    }

    val id: String get() = username

    /** The look in app terms, falling back to defaults for anything unknown. */
    val look: ProfileLook
        get() = ProfileLook(
            avatarSticker = if (StickerCatalog.sticker(avatar.sticker) != null) avatar.sticker else "pencil",
            avatarColor = Tint.of(avatar.color) ?: Tint.Tangerine,
            avatarFrame = AvatarFrame.entries.firstOrNull { it.rawValue == avatar.frame } ?: AvatarFrame.None,
            avatarImageVersion = avatar.imageVersion,
            title = title,
            showcase = showcase.filter { StickerCatalog.sticker(it) != null },
            banner = ProfileBanner.entries.firstOrNull { it.rawValue == banner } ?: ProfileBanner.Wash,
            bio = ProfileLook.cleanBio(bio),
        )
}

/** How a player stands to you. */
@Serializable
enum class Relation(val rawValue: String) {
    @SerialName("self") Self("self"),
    @SerialName("friends") Friends("friends"),
    @SerialName("outgoing") Outgoing("outgoing"),
    @SerialName("incoming") Incoming("incoming"),
    @SerialName("blocked") Blocked("blocked"),
    @SerialName("none") None("none"),
}

/** `GET /users/:username`. */
@Serializable
data class PlayerPage(val profile: RemoteProfile, val relation: Relation)

@Serializable
data class LeaderboardEntry(
    val rank: Int,
    val username: String,
    val avatar: RemoteProfile.Avatar,
    val title: String? = null,
    val tint: String,
    val seconds: Int,
    val mistakes: Int,
) {
    val id: String get() = username
}

/** `GET /leaderboards/:date/:difficulty`. [me] is your own entry, wherever it ranks; null if you have none. */
@Serializable
data class Leaderboard(
    val date: String,
    val difficulty: String,
    /** `global` or `friends`. */
    val scope: String,
    /** Everyone on the board, not only [entries]. */
    val total: Int,
    val entries: List<LeaderboardEntry>,
    val me: LeaderboardEntry? = null,
)

/** `GET /friends`. */
@Serializable
data class FriendsList(
    val friends: List<RemoteProfile>,
    val incoming: List<RemoteProfile>,
    val outgoing: List<RemoteProfile>,
) {
    companion object {
        val empty = FriendsList(emptyList(), emptyList(), emptyList())
    }
}

/** `POST /scores`: a daily solved, with the grid the server checks. */
@Serializable
data class ScoreSubmission(
    val date: String,
    val difficulty: String,
    val seconds: Int,
    val mistakes: Int,
    val hints: Int,
    /** 81 digits, the solved board. */
    val grid: String,
    val solvedOn: String,
)

/** The answer to a score. [rank] and [total] are on the global board, null when unranked. */
@Serializable
data class ScoreResult(
    val ranked: Boolean,
    val rank: Int? = null,
    val total: Int? = null,
    val best: Int? = null,
)

@Serializable internal data class Credentials(val username: String, val password: String)
@Serializable internal data class SessionResponse(val token: String, val profile: RemoteProfile)
@Serializable internal data class MeResponse(val profile: RemoteProfile, val blocked: List<String>, val incomingRequests: Int? = null)
@Serializable internal data class ProfileResponse(val profile: RemoteProfile)
@Serializable internal data class UsersResponse(val users: List<RemoteProfile>)
@Serializable internal data class RelationResponse(val relation: Relation)
@Serializable internal data class PasswordChange(val currentPassword: String, val newPassword: String)
@Serializable internal data class PasswordOnly(val password: String)
@Serializable internal data class ReportBody(val username: String, val reason: String)

/**
 * `PATCH /me/profile`, as Swift's `ProfilePatch.encode(to:)` writes it: every key, with `title` and
 * `bio` as an explicit `null` when unset, which the server reads as "clear it".
 */
internal fun profilePatch(look: ProfileLook) = jsonObjectOf(
    "avatar" to jsonObjectOf(
        "sticker" to JsonPrimitive(look.avatarSticker),
        "color" to JsonPrimitive(look.avatarColor.rawValue),
        "frame" to JsonPrimitive(look.avatarFrame.rawValue),
    ),
    "title" to (look.title?.let(::JsonPrimitive) ?: JsonNull),
    "showcase" to JsonArray(look.showcase.map(::JsonPrimitive)),
    "tint" to JsonPrimitive(look.avatarColor.rawValue),
    "banner" to JsonPrimitive(look.banner.rawValue),
    "bio" to (ProfileLook.cleanBio(look.bio)?.let(::JsonPrimitive) ?: JsonNull),
)
