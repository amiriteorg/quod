package app.quod.games.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.core.content.ContextCompat
import app.quod.games.BuildConfig
import app.quod.online.Account
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * The app's long-lived objects, made once per process on first use (by the first screen): the
 * repository (`:game`), the account and sync engine (`:online`), and avatar images. They live as
 * long as the process, as iOS's `.shared` singletons do, so a sync or push started by one screen
 * outlives it. Use from the main thread.
 */
class AppGraph(private val context: Context) {
    /** Main thread, app lifetime: the sync engine's debounced pushes and lifecycle work run here. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val storage = WriteBehindStorage(FileStorage(File(context.filesDir, "Quod"))) { path, cause -> Log.e("Quod", "Could not save $path", cause) }
    private val keyValues = SharedPreferencesKeyValueStore(
        context.getSharedPreferences(SharedPreferencesKeyValueStore.FILE, Context.MODE_PRIVATE),
    )

    val repository = SudokuRepository(storage, keyValues)

    /** `https://api.quod.app/v1`, or in a debug build the server it was launched against. */
    val apiBase: String = ApiBase.resolve(BuildConfig.DEBUG, if (BuildConfig.DEBUG) debugPrefs(context).getString(ApiBase.KEY, null) else null)

    val account = Account(
        tokens = SessionTokenStore(SessionTokenStore.file(context.filesDir), KeystoreTokenCipher()),
        defaults = keyValues,
        base = apiBase,
    )

    /** Created right after the store, before anything is played: it installs the store's sync hooks. */
    val online = OnlineServices(repository.store, storage, account, scope)

    val avatars = AvatarImages(context.cacheDir)

    private var watching = false

    /** The app came to the front: sync, and watch the clock and the connection while it's there. */
    fun foreground() {
        // Launched or back while offline: note it, so the connection's return sends what waited.
        online.onConnectivity(currentlyOnline())
        online.onForeground()
        if (!watching) {
            watching = true
            ContextCompat.registerReceiver(context, timeReceiver, timeFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
            connectivity?.registerDefaultNetworkCallback(networkCallback)
        }
    }

    /** The app went to the back: push now, stop watching, and see that the last move is on disk. */
    fun background() {
        online.onBackground()
        storage.flush()
        if (watching) {
            watching = false
            runCatching { context.unregisterReceiver(timeReceiver) }
            runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        }
    }

    private val timeFilter = IntentFilter().apply {
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
        addAction(Intent.ACTION_DATE_CHANGED)
    }

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            online.onTimeChange()
        }
    }

    private val connectivity = ContextCompat.getSystemService(context, ConnectivityManager::class.java)

    private fun currentlyOnline(): Boolean {
        val manager = connectivity ?: return true
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Callbacks arrive on a system thread; the sync engine is main-thread only. */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val usable = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            scope.launch { online.onConnectivity(usable) }
        }

        override fun onLost(network: Network) {
            scope.launch { online.onConnectivity(false) }
        }

        override fun onUnavailable() {
            scope.launch { online.onConnectivity(false) }
        }
    }

    companion object {
        /** Debug builds only: where the `apiBase` launch extra is remembered. */
        fun debugPrefs(context: Context) = context.getSharedPreferences(ApiBase.PREFS, Context.MODE_PRIVATE)
    }
}
