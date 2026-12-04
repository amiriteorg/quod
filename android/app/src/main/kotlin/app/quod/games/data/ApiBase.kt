package app.quod.games.data

import app.quod.online.APIClient
import java.net.URI

/**
 * Which API the app talks to. Release builds: always `https://api.quod.app/v1`. Debug builds may
 * be pointed at a test server, as iOS debug builds take `-QuodAPIBase`: launch with the intent
 * extra `apiBase` (`am start … -e apiBase http://10.0.2.2:8787/v1`), which is remembered until a
 * launch passes an empty one. Callers pass `BuildConfig.DEBUG`, so R8 drops the override from
 * release builds altogether.
 */
object ApiBase {
    /** The launch intent extra. */
    const val EXTRA = "apiBase"

    /** Where a debug build remembers the override (its own preferences file, never written in release). */
    const val PREFS = "quod.debug"
    const val KEY = "quod.debug.apiBase"

    /** The base to use: the remembered override in a debug build when it is a usable URL, else production. */
    fun resolve(debug: Boolean, stored: String?): String {
        if (!debug || stored == null) return APIClient.DEFAULT_BASE
        val trimmed = stored.trim().trimEnd('/')
        return if (isUsable(trimmed)) trimmed else APIClient.DEFAULT_BASE
    }

    /**
     * What a debug launch's extra does to the remembered override: a usable URL replaces it, an
     * empty value clears it (back to production), anything else leaves it alone.
     */
    fun afterLaunchExtra(current: String?, extra: String?): String? = when {
        extra == null -> current
        extra.isBlank() -> null
        isUsable(extra.trim().trimEnd('/')) -> extra.trim().trimEnd('/')
        else -> current
    }

    /** An absolute http(s) URL with a host. Plain http still needs the debug network config to allow its host. */
    fun isUsable(url: String): Boolean = try {
        val uri = URI(url)
        (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null
    } catch (_: Exception) {
        false
    }
}
