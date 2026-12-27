package com.aura.agent.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Frosted glass for everything that opens over a wallpaper: menus, sheets and dialogs. They live in windows of their own, so they
 * cannot blur what is behind them; instead the wallpaper paints a very small copy of itself when one opens. Stretched back to the
 * size of the screen it is soft like frosted glass, on every Android version, and it costs nothing while it stays open.
 */
internal object GlassSky {
    private const val SMALLER = 14
    val asked = mutableIntStateOf(0)
    var picture by mutableStateOf<ImageBitmap?>(null)
    var size by mutableStateOf(IntSize.Zero)
    private var taken = -1
    private var takenFor: Any? = null

    /** on the wallpaper: takes the small picture when one is asked for, or when the wallpaper became another one */
    fun Modifier.glassSource(key: Any): Modifier = drawWithContent {
        drawContent()
        val want = asked.intValue
        if ((want != taken || key != takenFor || size.width.roundToInt() != GlassSky.size.width) && size.minDimension > SMALLER) {
            taken = want; takenFor = key; GlassSky.size = IntSize(size.width.roundToInt(), size.height.roundToInt())
            runCatching {
                val bmp = Bitmap.createBitmap((size.width / SMALLER).roundToInt(), (size.height / SMALLER).roundToInt(), Bitmap.Config.ARGB_8888).asImageBitmap()
                val canvas = Canvas(bmp)
                canvas.scale(bmp.width / size.width, bmp.height / size.height)
                val whole = this@drawWithContent
                draw(this, layoutDirection, canvas, size) { whole.drawContent() }
                picture = bmp
            }
        }
    }
}

/** what lies on the frosted sky: a veil, then a shine from its first colour (top) to its second; strong enough that text can be read over the brightest cloud */
internal fun glassTint(dark: Boolean, sunset: Boolean): List<Color> =
    if (dark) listOf(Color(0xFF0B0C1E).copy(alpha = if (sunset) 0.66f else 0.52f), Color.White.copy(alpha = if (sunset) 0.08f else 0.10f), Color.White.copy(alpha = 0.04f))
    else listOf(Color.White.copy(alpha = 0.54f), Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.16f))

/** the frosted sheet itself, with light caught on its edge; without a wallpaper it is the plain [plain] colour */
@Composable
internal fun Modifier.glass(shape: Shape, plain: Color = A.surface): Modifier {
    val scene = LocalScene.current
    if (A.sketch || scene.mode == "default") return clip(shape).background(plain)
    LaunchedEffect(Unit) { GlassSky.asked.intValue++ }
    val view = LocalView.current
    val at = remember { mutableStateOf(IntOffset.Zero) }
    val base = A.bg; val dark = A.dark
    val tint = glassTint(dark, scene.phase == DayPhase.SUNSET)
    val veil = tint[0]; val shine = Brush.verticalGradient(tint.drop(1))
    val edge = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.38f else 0.95f), Color.White.copy(alpha = if (dark) 0.12f else 0.55f)))
    return onGloballyPositioned { c ->
        val on = IntArray(2).also { view.getLocationOnScreen(it) }; val p = c.positionInRoot()
        at.value = IntOffset(on[0] + p.x.roundToInt(), on[1] + p.y.roundToInt())
    }.clip(shape).drawBehind {
        drawRect(base)
        GlassSky.picture?.let { sky ->
            val o = at.value
            translate(-o.x.toFloat(), -o.y.toFloat()) { drawImage(sky, dstSize = GlassSky.size, filterQuality = FilterQuality.High) }
        }
        drawRect(veil); drawRect(shine)
    }.then(Modifier.edge(edge, shape))
}

private fun Modifier.edge(brush: Brush, shape: Shape) = drawWithContent {
    drawContent()
    drawOutline(shape.createOutline(Size(size.width, size.height), layoutDirection, this), brush, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx() * 2))
}

/** a box inside a card: darker or lighter glass over a wallpaper, the page colour without one */
internal val AuraColors.inner: Color get() = if (solid != surface) code else bg

// The app's own sheet and dialog. They carry the names of Material's, so every sheet and dialog in this package is glass.

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModalBottomSheet(
    onDismissRequest: () -> Unit, containerColor: Color = A.bg, sheetState: SheetState = rememberModalBottomSheetState(),
    shape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    dragHandle: @Composable () -> Unit = { Box(Modifier.padding(vertical = 14.dp).size(36.dp, 4.dp).clip(CircleShape).background(A.dim.copy(alpha = 0.6f))) },
    content: @Composable ColumnScope.() -> Unit,
) = androidx.compose.material3.ModalBottomSheet(
    onDismissRequest = onDismissRequest, sheetState = sheetState, shape = shape, containerColor = Color.Transparent, contentColor = A.text,
    tonalElevation = 0.dp, dragHandle = null, windowInsets = WindowInsets(0, 0, 0, 0),
) {
    Column(Modifier.fillMaxWidth().tapEndsSelection().glass(shape, containerColor).navigationBarsPadding()) {
        Box(Modifier.align(Alignment.CenterHorizontally)) { dragHandle() }
        content()
    }
}

@Composable
internal fun AlertDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null, title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null, containerColor: Color = A.surface,
    properties: androidx.compose.ui.window.DialogProperties = androidx.compose.ui.window.DialogProperties(),
) {
    val shape = RoundedCornerShape(28.dp)
    androidx.compose.material3.AlertDialog(
        onDismissRequest, confirmButton, modifier.tapEndsSelection().glass(shape, containerColor), dismissButton, icon, title, text, shape = shape,
        containerColor = Color.Transparent, titleContentColor = A.text, textContentColor = A.text, tonalElevation = 0.dp, properties = properties,
    )
}
