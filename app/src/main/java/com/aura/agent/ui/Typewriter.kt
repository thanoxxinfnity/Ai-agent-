package com.aura.agent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import java.util.concurrent.ConcurrentHashMap

/**
 * The typing effect: a new answer appears letter by letter, as if someone were typing it, whether it streams in piece by piece or
 * arrives whole (window and cloud mode). It types at a person's pace for a short reply and speeds up while a lot is left, so a long
 * answer is never held back for more than a few seconds. Each answer is typed once: how far it got is kept, so scrolling away and
 * back or reopening the chat shows it whole instead of typing it again.
 */
object Typewriter {
    private val shown = ConcurrentHashMap<String, Int>()
    private val done = ConcurrentHashMap.newKeySet<String>()

    /** the caret shown at the end while an answer is being typed */
    const val CARET = "▍"

    fun isDone(id: String) = id in done
    fun markDone(id: String) { done += id; shown.remove(id) }
    internal fun progress(id: String) = shown[id] ?: 0
    internal fun save(id: String, n: Int) { shown[id] = n }

    /** Characters a second: about 45 when little is left, faster with a long backlog (up to 900). */
    fun speed(backlog: Int): Double = (45.0 + backlog * 1.2).coerceAtMost(900.0)

    /** [n] moved so it never splits a surrogate pair (an emoji or a rare script letter). */
    fun safeCut(text: String, n: Int): Int {
        val k = n.coerceIn(0, text.length)
        return if (k in 1 until text.length && Character.isHighSurrogate(text[k - 1])) k + 1 else k
    }

    fun clear() { shown.clear(); done.clear() }
}

/**
 * How much of [target] to show now. With [animate] off (an old message, the setting off, an error) it is all of it. While
 * [streaming] the text may still grow, so the answer is not marked typed until the stream has ended and the typing caught up.
 */
@Composable
fun typedText(id: String, target: String, animate: Boolean, streaming: Boolean): Pair<String, Boolean> {
    if (!animate || Typewriter.isDone(id)) return target to false
    var n by remember(id) { mutableIntStateOf(Typewriter.progress(id).coerceAtMost(target.length)) }
    LaunchedEffect(id, target.length, streaming) {
        var last = 0L
        var lastCommit = 0L
        var carry = 0.0
        var at = n
        while (at < target.length) {
            withFrameNanos { t ->
                val dt = if (last == 0L) 16_000_000L else (t - last).coerceIn(0L, 100_000_000L)
                last = t
                carry += Typewriter.speed(target.length - at) * dt / 1e9
                val step = carry.toInt()
                carry -= step
                at = Typewriter.safeCut(target, at + step)
                // about 30 updates a second: smooth to the eye, and a long answer is not laid out again on every frame
                if (t - lastCommit >= 33_000_000L || at >= target.length) { lastCommit = t; n = at; Typewriter.save(id, at) }
            }
        }
        if (!streaming) Typewriter.markDone(id)
    }
    val k = n.coerceAtMost(target.length)
    val typing = k < target.length || streaming
    return target.substring(0, k) to typing
}
