package app.quod.games.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.compose.ui.unit.em
import app.quod.games.ui.components.AppIconTile
import app.quod.games.ui.components.Hairline
import app.quod.games.ui.components.PixelText
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.QuodWordmark
import app.quod.games.ui.components.SettingToggle
import app.quod.games.ui.components.VoxelQ
import app.quod.games.ui.components.group
import app.quod.games.ui.components.pressable
import app.quod.games.ui.components.currentLocale
import app.quod.game.Appearance
import app.quod.game.BoardStyle
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.KeyCount
import app.quod.game.QuodExport
import app.quod.game.QuodSettings
import app.quod.game.SudokuPreferences
import app.quod.game.Tint
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.LocalQuodTheme
import app.quod.games.ui.theme.QuodTheme
import app.quod.games.ui.theme.theme
import java.util.Locale

private enum class SettingsPage { Main, Licenses }

/**
 * Look, play, feel, your data and about. SudokuGame `SudokuSettingsView` with `DataSettingsSection`
 * and the About section; reminders, rating and the App Store links are iPhone-only for now.
 */
@Composable
fun SettingsScreen(
    /** `:game`'s settings objects: setting a property saves it under the iOS key and publishes. */
    writeLook: QuodSettings,
    writePrefs: SudokuPreferences,
    look: QuodSettings.State,
    prefs: SudokuPreferences.State,
    solveCount: Int,
    export: () -> QuodExport,
    onReset: () -> Unit,
    onDone: () -> Unit,
    /** Signed in: the reset leaves the account's copy, which comes back on the next sync. */
    signedIn: Boolean = false,
    /** Debug builds: the API this build talks to, shown under About. Null in release. */
    apiBase: String? = null,
) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.Main) }
    BackHandler(page != SettingsPage.Main) { page = SettingsPage.Main }
    AnimatedContent(
        page,
        transitionSpec = {
            val forward = targetState == SettingsPage.Licenses
            (slideInHorizontally { if (forward) it else -it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { if (forward) -it / 3 else it } + fadeOut())
        },
        label = "settings",
    ) { current ->
        when (current) {
            SettingsPage.Main -> MainPage(writeLook, writePrefs, look, prefs, solveCount, export, onReset, onDone, signedIn, apiBase) { page = SettingsPage.Licenses }
            SettingsPage.Licenses -> LicensesPage { page = SettingsPage.Main }
        }
    }
}

@Composable
private fun SheetHeader(title: String, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val t = theme
    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) { leading?.invoke() }
        Text(title, style = t.ui(17f, FontWeight.SemiBold), color = t.palette.ink, modifier = Modifier.align(Alignment.Center))
        Box(Modifier.align(Alignment.CenterEnd)) { trailing?.invoke() }
    }
}

@Composable
private fun TextAction(title: String, onClick: () -> Unit) {
    val t = theme
    Box(Modifier.heightIn(min = 48.dp).pressable(scale = 0.95f, haptic = null, onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(title, style = t.ui(17f, FontWeight.SemiBold), color = t.palette.accent)
    }
}

@Composable
private fun Section(header: String?, footer: String? = null, content: @Composable () -> Unit) {
    val t = theme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (header != null) Text(
            header.uppercase(currentLocale), style = t.ui(12f, FontWeight.SemiBold).copy(letterSpacing = 0.05.em),
            color = t.palette.inkSoft, modifier = Modifier.padding(start = 16.dp),
        )
        Column(Modifier.fillMaxWidth().group()) { content() }
        if (footer != null) Text(footer, style = t.ui(12f), color = t.palette.inkSoft, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun MainPage(
    /** `:game`'s settings objects: setting a property saves it under the iOS key and publishes. */
    writeLook: QuodSettings,
    writePrefs: SudokuPreferences,
    look: QuodSettings.State,
    prefs: SudokuPreferences.State,
    solveCount: Int,
    export: () -> QuodExport,
    onReset: () -> Unit,
    onDone: () -> Unit,
    signedIn: Boolean,
    apiBase: String?,
    openLicenses: () -> Unit,
) {
    val t = theme
    val context = LocalContext.current
    val feedback = LocalHaptics.current
    var confirmReset by remember { mutableStateOf(false) }
    var exportFailed by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<QuodExport?>(null) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        exportFailed = runCatching {
            val data = pending ?: export()
            context.contentResolver.openOutputStream(uri)!!.use { it.write(data.encoded().toByteArray()) }
        }.isFailure
        if (exportFailed) feedback.play(HapticEvent.Deny)
    }

    Column(Modifier.fillMaxSize()) {
        SheetHeader("Settings", trailing = { TextAction("Done", onDone) })
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Section("Look", footer = "The color sets the accent. Night is a low-glow dark for playing in bed.") {
                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (style in BoardStyle.entries) {
                        val on = look.style == style
                        Column(
                            Modifier
                                .weight(1f)
                                .pressable(scale = 0.95f, haptic = HapticEvent.Tick) { writeLook.style = style }
                                .semantics { selected = on; contentDescription = "${style.title} style" },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StyleSwatch(style, t, look.tint, Modifier.fillMaxWidth().height(92.dp).border(if (on) 2.5.dp else 0.5.dp, if (on) t.palette.accent else t.palette.hairline, RoundedCornerShape(12.dp)))
                            Text(style.title, style = t.ui(13f, if (on) FontWeight.SemiBold else FontWeight.Medium), color = if (on) t.palette.ink else t.palette.inkSoft)
                        }
                    }
                }
                Hairline(start = 16.dp)
                Segmented(Appearance.entries, look.appearance, { it.title }, Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) { a ->
                    writeLook.appearance = a
                }
                Hairline(start = 16.dp)
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        Text("Color", style = t.ui(16f, FontWeight.Normal), color = t.palette.ink, modifier = Modifier.weight(1f))
                        Text(look.tint.title, style = t.ui(16f, FontWeight.Normal), color = t.palette.inkSoft)
                    }
                    Row {
                        for (tint in Tint.selectable) {
                            val on = look.tint == tint
                            val scale by animateFloatAsState(if (on) 1f else 0.94f, label = "tint")
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .pressable(scale = 0.9f, haptic = HapticEvent.Tick) { writeLook.tint = tint }
                                    .semantics { selected = on; contentDescription = "${tint.title} color" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier
                                        .border(2.dp, if (on) t.palette.accent else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(50.dp * 0.225f + 3.dp))
                                        .padding(3.dp),
                                ) {
                                    AppIconTile(tint, 50.dp * scale)
                                }
                            }
                        }
                    }
                }
            }

            Section("Play") {
                SettingToggle("Show timer", prefs.showTimer, { v -> writePrefs.showTimer = v })
                Hairline(start = 16.dp)
                SettingToggle("Number first", prefs.numberFirst, { v -> writePrefs.numberFirst = v }, "Pick a number, then tap every cell it goes in")
                Hairline(start = 16.dp)
                SettingToggle("Mark mistakes", prefs.checkMistakes, { v -> writePrefs.checkMistakes = v }, "Show a wrong digit the moment it’s written")
                Hairline(start = 16.dp)
                SettingToggle(
                    "Highlight conflicts", prefs.highlightConflicts, { v -> writePrefs.highlightConflicts = v },
                    "Underline a digit that repeats in its row, column or box. It never checks the answer",
                )
                Hairline(start = 16.dp)
                SettingToggle("Highlight row, column and box", prefs.highlightHouse, { v -> writePrefs.highlightHouse = v })
                Hairline(start = 16.dp)
                SettingToggle("Highlight matching numbers", prefs.highlightSame, { v -> writePrefs.highlightSame = v }, "Including pencil marks")
                Hairline(start = 16.dp)
                SettingToggle("Tidy notes", prefs.autoCleanNotes, { v -> writePrefs.autoCleanNotes = v }, "Writing a digit removes it from notes it can see")
                Hairline(start = 16.dp)
                SettingToggle("Fade finished numbers", prefs.dimFinishedDigits, { v -> writePrefs.dimFinishedDigits = v })
                Hairline(start = 16.dp)
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Number count", style = t.ui(16f, FontWeight.Normal), color = t.palette.ink)
                    Segmented(KeyCount.entries, prefs.keyCount, { it.title }) { k -> writePrefs.keyCount = k }
                }
            }

            Section("Feel") {
                SettingToggle("Haptics", look.haptics, { v -> writeLook.haptics = v }, "Taps, ticks and a swell when you finish")
            }

            Section(
                "Your data",
                footer = if (exportFailed) "The export couldn’t be written. Try again in a moment."
                else "The export is a plain JSON file of your solves, trophies, look and settings: $solveCount ${if (solveCount == 1) "solve" else "solves"} so far.",
            ) {
                ActionRow(QuodIcons.Share, "Export my data", t.palette.ink) {
                    // Built now, from what is on the device this moment; the picker names the file.
                    val data = export()
                    pending = data
                    exporter.launch(data.fileName())
                }
                Hairline(start = 50.dp)
                ActionRow(QuodIcons.Restart, "Reset local progress", t.palette.error) { confirmReset = true }
            }

            Section("About") {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    VoxelQ(36.dp, onDark = t.isDark)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        QuodWordmark(14.dp)
                        Text("Logic puzzles, made properly.", style = t.ui(13f), color = t.palette.inkSoft)
                    }
                }
                Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Quod is free. No ads and no tracking. An account is optional, just a username and a password, for friends, leaderboards and keeping your puzzles in step across your devices. Without one, your puzzles and progress stay on this device. More at quod.app.",
                        style = t.ui(13f, FontWeight.Normal), color = t.palette.inkSoft,
                    )
                    Text(
                        "Numerals are set in Inter Display by Rasmus Andersson and Libre Baskerville by Pablo Impallari, both under the SIL Open Font License.",
                        style = t.ui(13f, FontWeight.Normal), color = t.palette.inkSoft,
                    )
                }
                Hairline(start = 50.dp)
                ActionRow(QuodIcons.Share, "Share Quod", t.palette.ink, iconTint = t.palette.accent) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "Quod: three daily Sudoku, graded by the techniques they actually need. Free, with no ads and no tracking. https://quod.app")
                    context.startActivity(Intent.createChooser(send, null))
                }
                Hairline(start = 50.dp)
                ActionRow(QuodIcons.Book, "Font licenses", t.palette.ink, iconTint = t.palette.accent, chevron = true, onClick = openLicenses)
                for ((title, url) in listOf("Privacy policy" to "https://quod.app/privacy/", "Terms of use" to "https://quod.app/terms/", "Support" to "https://quod.app/support/")) {
                    Hairline(start = 50.dp)
                    ActionRow(QuodIcons.External, title, t.palette.ink, iconTint = t.palette.accent, external = true) {
                        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                    }
                }
                Hairline(start = 16.dp)
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Version", style = t.ui(16f, FontWeight.Normal), color = t.palette.ink, modifier = Modifier.weight(1f))
                    Text(remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "1.0" }, style = t.ui(16f, FontWeight.Normal), color = t.palette.inkSoft)
                }
                if (apiBase != null) {
                    // Debug builds only: which server this build was launched against (`-e apiBase`).
                    Hairline(start = 16.dp)
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("API server", style = t.ui(16f, FontWeight.Normal), color = t.palette.ink, modifier = Modifier.weight(1f))
                        Text(apiBase, style = t.ui(13f, FontWeight.Normal), color = t.palette.inkSoft)
                    }
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = t.palette.surface,
            title = { Text("Reset local progress?", style = t.ui(18f, FontWeight.SemiBold), color = t.palette.ink) },
            text = {
                Text(
                    "Deletes from this phone: games in progress, every solve and its time, your streak, bests, accomplishments and trophies.\n\nKeeps your settings, look, stickers, titles and account, and times already on the leaderboard." +
                        (if (signedIn) "\n\nYour account keeps its copy: its puzzles and solves come back here on the next sync." else "") +
                        "\n\nThis can’t be undone. Export first if you might want them.",
                    style = t.ui(15f, FontWeight.Normal), color = t.palette.inkSoft,
                )
            },
            confirmButton = {
                TextButton({ confirmReset = false; onReset(); feedback.play(HapticEvent.Erase) }) {
                    Text("Reset progress", style = t.ui(15f, FontWeight.SemiBold), color = t.palette.error)
                }
            },
            dismissButton = { TextButton({ confirmReset = false }) { Text("Cancel", style = t.ui(15f, FontWeight.SemiBold), color = t.palette.ink) } },
        )
    }
}

@Composable
private fun ActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, tint: androidx.compose.ui.graphics.Color,
    iconTint: androidx.compose.ui.graphics.Color = tint, external: Boolean = false, chevron: Boolean = false, onClick: () -> Unit,
) {
    val t = theme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).pressable(scale = 0.98f, haptic = null, onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        QIcon(icon, iconTint, 20.dp, Modifier.width(22.dp))
        Text(title, style = t.ui(16f, FontWeight.Normal), color = tint, modifier = Modifier.weight(1f))
        if (external) QIcon(QuodIcons.External, t.palette.inkFaint, 14.dp)
        if (chevron) QIcon(QuodIcons.ChevronRight, t.palette.inkFaint, 18.dp)
    }
}

/** A segmented control in the app's own look. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, title: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val t = theme
    val feedback = LocalHaptics.current
    Row(
        modifier.fillMaxWidth().background(t.palette.surfaceHigh, RoundedCornerShape(10.dp)).padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (option in options) {
            val on = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .background(if (on) t.palette.surface else t.palette.surfaceHigh, RoundedCornerShape(8.dp))
                    .pressable(scale = 0.97f, haptic = null, role = Role.Tab) { if (!on) { feedback.play(HapticEvent.Toggle); onSelect(option) } }
                    .semantics { this.selected = on },
                contentAlignment = Alignment.Center,
            ) { Text(title(option), style = t.ui(14f, if (on) FontWeight.SemiBold else FontWeight.Medium), color = t.palette.ink, maxLines = 1) }
        }
    }
}

/** A corner of a board drawn in a given style, for the picker. */
@Composable
private fun StyleSwatch(style: BoardStyle, current: QuodTheme, tint: Tint, modifier: Modifier) {
    val swatch = remember(style, current.tone, tint, current.fontScale) { QuodTheme(style, current.tone, tint, current.fontScale) }
    val p = swatch.palette
    val digits = listOf(5, 0, 3, 0, 7, 0, 9, 0, 1)
    CompositionLocalProvider(LocalQuodTheme provides swatch) {
        Box(modifier.background(p.background, RoundedCornerShape(12.dp)).padding(8.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            Column(Modifier.aspectRatio(1f).border(swatch.boxRuleWidth, p.boxRule)) {
                for (r in 0 until 3) Row(Modifier.weight(1f)) {
                    for (c in 0 until 3) {
                        val i = r * 3 + c
                        val sel = i == 4
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .background(if (sel) p.accent else if (digits[i] != 0) p.givenFill else p.cellFill)
                                .border(0.5.dp, p.rule),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (digits[i] != 0) {
                                val color = if (sel) p.accentInk else p.givenInk
                                if (swatch.isPixel) PixelText("${digits[i]}", 2.dp, color)
                                else Text("${digits[i]}", style = swatch.digit(13f, given = !sel), color = color)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LicensesPage(onBack: () -> Unit) {
    val t = theme
    val context = LocalContext.current
    val texts = remember {
        listOf("Inter" to "licenses/Inter-OFL.txt", "Libre Baskerville" to "licenses/LibreBaskerville-OFL.txt").map { (name, path) ->
            name to runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrDefault("")
        }
    }
    Column(Modifier.fillMaxSize()) {
        SheetHeader("Font licenses", leading = {
            Box(Modifier.size(48.dp).pressable(scale = 0.9f, haptic = null, onClick = onBack).semantics { contentDescription = "Back" }, contentAlignment = Alignment.Center) {
                QIcon(QuodIcons.ChevronLeft, t.palette.accent, 28.dp)
            }
        })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                "Quod bundles two typefaces under the SIL Open Font License 1.1, reproduced in full below. Interface icons are from Google’s Material Icons, under the Apache License 2.0.",
                style = t.ui(13f), color = t.palette.inkSoft,
            )
            for ((name, text) in texts) {
                Column(Modifier.fillMaxWidth().group().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(name, style = t.ui(17f, FontWeight.SemiBold), color = t.palette.ink)
                    Text(text, style = t.ui(11f, FontWeight.Normal).copy(fontFamily = FontFamily.Monospace), color = t.palette.inkSoft)
                }
            }
        }
    }
}
