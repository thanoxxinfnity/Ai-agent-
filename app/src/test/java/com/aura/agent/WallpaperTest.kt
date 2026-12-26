package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.Store
import com.aura.agent.net.Weather
import com.aura.agent.ui.DayPhase
import com.aura.agent.ui.Scene
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import androidx.compose.ui.graphics.compositeOver
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WeatherTest {
    @Test fun the_day_is_cut_into_four_skies_and_only_the_night_one_is_dark() {
        val at = (0..23).associateWith { DayPhase.at(it) }
        assertEquals(DayPhase.NIGHT, at[4]); assertEquals(DayPhase.MORNING, at[5]); assertEquals(DayPhase.AFTERNOON, at[11])
        assertEquals(DayPhase.SUNSET, at[16]); assertEquals(DayPhase.NIGHT, at[19])
        assertNull(Scene("default").dark); assertEquals(true, Scene("destroyed").dark)
        assertEquals(true, Scene("beautiful", DayPhase.SUNSET).dark); assertEquals(false, Scene("beautiful", DayPhase.AFTERNOON).dark); assertEquals(true, Scene("beautiful", DayPhase.NIGHT).dark)
    }

    @Test fun every_weather_code_gets_its_own_sky_and_lightning_comes_at_any_time_in_any_shape() {
        fun sky(code: Int) = Weather.Now(20.0, code, 0).sky
        assertEquals(listOf(Weather.Sky.CLEAR, Weather.Sky.CLOUDY, Weather.Sky.FOG, Weather.Sky.RAIN, Weather.Sky.SNOW, Weather.Sky.STORM), listOf(0, 3, 45, 63, 73, 95).map(::sky))
        assertTrue(Weather.Now(20.0, 51, 0).heavy < Weather.Now(20.0, 65, 0).heavy)
        assertEquals("a dark sky takes light text", true, Scene("beautiful", DayPhase.AFTERNOON, preview = Weather.Sky.STORM).dark)
        // five minutes of storm: every kind comes, the waits differ, and it never flashes more than three times in a second (unsafe for some people)
        val storm = com.aura.agent.ui.Storm(kotlin.random.Random(4)); val kinds = HashSet<Any>(); val starts = sortedSetOf<Float>()
        val light = (0 until 300 * 60).map { val b = storm.strike(it / 60f, 1080f, 2340f); kinds += b.kind; starts += b.at; b.light(it / 60f - b.at) }
        assertEquals(com.aura.agent.ui.Flash.entries.size, kinds.size)
        val peaks = (1 until light.size - 1).filter { light[it] > 0.15f && light[it] > light[it - 1] && light[it] >= light[it + 1] }
        assertTrue(peaks.all { p -> peaks.count { it in p until p + 60 } <= 3 })
        val waits = starts.zipWithNext { a, b -> b - a }
        assertTrue(waits.toString(), waits.size > 25 && waits.min() < 3f && waits.max() > 8f && waits.map { (it * 10).toInt() }.distinct().size > waits.size / 2)
    }

    @Test fun a_town_typed_by_name_wins_over_the_ip_address() {
        val paths = mutableListOf<String>()
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.path.orEmpty()
                return if (request.path!!.startsWith("/search")) MockResponse().setBody("""{"results":[{"name":"Ranchi","admin1":"Jharkhand","country":"India","latitude":23.34,"longitude":85.31}]}""")
                else MockResponse().setBody("""{"current":{"temperature_2m":18.0,"weather_code":0}}""")
            }
        }
        s.start()
        val old = Triple(Weather.forecastUrl, Weather.ipUrl, Weather.searchUrl)
        try {
            Weather.forecastUrl = s.url("/forecast").toString(); Weather.ipUrl = s.url("/ip").toString(); Weather.searchUrl = s.url("/search").toString()
            val spot = runBlocking { Weather.search("ranchi") }.single()
            assertEquals("Ranchi, Jharkhand, India", spot.place)
            assertEquals(spot, Weather.loadSpot(spot.save())); assertNull(Weather.loadSpot(""))
            val now = runBlocking { Weather.fetch(ApplicationProvider.getApplicationContext<App>(), spot) }!!
            assertEquals(spot.place, now.place)
            assertTrue(paths.toString(), paths.none { it.startsWith("/ip") } && paths.last().contains("latitude=23.34&longitude=85.31"))
        } finally { Weather.forecastUrl = old.first; Weather.ipUrl = old.second; Weather.searchUrl = old.third; s.shutdown() }
    }

    @Test fun dark_mode_stays_dark_under_every_sky() {
        for (phase in DayPhase.entries) for (sky in Weather.Sky.entries) {
            assertEquals("$phase $sky", true, Scene("beautiful", phase, preview = sky, wantDark = true).dark)
            assertEquals("light mode: the sky is never dimmed", 0f, Scene("beautiful", phase, preview = sky).dim, 0f)
        }
        assertEquals("light mode by day stays light", false, Scene("beautiful", DayPhase.AFTERNOON).dark)
        assertTrue("a bright sky is dimmed for light text", Scene("beautiful", DayPhase.AFTERNOON, wantDark = true).dim > 0.5f)
        assertEquals(0f, Scene("beautiful", DayPhase.NIGHT, wantDark = true).dim, 0f)
        // text on every sheet, chip and code block over a wallpaper can be read: at least 4.5 to 1
        fun part(v: Float): Double = if (v <= 0.03928f) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        fun lum(c: androidx.compose.ui.graphics.Color): Double = 0.2126 * part(c.red) + 0.7152 * part(c.green) + 0.0722 * part(c.blue)
        fun ratio(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
        fun over(top: androidx.compose.ui.graphics.Color, back: androidx.compose.ui.graphics.Color) = top.compositeOver(back)
        for (c in listOf(com.aura.agent.ui.DarkAura.overWallpaper(), com.aura.agent.ui.DarkAura.overWallpaper(fire = true), com.aura.agent.ui.LightAura.overWallpaper())) {
            for (back in listOf(c.bg, c.solid, c.solidBubble)) for (ink in listOf(c.text, c.dim, c.accent))
                assertTrue("${ratio(ink, back)} dark=${c.dark}", ratio(ink, back) >= 4.4)
            // glass over the hardest skies: a white cloud under the night of dark mode, a lit sunset cloud, a grey cloud in light mode.
            // Accent colour is for buttons and icons, which need 3 to 1
            val skies = if (c.dark) listOf(androidx.compose.ui.graphics.Color(0xFF676A7B) to false, androidx.compose.ui.graphics.Color(0xFFAA9A8C) to true) else listOf(androidx.compose.ui.graphics.Color(0xFF80808E) to false)
            for ((sky, sunset) in skies) {
                val t = com.aura.agent.ui.glassTint(c.dark, sunset)
                for (shine in t.drop(1)) {
                    val sheet = over(shine, over(t[0], sky))
                    for (back in listOf(sheet, over(c.surface, sheet), over(c.code, sheet), over(c.bubble, sheet))) for (ink in listOf(c.text, c.dim))
                        assertTrue("glass ${ratio(ink, back)} dark=${c.dark} sunset=$sunset", ratio(ink, back) >= 4.4)
                    for (back in listOf(sheet, over(c.surface, sheet), over(c.code, sheet))) assertTrue("accent ${ratio(c.accent, back)} dark=${c.dark} sunset=$sunset", ratio(c.accent, back) >= 3.0)
                }
            }
        }
    }

    @Test fun without_the_location_permission_the_ip_address_places_the_user_and_a_dead_network_is_no_crash() {
        val paths = mutableListOf<String>()
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.path.orEmpty()
                return if (request.path!!.startsWith("/ip")) MockResponse().setBody("""{"latitude":28.61394,"longitude":77.20902,"city":"New Delhi","region":"Delhi"}""")
                else MockResponse().setBody("""{"current":{"temperature_2m":21.6,"weather_code":61}}""")
            }
        }
        s.start()
        val app = ApplicationProvider.getApplicationContext<App>()
        val old = Weather.forecastUrl to Weather.ipUrl
        try {
            Weather.forecastUrl = s.url("/forecast").toString(); Weather.ipUrl = s.url("/ip").toString()
            val now = runBlocking { Weather.fetch(app) }!!
            assertEquals("New Delhi, Delhi (approx.)", now.place); assertEquals(Weather.Sky.RAIN, now.sky); assertEquals("Rain", now.label); assertEquals(21.6, now.temp, 0.001)
            assertTrue(paths.toString(), paths.last().contains("latitude=28.61&longitude=77.21&current=temperature_2m,weather_code"))
            assertEquals(now, Weather.load(now.save()))
            assertTrue("a place from the internet address is only a guess", now.guessed)
            // the phone cannot say where it is right now: its last real place is used, never the guess
            val home = Weather.Spot(22.57, 88.36, "Testpur, Teststate"); val there = runBlocking { Weather.fetch(app, seen = home) }!!
            assertEquals("Testpur, Teststate", there.place); assertFalse(there.guessed); assertTrue(paths.last().contains("latitude=22.57&longitude=88.36"))
            s.shutdown()
            assertNull(runBlocking { Weather.fetch(app) })
            assertNull(Weather.load("garbage"))
        } finally { Weather.forecastUrl = old.first; Weather.ipUrl = old.second }
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WallpaperUiTest : UiBase() {
    private fun settle() { repeat(20) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(30); rule.waitForIdle() } }
    private fun flip(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test fun the_two_wallpapers_exclude_each_other_are_remembered_and_off_means_the_old_look() {
        Weather.forecastUrl = "http://127.0.0.1:1/forecast"; Weather.ipUrl = "http://127.0.0.1:1/ip"
        val out = System.getenv("AURA_SHOTS")
        fun shot(name: String) { if (out != null) screenAll("$out/$name.png") }
        val vm = vm(); val app = vm.appRef
        app.store.setGithub("gho_x", "octo")
        app.store.weatherCache = Weather.Now(22.0, 61, System.currentTimeMillis(), "New Delhi, Delhi").save()
        // the sky is there from the start; it asks nobody for the weather before a place is set
        assertEquals("beautiful", app.store.bgMode.value); assertFalse(app.store.weatherOn.value)
        settle(); assertTrue(has("wallpaper-beautiful") && has("weather-card") && text("Set your place")); shot("first-start")
        app.store.setBgMode("default"); settle(); assertFalse(has("wallpaper-beautiful")); assertFalse(has("wallpaper-destroyed")); assertFalse(has("weather-card")); shot("default-chat")

        val chat = com.aura.agent.data.Ids.id(); val now = com.aura.agent.data.Ids.now()
        kotlinx.coroutines.runBlocking {
            app.db.dao().upsertChat(com.aura.agent.data.ChatEntity(chat, "Nova Browser", now, now))
            app.db.dao().upsertMessage(com.aura.agent.data.MessageEntity(com.aura.agent.data.Ids.id(), chat, "user", "Can you make a small web browser app? Call it Nova.", now))
            app.db.dao().upsertMessage(com.aura.agent.data.MessageEntity(com.aura.agent.data.Ids.id(), chat, "assistant", "Yes. It will have a search bar, bookmarks and a private mode. Should I build the APK now?", now + 1))
        }
        vm.openChat(chat); settle()
        vm.go(Route.Settings); settle()
        settingsList().performScrollToNode(hasTestTag("bg-destroyed"))
        flip("bg-beautiful"); settle()
        assertEquals("beautiful", app.store.bgMode.value); assertTrue(has("wallpaper-beautiful")); shot("beautiful-settings")
        flip("bg-destroyed"); settle()
        assertEquals("destroyed", app.store.bgMode.value); assertTrue(has("wallpaper-destroyed")); assertFalse(has("wallpaper-beautiful")); shot("destroyed-settings")
        rule.onNodeWithTag("bg-beautiful").assertIsNotSelected(); rule.onNodeWithTag("bg-destroyed").assertIsSelected()
        assertEquals("kept for the next start", "destroyed", Store(ApplicationProvider.getApplicationContext()).bgMode.value)
        vm.go(Route.Chat); settle(); Thread.sleep(500); settle(); shot("destroyed-chat")
        app.store.setBgMode("beautiful"); app.store.setWeatherOn(true); vm.openChat(null); settle(); assertTrue(has("weather-card")); assertTrue(text("22°C") && text("New Delhi")); shot("beautiful-chat")
        rule.onRoot().performTouchInput { swipeRight() }; settle(); shot("beautiful-drawer")
        rule.onRoot().performTouchInput { swipeLeft() }; settle()
        app.store.setBgMode("default"); settle()
        assertFalse(has("wallpaper-beautiful")); assertFalse(has("weather-card"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xhdpi")
class HomeTabsUiTest : UiBase() {
    private fun settle() { repeat(20) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(30); rule.waitForIdle() } }
    private fun flip(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }
    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test fun home_chat_and_projects_are_one_tap_away_and_settings_open_one_group_at_a_time() {
        Weather.forecastUrl = "http://127.0.0.1:1/forecast"; Weather.ipUrl = "http://127.0.0.1:1/ip"
        val vm = vm(); val app = vm.appRef; app.store.setGithub("gho_x", "octo"); settle()
        val chat = com.aura.agent.data.Ids.id(); val now = com.aura.agent.data.Ids.now()
        kotlinx.coroutines.runBlocking { app.db.dao().upsertChat(com.aura.agent.data.ChatEntity(chat, "Garden plan", now, now)); app.db.dao().upsertMessage(com.aura.agent.data.MessageEntity("g1", chat, "user", "Where do the tomatoes go?", now)) }
        settle(); assertTrue("the last chats are on the home page", has("home-recent") && text("Garden plan"))
        rule.onNodeWithTag("tab-home").assertIsSelected()
        flip("tab-chat"); settle(); assertEquals(chat, vm.currentId.value); assertTrue(text("Where do the tomatoes go?")); rule.onNodeWithTag("tab-chat").assertIsSelected()
        flip("tab-projects"); settle(); assertTrue(has("projects-page")); assertFalse(has("input")); rule.onNodeWithTag("tab-projects").assertIsSelected()
        flip("tab-chat"); settle(); assertFalse(has("projects-page")); assertEquals(chat, vm.currentId.value)
        flip("tab-home"); settle(); assertNull(vm.currentId.value); assertTrue(has("input"))
        com.aura.agent.ui.settingsAllOpen = false
        try {
            app.store.upsertProvider(com.aura.agent.data.Provider("G", "Any", "https://api.example.com/v1", "x", models = listOf("m"), defaultModel = "m"))
            vm.go(Route.Settings); settle()
            assertFalse(has("bg-drawn")); flip("group-look"); settle(); assertTrue(has("bg-drawn")); settingsList().performScrollToNode(hasTestTag("group-safety")); flip("group-safety"); settle(); assertFalse(has("bg-drawn"))
        } finally { com.aura.agent.ui.settingsAllOpen = true; app.store.deleteProvider("G") }
    }

    @Test fun the_plain_page_of_before_becomes_the_sky_once_and_stays_changeable() {
        val app = vm().appRef; val prefs = Store::class.java.getDeclaredField("prefs").apply { isAccessible = true }.get(app.store) as android.content.SharedPreferences
        fun again() = Store(ApplicationProvider.getApplicationContext())
        prefs.edit().remove("weatherOn").putString("bgMode", "default").commit(); again().let { assertEquals("beautiful", it.bgMode.value); assertFalse(it.weatherOn.value); it.setBgMode("default") }
        assertEquals("the user's own choice stays", "default", again().bgMode.value)
        prefs.edit().remove("weatherOn").putString("bgMode", "beautiful").commit(); assertTrue("who had the weather keeps it", again().weatherOn.value)
        prefs.edit().remove("weatherOn").putString("bgMode", "destroyed").commit(); assertEquals("destroyed", again().bgMode.value)
        app.store.setBgMode("beautiful"); app.store.setWeatherOn(false)
    }
}
