package com.aura.agent.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border as plainBorder
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aura.agent.R
import kotlin.math.sin
import androidx.compose.foundation.shape.RoundedCornerShape as PlainCorners

internal const val DRAWN = "drawn"

/** whether what is on the screen now is drawn: Tandem and its chats, or everything when the user chose it */
@Composable
fun drawnLook(vm: com.aura.agent.MainVM): Boolean {
    val mode by vm.store.bgMode.collectAsState(); val route by vm.route.collectAsState(); val chat by vm.currentId.collectAsState()
    return mode == DRAWN || route == com.aura.agent.Route.Tandem || route == com.aura.agent.Route.Chat && com.aura.agent.agent.Tandem.isHome(vm.appRef, chat)
}

/**
 * The drawn look: Tandem always wears it, the whole app when it is chosen in Settings > Appearance. Everything looks like Zauric's own drawings. Paper behind everything, edges and lines as if
 * drawn by hand, headings in handwriting and drawn icons. The screens do not know about it: they use [RoundedCornerShape], [border],
 * [HeadFont] and [AIcon] of this package, which draw the usual look or this one depending on the theme.
 */
private val INK = Color(0xFF3B2F2A)

val LightSketch = AuraColors(
    bg = Color(0xFFF6EAD7), surface = Color(0xFFFFF9EE), text = INK, dim = Color(0xFF74604F),
    accent = Color(0xFFB4532A), onAccent = Color(0xFFFFFAF1), border = INK.copy(alpha = 0.55f), bubble = Color(0xFFEFDCC0),
    code = Color(0xFFFBF1E0), danger = Color(0xFFA8322A), dark = false, ok = Color(0xFF4D7347), think = Color(0xFF4A7A88),
    page = Color.Transparent, userFill = Color(0xFFF1DCBE), boxFill = Color(0xFFFFF9EE), boxLine = INK.copy(alpha = 0.7f), sketch = true,
)
val DarkSketch = AuraColors(
    bg = Color(0xFF2B221D), surface = Color(0xFF382D26), text = Color(0xFFF7E9D3), dim = Color(0xFFC2AE97),
    accent = Color(0xFFE88F6D), onAccent = Color(0xFF2B1D16), border = Color(0xFFF7E9D3).copy(alpha = 0.42f), bubble = Color(0xFF4A3B31),
    code = Color(0xFF211A16), danger = Color(0xFFF2B8B5), dark = true, ok = Color(0xFFA5BF9F), think = Color(0xFFA9C4CC),
    page = Color.Transparent, userFill = Color(0xFF4A3B31), boxFill = Color(0xFF382D26), boxLine = Color(0xFFF7E9D3).copy(alpha = 0.55f), sketch = true,
)

private val Hand = FontFamily(Font(R.font.kalam_regular), Font(R.font.kalam_bold, FontWeight.Bold))

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun sans(w: FontWeight) = Font(R.font.figtree, w, variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w.weight)))
/** the typeface of the airy look (Figtree, see assets/licenses) */
internal val Sans = FontFamily(sans(FontWeight.Normal), sans(FontWeight.Medium), sans(FontWeight.SemiBold), sans(FontWeight.Bold))
/** for text fields, which do not take the theme's typeface by themselves */
internal val BodyFont: FontFamily? @Composable @ReadOnlyComposable get() = if (LocalAura.current.airy) Sans else null

/** the font of headings: a serif, a plain one over the sky, or handwriting in the drawn look */
val HeadFont: FontFamily @Composable @ReadOnlyComposable get() = if (LocalAura.current.sketch) Hand else if (LocalAura.current.airy) Sans else FontFamily.Serif
/** the font of buttons and menu rows: the phone's own, or handwriting in the drawn look */
val LabelFont: FontFamily? @Composable @ReadOnlyComposable get() = if (LocalAura.current.sketch) Hand else null

/** A rounded box drawn by hand: its sides waver by about [wave] pixels. A side with a square corner stays straight, as it lies on the edge of the screen. */
internal class HandShape(private val wave: Float, ts: CornerSize, te: CornerSize, be: CornerSize, bs: CornerSize) : CornerBasedShape(ts, te, be, bs) {
    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize) = HandShape(wave, topStart, topEnd, bottomEnd, bottomStart)
    override fun createOutline(size: Size, topStart: Float, topEnd: Float, bottomEnd: Float, bottomStart: Float, layoutDirection: LayoutDirection): Outline {
        val w = size.width; val h = size.height
        if (w < 8f || h < 8f) return Outline.Rectangle(Rect0(size))
        val rtl = layoutDirection == LayoutDirection.Rtl
        val r = if (rtl) floatArrayOf(topEnd, topStart, bottomStart, bottomEnd) else floatArrayOf(topStart, topEnd, bottomEnd, bottomStart)
        val a = minOf(wave, minOf(w, h) * 0.03f)
        // each side's distance from the edge: room for the wave, none where the box lies on the edge of the screen
        val side = FloatArray(4) { i -> if (r[i] == 0f || r[(i + 1) % 4] == 0f) 0f else a }
        val l = side[3]; val t = side[0]; val rt = w - side[1]; val b = h - side[2]
        val cx = floatArrayOf(l, rt, rt, l); val cy = floatArrayOf(t, t, b, b)
        val dx = floatArrayOf(1f, 0f, -1f, 0f); val dy = floatArrayOf(0f, 1f, 0f, -1f)
        val len = floatArrayOf(rt - l, b - t, rt - l, b - t)
        // no two corners are quite alike
        val vary = floatArrayOf(1f, 0.84f, 1.08f, 0.9f)
        val max = minOf(rt - l, b - t) / 2f
        for (i in 0..3) r[i] = (r[i] * vary[i]).coerceAtMost(max)
        val p = Path()
        for (i in 0..3) {
            val j = (i + 1) % 4; val from = r[i]; val span = len[i] - r[i] - r[j]
            val n = (span / (wave * 26f)).toInt().coerceIn(1, 60)
            fun x(d: Float, off: Float) = cx[i] + dx[i] * d - dy[i] * off
            fun y(d: Float, off: Float) = cy[i] + dy[i] * d + dx[i] * off
            if (i == 0) p.moveTo(x(from, 0f), y(from, 0f))
            for (k in 1..n) {
                val d = from + span * k / n
                val off = if (k == n || side[i] == 0f) 0f else side[i] * 0.95f * sin(k * 2.4f + i * 1.7f)
                val mid = from + span * (k - 0.5f) / n
                val bend = if (side[i] == 0f) 0f else side[i] * 0.8f * sin(k * 1.9f + i * 2.3f)
                p.quadraticBezierTo(x(mid, bend), y(mid, bend), x(d, off), y(d, off))
            }
            // round the corner into the next side
            p.quadraticBezierTo(cx[j], cy[j], cx[j] + dx[j] * r[j], cy[j] + dy[j] * r[j])
        }
        p.close()
        return Outline.Generic(p)
    }
    private fun Rect0(s: Size) = androidx.compose.ui.geometry.Rect(0f, 0f, s.width, s.height)
    override fun equals(other: Any?) = other is HandShape && other.wave == wave && other.topStart == topStart && other.topEnd == topEnd && other.bottomEnd == bottomEnd && other.bottomStart == bottomStart
    override fun hashCode() = (((topStart.hashCode() * 31 + topEnd.hashCode()) * 31 + bottomEnd.hashCode()) * 31 + bottomStart.hashCode()) * 31 + wave.hashCode()
}

@Composable @ReadOnlyComposable
private fun corners(ts: CornerSize, te: CornerSize, be: CornerSize, bs: CornerSize): CornerBasedShape =
    if (LocalAura.current.sketch) HandShape(LocalDensity.current.density * 1.15f, ts, te, be, bs) else PlainCorners(ts, te, be, bs)

@Composable @ReadOnlyComposable
internal fun RoundedCornerShape(size: Dp): CornerBasedShape = CornerSize(size).let { corners(it, it, it, it) }
@Composable @ReadOnlyComposable
internal fun RoundedCornerShape(percent: Int): CornerBasedShape = CornerSize(percent).let { corners(it, it, it, it) }
@Composable @ReadOnlyComposable
internal fun RoundedCornerShape(topStart: Dp = 0.dp, topEnd: Dp = 0.dp, bottomEnd: Dp = 0.dp, bottomStart: Dp = 0.dp): CornerBasedShape =
    corners(CornerSize(topStart), CornerSize(topEnd), CornerSize(bottomEnd), CornerSize(bottomStart))
/** a pill: a button or a chip */
internal val PillShape: Shape @Composable @ReadOnlyComposable get() = if (LocalAura.current.sketch) RoundedCornerShape(50) else androidx.compose.foundation.shape.CircleShape

/** The line around a box. Around a [HandShape] it is drawn directly: the usual one would first paint a picture as large as the box. */
internal fun Modifier.border(width: Dp, color: Color, shape: Shape = RectangleShape): Modifier = if (shape !is HandShape) plainBorder(width, color, shape) else drawWithCache {
    val o = shape.createOutline(size, layoutDirection, this)
    // half of the line falls outside the box and is cut away
    val line = Stroke(width.toPx() * 2.7f, join = StrokeJoin.Round)
    onDrawWithContent {
        drawContent()
        if (width > 0.dp && o is Outline.Generic) clipPath(o.path) { drawPath(o.path, color, style = line) }
    }
}

/** the drawn icons: the line, which takes the colour it is asked for, and the flat colour printed under it */
private val DRAWN_ICONS: Map<Int, Pair<Int, Int?>> = mapOf(
    R.drawable.ic_attach to (R.drawable.ink_attach to null), R.drawable.ic_back to (R.drawable.ink_back to null),
    R.drawable.ic_bolt to (R.drawable.ink_bolt to R.drawable.ink_bolt_fill), R.drawable.ic_brain to (R.drawable.ink_brain to R.drawable.ink_brain_fill),
    R.drawable.ic_branch to (R.drawable.ink_branch to R.drawable.ink_branch_fill), R.drawable.ic_chart to (R.drawable.ink_chart to R.drawable.ink_chart_fill),
    R.drawable.ic_chat to (R.drawable.ink_chat to R.drawable.ink_chat_fill), R.drawable.ic_check to (R.drawable.ink_check to null),
    R.drawable.ic_chevron_down to (R.drawable.ink_chevron_down to null), R.drawable.ic_chevron_right to (R.drawable.ink_chevron_right to null),
    R.drawable.ic_chip to (R.drawable.ink_chip to R.drawable.ink_chip_fill), R.drawable.ic_clock to (R.drawable.ink_clock to R.drawable.ink_clock_fill),
    R.drawable.ic_close to (R.drawable.ink_close to null), R.drawable.ic_cloud to (R.drawable.ink_cloud to R.drawable.ink_cloud_fill),
    R.drawable.ic_copy to (R.drawable.ink_copy to R.drawable.ink_copy_fill), R.drawable.ic_download to (R.drawable.ink_download to R.drawable.ink_download_fill),
    R.drawable.ic_edit to (R.drawable.ink_edit to R.drawable.ink_edit_fill), R.drawable.ic_eye to (R.drawable.ink_eye to R.drawable.ink_eye_fill),
    R.drawable.ic_eye_off to (R.drawable.ink_eye_off to R.drawable.ink_eye_off_fill), R.drawable.ic_file to (R.drawable.ink_file to R.drawable.ink_file_fill),
    R.drawable.ic_folder_move to (R.drawable.ink_folder_move to R.drawable.ink_folder_move_fill), R.drawable.ic_globe to (R.drawable.ink_globe to R.drawable.ink_globe_fill),
    R.drawable.ic_handoff to (R.drawable.ink_handoff to R.drawable.ink_handoff_fill), R.drawable.ic_image to (R.drawable.ink_image to R.drawable.ink_image_fill),
    R.drawable.ic_key to (R.drawable.ink_key to R.drawable.ink_key_fill), R.drawable.ic_layers to (R.drawable.ink_layers to R.drawable.ink_layers_fill),
    R.drawable.ic_menu to (R.drawable.ink_menu to null), R.drawable.ic_mic to (R.drawable.ink_mic to R.drawable.ink_mic_fill),
    R.drawable.ic_more to (R.drawable.ink_more to null), R.drawable.ic_palette to (R.drawable.ink_palette to R.drawable.ink_palette_fill),
    R.drawable.ic_phone to (R.drawable.ink_phone to R.drawable.ink_phone_fill), R.drawable.ic_pin to (R.drawable.ink_pin to R.drawable.ink_pin_fill),
    R.drawable.ic_plus to (R.drawable.ink_plus to null), R.drawable.ic_refresh to (R.drawable.ink_refresh to null),
    R.drawable.ic_repo to (R.drawable.ink_repo to R.drawable.ink_repo_fill), R.drawable.ic_repo_new to (R.drawable.ink_repo_new to R.drawable.ink_repo_new_fill),
    R.drawable.ic_search to (R.drawable.ink_search to R.drawable.ink_search_fill), R.drawable.ic_select to (R.drawable.ink_select to R.drawable.ink_select_fill),
    R.drawable.ic_send to (R.drawable.ink_send to R.drawable.ink_send_fill), R.drawable.ic_settings to (R.drawable.ink_settings to R.drawable.ink_settings_fill),
    R.drawable.ic_share to (R.drawable.ink_share to R.drawable.ink_share_fill), R.drawable.ic_sparkle to (R.drawable.ink_sparkle to R.drawable.ink_sparkle_fill),
    R.drawable.ic_speaker to (R.drawable.ink_speaker to R.drawable.ink_speaker_fill), R.drawable.ic_stop to (R.drawable.ink_stop to R.drawable.ink_stop_fill),
    R.drawable.ic_summary to (R.drawable.ink_summary to R.drawable.ink_summary_fill), R.drawable.ic_tandem to (R.drawable.ink_tandem to R.drawable.ink_tandem_fill),
    R.drawable.ic_tasks to (R.drawable.ink_tasks to R.drawable.ink_tasks_fill), R.drawable.ic_team to (R.drawable.ink_team to R.drawable.ink_team_fill),
    R.drawable.ic_terminal to (R.drawable.ink_terminal to R.drawable.ink_terminal_fill), R.drawable.ic_trash to (R.drawable.ink_trash to R.drawable.ink_trash_fill),
)

/** the drawn icon in place of [id], or null when there is none */
internal fun drawnIcon(@DrawableRes id: Int): Pair<Int, Int?>? = DRAWN_ICONS[id]

private class Doodle(@DrawableRes val id: Int, val x: Float, val y: Float, val turn: Float)
private val DOODLES = listOf(
    Doodle(R.drawable.ink_sparkle, 0.12f, 0.10f, -8f), Doodle(R.drawable.ink_cloud, 0.62f, 0.05f, 5f), Doodle(R.drawable.ink_edit, 0.84f, 0.30f, 14f),
    Doodle(R.drawable.ink_tandem, 0.30f, 0.38f, -6f), Doodle(R.drawable.ink_send, 0.06f, 0.62f, 10f), Doodle(R.drawable.ink_palette, 0.66f, 0.60f, -12f), Doodle(R.drawable.ink_chat, 0.36f, 0.84f, 7f),
)

/** the paper behind every screen, with faint pencil doodles */
@Composable
internal fun SketchPaper() {
    val c = A.text.copy(alpha = if (A.dark) 0.045f else 0.05f)
    val pics = DOODLES.map { painterResource(it.id) }
    Box(Modifier.fillMaxSize().background(A.bg).testTag("sketch-paper").drawWithCache {
        val s = 46.dp.toPx(); val tile = 420.dp.toPx(); val tint = ColorFilter.tint(c)
        onDrawBehind {
            var top = 0f; var row = 0
            while (top < size.height) {
                DOODLES.forEachIndexed { i, d ->
                    val x = (if (row % 2 == 0) d.x else 0.9f - d.x) * size.width; val y = top + d.y * tile
                    translate(x, y) { rotate(d.turn, Offset(s / 2, s / 2)) { with(pics[i]) { draw(Size(s, s), colorFilter = tint) } } }
                }
                top += tile; row++
            }
        }
    })
}

/** what the start page of a chat shows in the drawn look: the time of day */
@Composable
internal fun DayHero(hour: Int, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().aspectRatio(320f / 150f).clip(RoundedCornerShape(20.dp)).background(paper).border(1.dp, A.border, RoundedCornerShape(20.dp)).testTag("day-hero")) {
    Image(painterResource(when { hour < 5 || hour >= 20 -> R.drawable.art_night; hour < 12 -> R.drawable.art_morning; hour < 17 -> R.drawable.art_noon; else -> R.drawable.art_evening }), null, Modifier.fillMaxSize())
}
