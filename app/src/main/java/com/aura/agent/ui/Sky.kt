package com.aura.agent.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import com.aura.agent.net.Weather.Sky
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** the colours of the sky: the hour gives them, bad weather greys them down */
internal fun skyColors(phase: DayPhase, sky: Sky): List<Color> {
    val night = phase == DayPhase.NIGHT
    val (grey, share) = when (sky) {
        Sky.CLEAR -> return phase.colors
        Sky.CLOUDY -> (if (night) listOf(0xFF141829, 0xFF22283D, 0xFF343A50) else if (phase == DayPhase.SUNSET) listOf(0xFF465064, 0xFF62647A, 0xFF7C6A76) else listOf(0xFF9FB2C4, 0xFFBCC9D5, 0xFFDDE3E8)) to 0.6f
        Sky.FOG -> (if (night) listOf(0xFF1E232E, 0xFF333A47, 0xFF474E5B) else if (phase == DayPhase.SUNSET) listOf(0xFF565E6C, 0xFF6D7079, 0xFF7C7678) else listOf(0xFFB4BEC6, 0xFFCBD2D7, 0xFFDFE3E5)) to 0.85f
        Sky.RAIN -> (if (night) listOf(0xFF0C111C, 0xFF182131, 0xFF273243) else listOf(0xFF394656, 0xFF516172, 0xFF67778A)) to 0.9f
        Sky.SNOW -> (if (night) listOf(0xFF161D2D, 0xFF27324A, 0xFF424F69) else listOf(0xFF52657B, 0xFF677B91, 0xFF75889B)) to 0.9f
        Sky.STORM -> (if (night) listOf(0xFF06080F, 0xFF10151F, 0xFF1C2430) else listOf(0xFF1B222D, 0xFF2D3845, 0xFF445160)) to 0.95f
    }
    val top = phase.colors.first(); val low = phase.colors.last()
    return grey.mapIndexed { i, c -> lerp(lerp(top, low, i / 2f), Color(c), share) }
}

/** seeded random numbers from 0 to 1, made once: places, speeds and sizes of drops, flakes and stars */
private fun seeds(n: Int, seed: Int) = Random(seed).let { r -> FloatArray(n) { r.nextFloat() } }

/** smooth random hills between 0 and 1, the stuff clouds are made of */
private class Noise(seed: Int) {
    private val g = seeds(64 * 64, seed)
    fun at(x: Float, y: Float): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt(); val fx = x - xi; val fy = y - yi
        val u = fx * fx * (3 - 2 * fx); val v = fy * fy * (3 - 2 * fy)
        val a = g[(yi and 63) * 64 + (xi and 63)]; val b = g[(yi and 63) * 64 + ((xi + 1) and 63)]
        val c = g[((yi + 1) and 63) * 64 + (xi and 63)]; val d = g[((yi + 1) and 63) * 64 + ((xi + 1) and 63)]
        return (a + (b - a) * u) * (1 - v) + (c + (d - c) * u) * v
    }
}

/**
 * One cloud, worked out once: six layers of noise give the torn edges, and each spot is as dark as the cloud above it is thick, so the
 * light falls from the top left. After that only the finished picture is moved.
 */
private fun cloudPicture(seed: Int, lit: Color, belly: Color): ImageBitmap {
    val w = 384; val h = 192
    val noise = Noise(seed)
    val hills = FloatArray(w * h); val thick = FloatArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        var f = 0f; var amp = 0.5f; var s = 1f / 44f
        for (o in 0 until 6) { f += amp * noise.at(x * s + o * 17.3f, y * s * 1.25f + o * 9.1f); amp *= 0.52f; s *= 2.03f }
        val ex = (x - w / 2f) / (w * 0.47f); val cy = h * 0.6f
        val ey = (y - cy) / (h * if (y < cy) 0.54f else 0.32f)
        val rim = (minOf(x, w - 1 - x, minOf(y, h - 1 - y)) / 16f).coerceIn(0f, 1f)
        hills[y * w + x] = f
        thick[y * w + x] = ((1f - sqrt(ex * ex + ey * ey)) * 1.35f + (f - 0.52f) * 1.95f).coerceIn(0f, 1.2f) * rim
    }
    val px = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val i = y * w + x
        if (thick[i] <= 0f) continue
        var above = 0f
        for (k in SHADE) if (y >= k && x >= k / 2) above += thick[i - k * w - k / 2]
        val light = (exp(-above * 0.62f) * 1.05f + (hills[i] - 0.5f) * 0.35f).coerceIn(0f, 1f)
        px[i] = lerp(belly, lit, light).copy(alpha = 1f - exp(-thick[i] * 4.2f)).toArgb()
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}
private val SHADE = intArrayOf(5, 11, 19, 30)

/** a drop of water sitting on the glass: dark on top, light caught at the bottom, a small bright point */
private fun beadPicture(): ImageBitmap {
    val n = 40; val px = IntArray(n * n); val c = (n - 1) / 2f
    for (y in 0 until n) for (x in 0 until n) {
        val dx = (x - c) / c; val dy = (y - c) / c; val d = sqrt(dx * dx + dy * dy)
        if (d >= 1f) continue
        val edge = ((1f - d) * 7f).coerceAtMost(1f); val rim = d * d * d
        val low = ((dy + 0.25f) * rim).coerceAtLeast(0f); val top = ((-dy + 0.1f) * rim).coerceAtLeast(0f)
        val point = (1f - sqrt((dx + 0.32f) * (dx + 0.32f) + (dy + 0.38f) * (dy + 0.38f)) / 0.2f).coerceIn(0f, 1f)
        val white = (low * 0.95f + point).coerceAtMost(1f)
        px[y * n + x] = Color(white, white, white, (edge * (0.1f + maxOf(low * 0.8f, top * 0.5f, point * 0.95f))).coerceIn(0f, 1f)).toArgb()
    }
    return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private class CloudSet(val a: ImageBitmap, val b: ImageBitmap)

private fun cloudColors(phase: DayPhase, sky: Sky): Pair<Color, Color> {
    val night = phase == DayPhase.NIGHT
    return when (sky) {
        Sky.STORM -> if (night) Color(0xFF353D4C) to Color(0xFF0B0E15) else Color(0xFF56616F) to Color(0xFF161B23)
        Sky.RAIN -> if (night) Color(0xFF424C5E) to Color(0xFF111722) else Color(0xFF8793A1) to Color(0xFF364250)
        Sky.SNOW -> if (night) Color(0xFF5C6780) to Color(0xFF242D41) else Color(0xFFB4C1CE) to Color(0xFF687B8F)
        else -> when (phase) {
            DayPhase.NIGHT -> Color(0xFF6D7399) to Color(0xFF262A48)
            DayPhase.SUNSET -> Color(0xFFFFB59A) to Color(0xFF8A566A)
            DayPhase.MORNING -> Color(0xFFFFF3EC) to Color(0xFFC7AFC0)
            DayPhase.AFTERNOON -> Color.White to Color(0xFFA9BCCF)
        }
    }
}

/** the kinds of lightning: down to the ground, split in two, crawling along under the clouds, only a glow inside them, or far away */
internal enum class Flash { GROUND, FORKED, CRAWLER, INSIDE, FAR }

/** one strike: when, what kind, and how its light goes. The channels are drawn for a screen of the given size. */
internal class Strike(val at: Float, val kind: Flash, private val r: Random, w: Float, h: Float) {
    class Channel(val path: Path, val width: Float)
    private val peak = 0.7f + 0.3f * r.nextFloat()
    /** about half of them flash a second time, weaker; more would be hard on the eyes */
    private val second = if (r.nextFloat() < 0.55f) 0.13f + 0.17f * r.nextFloat() else 0f
    private val secondPeak = 0.35f + 0.4f * r.nextFloat()
    private val fade = 0.3f + 0.45f * r.nextFloat()
    val length = second + 0.05f + fade
    val x: Float; val y: Float
    val channels = ArrayList<Channel>()

    init {
        val left = r.nextFloat()
        x = w * (0.08f + 0.84f * left); y = h * (0.09f + 0.09f * r.nextFloat())
        when (kind) {
            Flash.GROUND -> grow(x, y, x + (r.nextFloat() - 0.5f) * w * 0.7f, h * (0.6f + 0.42f * r.nextFloat()), 1f, 2)
            Flash.FORKED -> {
                val kx = x + (r.nextFloat() - 0.5f) * w * 0.2f; val ky = h * (0.24f + 0.16f * r.nextFloat())
                grow(x, y, kx, ky, 1f, 1)
                grow(kx, ky, kx - w * (0.12f + 0.4f * r.nextFloat()), h * (0.55f + 0.4f * r.nextFloat()), 0.85f, 2)
                grow(kx, ky, kx + w * (0.12f + 0.4f * r.nextFloat()), h * (0.5f + 0.4f * r.nextFloat()), 0.7f, 2)
            }
            Flash.CRAWLER -> {
                val dir = if (left < 0.5f) 1f else -1f
                grow(x, y + h * 0.07f, x + dir * w * (0.6f + 0.5f * r.nextFloat()), y + h * (0.02f + 0.2f * r.nextFloat()), 0.75f, 3)
            }
            Flash.FAR -> grow(x, h * 0.2f, x + (r.nextFloat() - 0.5f) * w * 0.16f, h * (0.42f + 0.16f * r.nextFloat()), 0.32f, 1)
            Flash.INSIDE -> {}
        }
    }

    /** a channel from one point to another: broken in the middle again and again, with thinner branches leaving it at an angle */
    private fun grow(x0: Float, y0: Float, x1: Float, y1: Float, width: Float, twigs: Int) {
        var px = floatArrayOf(x0, x1); var py = floatArrayOf(y0, y1)
        val len = hypot(x1 - x0, y1 - y0)
        var bend = 0.2f + 0.12f * r.nextFloat()
        repeat(if (len > 500f) 7 else if (len > 150f) 6 else 4) {
            val nx = FloatArray(px.size * 2 - 1); val ny = FloatArray(px.size * 2 - 1)
            for (i in px.indices) { nx[i * 2] = px[i]; ny[i * 2] = py[i] }
            for (i in 0 until px.size - 1) {
                val dx = px[i + 1] - px[i]; val dy = py[i + 1] - py[i]
                val off = (r.nextFloat() + r.nextFloat() - 1f) * bend; val along = 0.35f + 0.3f * r.nextFloat()
                nx[i * 2 + 1] = px[i] + dx * along - dy * off; ny[i * 2 + 1] = py[i] + dy * along + dx * off
            }
            px = nx; py = ny; bend *= 0.97f
        }
        channels += Channel(Path().apply { moveTo(px[0], py[0]); for (i in 1 until px.size) lineTo(px[i], py[i]) }, width)
        if (twigs == 0) return
        repeat(1 + r.nextInt(if (twigs >= 2) 5 else 3)) {
            val i = (px.size * (0.12f + 0.7f * r.nextFloat())).toInt()
            val turn = (0.35f + 0.6f * r.nextFloat()) * if (r.nextBoolean()) 1f else -1f
            val a = atan2(y1 - y0, x1 - x0) + turn; val reach = len * (0.1f + 0.3f * r.nextFloat())
            grow(px[i], py[i], px[i] + cos(a) * reach, py[i] + sin(a) * reach, width * (0.3f + 0.25f * r.nextFloat()), if (twigs >= 2) twigs - 2 else 0)
        }
    }

    /** brightness [s] seconds after the strike began */
    fun light(s: Float): Float {
        if (s < 0f || s > length) return 0f
        val first = peak * if (s < 0.03f) s / 0.03f else exp(-(s - 0.03f) * (if (second > 0f) 14f else 3f / fade))
        val again = if (second > 0f && s > second) secondPeak * (if (s < second + 0.03f) (s - second) / 0.03f else exp(-(s - second - 0.03f) * 3f / fade)) else 0f
        return maxOf(first, again) * ((length - s) / 0.08f).coerceAtMost(1f)
    }
}

/** A thunderstorm nobody can predict: every strike is new, and so is the wait for the next one. */
internal class Storm(private val r: Random = Random(System.nanoTime())) {
    private var next: Strike? = null
    fun strike(t: Float, w: Float, h: Float): Strike {
        val cur = next
        if (cur != null && t <= cur.at + cur.length) return cur
        // mostly long uneven waits, now and then another one right behind; never under a second, so it cannot flicker
        val wait = when { cur == null -> 0.8f + 2f * r.nextFloat(); r.nextFloat() < 0.25f -> 1f + r.nextFloat(); else -> 2.5f + 11f * r.nextFloat() * r.nextFloat() + 2f * r.nextFloat() }
        val roll = r.nextFloat()
        val kind = when { roll < 0.32f -> Flash.GROUND; roll < 0.5f -> Flash.FORKED; roll < 0.67f -> Flash.CRAWLER; roll < 0.84f -> Flash.INSIDE; else -> Flash.FAR }
        return Strike(t + wait, kind, r, w, h).also { next = it }
    }
}

private fun DrawScope.drawStrike(b: Strike, s: Float, light: Float, white: ImageBitmap) {
    val far = b.kind == Flash.FAR
    // the thin first path feeling its way down, just before the flash
    if (s < 0f) {
        if (s > -0.09f && b.kind != Flash.INSIDE && !far) b.channels.firstOrNull()?.let { c ->
            clipRect(bottom = size.height * (0.1f + (s + 0.09f) / 0.09f)) { drawPath(c.path, Color(0xFFB9A9FF), alpha = 0.3f, style = Stroke(0.8f * density)) }
        }
        return
    }
    if (light <= 0f) return
    drawRect(Color(0xFFB4C0EE), alpha = light * when (b.kind) { Flash.FAR -> 0.08f; Flash.INSIDE -> 0.14f; Flash.CRAWLER -> 0.2f; else -> 0.28f })
    val glow = when (b.kind) { Flash.FAR -> 0.7f; Flash.INSIDE -> 1.5f; else -> 1.3f }
    spot(white, b.x, b.y + size.height * 0.03f, size.width * glow, size.height * 0.36f, 0.75f * light)
    fun stroke(w: Float) = Stroke(w * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (c in b.channels) if (c.width > 0.25f) drawPath(c.path, Color(0xFF8E9BFF), alpha = 0.1f * light, style = stroke(20f * c.width))
    for (c in b.channels) drawPath(c.path, Color(0xFFA5ACFF), alpha = 0.34f * light, style = stroke(6f * c.width + 0.8f))
    for (c in b.channels) drawPath(c.path, Color(0xFFFBFAFF), alpha = light * (0.45f + 0.55f * c.width), style = stroke(2f * c.width + 0.35f))
}

/** the bands of light: middle, size (parts of the screen), slant, strength */
private val BANDS = listOf(floatArrayOf(0.95f, 0.36f, 1.7f, 0.42f, -28f, 0.55f), floatArrayOf(0.1f, 0.5f, 1.9f, 0.24f, 14f, 0.42f), floatArrayOf(0.7f, 0.68f, 2.1f, 0.2f, -12f, 0.40f), floatArrayOf(0.25f, 0.14f, 1.3f, 0.16f, -8f, 0.20f))

@Composable
internal fun BeautifulSky(phase: DayPhase, sky: Sky, heavy: Float) {
    val time = rememberClock()
    val night = phase == DayPhase.NIGHT
    val sunset = phase == DayPhase.SUNSET
    val colors = remember(phase, sky) { skyColors(phase, sky) }
    val clouds by produceState<CloudSet?>(null, phase, sky) {
        val (lit, belly) = cloudColors(phase, sky)
        value = withContext(Dispatchers.Default) { CloudSet(cloudPicture(3, lit, belly), cloudPicture(8, lit, belly)) }
    }
    val white = remember { softSpot(Color.White) }
    val glow = remember(phase) { softSpot(when (phase) { DayPhase.NIGHT -> Color(0xFFB9C4FF); DayPhase.SUNSET -> Color(0xFFFFC890); else -> Color(0xFFFFF2CC) }) }
    val stars = remember { seeds(80 * 3, 5) }
    val drops = remember { seeds(170 * 3, 7) }
    val flakes = remember { seeds(100 * 4, 9) }
    val lines = remember { FloatArray(170 * 4) }
    val rainPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND } }
    val storm = remember { stormFor() }
    val bead = remember { beadPicture() }

    Canvas(Modifier.fillMaxSize().testTag("wallpaper-beautiful")) {
        val w = size.width; val h = size.height; val t = time.value
        drawRect(Brush.verticalGradient(colors))

        // ── stars, moon or sun ──
        if (night && (sky == Sky.CLEAR || sky == Sky.CLOUDY)) {
            val dimmed = if (sky == Sky.CLEAR) 1f else 0.4f
            for (i in 0 until 80) {
                val twinkle = 0.5f + 0.5f * sin(t * (0.9f + (i % 5) * 0.4f) + stars[i * 3 + 2] * 6.28f)
                drawCircle(Color.White, (0.5f + (i % 4) * 0.32f) * density, Offset(stars[i * 3] * w, stars[i * 3 + 1] * h * 0.85f), alpha = (0.2f + 0.7f * twinkle) * dimmed)
            }
            val fall = t % 9f
            if (sky == Sky.CLEAR && fall < 0.8f) {
                val p = fall / 0.8f; val n = (t / 9f).toInt()
                val head = Offset(w * (0.4f + (n * 0.27f) % 0.55f) - p * w * 0.36f, h * (0.08f + (n * 0.17f) % 0.3f) + p * h * 0.13f)
                val tail = head + Offset(w * 0.14f, -h * 0.05f)
                drawLine(Brush.linearGradient(listOf(Color.White, Color.Transparent), head, tail), head, tail, strokeWidth = 1.8f * density, cap = StrokeCap.Round, alpha = sin(p * PI.toFloat()))
            }
        }
        if (sky == Sky.CLEAR || sky == Sky.CLOUDY) {
            val at = Offset(w * 0.77f, h * if (sunset) 0.33f else 0.2f)
            val breath = 0.5f + 0.5f * sin(t * 2f * PI.toFloat() / 6f)
            val veil = if (sky == Sky.CLEAR) 1f else 0.55f
            spot(glow, at.x, at.y, w * (1.15f + 0.12f * breath), w * (1.15f + 0.12f * breath), (if (night) 0.32f else 0.7f) * veil)
            if (night) {
                val r = 21f * density
                drawCircle(Color(0xFFEDEBDD), r, at, alpha = 0.92f * veil)
                for ((dx, dy, s) in MOON) drawCircle(Color(0xFFC9C6B8), r * s, at + Offset(r * dx, r * dy), alpha = 0.5f * veil)
            }
        }

        // by day the clear sky is only light: wide soft bands that drift slowly
        if (!night && (sky == Sky.CLEAR || sky == Sky.CLOUDY)) for ((i, b) in BANDS.withIndex()) {
            val sway = sin(t * 0.05f + i * 1.9f)
            rotate(b[4], Offset(w * b[0], h * b[1])) { spot(white, w * (b[0] + 0.07f * sway), h * (b[1] + 0.015f * sway), w * b[2], h * b[3], b[5]) }
        }

        val strike = if (sky == Sky.STORM) storm.strike(t, w, h) else null
        val since = if (strike != null) t - strike.at else 0f
        val light = strike?.light(since) ?: 0f

        // ── clouds ──
        clouds?.let { set ->
            fun row(count: Int, top: Float, gap: Float, wide: Float, speed: Float, alpha: Float, shift: Float) {
                for (i in 0 until count) {
                    val cw = w * wide * (0.85f + (i % 3) * 0.17f)
                    val span = w + cw
                    val x = ((i + shift) / count * span + t * speed * (1f + (i % 2) * 0.18f) * density) % span - cw / 2
                    spot(if (i % 2 == 0) set.a else set.b, x, h * (top + (i % 3) * gap) + sin(t * 0.3f + i) * 4f * density, cw, cw * 0.5f, alpha)
                }
            }
            when (sky) {
                Sky.CLEAR -> if (night) row(3, 0.1f, 0.13f, 0.62f, 9f, 0.35f, 0.2f)
                Sky.CLOUDY -> { row(4, 0.1f, 0.17f, 1.0f, 7f, if (night) 0.75f else 0.3f, 0f); row(4, 0.05f, 0.1f, 1.35f, 14f, if (night) 0.9f else 0.4f, 0.5f) }
                Sky.FOG -> row(3, 0.06f, 0.1f, 1.3f, 5f, 0.4f, 0f)
                // a closed ceiling: a slow row behind a faster, lower one
                Sky.RAIN, Sky.SNOW, Sky.STORM -> {
                    row(6, 0.02f, 0.05f, 1.6f, 8f, 0.95f, 0f)
                    // lightning comes out between the two rows and lights them
                    if (strike != null) drawStrike(strike, since, light, white)
                    row(6, -0.03f, 0.045f, 1.8f, if (sky == Sky.STORM) 24f else 15f, 0.95f - 0.35f * light, 0.5f)
                    if (light > 0f) spot(white, strike!!.x, h * 0.1f, w * 1.2f, h * 0.3f, 0.3f * light)
                }
            }
        }

        // ── what falls ──
        if (sky == Sky.RAIN || sky == Sky.STORM) {
            val slant = (if (sky == Sky.STORM) 0.2f else 0.1f) + 0.04f * sin(t * 0.35f)
            // the shower itself comes and goes in curtains
            val gust = 0.82f + 0.18f * sin(t * 0.7f) * sin(t * 0.23f + 1f)
            for (i in 0 until 3) spot(white, ((i * 0.45f + t * (0.02f + 0.008f * i)) % 1.6f - 0.3f) * w, h * 0.55f, w * 0.7f, h * 1.15f, 0.07f * heavy * gust)
            // three depths: far drops are many, thin and slow, near ones few, long and fast
            var from = 0
            for (depth in 0 until 3) {
                val n = (RAIN_COUNT[depth] * (0.35f + 0.65f * heavy)).toInt()
                val len = h * RAIN_LENGTH[depth]
                for (k in 0 until n) {
                    val s = (from + k) * 3
                    val y = ((drops[s + 1] + t * RAIN_SPEED[depth] * (0.9f + 0.2f * drops[s + 2])) % 1.12f) * h - len
                    val x = drops[s] * w * 1.3f - y * slant
                    lines[k * 4] = x; lines[k * 4 + 1] = y; lines[k * 4 + 2] = x - len * slant; lines[k * 4 + 3] = y + len
                }
                from += RAIN_COUNT[depth]
                // a faint trail, then the brighter lower half on top of it
                val a = ((RAIN_ALPHA[depth] + 0.25f * light) * gust).coerceAtMost(1f)
                rainPaint.strokeWidth = RAIN_WIDTH[depth] * density
                rainPaint.color = Color(0xFFDCE6F2).copy(alpha = a * 0.5f).toArgb()
                drawContext.canvas.nativeCanvas.drawLines(lines, 0, n * 4, rainPaint)
                for (k in 0 until n) { lines[k * 4] = (lines[k * 4] + lines[k * 4 + 2]) / 2; lines[k * 4 + 1] = (lines[k * 4 + 1] + lines[k * 4 + 3]) / 2 }
                rainPaint.color = Color(0xFFEAF1FA).copy(alpha = a * 0.75f).toArgb()
                drawContext.canvas.nativeCanvas.drawLines(lines, 0, n * 4, rainPaint)
            }
            // spray over the ground, and rings where drops land
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFFCAD6E2).copy(alpha = 0.1f + 0.12f * heavy)), startY = h * 0.84f, endY = h), topLeft = Offset(0f, h * 0.84f), size = Size(w, h * 0.16f))
            for (i in 0 until (10 + 16 * heavy).toInt()) {
                val life = t * 1.7f + drops[i * 3 + 2] * 5f
                val p = life % 1f; val n = life.toInt()
                val x = ((drops[i * 3] + n * 0.381f) % 1f) * w; val y = h * (0.9f + 0.095f * ((drops[i * 3 + 1] + n * 0.271f) % 1f))
                val rw = (3f + 13f * p) * density
                drawOval(Color(0xFFE3ECF6), Offset(x - rw / 2, y - rw * 0.16f), Size(rw, rw * 0.32f), alpha = 0.5f * (1f - p), style = Stroke(0.9f * density))
            }
        }
        // water on the glass: beads that gather and go, and a few that run down in jerks
        if (sky == Sky.RAIN || sky == Sky.STORM) {
            for (i in 0 until (10 + 22 * heavy).toInt()) {
                val life = t / (9f + 7f * drops[i * 3 + 2]) + drops[i * 3 + 1]
                val p = life % 1f; val n = life.toInt()
                val r = (2.2f + 5f * drops[(i * 7 + 3) % drops.size]) * density * (0.55f + 0.45f * (p * 5f).coerceAtMost(1f))
                spot(bead, ((drops[i * 3] + n * 0.617f) % 1f) * w, ((drops[(i * 5 + 1) % drops.size] + n * 0.337f) % 1f) * h, r * 2f, r * 2.2f, 0.75f * ((1f - p) * 6f).coerceAtMost(1f))
            }
            for (i in 0 until (1 + 4 * heavy).toInt()) {
                val life = t / (6f + 4f * drops[i * 3 + 1]) + drops[i * 3 + 2]
                val p = life % 1f; val n = life.toInt()
                val run = p + 0.045f * sin(p * 38f)
                val x = ((drops[i * 3] * 0.9f + n * 0.413f) % 1f) * w + sin(p * 9f + i) * 5f * density; val y = run * h * 1.1f - h * 0.05f
                val r = (4f + 2.5f * drops[i * 3 + 1]) * density
                spot(white, x, y - r * 9f, r * 1.1f, r * 20f, 0.16f)
                spot(bead, x, y, r * 2f, r * 2.7f, 0.9f)
            }
        }
        if (sky == Sky.SNOW) for (i in 0 until (45 + 55 * heavy).toInt()) {
            val depth = flakes[i * 4 + 2]
            val y = ((flakes[i * 4 + 1] + t * (0.035f + 0.075f * depth)) % 1.06f - 0.03f) * h
            val x = ((flakes[i * 4] + sin(t * (0.4f + 0.5f * flakes[i * 4 + 3]) + i) * 0.035f + t * 0.012f) % 1f + 1f) % 1f * w
            val r = (2.6f + 7f * depth * depth) * density
            spot(white, x, y, r * 2f, r * 2f, 0.55f + 0.45f * depth)
        }
        if (sky == Sky.FOG) for (i in 0 until 7) {
            val cw = w * (1.7f + (i % 3) * 0.4f)
            val x = (i * 0.37f * (w + cw) + t * (9f + (i % 4) * 5f) * density) % (w + cw) - cw / 2
            spot(white, if (i % 2 == 0) x else w - x, h * (0.2f + i * 0.125f), cw, h * 0.26f, (if (night) 0.16f else if (sunset) 0.22f else 0.6f) * (0.8f + 0.2f * sin(t * 0.3f + i)))
        }
    }
}

/** the storm a sky starts with; a test puts its own here */
internal var stormFor: () -> Storm = { Storm() }

private val MOON = listOf(Triple(-0.3f, -0.25f, 0.24f), Triple(0.32f, 0.12f, 0.3f), Triple(-0.12f, 0.45f, 0.18f), Triple(0.2f, -0.5f, 0.13f))
private val RAIN_COUNT = intArrayOf(80, 55, 35)
private val RAIN_SPEED = floatArrayOf(0.9f, 1.35f, 1.9f)
private val RAIN_LENGTH = floatArrayOf(0.02f, 0.035f, 0.058f)
private val RAIN_ALPHA = floatArrayOf(0.2f, 0.32f, 0.42f)
private val RAIN_WIDTH = floatArrayOf(0.7f, 1f, 1.5f)
