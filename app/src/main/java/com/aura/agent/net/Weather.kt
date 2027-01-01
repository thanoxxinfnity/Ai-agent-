package com.aura.agent.net

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.Request
import java.util.Locale
import kotlin.coroutines.resume

/** The weather behind the "Beautiful UI" wallpaper: Open-Meteo for the weather (free, no key), the phone's rough location or else the IP address for the place. */
object Weather {
    private const val GUESS = " (approx.)"
    enum class Sky { CLEAR, CLOUDY, FOG, RAIN, STORM, SNOW }

    data class Now(val temp: Double, val code: Int, val at: Long, val place: String = "") {
        val sky: Sky get() = when (code) { 0, 1 -> Sky.CLEAR; in 95..99 -> Sky.STORM; in 51..67, in 80..82 -> Sky.RAIN; in 71..77, 85, 86 -> Sky.SNOW; 45, 48 -> Sky.FOG; else -> Sky.CLOUDY }
        /** how hard it falls, 0 (drizzle) to 1 (downpour) */
        val heavy: Float get() = when (code) { in 51..57 -> 0.1f; 61, 66, 71, 80, 85 -> 0.4f; 65, 67, 75, 82, 86, 96, 97, 99 -> 1f; else -> 0.7f }
        val label: String get() = when (code) {
            0, 1 -> "Clear"; 2 -> "Partly cloudy"; 3 -> "Cloudy"; 45, 48 -> "Fog"; in 51..57 -> "Drizzle"
            in 61..67, in 80..82 -> "Rain"; in 71..77, 85, 86 -> "Snow"; in 95..99 -> "Storm"; else -> "Cloudy"
        }
        fun icon(night: Boolean): String = when (code) {
            0, 1 -> if (night) "\uD83C\uDF19" else "\u2600\uFE0F"; 2 -> if (night) "\u2601\uFE0F" else "\u26C5"; 45, 48 -> "\uD83C\uDF2B\uFE0F"
            in 51..67, in 80..82 -> "\uD83C\uDF27\uFE0F"; in 71..77, 85, 86 -> "\u2744\uFE0F"; in 95..99 -> "\u26C8\uFE0F"; else -> "\u2601\uFE0F"
        }
        /** the place came from the internet address, which is often another city */
        val guessed: Boolean get() = place.endsWith(GUESS)
        fun save(): String = "$temp|$code|$at|${place.replace('|', ' ')}"
    }

    fun load(s: String): Now? = s.split('|').takeIf { it.size == 4 }?.let { (t, c, a, p) -> Now(t.toDoubleOrNull() ?: return null, c.toIntOrNull() ?: return null, a.toLongOrNull() ?: return null, p) }

    var forecastUrl = "https://api.open-meteo.com/v1/forecast"
    var searchUrl = "https://geocoding-api.open-meteo.com/v1/search"
    var ipUrl = "https://ipapi.co/json/"

    private fun get(url: String): JsonObject? = runCatching {
        Http.client.newBuilder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(url).header("User-Agent", "Zauric-Agent").build()).execute().use { r ->
                if (!r.isSuccessful) null else AppJsonLenient.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject
            }
    }.getOrNull()

    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull

    val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasLocationPermission(c: Context) = PERMISSIONS.any { ContextCompat.checkSelfPermission(c, it) == PackageManager.PERMISSION_GRANTED }

    /** a place the user chose by name; it wins over the phone's position */
    data class Spot(val lat: Double, val lon: Double, val place: String) {
        fun save(): String = "$lat|$lon|${place.replace('|', ' ')}"
    }
    fun loadSpot(s: String): Spot? = s.split('|').takeIf { it.size == 3 }?.let { (a, o, p) -> Spot(a.toDoubleOrNull() ?: return null, o.toDoubleOrNull() ?: return null, p) }

    /** places with this name, best first; empty when none are found or there is no network */
    suspend fun search(name: String): List<Spot> = withContext(Dispatchers.IO) {
        if (name.isBlank()) return@withContext emptyList()
        val found = get(searchUrl + "?count=6&language=en&name=" + java.net.URLEncoder.encode(name.trim(), "UTF-8"))?.get("results") as? JsonArray
        found.orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
            Spot(o.num("latitude") ?: return@mapNotNull null, o.num("longitude") ?: return@mapNotNull null,
                listOf(o.str("name"), o.str("admin1"), o.str("country")).filter { it.isNotBlank() }.distinct().joinToString(", "))
        }
    }

    fun locationOn(c: Context): Boolean = runCatching { androidx.core.location.LocationManagerCompat.isLocationEnabled(c.getSystemService(android.location.LocationManager::class.java)) }.getOrDefault(true)

    /** one answer of Google's location service, or null when it has none within [ms] */
    private suspend fun ask(ms: Long, task: () -> com.google.android.gms.tasks.Task<android.location.Location>): android.location.Location? = runCatching {
        withTimeoutOrNull(ms) {
            suspendCancellableCoroutine<android.location.Location?> { cont -> task().addOnCompleteListener { t -> if (cont.isActive) cont.resume(runCatching { t.result }.getOrNull()) } }
        }
    }.getOrNull()

    /**
     * The phone's position, or null (no permission, location off, no answer). Indoors a satellite fix often never comes, so Wi-Fi and
     * mobile towers are asked first, then the satellites, then whatever position the phone still remembers from the last day.
     */
    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun phoneLocation(c: Context): Pair<Double, Double>? {
        if (!hasLocationPermission(c)) return null
        val client = runCatching { LocationServices.getFusedLocationProviderClient(c) }.getOrNull()
        var l = client?.let { ask(6000) { it.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null) } ?: ask(8000) { it.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null) } }
        if (l == null) {
            val known = ArrayList<android.location.Location>()
            client?.let { ask(2000) { it.lastLocation } }?.let { known += it }
            runCatching { val m = c.getSystemService(android.location.LocationManager::class.java); m.allProviders.forEach { p -> runCatching { m.getLastKnownLocation(p) }.getOrNull()?.let { known += it } } }
            l = known.maxByOrNull { it.time }?.takeIf { System.currentTimeMillis() - it.time < 24 * 3600_000L }
        }
        return l?.let { it.latitude to it.longitude }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun ipLocation(): Spot? = get(ipUrl)?.let { o -> o.num("latitude")?.let { la -> o.num("longitude")?.let { lo -> Spot(la, lo, placeName(o.str("city"), o.str("region")) + GUESS) } } }

    private fun placeName(town: String?, state: String?) = listOf(town.orEmpty(), state.orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(", ")

    /** "Town, State" for a position, from the phone's own geocoder; empty when it cannot say */
    @Suppress("DEPRECATION")
    private fun nameOf(c: Context, lat: Double, lon: Double): String = runCatching {
        android.location.Geocoder(c, Locale.ENGLISH).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { placeName(it.locality ?: it.subAdminArea, it.adminArea) }.orEmpty()
    }.getOrDefault("")

    /** the weather now, or null when it cannot be read (the wallpaper then follows the time of day only) */
    suspend fun fetch(c: Context, chosen: Spot? = null, seen: Spot? = null, onSeen: (Spot) -> Unit = {}): Now? = withContext(Dispatchers.IO) {
        val spot = chosen ?: phoneLocation(c)?.let { (la, lo) -> 
            val round = { x: Double -> Math.round(x * 100) / 100.0 }
            Spot(round(la), round(lo), nameOf(c, la, lo).ifBlank { seen?.takeIf { it.lat == round(la) && it.lon == round(lo) }?.place.orEmpty() }).also(onSeen)
        } ?: seen ?: ipLocation() ?: return@withContext null
        val lat = spot.lat; val lon = spot.lon
        // two decimals is about a kilometre: enough for weather, and no more of the position than needed leaves the phone
        val url = forecastUrl + String.format(Locale.US, "?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code", lat, lon)
        val cur = get(url)?.get("current") as? JsonObject ?: return@withContext null
        Now(cur.num("temperature_2m") ?: return@withContext null, cur.num("weather_code")?.toInt() ?: return@withContext null, System.currentTimeMillis(), spot.place)
    }
}
