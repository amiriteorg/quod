package app.quod.games

import android.app.Activity
import android.app.Application
import android.os.Bundle
import app.quod.games.data.AppGraph

/**
 * The process: holds the [graph] (made on first use, after a debug launch has had its say about the
 * API base) and tells it when the app comes to the front and goes to the back, as iOS's scene phase
 * does. Turning the phone recreates the activity without leaving the front, so that is not counted.
 */
class QuodApplication : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }

    private var started = 0
    private var recreating = false

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                started++
                if (started == 1 && !recreating) graph.foreground()
                recreating = false
            }

            override fun onActivityStopped(activity: Activity) {
                started--
                if (activity.isChangingConfigurations) {
                    recreating = true
                    return
                }
                if (started == 0) graph.background()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
