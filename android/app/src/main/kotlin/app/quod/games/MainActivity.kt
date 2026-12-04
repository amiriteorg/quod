package app.quod.games

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.quod.games.ui.QuodApp
import app.quod.games.ui.QuodViewModel
import app.quod.games.ui.rememberQuodTheme
import app.quod.games.ui.theme.Haptics
import app.quod.games.ui.theme.SilentFeedback

class MainActivity : ComponentActivity() {
    private val vm: QuodViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val quodTheme = rememberQuodTheme(vm)
            val look by vm.settings.look.collectAsState()
            val view = LocalView.current
            val haptics = remember(view) { Haptics(this, view) }
            DisposableEffect(haptics) {
                vm.feedback.target = haptics
                onDispose { vm.feedback.target = SilentFeedback }
            }
            LaunchedEffect(look.haptics) { haptics.isEnabled = look.haptics }
            // The app keeps its own appearance (Night, or Dark on a light phone): bar icons follow it.
            LaunchedEffect(quodTheme.isDark) {
                val bars = if (quodTheme.isDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            LifecycleResumeEffect(Unit) {
                vm.store.refreshDay()
                onPauseOrDispose { }
            }
            QuodApp(vm, quodTheme)
        }
    }

    // Hardware keys reach the puzzle before Compose's focus system can spend arrows and Tab on
    // moving focus. Lint's RestrictedApi here is a false positive: overriding a public Activity
    // method that androidx.core's ComponentActivity happens to annotate.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = vm.keys.handler
        if (handler != null && handler(androidx.compose.ui.input.key.KeyEvent(event))) return true
        return super.dispatchKeyEvent(event)
    }
}
