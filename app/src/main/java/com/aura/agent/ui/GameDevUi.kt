package com.aura.agent.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aura.agent.R
import com.aura.agent.agent.GameDev
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

private val Ink = Color(0xFF05060F)
private val Cyan = Color(0xFF37E6FF)
private val Violet = Color(0xFF9A5BFF)
private val Ember = Color(0xFFFF7A2F)
private const val INTRO_MS = 2600

/**
 * The opening of Ultra Game Dev: a neon ground rushes by, a gamepad is drawn in light, lightning hits it, a shock wave throws sparks
 * and the name lands. Short, drawn on one canvas, and a tap skips it. With animations switched off on the phone it does not play.
 */
@Composable
fun GameDevIntro(onDone: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val still = remember { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { if (!still) p.animateTo(1f, tween(INTRO_MS, easing = LinearEasing)); onDone() }
    if (still) return
    Dialog(onDone, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        GameDevFrame(p.value, Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClick = onDone).testTag("gamedev-intro"))
    }
}

private fun part(p: Float, from: Float, to: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)
private fun out(t: Float) = 1f - (1f - t).pow(3)
/** goes a little past the end and settles, like something heavy landing */
private fun land(t: Float): Float { val c = 1.9f; val x = t - 1f; return 1f + (c + 1f) * x * x * x + c * x * x }
/** the same "random" number for the same spark in every frame */
private fun rnd(i: Int, k: Int): Float { val v = sin(i * 127.1 + k * 311.7) * 43758.5453; return (v - kotlin.math.floor(v)).toFloat() }

/** One moment of the opening, [p] from 0 to 1. */
@Composable
internal fun GameDevFrame(p: Float, modifier: Modifier = Modifier) {
    val fade = part(p, 0f, 0.08f) * (1f - part(p, 0.9f, 1f))
    Box(modifier.graphicsLayerAlpha(fade).background(Ink), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val wide = size.width > size.height   // the phone lies on its side: everything closer together
            val far = if (wide) 0.08f else 0f
            val hit = part(p, 0.46f, 0.54f)
            val after = part(p, 0.46f, 0.95f)
            val shake = if (p in 0.46f..0.62f) (1f - part(p, 0.46f, 0.62f)) * 9.dp.toPx() else 0f
            val at = Offset(size.width / 2 + sin(p * 190f) * shake, size.height * (if (wide) 0.24f else 0.4f) + cos(p * 230f) * shake)
            drawRect(Brush.verticalGradient(0f to Ink, 0.6f + far to Color(0xFF150B33), 0.715f + far to Color(0xFF3A1460), 0.73f + far to Ink, 1f to Ink))
            ground(p)
            val w = minOf(size.width * 0.56f, size.height * 0.5f, 300.dp.toPx())
            drawCircle(Brush.radialGradient(listOf(Violet.copy(alpha = 0.18f + 0.35f * out(after)), Color.Transparent), at, w * 1.25f), w * 1.25f, at)
            bolts(p, at, w)
            pad(part(p, 0.08f, 0.46f), if (p < 0.46f) 0f else 1f, at, w * (1f + 0.14f * sin(hit * PI.toFloat())))
            if (p >= 0.46f) {
                for (k in 0..1) {
                    val t = part(p, 0.46f + k * 0.05f, 0.86f + k * 0.05f)
                    if (t in 0.001f..0.999f) drawCircle(if (k == 0) Cyan else Ember, w * (0.35f + 1.5f * out(t)), at, alpha = (1f - t) * 0.8f, style = Stroke((7f * (1f - t) + 1f).dp.toPx()))
                }
                sparks(part(p, 0.46f, 0.92f), at, w)
            }
            val flash = (1f - part(p, 0.46f, 0.56f)) * (if (p >= 0.46f) 1f else 0f)
            if (flash > 0f) drawRect(Color.White, alpha = flash * 0.75f)
        }
        Column(Modifier.fillMaxWidth().fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(0.62f))
            val top = part(p, 0.5f, 0.62f)
            Text("ULTRA", color = Cyan, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = (20 - 8 * out(top)).sp, modifier = Modifier.graphicsLayerAlpha(out(top)))
            Row {
                "GAME DEV".forEachIndexed { i, ch ->
                    val t = part(p, 0.53f + i * 0.018f, 0.66f + i * 0.018f)
                    val s = 2.6f - 1.6f * land(t)
                    Text(ch.toString(), fontFamily = HeadFont, fontSize = 46.sp, lineHeight = 54.sp, fontWeight = FontWeight.Bold,
                        style = androidx.compose.ui.text.TextStyle(brush = Brush.verticalGradient(listOf(Color.White, Color(0xFFBFD8FF), Violet)), shadow = Shadow(Cyan.copy(alpha = 0.8f), blurRadius = 24f)),
                        modifier = Modifier.graphicsLayerAlpha(part(t, 0f, 0.35f), s))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Plan  ·  Build  ·  Play  ·  Perfect", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, letterSpacing = 1.sp, modifier = Modifier.graphicsLayerAlpha(out(part(p, 0.72f, 0.82f))))
            Spacer(Modifier.weight(0.38f))
        }
    }
}

private fun Modifier.graphicsLayerAlpha(a: Float, scale: Float = 1f) = this.then(Modifier.graphicsLayer { alpha = a; scaleX = scale; scaleY = scale; if (scale != 1f) compositingStrategy = CompositingStrategy.ModulateAlpha })

/** the neon ground: lines run to the horizon, cross lines come closer and closer */
private fun DrawScope.ground(p: Float) {
    val y0 = size.height * (if (size.width > size.height) 0.8f else 0.72f); val deep = size.height - y0; val cx = size.width / 2
    for (i in -9..9) drawLine(Brush.verticalGradient(listOf(Violet.copy(alpha = 0.1f), Cyan.copy(alpha = 0.55f)), y0, size.height), Offset(cx + i * size.width * 0.06f, y0), Offset(cx + i * size.width * 0.42f, size.height), 1.3.dp.toPx())
    val run = (p * 7f) % 1f
    for (i in 0..9) { val z = ((i + run) / 10f).pow(2.6f); drawLine(Cyan.copy(alpha = 0.12f + 0.5f * z), Offset(0f, y0 + deep * z), Offset(size.width, y0 + deep * z), (0.7f + 1.6f * z).dp.toPx()) }
    drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Cyan, Color.White, Cyan, Color.Transparent)), Offset(0f, y0), Offset(size.width, y0), 2.dp.toPx())
}

private fun outline(c: Offset, w: Float) = Path().apply {
    val u = w / 20f
    fun x(v: Float) = c.x + v * u
    fun y(v: Float) = c.y + v * u
    moveTo(x(-5f), y(-4.6f)); lineTo(x(5f), y(-4.6f))
    cubicTo(x(8.6f), y(-4.6f), x(9.2f), y(-1.6f), x(10f), y(3.4f)); cubicTo(x(10.5f), y(6.6f), x(7f), y(7.4f), x(5.2f), y(4.8f))
    lineTo(x(3.6f), y(2.6f)); lineTo(x(-3.6f), y(2.6f)); lineTo(x(-5.2f), y(4.8f))
    cubicTo(x(-7f), y(7.4f), x(-10.5f), y(6.6f), x(-10f), y(3.4f)); cubicTo(x(-9.2f), y(-1.6f), x(-8.6f), y(-4.6f), x(-5f), y(-4.6f)); close()
}

private fun DrawScope.pad(draw: Float, lit: Float, c: Offset, w: Float) {
    val whole = outline(c, w); val u = w / 20f
    if (lit > 0f) drawPath(whole, Brush.linearGradient(listOf(Color(0xFF1B2A5E), Color(0xFF3B1A70)), Offset(c.x - w / 2, c.y - w / 3), Offset(c.x + w / 2, c.y + w / 3)))
    val m = PathMeasure().apply { setPath(whole, false) }; val some = Path()
    val e = FastOutSlowInEasing.transform(draw)
    m.getSegment(0f, m.length * e, some, true)
    val b = Brush.linearGradient(listOf(Cyan, Violet, Ember), Offset(c.x - w / 2, c.y), Offset(c.x + w / 2, c.y))
    for ((wide, a) in listOf(11f to 0.12f, 6f to 0.25f, 2.6f to 1f)) drawPath(some, b, a, Stroke(wide.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (draw in 0.01f..0.99f) { val tip = m.getPosition(m.length * e); drawCircle(Color.White, 4.dp.toPx(), tip); drawCircle(Cyan, 11.dp.toPx(), tip, alpha = 0.35f) }
    val k = part(draw, 0.6f, 1f); if (k <= 0f) return
    val l = Offset(c.x - 5.2f * u, c.y - 1f * u); val arm = 1.7f * u * out(k)
    drawLine(Cyan, l - Offset(arm, 0f), l + Offset(arm, 0f), 1.1f * u, StrokeCap.Round); drawLine(Cyan, l - Offset(0f, arm), l + Offset(0f, arm), 1.1f * u, StrokeCap.Round)
    val r = Offset(c.x + 5.2f * u, c.y - 1f * u)
    listOf(Offset(0f, -1.6f) to Ember, Offset(1.6f, 0f) to Violet, Offset(0f, 1.6f) to Cyan, Offset(-1.6f, 0f) to Color(0xFFFFD75A)).forEach { (o, col) -> drawCircle(col, 0.75f * u * out(k), r + o * u) }
}

/** lightning from above into the gamepad; its shape jumps a few times while it lasts */
private fun DrawScope.bolts(p: Float, at: Offset, w: Float) {
    if (p !in 0.4f..0.6f) return
    val a = if (p < 0.46f) 0.55f else 1f - part(p, 0.5f, 0.6f)
    for (b in 0 until 3) {
        val seed = b * 50 + (p * 46).toInt()
        val from = Offset(size.width * (0.2f + 0.3f * b) + (rnd(seed, 1) - 0.5f) * w * 0.5f, 0f); val to = at + Offset((b - 1) * w * 0.25f, -w * 0.2f)
        val path = Path().apply { moveTo(from.x, from.y); for (i in 1..9) { val t = i / 10f; val j = (rnd(seed, i + 2) - 0.5f) * w * 0.32f * (1f - t * 0.6f); lineTo(from.x + (to.x - from.x) * t + j, from.y + (to.y - from.y) * t) }; lineTo(to.x, to.y) }
        for ((wide, al, col) in listOf(Triple(13f, 0.12f, Violet), Triple(5f, 0.45f, Cyan), Triple(1.8f, 1f, Color.White))) drawPath(path, col, a * al, Stroke(wide.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun DrawScope.sparks(t: Float, at: Offset, w: Float) {
    if (t <= 0f || t >= 1f) return
    for (i in 0 until 46) {
        val dir = rnd(i, 1) * 2f * PI.toFloat(); val far = w * (0.5f + 1.5f * rnd(i, 2)) * out(t)
        val d = Offset(cos(dir), sin(dir)); val fall = Offset(0f, w * 0.9f * t * t)
        val head = at + d * (w * 0.2f + far) + fall
        drawLine(listOf(Cyan, Ember, Violet, Color.White)[i % 4], head - d * (w * 0.13f * (1f - t)), head, (1.2f + 2.2f * rnd(i, 3)).dp.toPx(), StrokeCap.Round, alpha = (1f - t))
    }
}

/** Ultra Game Dev is on for this chat: a small gamepad by the model's name; while the AI works a light runs round it. Opens the model sheet. */
@Composable
internal fun GameDevChip(working: Boolean, onClick: () -> Unit) {
    val turn = if (working) { val t = rememberInfiniteTransition(label = "gamedev"); t.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "turn") } else null
    val rest = A.accent
    Box(
        Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onClick).drawBehind {
            val s = 2.dp.toPx()
            val area = Rect(Offset(s / 2, s / 2), Size(size.width - s, size.height - s))
            if (turn == null) drawArc(rest, 0f, 360f, false, area.topLeft, area.size, style = Stroke(1.dp.toPx()))
            else rotate(turn.value) { drawArc(Brush.sweepGradient(listOf(Color.Transparent, Violet, Cyan, Color.White)), 0f, 360f, false, area.topLeft, area.size, style = Stroke(s)) }
        }.testTag("gamedev-chip"),
        contentAlignment = Alignment.Center,
    ) { AIcon(R.drawable.ic_gamepad, tint = A.accent, size = 16.dp) }
}

/** What the user taught the AI about games; each line can be removed. */
@Composable
internal fun GameLessonsDialog(lessons: List<String>, onRemove: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = A.solid,
        title = { Text("Learned from you", fontFamily = HeadFont) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).testTag("game-lessons")) {
                Text("What you said about your games. ${GameDev.NAME} keeps to it in every new one. Remove what no longer fits.", color = A.dim, fontSize = 13.sp, lineHeight = 19.sp)
                if (lessons.isEmpty()) Text("Nothing yet.", color = A.dim, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
                lessons.asReversed().forEach { l ->
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(l, color = A.text, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f))
                        IconBtn(R.drawable.ic_close, { onRemove(l) }, tint = A.dim)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Done", color = A.accent) } },
    )
}
