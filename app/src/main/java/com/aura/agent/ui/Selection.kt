package com.aura.agent.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager

/** The text selections that are open now, each with what closes it. */
private val openSelections = LinkedHashMap<Any, () -> Unit>()

/**
 * Selectable text whose selection goes away again: by a tap anywhere in the window (see [tapEndsSelection]) or by Back. The usual
 * container keeps its selection until something else takes the focus, and a tap on a plain screen takes nothing.
 */
@Composable
internal fun SelectionContainer(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val focus = LocalFocusManager.current
    val me = remember { Any() }
    var on by remember { mutableStateOf(false) }
    DisposableEffect(me) { onDispose { openSelections.remove(me) } }
    BackHandler(on) { focus.clearFocus() }
    androidx.compose.foundation.text.selection.SelectionContainer(
        modifier.onFocusChanged {
            on = it.hasFocus
            if (it.hasFocus) openSelections[me] = { focus.clearFocus() } else openSelections.remove(me)
        }, content,
    )
}

/** A short tap anywhere inside closes an open text selection. It only watches: the tap still does whatever it was meant for. */
internal fun Modifier.tapEndsSelection(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (openSelections.isEmpty()) return@awaitEachGesture
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            // a scroll, a pinch or a long press is not a tap
            if (e.changes.size > 1 || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
            if (!c.pressed) {
                if (c.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) openSelections.values.toList().forEach { it() }
                return@awaitEachGesture
            }
        }
    }
}
