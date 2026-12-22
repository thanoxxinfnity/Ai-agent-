package com.aura.agent.ui

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aura.agent.MainVM
import com.aura.agent.R
import com.aura.agent.net.Weather
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** the part of the day, which picks the sky of the "Beautiful UI" wallpaper */
enum class DayPhase(val colors: List<Color>) {
    MORNING(listOf(Color(0xFFA9CBEA), Color(0xFFD9C3D6), Color(0xFFE8BFC0), Color(0xFFFFDCC4))),
    AFTERNOON(listOf(Color(0xFF9CC9F2), Color(0xFFBEDCF6), Color(0xFFDDEDF9), Color(0xFFF6F8FA))),
    SUNSET(listOf(Color(0xFF4A607F), Color(0xFF6A7397), Color(0xFF94707F), Color(0xFFB96F68), Color(0xFFA9715F))),
    NIGHT(listOf(Color(0xFF0E1030), Color(0xFF151C45), Color(0xFF26225A), Color(0xFF423568)));

    companion object {
        fun at(hour: Int) = when (hour) { in 5..10 -> MORNING; in 11..15 -> AFTERNOON; in 16..18 -> SUNSET; else -> NIGHT }
        fun now() = at(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    }
}

/** what is behind the app right now; [dark] is null when the user's own light / dark choice applies */
@Immutable
data class Scene(val mode: String = "default", val phase: DayPhase = DayPhase.MORNING, val weather: Weather.Now? = null) {
    val dark: Boolean? get() = when (mode) { "destroyed" -> true; "beautiful" -> phase == DayPhase.SUNSET || phase == DayPhase.NIGHT; else -> null }
}

val LocalScene = compositionLocalOf { Scene() }

@Composable
fun rememberScene(vm: MainVM): Scene {
    val mode by vm.store.bgMode.collectAsState()
    var phase by remember { mutableStateOf(DayPhase.now()) }
    val owner = LocalLifecycleOwner.current
    val ctx = LocalContext.current.applicationContext
    val asked by WeatherRefresh.count
    var weather by remember(asked) { mutableStateOf(Weather.load(vm.store.weatherCache)) }
    // the sky follows the clock, checked once a minute while the app is on screen
    LaunchedEffect(mode, owner) {
        if (mode == "beautiful") owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { phase = DayPhase.now(); delay(60_000) } }
    }
    // the last weather read shows at once; a fresh one is read when it is half an hour old, only while on screen
    LaunchedEffect(mode, asked, owner) {
        if (mode != "beautiful") return@LaunchedEffect
        Weather.load(vm.store.weatherCache)?.let { weather = it }
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val left = weather?.let { it.at + WEATHER_MS - System.currentTimeMillis() } ?: 0L
                if (left > 0) delay(left)
                val got = Weather.fetch(ctx)
                if (got != null) { weather = got; vm.store.weatherCache = got.save() } else delay(WEATHER_RETRY_MS)
            }
        }
    }
    return Scene(mode, phase, weather.takeIf { mode == "beautiful" })
}

private const val WEATHER_MS = 30 * 60_000L
private const val WEATHER_RETRY_MS = 5 * 60_000L

/** bumped when the location permission is answered, so the weather is read again for the right place */
object WeatherRefresh { val count = mutableIntStateOf(0) }

// ───────── the wallpaper itself ─────────

@Composable
fun Wallpaper(scene: Scene) {
    when (scene.mode) {
        "beautiful" -> BeautifulSky(scene.phase, scene.weather?.sky ?: Weather.Sky.CLEAR)
        "destroyed" -> DestroyedCity()
    }
}

/** seconds of animation; it stands still while the app is in the background, and only the drawing reads it (no recomposition) */
@Composable
private fun rememberClock(): State<Float> {
    val owner = LocalLifecycleOwner.current
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = 0L
            while (true) withInfiniteAnimationFrameNanos { n ->
                if (last != 0L) time.floatValue += ((n - last) / 1e9f).coerceAtMost(0.05f)
                last = n
            }
        }
    }
    return time
}

/** a round soft spot, made once: clouds, smoke and glows are this picture stretched and faded, so nothing is blurred per frame */
private fun softSpot(color: Color, size: Int = 128): ImageBitmap {
    val px = IntArray(size * size)
    val rgb = color.toArgb() and 0x00FFFFFF
    val c = (size - 1) / 2f
    for (y in 0 until size) for (x in 0 until size) {
        val d = (((x - c) * (x - c) + (y - c) * (y - c)) / (c * c)).coerceAtMost(1f)
        val a = ((1f - d) * (1f - d) * 255).roundToInt()
        px[y * size + x] = (a shl 24) or rgb
    }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private fun DrawScope.spot(img: ImageBitmap, cx: Float, cy: Float, w: Float, h: Float, alpha: Float) =
    drawImage(img, dstOffset = IntOffset((cx - w / 2).roundToInt(), (cy - h / 2).roundToInt()), dstSize = IntSize(w.roundToInt(), h.roundToInt()), alpha = alpha.coerceIn(0f, 1f), filterQuality = FilterQuality.Low)

@Composable
private fun BeautifulSky(phase: DayPhase, sky: Weather.Sky) {
    val time = rememberClock()
    val night = phase == DayPhase.NIGHT
    val sunset = phase == DayPhase.SUNSET
    val cloud = remember(night, sunset, sky) { softSpot(if (sunset) Color(0xFFF07C6E) else if (night) Color(0xFF8C86B8) else if (sky == Weather.Sky.RAIN) Color(0xFFC3CCDA) else Color.White) }
    val glow = remember(phase) { softSpot(when (phase) { DayPhase.NIGHT -> Color(0xFF9B8CFF); DayPhase.SUNSET -> Color(0xFFFFD2A0); else -> Color(0xFFFFF4D6) }) }
    // x, y, speed, length for every drop, as fractions of the screen
    val rain = remember { FloatArray(68 * 4).also { a -> val r = Random(7); for (i in 0 until 68) { a[i * 4] = r.nextFloat(); a[i * 4 + 1] = r.nextFloat(); a[i * 4 + 2] = 0.75f + r.nextFloat() * 0.55f; a[i * 4 + 3] = 0.018f + r.nextFloat() * 0.018f } } }
    Canvas(Modifier.fillMaxSize().testTag("wallpaper-beautiful")) {
        val w = size.width; val h = size.height; val t = time.value
        drawRect(Brush.verticalGradient(phase.colors))
        if (sky == Weather.Sky.CLEAR) {
            val breath = 0.5f + 0.5f * sin(t * 2f * PI.toFloat() / 7f)
            spot(glow, w * 0.8f, h * 0.14f, w * (1.15f + 0.12f * breath), w * (1.15f + 0.12f * breath), (if (night) 0.22f else if (sunset) 0.18f else 0.55f) + 0.2f * breath)
        }
        // evening clouds catch the light even on a clear day
        if (sunset || sky != Weather.Sky.CLEAR) {
            // soft clouds drifting at their own pace, coming back on the other side
            for (i in 0 until 6) {
                val cw = w * (0.85f + (i % 3) * 0.25f)
                val x = ((i * 0.31f * (w + cw)) + t * (6f + i * 2.2f) * density) % (w + cw) - cw / 2
                spot(cloud, x, h * (0.08f + i * 0.13f + (i % 2) * 0.03f), cw, cw * 0.42f, if (night) 0.3f else if (sunset) 0.55f else 0.6f)
            }
        }
        if (sky == Weather.Sky.RAIN) {
            val color = if (night || sunset) Color(0xFFCBD8FF) else Color(0xFF4F6C93)
            for (i in 0 until 68) {
                val y = ((rain[i * 4 + 1] + t * rain[i * 4 + 2] * 0.85f) % 1.1f) * h - h * 0.05f
                val len = rain[i * 4 + 3] * h
                val x = ((rain[i * 4] * 1.25f - (y / h) * 0.22f) % 1f + 1f) % 1f * w
                drawLine(color, Offset(x, y), Offset(x - len * 0.22f, y + len), strokeWidth = 1.4f * density, cap = StrokeCap.Round, alpha = 0.3f + (rain[i * 4 + 2] - 0.75f) * 0.45f)
            }
        }
    }
}

/**
 * The moving burning city: its 30 pictures lie side by side in one sheet, already blurred when the sheet was made, so showing the
 * next one is only picking another rectangle. The sheet is decoded once, at two bytes a pixel (about 8 MB), and kept.
 */
private object CityFrames {
    const val COLUMNS = 5
    const val ROWS = 6
    const val COUNT = COLUMNS * ROWS
    const val PER_SECOND = 10
    private var cached: ImageBitmap? = null

    suspend fun get(res: android.content.res.Resources): ImageBitmap = cached ?: withContext(Dispatchers.Default) {
        BitmapFactory.decodeResource(res, R.drawable.bg_destroyed_city, BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.RGB_565 })
            .asImageBitmap().also { cached = it }
    }

    /** draws frame [n] so that it fills the screen, cutting off what does not fit */
    fun DrawScope.frame(sheet: ImageBitmap, n: Int) {
        val w = sheet.width / COLUMNS; val h = sheet.height / ROWS
        val scale = maxOf(size.width / w, size.height / h)
        val srcW = (size.width / scale).roundToInt().coerceIn(1, w); val srcH = (size.height / scale).roundToInt().coerceIn(1, h)
        drawImage(
            sheet, srcOffset = IntOffset((n % COLUMNS) * w + (w - srcW) / 2, (n / COLUMNS) * h + (h - srcH) / 2), srcSize = IntSize(srcW, srcH),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low,
        )
    }
}

@Composable
private fun DestroyedCity() {
    val res = LocalContext.current.resources
    val sheet by produceState<ImageBitmap?>(null) { value = CityFrames.get(res) }
    val time = rememberClock()
    val smoke = remember { softSpot(Color(0xFF140F0E)) }
    val halo = remember { softSpot(Color(0xFFFF7A18), 64) }
    // x, start, speed, drift, size
    val embers = remember { FloatArray(36 * 5).also { a -> val r = Random(11); for (i in 0 until 36) { a[i * 5] = r.nextFloat(); a[i * 5 + 1] = r.nextFloat(); a[i * 5 + 2] = 0.035f + r.nextFloat() * 0.075f; a[i * 5 + 3] = r.nextFloat() * 6.28f; a[i * 5 + 4] = 1f + r.nextFloat() * 1.8f } } }
    Box(Modifier.fillMaxSize().background(Color(0xFF17100E)).testTag("wallpaper-destroyed")) {
        // on its own layer: only the frame number is read while drawing
        val frame by remember { derivedStateOf { (time.value * CityFrames.PER_SECOND).toInt() % CityFrames.COUNT } }
        Canvas(Modifier.fillMaxSize()) { sheet?.let { with(CityFrames) { frame(it, frame) } } }
        // the dark veil that keeps text readable
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.44f)))
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height; val t = time.value
            for (i in 0 until 7) {
                val p = ((i / 7f) + t * (0.018f + (i % 3) * 0.004f)) % 1f
                val s = w * (0.45f + p * 0.7f)
                val x = w * ((i * 0.37f) % 1f) + sin(t * 0.25f + i) * w * 0.08f
                spot(smoke, x, h * (1.05f - p * 1.15f), s, s, 0.34f * sin(p * PI.toFloat()))
            }
            // a low warm glow that flickers like fire just out of sight
            val flicker = 0.20f + 0.05f * sin(t * 7.3f) + 0.035f * sin(t * 13.1f + 1.7f)
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFFFF6A00).copy(alpha = flicker)), startY = h * 0.82f, endY = h), topLeft = Offset(0f, h * 0.82f), size = Size(w, h * 0.18f))
            for (i in 0 until 36) {
                val p = (embers[i * 5 + 1] + t * embers[i * 5 + 2]) % 1f
                val y = h * (1.02f - p * 1.04f)
                val x = w * embers[i * 5] + sin(t * 0.9f + embers[i * 5 + 3]) * 18f * density + p * 34f * density
                val r = embers[i * 5 + 4] * density
                val a = ((1f - p) * 1.4f).coerceAtMost(1f) * (0.75f + 0.25f * sin(t * 5f + embers[i * 5 + 3]))
                spot(halo, x % w, y, r * 8f, r * 8f, a * 0.6f)
                drawCircle(if (i % 3 == 0) Color(0xFFFFE08A) else Color(0xFFFF9A2E), r, Offset(x % w, y), alpha = a.coerceIn(0f, 1f))
            }
        }
    }
}

/** temperature and weather on a small see-through pill; nothing when the weather is not known */
@Composable
fun WeatherPill(modifier: Modifier = Modifier) {
    val scene = LocalScene.current
    val now = scene.weather ?: return
    Row(
        modifier.clip(CircleShape).background(A.boxFill).border(1.dp, A.boxLine, CircleShape)
            .padding(horizontal = 12.dp, vertical = 5.dp).testTag("weather-pill"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(now.icon(scene.phase == DayPhase.NIGHT), fontSize = 13.sp)
        Spacer(Modifier.width(6.dp))
        val part = scene.phase.name.lowercase().replaceFirstChar { it.uppercase() }
        Text("$part \u2022 ${now.temp.roundToInt()}\u00B0C" + (if (now.place.isNotBlank()) " \u2022 ${now.place}" else ""), color = A.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 280.dp))
    }
}

// ───────── Settings > Appearance ─────────

@Composable
fun BackgroundThemeSettings(vm: MainVM) {
    val mode by vm.store.bgMode.collectAsState()
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) { vm.store.weatherCache = ""; WeatherRefresh.count.intValue++ } }
    Text("Background theme", color = A.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 2.dp, bottom = 8.dp))
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Beautiful UI", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("A soft sky that follows the time of day, with live weather; text turns light or dark with it. Your rough location goes to Open-Meteo for the weather and to Android for the place name; without the permission, ipapi.co places you by IP address.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(mode == "beautiful", "bg-beautiful") { on ->
            vm.store.setBgMode(if (on) "beautiful" else "default")
            if (on && !Weather.hasLocationPermission(ctx)) runCatching { ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
        }
    }
    Spacer(Modifier.height(10.dp))
    CardRow {
        Column(Modifier.weight(1f)) {
            Text("Destroyed UI", color = A.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("A burning city with rising embers and smoke.", color = A.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        AuraSwitch(mode == "destroyed", "bg-destroyed") { on -> vm.store.setBgMode(if (on) "destroyed" else "default") }
    }
}
