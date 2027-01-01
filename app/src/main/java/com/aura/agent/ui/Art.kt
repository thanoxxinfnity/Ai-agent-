package com.aura.agent.ui

import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.aura.agent.R

/** Zauric's own drawings are made for warm paper, so they always lie on it, in the dark look on a slightly deeper one. */
internal val paper: Color @Composable get() = if (A.dark) Color(0xFFE6D2B8) else Color(0xFFF3E3CD)

/** a small drawing on its piece of paper */
@Composable
internal fun ArtTile(@DrawableRes id: Int, size: Dp, modifier: Modifier = Modifier) = Box(
    modifier.size(size).clip(RoundedCornerShape(size * 0.24f)).background(paper), contentAlignment = Alignment.Center,
) { Image(painterResource(id), null, Modifier.fillMaxSize(0.9f)) }

/** the turning wheel for work that is going on */
@Composable
internal fun WheelTile(size: Dp, modifier: Modifier = Modifier) {
    val turn = turning(2600)
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.24f)).background(paper), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.art_wheel), null, Modifier.fillMaxSize(0.76f).graphicsLayer { rotationZ = turn.value })
    }
}

/** 0 to 360 degrees, again and again; read only while drawing, so nothing is laid out again for it */
@Composable
private fun turning(ms: Int): State<Float> = rememberInfiniteTransition(label = "wheel").animateFloat(0f, 360f, infiniteRepeatable(tween(ms, easing = LinearEasing)), label = "turn")

/** Two on one bicycle: the user in front, Zauric pedalling along. The wheels turn and the bicycle rolls a little. */
@Composable
internal fun TandemHero(modifier: Modifier = Modifier) {
    val turn = turning(3200)
    val roll = rememberInfiniteTransition(label = "roll").animateFloat(0f, -1.6f, infiniteRepeatable(tween(520, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(320f / 150f).clip(RoundedCornerShape(20.dp)).background(paper).testTag("tandem-hero")) {
        val u = maxWidth / 320f
        Image(painterResource(R.drawable.art_tandem_back), null, Modifier.fillMaxSize())
        for (x in listOf(108, 212)) Image(painterResource(R.drawable.art_wheel), null, Modifier.offset(u * (x - 28), u * (106 - 28)).size(u * 56).graphicsLayer { rotationZ = turn.value })
        Image(painterResource(R.drawable.art_tandem_bike), null, Modifier.fillMaxSize().graphicsLayer { translationY = roll.value * density })
    }
}

@Composable
internal fun CanvasHero(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().aspectRatio(320f / 150f).clip(RoundedCornerShape(20.dp)).background(paper)) {
    Image(painterResource(R.drawable.art_canvas), null, Modifier.fillMaxSize())
}

/** a tile that comes in with a little bounce whenever [key] changes, and shakes its head once when it wants something */
@Composable
internal fun PopTile(key: String, wants: Boolean, content: @Composable () -> Unit) {
    val pop = remember { Animatable(1f) }; val nod = remember { Animatable(0f) }
    var last by remember { mutableStateOf(key) }
    LaunchedEffect(key) { if (last != key) { last = key; pop.snapTo(0.55f); pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 380f)) } }
    LaunchedEffect(key, wants) { if (wants) { for (a in listOf(-9f, 8f, -6f, 4f, 0f)) nod.animateTo(a, tween(110)) } else nod.snapTo(0f) }
    Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = nod.value }) { content() }
}

/** comes up into its place, each one a little after the one before */
@Composable
internal fun Rise(index: Int, content: @Composable () -> Unit) {
    val at = remember { Animatable(0f) }
    LaunchedEffect(Unit) { at.animateTo(1f, tween(420, delayMillis = 70 * index, easing = FastOutSlowInEasing)) }
    Box(Modifier.graphicsLayer { alpha = at.value; translationY = (1f - at.value) * 22 * density }) { content() }
}

/** a page with nothing on it yet: a drawing, and what will be here */
@Composable
internal fun QuietPage(@DrawableRes art: Int, text: String, tag: String, title: String = "") = Column(
    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Rise(0) { ArtTile(art, 92.dp) }
    if (title.isNotBlank()) Text(title, color = A.text, fontFamily = HeadFont, fontSize = 20.sp, modifier = Modifier.padding(top = 14.dp))
    Text(text, color = A.dim, fontSize = 14.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = if (title.isBlank()) 14.dp else 6.dp).testTag(tag))
}

/** the same in one low row, for a list whose button comes right below and has to stay in sight */
@Composable
internal fun QuietRow(@DrawableRes art: Int, text: String, tag: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    ArtTile(art, 44.dp)
    Text(text, color = A.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 12.dp).weight(1f).testTag(tag))
}

/** the bicycle rides along while work goes on */
@Composable
internal fun RideStrip(modifier: Modifier = Modifier) {
    val turn = turning(900)
    val ride = rememberInfiniteTransition(label = "ride").animateFloat(0.45f, 1.45f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "way")   // starts, and rests with animations off, in the middle
    BoxWithConstraints(modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(12.dp)).background(paper).testTag("tandem-ride")) {
        val u = 0.31.dp; val way = constraints.maxWidth.toFloat()
        Box(Modifier.align(Alignment.BottomStart).padding(bottom = 4.dp).fillMaxWidth().height(1.5.dp).background(Color(0xFF3B2F2A)))
        // the bicycle takes the middle of its picture: from 62 to 240 of 320
        Box(Modifier.requiredSize(u * 320, u * 150).align(Alignment.TopStart).offset(y = (-0.5).dp).graphicsLayer { translationX = -240 * u.toPx() + (ride.value % 1f) * (way + 178 * u.toPx()) }) {
            for (x in listOf(108, 212)) Image(painterResource(R.drawable.art_wheel), null, Modifier.offset(u * (x - 28), u * (106 - 28)).size(u * 56).graphicsLayer { rotationZ = turn.value })
            Image(painterResource(R.drawable.art_tandem_bike), null, Modifier.fillMaxSize())
        }
    }
}

/** the sign of work in the drawn look: the two on their bicycle, on a slip of paper as large as the pixel tiger */
@Composable
internal fun RidingLoader(modifier: Modifier, height: Dp, label: String, tag: String) {
    val turn = turning(900)
    val roll = rememberInfiniteTransition(label = "roll").animateFloat(0f, -0.035f, infiniteRepeatable(tween(300, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    // the bicycle takes the middle of its picture: 200 by 100 of 320 by 150
    val u = height / 100f
    Box(modifier.size(height * 2, height).clip(RoundedCornerShape(height * 0.24f)).background(paper).semantics { contentDescription = label }.testTag(tag)) {
        Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(u * -60, u * -36).requiredSize(u * 320, u * 150)) {
            for (x in listOf(108, 212)) Image(painterResource(R.drawable.art_wheel), null, Modifier.offset(u * (x - 28), u * (106 - 28)).size(u * 56).graphicsLayer { rotationZ = turn.value })
            Image(painterResource(R.drawable.art_tandem_bike), null, Modifier.fillMaxSize().graphicsLayer { translationY = roll.value * height.toPx() })
        }
    }
}

/** the drawings a project can have */
internal val PROJECT_ART: Map<String, Int> = linkedMapOf(
    "rocket" to R.drawable.art_rocket, "book" to R.drawable.art_book, "bag" to R.drawable.art_bag, "shop" to R.drawable.art_shop,
    "plant" to R.drawable.art_plant, "screen" to R.drawable.art_screen, "deck" to R.drawable.art_deck, "email" to R.drawable.art_email,
)
internal fun artNameOf(p: com.aura.agent.data.ProjectInfo): String = p.art.takeIf { it in PROJECT_ART } ?: PROJECT_ART.keys.elementAt(Math.floorMod(p.id.hashCode(), PROJECT_ART.size))

@DrawableRes internal fun artOf(kind: String?): Int = when (kind) {
    "web", "template" -> R.drawable.art_web; "options" -> R.drawable.art_options; "wireframe" -> R.drawable.art_wireframe; "prototype" -> R.drawable.art_prototype
    "deck" -> R.drawable.art_deck; "print" -> R.drawable.art_print; "email" -> R.drawable.art_email; "system" -> R.drawable.art_system; else -> R.drawable.art_screen
}

/** The pointers: each picture and the spot in it that does the pointing (0 to 1 from its left and top edge). */
internal enum class Pointer(@DrawableRes val id: Int, val hx: Float, val hy: Float) {
    ARROW(R.drawable.cursor_pointer, 0.013f, 0.013f), LIGHT(R.drawable.cursor_pointer_light, 0.013f, 0.013f), CLICK(R.drawable.cursor_click, 0.168f, 0.155f),
    HAND(R.drawable.cursor_hand, 0.285f, 0.012f), TAP(R.drawable.cursor_tap, 0.25f, 0.172f), AIM(R.drawable.cursor_crosshair, 0.5f, 0.5f),
    MOVE(R.drawable.cursor_move, 0.5f, 0.5f), TEXT(R.drawable.cursor_text, 0.192f, 0.5f), STYLUS(R.drawable.cursor_stylus, 0.049f, 0.938f);
    companion object { fun of(kind: String) = when (kind) { "click" -> CLICK; "type" -> TEXT; "hand" -> HAND; "move" -> MOVE; "tap" -> TAP; "aim" -> AIM; "stylus" -> STYLUS; "light" -> LIGHT; else -> ARROW } }
}

/**
 * A pointer over a picture of a page, at [x] and [y] pixels: it glides to each new place and a ring opens there when it clicks.
 * [n] counts the steps, so a second click at the same place shows too.
 */
@Composable
internal fun PagePointer(kind: String, x: Float, y: Float, n: Int, size: Dp = 34.dp, tag: String = "page-pointer") {
    val p = Pointer.of(kind)
    val ax by animateFloatAsState(x, tween(420, easing = FastOutSlowInEasing), label = "x")
    val ay by animateFloatAsState(y, tween(420, easing = FastOutSlowInEasing), label = "y")
    val ring = remember { Animatable(1f) }
    LaunchedEffect(n, kind) { if (kind == "click" || kind == "tap") { ring.snapTo(0f); ring.animateTo(1f, tween(900, delayMillis = 300, easing = LinearOutSlowInEasing)) } }
    Box(Modifier.size(size).graphicsLayer { translationX = x - this.size.width / 2; translationY = y - this.size.height / 2; val s = 0.4f + 1.5f * ring.value; scaleX = s; scaleY = s; alpha = 1f - ring.value }) {
        Image(painterResource(R.drawable.cursor_ripple), null, Modifier.fillMaxSize())
    }
    Image(painterResource(p.id), "Where Zauric is on the page", contentScale = ContentScale.Fit, modifier = Modifier.size(size).graphicsLayer { translationX = ax - p.hx * this.size.width; translationY = ay - p.hy * this.size.height }.testTag(tag))
}
