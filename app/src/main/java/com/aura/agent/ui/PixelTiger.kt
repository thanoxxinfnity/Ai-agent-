package com.aura.agent.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Zauric's loading mark: a small pixel tiger that walks on the spot, swishes its striped tail and now and then blinks. It is drawn
 * from a few tiny frames of pixels on one canvas (no pictures), so it costs next to nothing on a slow phone. Shown wherever
 * something loads or the AI works.
 */
object TigerSprite {
    const val W = 30
    const val H = 15
    /** the walk (four steps) and, once a loop, a blink */
    val ORDER = intArrayOf(0, 1, 2, 3, 0, 1, 2, 3, 4)
    const val STEP_MS = 140

    private val HEAD = listOf(
        ".kk.....kk.",
        "kwkoooooowk",
        "kookokokook",
        "owwooooowwo",
        "ogkwooowkgo",
        "kowwwpwwwok",
        "okwwwwwwwko",
        ".owwwkwwwo.",
        "..owwwwwo..",
    )
    private const val BLINK = "okkwooowkko"

    val COLORS = mapOf(
        'o' to Color(0xFFF28C28), 'd' to Color(0xFFD67018), 'k' to Color(0xFF22160E), 'w' to Color(0xFFFFF0D6),
        'q' to Color(0xFFECD6B2), 'g' to Color(0xFF78C85A), 'p' to Color(0xFFE87080),
    )

    /** one pixel: column, row and its colour */
    class Px(val x: Int, val y: Int, val c: Color)

    private fun frame(legs: List<Pair<Int, Boolean>>, tail: List<Triple<Int, Int, String>>, blink: Boolean = false, bob: Int = 0): List<Px> {
        val g = Array(H) { CharArray(W) { '.' } }
        fun put(r: Int, c: Int, s: String) { s.forEachIndexed { i, ch -> if (ch != '.' && r in 0 until H && c + i in 0 until W) g[r][c + i] = ch } }
        val by = 5 + bob
        put(by, 5, "doookooookoookoo")
        put(by + 1, 4, "ookkookkookkookoo")
        put(by + 2, 4, "oookoookoookoooko")
        put(by + 3, 4, "ookwwwwwwwwwwwwwo")
        put(by + 4, 5, "owwwwwwwwwwwwww")
        for ((c, lifted) in legs) {
            put(by + 5, c, "oo")
            if (lifted) put(by + 6, c + (if (c < 12) 1 else -1), "qq")
            else { put(by + 6, c, "ok"); put(by + 7, c, "qq") }
        }
        for ((dy, x, s) in tail) put(by + dy, x, s)
        val hy = 1 + bob
        HEAD.forEachIndexed { i, row -> put(hy + i, 18, row) }
        if (blink) put(hy + 4, 18, BLINK)
        val out = ArrayList<Px>()
        for (r in 0 until H) for (c in 0 until W) COLORS[g[r][c]]?.let { out += Px(c, r, it) }
        return out
    }

    private val T1 = listOf(Triple(1, 2, "oo"), Triple(0, 1, "kk"), Triple(-1, 1, "oo"), Triple(-2, 1, "k"), Triple(-3, 1, "o"), Triple(-4, 2, "k"))
    private val T2 = listOf(Triple(1, 2, "oo"), Triple(0, 1, "kk"), Triple(-1, 0, "oo"), Triple(-2, 0, "k"), Triple(-3, 0, "o"), Triple(-4, 1, "k"))
    private val T3 = listOf(Triple(1, 2, "oo"), Triple(1, 1, "k"), Triple(0, 0, "ko"), Triple(-1, 0, "o"), Triple(-2, 0, "k"), Triple(-3, 1, "o"))
    private val STAND = listOf(6 to false, 9 to false, 16 to false, 19 to false)

    val FRAMES: List<List<Px>> = listOf(
        frame(listOf(6 to false, 9 to true, 16 to true, 19 to false), T1),
        frame(STAND, T2, bob = 1),
        frame(listOf(6 to true, 9 to false, 16 to false, 19 to true), T3),
        frame(STAND, T2, bob = 1),
        frame(STAND, T2, blink = true, bob = 1),
    )
}

/** The pixel tiger at [height] (it is twice as wide), walking while it is shown. */
@Composable
fun PixelTiger(modifier: Modifier = Modifier, height: Dp = 22.dp, label: String = "Loading", tag: String = "pixel-tiger") {
    if (A.sketch) return RidingLoader(modifier, height, label, tag)
    val t = rememberInfiniteTransition(label = "tiger")
    val n = TigerSprite.ORDER.size
    val at by t.animateFloat(0f, n.toFloat(), infiniteRepeatable(tween(n * TigerSprite.STEP_MS, easing = LinearEasing)), label = "step")
    Canvas(modifier.size(height * TigerSprite.W / TigerSprite.H, height).semantics { contentDescription = label }.testTag(tag)) {
        val frame = TigerSprite.FRAMES[TigerSprite.ORDER[at.toInt().coerceIn(0, n - 1)]]
        // whole screen pixels when there is room, so the edges stay crisp
        val raw = minOf(size.width / TigerSprite.W, size.height / TigerSprite.H)
        val px = if (raw >= 2f) kotlin.math.floor(raw) else raw
        val ox = (size.width - px * TigerSprite.W) / 2f
        val oy = (size.height - px * TigerSprite.H) / 2f
        val s = Size(px + 0.5f, px + 0.5f)   // a hair of overlap: no seams between pixels
        for (p in frame) drawRect(p.c, Offset(ox + p.x * px, oy + p.y * px), s)
    }
}
