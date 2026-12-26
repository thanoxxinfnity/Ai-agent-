package com.aura.agent.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aura.agent.R

@Immutable
class AuraColors(
    val bg: Color, val surface: Color, val text: Color, val dim: Color, val accent: Color,
    val onAccent: Color, val border: Color, val bubble: Color, val code: Color, val danger: Color, val dark: Boolean,
    val ok: Color = Color(0xFF2E7D32),
    /** muted cyan for the reasoning row's accent bar */
    val think: Color = Color(0xFF4A8794),
    /** what full screens paint behind themselves: [bg], or nothing while a wallpaper shows through */
    val page: Color = bg,
    /** your messages, the message box and the answers; over a wallpaper they are frosted glass */
    val userFill: Color = bubble,
    val boxFill: Color = surface,
    val boxLine: Color = border,
    val answerFill: Color = Color.Transparent,
    val glassLine: Color = Color.Transparent,
    /** the drawn look ([LightSketch], [DarkSketch]) */
    val sketch: Boolean = false,
    /** a solid [surface], for what Material paints itself; [surface] is see-through over a wallpaper */
    val solid: Color = surface,
    val solidBubble: Color = bubble,
    /** links in an answer */
    val link: Color = accent,
    /** the airy look of the sky: near-black (or white) buttons and one plain typeface */
    val airy: Boolean = false,
) {
    /** the same colors over a wallpaper: screens are see-through and the faint text is stronger */
    fun overWallpaper(fire: Boolean = false): AuraColors {
        // sheets, menus and dialogs take the colour of the sky or of the fire behind them
        val sheet = if (fire) Color(0xFF211614) else if (dark) Color(0xFF1B1C38) else Color(0xFFF3F8FD)
        val raised = if (fire) Color(0xFF2E201C) else if (dark) Color(0xFF272850) else Color(0xFFFFFFFF)
        val glass = Color.White.copy(alpha = if (dark) 0.13f else 0.42f)
        // answers and the message box stand out as nearly white cards by day
        val card = Color.White.copy(alpha = if (dark) 0.15f else 0.90f)
        val line = Color.White.copy(alpha = if (dark) 0.26f else 0.75f)
        return AuraColors(sheet, Color.White.copy(alpha = if (dark) 0.10f else 0.60f), text, if (dark) Color(0xFFE4E1D8) else Color(0xFF3B3A36),
            accent = if (fire) Color(0xFFF2A081) else if (dark) Color(0xFFF4F5F9) else Color(0xFF17181C), onAccent = if (fire) onAccent else if (dark) Color(0xFF15172A) else Color.White,
            link = if (fire) Color(0xFFF2A081) else if (dark) Color(0xFFA9CBFF) else Color(0xFF1C5A9E), airy = !fire,
            // lines, chips and code take the same tint, so nothing beige or grey sticks out of a blue or red sheet
            border = if (dark) Color.White.copy(alpha = 0.22f) else Color(0xFF17324E).copy(alpha = 0.18f),
            bubble = if (dark) Color.White.copy(alpha = 0.13f) else Color(0xFF17324E).copy(alpha = 0.08f),
            code = if (dark) Color.Black.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.55f),
            solid = raised, solidBubble = if (fire) Color(0xFF3B2A25) else if (dark) Color(0xFF32345F) else Color(0xFFE2ECF5),
            danger = danger, dark = dark, ok = ok, think = think,
            page = Color.Transparent, userFill = glass, boxFill = if (dark) glass else Color.White.copy(alpha = 0.78f), boxLine = line, answerFill = card, glassLine = if (dark) line else Color.White.copy(alpha = 0.6f))
    }
}

val LightAura = AuraColors(
    bg = Color(0xFFFAF9F5), surface = Color(0xFFFFFFFF), text = Color(0xFF1F1E1D), dim = Color(0xFF73726C),
    accent = Color(0xFFC96442), onAccent = Color.White, border = Color(0xFFE6E3D8), bubble = Color(0xFFEFEDE4),
    code = Color(0xFFF3F1E9), danger = Color(0xFFB3261E), dark = false,
)
val DarkAura = AuraColors(
    bg = Color(0xFF262624), surface = Color(0xFF30302E), text = Color(0xFFF5F4EE), dim = Color(0xFFA3A19A),
    accent = Color(0xFFD97757), onAccent = Color(0xFF1F1E1D), border = Color(0xFF42413D), bubble = Color(0xFF3A3936),
    code = Color(0xFF1F1E1D), danger = Color(0xFFF2B8B5), dark = true, ok = Color(0xFF81C784), think = Color(0xFF5E9CA8),
)

val LocalAura = staticCompositionLocalOf { LightAura }
val A: AuraColors @Composable get() = LocalAura.current

@Composable
fun AuraTheme(dark: Boolean, wallpaper: Boolean = false, fire: Boolean = false, sketch: Boolean = false, content: @Composable () -> Unit) {
    val base = if (dark) DarkAura else LightAura
    val c = if (sketch) { if (dark) DarkSketch else LightSketch } else if (wallpaper) base.overWallpaper(fire) else base
    val scheme = if (dark) darkColorScheme(
        primary = c.accent, onPrimary = c.onAccent, background = c.bg, onBackground = c.text,
        surface = c.solid, onSurface = c.text, surfaceVariant = c.solidBubble, onSurfaceVariant = c.dim,
        outline = c.border, error = c.danger,
        // menus, sheets and dialogs take the app's own neutral surfaces, never Material's tint of the accent color
        surfaceTint = c.solid, surfaceContainer = c.solid, surfaceContainerHigh = c.solid, surfaceContainerHighest = c.solidBubble,
        surfaceContainerLow = c.bg, surfaceContainerLowest = c.bg, surfaceBright = c.solidBubble, surfaceDim = c.bg,
    ) else lightColorScheme(
        primary = c.accent, onPrimary = c.onAccent, background = c.bg, onBackground = c.text,
        surface = c.solid, onSurface = c.text, surfaceVariant = c.solidBubble, onSurfaceVariant = c.dim,
        outline = c.border, error = c.danger,
        surfaceTint = c.solid, surfaceContainer = c.solid, surfaceContainerHigh = c.solid, surfaceContainerHighest = c.solidBubble,
        surfaceContainerLow = c.bg, surfaceContainerLowest = c.bg, surfaceBright = c.solid, surfaceDim = c.bg,
    )
    CompositionLocalProvider(LocalAura provides c) {
        // sheets and dialogs are cut by hand too
        val shapes = if (sketch) Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(28.dp)) else MaterialTheme.shapes
        val type = MaterialTheme.typography
        // one plain typeface for everything that does not ask for another
        val airy = remember(c.airy) { if (!c.airy) null else type.copy(bodyLarge = type.bodyLarge.copy(fontFamily = Sans, letterSpacing = 0.sp), bodyMedium = type.bodyMedium.copy(fontFamily = Sans, letterSpacing = 0.sp),
            bodySmall = type.bodySmall.copy(fontFamily = Sans), labelLarge = type.labelLarge.copy(fontFamily = Sans, letterSpacing = 0.sp), headlineSmall = type.headlineSmall.copy(fontFamily = Sans)) }
        MaterialTheme(colorScheme = scheme, shapes = shapes, typography = airy ?: type, content = content)
    }
}

@Composable
fun AIcon(@DrawableRes id: Int, modifier: Modifier = Modifier, tint: Color = A.text, size: Dp = 22.dp) {
    val drawn = if (A.sketch) drawnIcon(id) else null
    if (drawn == null) Icon(painterResource(id), contentDescription = null, tint = tint, modifier = modifier.size(size))
    else Box(modifier.size(size)) {
        drawn.second?.let { androidx.compose.foundation.Image(painterResource(it), null, Modifier.size(size)) }
        Icon(painterResource(drawn.first), contentDescription = null, tint = tint, modifier = Modifier.size(size))
    }
}

@Composable
fun IconBtn(@DrawableRes id: Int, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = A.text, size: Dp = 40.dp, bg: Color = Color.Transparent) {
    Box(
        modifier.size(size).clip(CircleShape).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { AIcon(id, tint = tint) }
}

/**
 * The app's drop-down menu: its own surface, rounded corners and a hairline border, so every menu (the chat's 3-dots menu, the
 * attach menu, a message's menu) looks like the rest of the app instead of Material's default.
 */
@Composable
fun AuraMenu(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    MaterialTheme(shapes = MaterialTheme.shapes.copy(extraSmall = shape)) {
        DropdownMenu(
            expanded, onDismiss,
            modifier = modifier.widthIn(min = 220.dp).then(if (A.sketch || LocalScene.current.mode == "default") Modifier.border(1.dp, A.border, shape) else Modifier.glass(shape)),
            offset = androidx.compose.ui.unit.DpOffset(0.dp, 4.dp),
            content = content,
        )
    }
}

/** One row of an [AuraMenu]: an icon, the label and an optional line under it; [checked] puts a check mark at the end. */
@Composable
fun AuraMenuItem(
    text: String, @DrawableRes icon: Int?, onClick: () -> Unit, modifier: Modifier = Modifier,
    sub: String? = null, danger: Boolean = false, checked: Boolean = false,
) {
    DropdownMenuItem(
        text = {
            androidx.compose.foundation.layout.Column {
                Text(text, color = if (danger) A.danger else A.text, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (sub != null) Text(sub, color = A.dim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.widthIn(max = 240.dp))
            }
        },
        leadingIcon = icon?.let { { AIcon(it, tint = if (danger) A.danger else A.dim, size = 20.dp) } },
        trailingIcon = if (checked) ({ AIcon(R.drawable.ic_check, tint = A.accent, size = 18.dp) }) else null,
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        modifier = modifier.heightIn(min = 46.dp),
    )
}

/** a thin line between groups of an [AuraMenu] */
@Composable
fun AuraMenuDivider() = HorizontalDivider(color = A.border, modifier = Modifier.padding(vertical = 4.dp))
