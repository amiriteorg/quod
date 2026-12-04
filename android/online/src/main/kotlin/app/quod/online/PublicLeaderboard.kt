package app.quod.online

import kotlinx.serialization.Serializable

/**
 * A day's worldwide board as anyone can see it, signed in or not: no friends scope and no `me`.
 * Mirrors `GET /v1/public/leaderboards/:date/:difficulty` (`getPublicBoard` in server/src/routes/leaderboards.ts).
 */
@Serializable
data class PublicLeaderboard(
    val date: String,
    val difficulty: String,
    /** Everyone on the board, not only [entries]. */
    val total: Int,
    val entries: List<LeaderboardEntry>,
)

/** The public board for a day (or `today`, the server's UTC date) and level. Needs no account. */
suspend fun APIClient.publicLeaderboard(date: String, difficulty: String, limit: Int = 50): PublicLeaderboard =
    send("GET", "public/leaderboards/${date.pathSegment}/${difficulty.pathSegment}?limit=$limit", PublicLeaderboard.serializer())
