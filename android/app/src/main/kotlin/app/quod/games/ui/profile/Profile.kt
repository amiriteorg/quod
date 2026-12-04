package app.quod.games.ui.profile

import android.content.ClipData
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import app.quod.game.AvatarFrame
import app.quod.game.BoardStyle
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.ProfileBanner
import app.quod.game.ProfileLook
import app.quod.game.Sticker
import app.quod.game.StickerCatalog
import app.quod.game.Tint
import app.quod.game.TitleCatalog
import app.quod.games.data.AvatarImages
import app.quod.games.data.AvatarMath
import app.quod.games.data.SafeBitmap
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.currentLocale
import app.quod.games.ui.components.pressable
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.QuodTheme
import app.quod.games.ui.theme.Tone
import app.quod.games.ui.theme.hex
import app.quod.games.ui.theme.mix
import app.quod.games.ui.theme.swatch
import app.quod.games.ui.theme.theme
import app.quod.online.Account
import app.quod.online.RemoteProfile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where avatar photos come from: the account's URLs and the image cache. Null in previews and tests (stickers only). */
class AvatarSource(private val account: Account, val images: AvatarImages) {
    fun url(username: String, version: String?): String? = account.avatarURL(username, version)
}

val LocalAvatarSource = compositionLocalOf<AvatarSource?> { null }

/** A tint's accent, as iOS's `Theme(style: .clean, tone:, tint:).palette.accent`. */
fun Tint.accent(tone: Tone = Tone.Light): Color = QuodTheme(BoardStyle.Clean, tone, this).palette.accent

/** The look a board or list entry carries: avatar only, as iOS's `RemoteProfile.Avatar.look`. */
val RemoteProfile.Avatar.look: ProfileLook
    get() = ProfileLook(
        avatarSticker = if (StickerCatalog.sticker(sticker) != null) sticker else "pencil",
        avatarColor = Tint.of(color) ?: Tint.Tangerine,
        avatarFrame = AvatarFrame.entries.firstOrNull { it.rawValue == frame } ?: AvatarFrame.None,
        avatarImageVersion = imageVersion,
    )

/** Your own photo as a bitmap, decoded once per value (it is a small JPEG this app made). */
@Composable
fun rememberLocalPhoto(data: ByteArray?): ImageBitmap? = remember(data) {
    data?.let { SafeBitmap.decode(it, AvatarMath.REMOTE_MAX_PIXELS, AvatarMath.PICK_THUMBNAIL)?.asImageBitmap() }
}

/**
 * A photo or sticker on a colored disc, optionally framed: how a player appears everywhere.
 * SudokuGame `AvatarView`. [localData] (your own photo on this device) wins over the uploaded one.
 */
@Composable
fun AvatarView(look: ProfileLook, size: Dp, modifier: Modifier = Modifier, username: String? = null, localData: ByteArray? = null) {
    val tint = look.avatarColor.accent()
    val isPixel = look.avatarFrame == AvatarFrame.Pixel
    val inner = if (look.avatarFrame == AvatarFrame.None) size else size * 0.88f
    val clip: Shape = if (isPixel) RoundedCornerShape(max(3.dp, size * 0.12f)) else CircleShape
    val local = rememberLocalPhoto(localData)
    val source = LocalAvatarSource.current
    val url = if (localData == null && username != null) source?.url(username, look.avatarImageVersion) else null
    val remote by produceState(url?.let { source?.images?.cached(it) }, url) {
        value = if (url == null) null else source?.images?.cached(url) ?: source?.images?.load(url)
    }
    val photo = local ?: remote
    Box(modifier.size(size).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) { frameBackdrop(look.avatarFrame, tint) }
        if (photo != null) {
            Image(photo, null, Modifier.size(inner).clip(clip), contentScale = ContentScale.Crop)
        } else {
            Box(
                Modifier.size(inner).clip(clip).background(Brush.verticalGradient(listOf(tint.mix(Color.White, 0.35f), tint))),
                contentAlignment = Alignment.Center,
            ) {
                StickerCatalog.sticker(look.avatarSticker)?.let { StickerView(it, inner * 0.78f, tilted = false) }
            }
        }
        if (look.avatarFrame == AvatarFrame.None) {
            Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape))
        }
    }
}

private fun DrawScope.frameBackdrop(frame: AvatarFrame, tint: Color) {
    val side = size.minDimension
    val line = maxOf(2.dp.toPx(), side * 0.055f)
    fun ring(width: Float, brush: Brush, inset: Float = 0f) {
        val r = side / 2 - inset - width / 2
        if (r > 0) drawCircle(brush, r, center, style = Stroke(width))
    }
    when (frame) {
        AvatarFrame.None -> Unit
        AvatarFrame.Ring -> ring(line, Brush.linearGradient(listOf(tint, tint)))
        AvatarFrame.Double -> {
            ring(maxOf(1.5.dp.toPx(), line * 0.6f), Brush.linearGradient(listOf(tint.copy(alpha = 0.45f), tint.copy(alpha = 0.45f))))
            ring(maxOf(1.5.dp.toPx(), line * 0.7f), Brush.linearGradient(listOf(tint, tint)), inset = maxOf(2.5.dp.toPx(), side * 0.045f))
        }
        AvatarFrame.Gold -> ring(
            line * 1.15f,
            Brush.linearGradient(listOf(hex(0xFFE699), hex(0xD99400), hex(0xFFF2C2), hex(0xB87300)), Offset.Zero, Offset(side, side)),
        )
        AvatarFrame.Holo -> ring(
            line * 1.15f,
            Brush.sweepGradient(listOf(hex(0xFF2D55), hex(0xFF9500), hex(0xFFCC00), hex(0x00C7BE), hex(0x32ADE6), hex(0x5856D6), hex(0xFF2D55)), center),
        )
        AvatarFrame.Pixel -> {
            val w = maxOf(2.dp.toPx(), line)
            val radius = maxOf(4.dp.toPx(), side * 0.14f)
            drawRoundRect(tint, Offset(w / 2, w / 2), Size(side - w, side - w), CornerRadius(radius), style = Stroke(w))
        }
    }
}

/** The backdrop behind a profile card. SudokuGame `ProfileBannerBackdrop`. */
@Composable
fun ProfileBannerBackdrop(banner: ProfileBanner, color: Tint, modifier: Modifier = Modifier) {
    val t = theme
    val tint = remember(color, t.tone) { color.accent(t.tone) }
    val base = t.palette.surface
    val dark = t.isDark
    Canvas(modifier) {
        fun wash(alphaDark: Float, alphaLight: Float, diagonal: Boolean = false) = drawRect(
            if (diagonal) Brush.linearGradient(listOf(tint.copy(alpha = if (dark) alphaDark else alphaLight), base), Offset.Zero, Offset(size.width, size.height))
            else Brush.verticalGradient(listOf(tint.copy(alpha = if (dark) alphaDark else alphaLight), base)),
        )
        val unit = density
        when (banner) {
            ProfileBanner.Wash -> wash(0.24f, 0.17f)
            ProfileBanner.Grid -> {
                wash(0.18f, 0.12f)
                val step = 24 * unit
                val thin = Path()
                val bold = Path()
                var i = 0
                var x = 0f
                while (x <= size.width) {
                    (if (i % 3 == 0) bold else thin).apply { moveTo(x, 0f); lineTo(x, size.height) }
                    x += step; i++
                }
                i = 0
                var y = 0f
                while (y <= size.height) {
                    (if (i % 3 == 0) bold else thin).apply { moveTo(0f, y); lineTo(size.width, y) }
                    y += step; i++
                }
                drawPath(thin, tint.copy(alpha = if (dark) 0.12f else 0.09f), style = Stroke(0.5f * unit))
                drawPath(bold, tint.copy(alpha = if (dark) 0.24f else 0.18f), style = Stroke(1.2f * unit))
            }
            ProfileBanner.Dots -> {
                wash(0.2f, 0.14f, diagonal = true)
                val step = 18 * unit
                var y = 10 * unit
                while (y < size.height * 0.72f) {
                    val fade = maxOf(0f, 1 - y / (size.height * 0.75f))
                    var x = 10 * unit
                    while (x < size.width) {
                        drawCircle(tint.copy(alpha = (if (dark) 0.28f else 0.22f) * fade), 1.5f * unit, Offset(x + 1.5f * unit, y + 1.5f * unit))
                        x += step
                    }
                    y += step
                }
            }
            ProfileBanner.Stripes -> {
                wash(0.2f, 0.13f)
                val spacing = 20 * unit
                val path = Path()
                var x = -size.height
                while (x < size.width + size.height) {
                    path.moveTo(x, 0f); path.lineTo(x + size.height, size.height)
                    x += spacing
                }
                drawPath(path, tint.copy(alpha = if (dark) 0.14f else 0.1f), style = Stroke(5 * unit))
            }
            ProfileBanner.Sunset -> drawRect(
                Brush.linearGradient(
                    listOf(hex(0xFF8B3D, if (dark) 0.34f else 0.24f), hex(0xE0457B, if (dark) 0.24f else 0.16f), base),
                    Offset.Zero, Offset(size.width, size.height),
                ),
            )
            ProfileBanner.Aurora -> drawRect(
                Brush.linearGradient(
                    listOf(hex(0x6A55D6, if (dark) 0.36f else 0.22f), hex(0x0E9C78, if (dark) 0.26f else 0.16f), base),
                    Offset.Zero, Offset(size.width, size.height),
                ),
            )
        }
    }
}

/** Name, title, bio and showcase, on the player's chosen banner. SudokuGame `ProfileHeader`. */
@Composable
fun ProfileHeader(
    look: ProfileLook,
    name: String,
    modifier: Modifier = Modifier,
    username: String? = null,
    localAvatarData: ByteArray? = null,
    subtitle: String? = null,
    copyableHandle: String? = null,
    onEdit: (() -> Unit)? = null,
    onSelectSticker: ((Sticker) -> Unit)? = null,
) {
    val t = theme
    val p = t.palette
    val tint = remember(look.avatarColor, t.tone) { look.avatarColor.accent(t.tone) }
    val shape = RoundedCornerShape(if (t.isPixel) 4.dp else 28.dp)
    val feedback = LocalHaptics.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .border(if (t.isPixel) 2.dp else 0.5.dp, p.hairline, shape),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth()) {
            ProfileBannerBackdrop(look.banner, look.avatarColor, Modifier.matchParentSize())
            Column(
                Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                AvatarView(look, 96.dp, username = username, localData = localAvatarData)
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(name, style = t.ui(24f, FontWeight.Bold), color = p.ink, modifier = Modifier.semantics { heading() })
                    TitleCatalog.name(look.title)?.let {
                        Text(it.uppercase(currentLocale), style = t.ui(11f, FontWeight.Bold).copy(letterSpacing = 0.11.em), color = tint)
                    }
                    ProfileLook.cleanBio(look.bio)?.let {
                        Text(it, style = t.ui(14f), color = p.inkSoft, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 18.dp).padding(top = 2.dp))
                    }
                    subtitle?.let {
                        Text(it, style = t.ui(13f), color = p.inkSoft, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
                if (look.showcase.isNotEmpty()) {
                    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        for (id in look.showcase) {
                            val sticker = StickerCatalog.sticker(id) ?: continue
                            StickerView(
                                sticker, 52.dp,
                                if (onSelectSticker != null) Modifier.pressable(scale = 0.94f, haptic = HapticEvent.Tick, onClickLabel = "Inspect") { onSelectSticker(sticker) } else Modifier,
                            )
                        }
                    }
                }
                if (onEdit != null || copyableHandle != null) {
                    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (onEdit != null) Pill(QuodIcons.Brush, "Edit profile", p.ink, onClick = onEdit)
                        if (copyableHandle != null) {
                            val clipboard = LocalClipboard.current
                            val scope = rememberCoroutineScope()
                            var copied by remember { mutableStateOf(false) }
                            LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
                            Pill(
                                if (copied) QuodIcons.Check else QuodIcons.Copy,
                                if (copied) "Copied" else "@$copyableHandle",
                                if (copied) p.accent else p.inkSoft,
                                description = "Copy username $copyableHandle",
                            ) {
                                feedback.play(HapticEvent.Tick)
                                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Quod username", copyableHandle))) }
                                copied = true
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A small capsule button with an icon, on the raised surface. */
@Composable
fun Pill(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    title: String,
    ink: Color,
    modifier: Modifier = Modifier,
    fill: Color? = null,
    description: String? = null,
    /** Fill the width it is given (a pair of equal buttons). */
    wide: Boolean = false,
    onClick: () -> Unit,
) {
    val t = theme
    Row(
        modifier
            .heightIn(min = 48.dp)
            .pressable(scale = 0.95f, onClick = onClick)
            .then(if (description != null) Modifier.clearAndSetSemantics { contentDescription = description } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            (if (wide) Modifier.fillMaxWidth().heightIn(min = 42.dp) else Modifier)
                .background(fill ?: t.palette.surfaceHigh, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape)
                .padding(horizontal = 15.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            if (icon != null) QIcon(icon, ink, 16.dp)
            Text(title, style = t.ui(14f, FontWeight.SemiBold), color = ink, maxLines = 1)
        }
    }
}

/** Tint swatch for color pickers (avoids a theme per swatch at the call site). */
fun Tint.swatchColor(tone: Tone): Color = if (tone == Tone.Light) hex(swatch.accentLight) else accent(tone)
