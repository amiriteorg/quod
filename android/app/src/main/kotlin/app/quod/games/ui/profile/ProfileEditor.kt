package app.quod.games.ui.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.quod.game.AvatarFrame
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.ProfileBanner
import app.quod.game.ProfileStore
import app.quod.game.Tint
import app.quod.games.data.AvatarCompressor
import app.quod.games.data.AvatarImages
import app.quod.games.data.AvatarMath
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.pressable
import app.quod.games.ui.social.ErrorLine
import app.quod.games.ui.social.FieldBox
import app.quod.games.ui.social.HeaderAction
import app.quod.games.ui.social.Page
import app.quod.games.ui.social.ProfileEditorModel
import app.quod.games.ui.social.characterCount
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.online.Account
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Photo or sticker avatar, frame, banner, color, bio, title and showcase. SudokuGame `ProfileEditor`.
 * The photo comes from the system photo picker (no storage permission), and is cropped, scaled and
 * compressed here before it is saved or uploaded.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileEditorPage(profile: ProfileStore, account: Account, images: AvatarImages?, onClose: () -> Unit) {
    val t = theme
    val p = t.palette
    val context = LocalContext.current
    val feedback = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val model = remember { ProfileEditorModel(profile, account) { url, data -> images?.store(url, data) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val jpeg = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { AvatarMath.readCapped(it, AvatarMath.PICK_MAX_BYTES) } }.getOrNull()
            }?.let { AvatarCompressor.prepareJpeg(it) }
            if (jpeg != null) {
                model.usePhoto(jpeg)
                feedback.play(HapticEvent.Place)
            } else {
                model.photoUnreadable()
                feedback.play(HapticEvent.Deny)
            }
        }
    }
    val signedIn = account.isSignedIn
    val look = model.look

    Page(
        "Edit profile",
        onBack = onClose,
        trailing = {
            if (model.saving) CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.padding(12.dp).size(22.dp))
            else HeaderAction("Save") {
                scope.launch {
                    feedback.play(HapticEvent.Place)
                    if (model.save()) onClose()
                }
            }
        },
    ) {
        ProfileHeader(model.previewLook, account.username ?: "Guest", username = model.previewUsername, localAvatarData = model.previewLocalData)
        model.saveError?.let { ErrorLine(it) }

        Section("Avatar photo") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill(QuodIcons.Photo, if (model.hasCustomPhoto) "Change photo" else "Upload photo", p.accentInk, fill = p.accent) {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                if (model.hasCustomPhoto) Pill(QuodIcons.Close, "Use sticker", p.ink) {
                    feedback.play(HapticEvent.Erase)
                    model.removePhoto()
                }
            }
            Text(
                if (signedIn) "Cropped square and shown to friends and on leaderboards." else "Saved on this device; uploads automatically when you sign in.",
                style = t.ui(12f), color = p.inkFaint,
            )
        }

        Section("Avatar sticker") {
            Grid(profile.unlockedStickers, 5) { sticker ->
                Pick(!model.hasCustomPhoto && look.avatarSticker == sticker.id, "${sticker.name} avatar", { model.pickSticker(sticker.id) }) {
                    StickerView(sticker, 50.dp, tilted = false)
                }
            }
        }

        Section("Avatar frame") {
            Grid(AvatarFrame.entries, 3) { frame ->
                val on = look.avatarFrame == frame
                Tile(on, "${frame.title} frame", { model.look = look.copy(avatarFrame = frame) }) {
                    AvatarView(
                        look.copy(avatarFrame = frame, title = null, showcase = emptyList()), 42.dp,
                        username = model.previewUsername, localData = model.previewLocalData,
                    )
                    Text(frame.title, style = t.ui(12f, if (on) FontWeight.SemiBold else FontWeight.Medium), color = if (on) p.ink else p.inkSoft)
                }
            }
        }

        Section("Card banner") {
            Grid(ProfileBanner.entries, 3) { banner ->
                val on = look.banner == banner
                Tile(on, "${banner.title} banner", { model.look = look.copy(banner = banner) }, padding = 6.dp) {
                    val shape = RoundedCornerShape(9.dp)
                    ProfileBannerBackdrop(banner, look.avatarColor, Modifier.fillMaxWidth().height(36.dp).clip(shape).border(0.5.dp, p.hairline, shape))
                    Text(banner.title, style = t.ui(12f, if (on) FontWeight.SemiBold else FontWeight.Medium), color = if (on) p.ink else p.inkSoft)
                }
            }
        }

        Section("Color") {
            Grid(Tint.profileColors, 4) { tint ->
                Pick(look.avatarColor == tint, "${tint.title} color", { model.look = look.copy(avatarColor = tint) }) {
                    Box(Modifier.size(34.dp).background(tint.accent(t.tone), CircleShape))
                }
            }
        }

        Section("Bio") {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldBox {
                    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 13.dp), contentAlignment = Alignment.CenterStart) {
                        if (model.bio.isEmpty()) Text("A short motto (e.g. No hints, ever.)", style = t.ui(15f, FontWeight.Normal), color = p.inkFaint)
                        BasicTextField(
                            model.bio, model::editBio,
                            Modifier.fillMaxWidth().semantics { contentDescription = "Bio" },
                            textStyle = t.ui(15f, FontWeight.Normal).copy(color = p.ink),
                            cursorBrush = SolidColor(p.accent),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        )
                    }
                }
                Text("${characterCount(model.bio)}/${ProfileEditorModel.BIO_LIMIT}", style = t.clock(11f, FontWeight.Medium), color = p.inkFaint)
            }
        }

        Section("Title") {
            val titles = profile.unlockedTitles
            if (titles.isEmpty()) {
                Text("Reach Tier 2 of any accomplishment to unlock a profile title.", style = t.ui(13f), color = p.inkSoft)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    for ((id, name) in listOf<Pair<String?, String>>(null to "None") + titles.map { it.id to it.name }) {
                        val on = look.title == id
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .pressable(scale = 0.95f, haptic = HapticEvent.Tick, role = Role.RadioButton) { model.look = look.copy(title = id) }
                                .semantics { selected = on },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                name, style = t.ui(14f, FontWeight.SemiBold), color = if (on) p.accentInk else p.ink,
                                modifier = Modifier.background(if (on) p.accent else p.surfaceHigh, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }

        Section("Showcase · up to 3") {
            Grid(profile.unlockedStickers, 5) { sticker ->
                val index = look.showcase.indexOf(sticker.id)
                Pick(index >= 0, "${sticker.name} in showcase", {
                    if (!model.toggleShowcase(sticker.id)) feedback.play(HapticEvent.Deny)
                }) {
                    Box {
                        StickerView(sticker, 50.dp, tilted = false)
                        if (index >= 0) {
                            Box(
                                Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(18.dp).background(p.accent, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) { Text("${index + 1}", style = t.ui(11f, FontWeight.Bold).copy(fontSize = t.fixed(11f)), color = p.accentInk) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(title)
        content()
    }
}

/** [items] in rows of [columns], each cell an equal share of the width. */
@Composable
fun <T> Grid(items: List<T>, columns: Int, spacing: Dp = 10.dp, cell: @Composable (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
        for (row in items.chunked(columns)) {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                for (item in row) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { cell(item) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A round choice with an accent ring when on. */
@Composable
private fun Pick(on: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val t = theme
    Box(
        Modifier
            .pressable(scale = 0.92f, haptic = HapticEvent.Tick, role = Role.RadioButton, onClick = onClick)
            .clearAndSetSemantics { selected = on; contentDescription = label }
            .border(2.5.dp, if (on) t.palette.accent else Color.Transparent, CircleShape)
            .padding(5.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** A card-like choice with an accent edge when on (frames, banners). */
@Composable
private fun Tile(on: Boolean, label: String, onClick: () -> Unit, padding: Dp = 10.dp, content: @Composable () -> Unit) {
    val t = theme
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .pressable(scale = 0.95f, haptic = HapticEvent.Tick, role = Role.RadioButton, onClick = onClick)
            .clearAndSetSemantics { selected = on; contentDescription = label }
            .background(t.palette.surface, shape)
            .border(if (on) 2.dp else 0.5.dp, if (on) t.palette.accent else t.palette.hairline, shape)
            .padding(vertical = if (padding == 6.dp) 6.dp else 10.dp, horizontal = padding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}
