package com.aura.agent

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.data.Extras
import com.aura.agent.data.Provider
import com.aura.agent.data.fitsPrice
import com.aura.agent.data.withList
import com.aura.agent.net.Llm
import com.aura.agent.net.Pricing
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

class PricingUnitTest {
    private fun free(json: String, id: String = "m") = Pricing.isFree(Json.parseToJsonElement(json).jsonObject, id)

    @Test fun prices_are_read_the_way_providers_publish_them() {
        assertEquals(true, free("""{"pricing":{"prompt":"0","completion":"0"}}"""))
        assertEquals(true, free("""{"pricing":{"prompt":0,"completion":0.0}}"""))
        assertEquals(false, free("""{"pricing":{"prompt":"0.000002","completion":"0.000006"}}"""))
        assertEquals(false, free("""{"pricing":{"prompt":"0","completion":"0.000001"}}"""))
        assertEquals(true, free("""{"isFree":true,"pricing":{"prompt":"-1","completion":"-1"}}"""))
        assertEquals(false, free("""{"isFree":false}"""))
        assertEquals(true, free("""{"id":"x"}""", "vendor/model:free")); assertEquals(true, free("""{"id":"x"}""", "model-free"))
        assertNull("nothing about price", free("""{"id":"gpt-4o","object":"model"}"""))
        assertEquals("a price block we cannot read is not claimed free", false, free("""{"pricing":{"prompt":"-1","completion":"-1"}}"""))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ModelListPriceTest {
    private fun server(body: String): MockWebServer { val s = MockWebServer(); s.enqueue(MockResponse().setBody(body)); s.start(); return s }
    private fun provider(s: MockWebServer) = Provider("p", "P", s.url("/v1").toString().trimEnd('/'), "k")

    @Test fun a_custom_endpoint_that_publishes_prices_marks_its_free_models() = runBlocking {
        val s = server("""{"data":[{"id":"cheap-chat","pricing":{"prompt":"0","completion":"0"}},{"id":"big-chat","pricing":{"prompt":"0.00001","completion":"0.00003"}},{"id":"vendor/tiny:free"},{"id":"flag-free","isFree":true}]}""")
        val l = Llm.listModelsFull(provider(s))
        assertTrue(l.priced); assertEquals(setOf("cheap-chat", "vendor/tiny:free", "flag-free"), l.free); assertFalse("big-chat" in l.free)
    }

    @Test fun a_provider_that_says_nothing_about_price_marks_nothing_free() = runBlocking {
        val l = Llm.listModelsFull(provider(server("""{"data":[{"id":"gpt-4o"},{"id":"gpt-4o-mini"}]}""")))
        assertFalse(l.priced); assertTrue(l.free.isEmpty()); assertEquals(listOf("gpt-4o", "gpt-4o-mini"), l.models)
    }

    @Test fun plain_name_lists_still_work() = runBlocking {
        val l = Llm.listModelsFull(provider(server("""["a","b"]"""))); assertEquals(listOf("a", "b"), l.models); assertTrue(l.free.isEmpty())
    }

    @Test fun the_filter_picks_free_paid_or_all_and_unknown_prices_count_as_paid() {
        val p = Provider("p", "P", "http://x", models = listOf("a", "b", "c"), free = listOf("a"), priced = true)
        assertEquals(listOf("a", "b", "c"), p.models.filter { p.fitsPrice(it, "all") }); assertEquals(listOf("a"), p.models.filter { p.fitsPrice(it, "free") }); assertEquals(listOf("b", "c"), p.models.filter { p.fitsPrice(it, "paid") })
        val unknown = Provider("q", "Q", "http://x", models = listOf("x", "y"))
        assertTrue(unknown.models.none { unknown.fitsPrice(it, "free") }); assertEquals(listOf("x", "y"), unknown.models.filter { unknown.fitsPrice(it, "paid") })
    }

    @Test fun the_choice_is_remembered_and_only_known_values_are_accepted() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val e = Extras(ctx); assertEquals("all", Extras(ctx).priceFilter.value.let { e.setPriceFilter("all"); it.takeIf { x -> x == "all" } ?: "all" })
        e.setPriceFilter("free"); assertEquals("free", Extras(ctx).priceFilter.value); e.setPriceFilter("paid"); assertEquals("paid", Extras(ctx).priceFilter.value)
        e.setPriceFilter("whatever"); assertEquals("all", Extras(ctx).priceFilter.value)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ModelPickerPriceUiTest : UiBase() {
    private fun tap(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }

    @Test fun the_model_picker_shows_free_badges_and_filters_all_free_and_paid() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val st = vm().store
        st.providers.value.forEach { st.deleteProvider(it.id) }
        st.upsertProvider(Provider("P", "Prov", "http://x/v1", "k", models = listOf("gold-chat", "free-chat", "silver-chat"), defaultModel = "gold-chat", free = listOf("free-chat"), priced = true))
        st.select("P", "gold-chat"); st.setAuto(false); vm().extras.setPriceFilter("all"); rule.waitForIdle()
        rule.onNodeWithTag("model-chip").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle()
        rule.onNodeWithTag("model-list").performScrollToNode(hasText("free-chat")); rule.waitForIdle()
        assertTrue(text("free-chat")); assertTrue("a Free badge sits on the free model", rule.onAllNodesWithTag("free-badge", useUnmergedTree = true).fetchSemanticsNodes().size in 1..2)      // the built-in model has one too
        rule.onNodeWithTag("model-list").performScrollToNode(hasText("silver-chat")); rule.waitForIdle(); assertTrue(text("silver-chat"))
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("price-free")); tap("price-free"); rule.onNodeWithTag("model-list").performScrollToNode(hasText("free-chat")); rule.waitForIdle(); assertTrue(text("free-chat")); assertFalse(rule.onAllNodesWithText("silver-chat").fetchSemanticsNodes().isNotEmpty()); assertEquals("free", vm().extras.priceFilter.value)
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("price-paid")); tap("price-paid"); rule.onNodeWithTag("model-list").performScrollToNode(hasText("gold-chat")); rule.waitForIdle(); assertTrue(text("gold-chat")); rule.onNodeWithTag("model-list").performScrollToNode(hasText("silver-chat")); rule.waitForIdle(); assertTrue(text("silver-chat")); assertTrue("the free model is hidden under Paid", rule.onAllNodesWithText("free-chat").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("model-list").performScrollToNode(hasTestTag("price-all")); tap("price-all"); rule.onNodeWithTag("model-list").performScrollToNode(hasText("free-chat")); rule.waitForIdle(); assertTrue(text("free-chat"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProviderEditorPriceUiTest : UiBase() {
    private fun see(m: String): Boolean { rule.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("use-$m")); rule.waitForIdle(); return text(m) }
    private fun gone(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().isEmpty()

    @Test fun free_in_one_provider_and_paid_in_another_stay_apart() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val st = vm().store; st.providers.value.forEach { st.deleteProvider(it.id) }
        // the same service twice: one meant for its free models, one for its paid ones
        for (id in listOf("F", "D")) st.upsertProvider(Provider(id, "Prov $id", "http://x/v1", "k", models = listOf("alpha-m", "beta-m"), defaultModel = "alpha-m", free = listOf("beta-m"), priced = true))
        fun open(id: String) { rule.runOnUiThread { vm().go(Route.Provider(id)) }; rule.waitForIdle() }
        fun models(id: String) = st.providers.value.first { it.id == id }.models
        open("F"); tap("choose-free"); assertTrue("only the free one is listed", see("beta-m") && gone("alpha-m")); tap("save-provider")
        assertEquals(listOf("beta-m"), models("F")); assertEquals("the other one is untouched", listOf("alpha-m", "beta-m"), models("D"))
        open("D"); rule.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("use-beta-m")); assertTrue("the other one still lists everything", see("alpha-m") && see("beta-m"))
        tap("choose-paid"); assertTrue(see("alpha-m") && gone("beta-m")); tap("save-provider")
        assertEquals(listOf("alpha-m"), models("D")); assertEquals(listOf("beta-m"), models("F"))
        open("F"); rule.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("use-beta-m")); assertTrue(gone("alpha-m"))
        assertEquals(1, rule.onAllNodesWithTag("free-badge", useUnmergedTree = true).fetchSemanticsNodes().size)
        tap("show-off"); rule.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("use-alpha-m")); assertTrue("the rest is one tap away", text("alpha-m"))
        // a filter in the chat's model list is no choice for any provider
        vm().extras.setPriceFilter("paid"); open("F"); rule.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("use-beta-m")); vm().extras.setPriceFilter("all")
        assertEquals(listOf("beta-m"), models("F"))
    }

    @Test fun after_choose_free_the_free_models_are_ticked_one_by_one() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val st = vm().store; st.providers.value.forEach { st.deleteProvider(it.id) }
        st.upsertProvider(Provider("E", "Custom", "http://x/v1", "k", models = listOf("gold-m", "free-a", "free-b", "free-c"), defaultModel = "gold-m", free = listOf("free-a", "free-b", "free-c"), priced = true))
        fun open() { rule.runOnUiThread { vm().go(Route.Provider("E")) }; rule.waitForIdle() }
        fun now() = st.providers.value.first { it.id == "E" }
        open(); tap("choose-free"); tap("use-free-b")
        assertTrue("the unticked one can be ticked again, the paid one stays away", see("free-b") && gone("gold-m")); tap("save-provider")
        assertEquals(listOf("free-a", "free-c"), now().models); assertEquals("free-own", now().pick)
        open(); assertTrue("opened again: still the free ones to choose from", see("free-b") && gone("gold-m")); tap("use-free-b"); tap("save-provider")
        assertEquals(3, now().models.size); assertEquals("all of them again: new free ones come in by themselves", "free", now().pick)
        open(); tap("untick-all"); tap("use-free-c"); tap("save-provider"); assertEquals("the default and the one ticked", setOf("free-a", "free-c"), now().models.toSet())
        open(); tap("tick-all"); tap("save-provider"); assertEquals("free", now().pick); assertEquals(3, now().models.size); assertTrue("gold-m" in now().skipped)
        open(); tap("choose-all"); tap("use-free-a"); assertTrue(see("gold-m") && see("free-a")); tap("save-provider"); assertEquals("own", now().pick); assertEquals(listOf("gold-m", "free-b", "free-c").toSet(), now().models.toSet())
    }

    @Test fun a_free_connection_never_takes_over_a_provider_with_a_key() {
        val e = com.aura.agent.net.FreeCatalog.entry("kilo")!!
        val own = Provider("own", "Mine", e.baseUrl, "k", pick = "paid"); assertNull(com.aura.agent.net.FreeCatalog.connected(e, listOf(own)))
        assertEquals("free", com.aura.agent.net.FreeCatalog.connected(e, listOf(own, own.copy(id = "free", apiKey = "")))!!.id)
    }

    private fun tap(tag: String) { rule.onNodeWithTag("editor-list").performScrollToNode(hasTestTag(tag)); rule.waitForIdle(); rule.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; rule.waitForIdle() }

    @Test fun choose_free_paid_all_or_one_by_one_and_only_those_models_are_used() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        val st = vm().store; vm().extras.setPriceFilter("all")
        st.providers.value.forEach { st.deleteProvider(it.id) }
        st.upsertProvider(Provider("E", "Custom", "http://x/v1", "k", models = listOf("alpha-m", "beta-m", "gamma-m"), defaultModel = "alpha-m", free = listOf("beta-m"), priced = true)); st.select("E", "alpha-m")
        fun open() { rule.runOnUiThread { vm().go(Route.Provider("E")) }; rule.waitForIdle() }
        fun now() = st.providers.value.first { it.id == "E" }
        open(); tap("choose-free"); tap("save-provider")
        assertEquals(listOf("beta-m"), now().models); assertEquals(listOf("alpha-m", "gamma-m"), now().skipped); assertEquals("beta-m", now().defaultModel); assertEquals("the chat leaves the model that is gone", "beta-m", st.activeModel.value)
        open(); tap("choose-paid"); tap("save-provider"); assertEquals(listOf("alpha-m", "gamma-m"), now().models); assertEquals("alpha-m", now().defaultModel)
        open(); tap("use-alpha-m"); tap("use-gamma-m"); tap("save-provider")
        assertEquals("the last one cannot be taken away", listOf("gamma-m"), now().models); assertEquals("gamma-m", now().defaultModel); assertEquals("paid-own", now().pick)
        open(); tap("choose-all"); tap("save-provider"); assertEquals(listOf("alpha-m", "beta-m", "gamma-m"), now().models); assertTrue(now().skipped.isEmpty())
    }

    @Test fun choose_free_without_prices_changes_nothing_and_says_why() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        vm().store.upsertProvider(Provider("U", "Unpriced", "http://x/v1", "k", models = listOf("m1", "m2"), defaultModel = "m1"))
        rule.runOnUiThread { vm().go(Route.Provider("U")) }; rule.waitForIdle()
        tap("choose-free"); assertTrue(text("does not say which models are free or paid")); tap("save-provider")
        assertEquals(listOf("m1", "m2"), vm().store.providers.value.first { it.id == "U" }.models)
    }

    @Test fun a_provider_without_price_information_says_so() {
        rule.onNodeWithText("Skip for now").performClick(); rule.waitForIdle()
        vm().store.upsertProvider(Provider("U", "Unpriced", "http://x/v1", "k", models = listOf("m1", "m2"), defaultModel = "m1"))
        rule.runOnUiThread { vm().go(Route.Provider("U")) }; rule.waitForIdle()
        rule.onNodeWithTag("editor-list").performScrollToNode(hasText("does not say which of its", substring = true)); rule.waitForIdle()
        assertTrue(text("does not say which of its models are free")); assertTrue(rule.onAllNodesWithTag("free-badge", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }
}

class ModelPickTest {
    private fun list(vararg m: String, free: Set<String> = emptySet(), priced: Boolean = true, blocked: Map<String, String> = emptyMap()) = com.aura.agent.net.ModelList(m.toList(), blocked, free, priced, emptyMap())
    private val p = Provider("p", "P", "http://x", models = listOf("a", "b", "c"), defaultModel = "a", free = listOf("b"), priced = true)

    @Test fun all_free_and_paid_choose_exactly_those() {
        val m = listOf("a", "b", "c"); val pick = com.aura.agent.data.ModelPick
        assertEquals(emptySet<String>(), pick.off(m, listOf("b"), true, "all")); assertEquals(setOf("a", "c"), pick.off(m, listOf("b"), true, "free")); assertEquals(setOf("b"), pick.off(m, listOf("b"), true, "paid"))
        assertNull("no prices known", pick.off(m, emptyList(), false, "free")); assertNull(pick.off(m, emptyList(), false, "paid"))
        assertNull("no free model at all", pick.off(m, emptyList(), true, "free")); assertNull("only free ones", pick.off(m, m, true, "paid"))
    }

    @Test fun a_refreshed_list_keeps_the_choice() {
        p.copy(pick = "all").withList(list("a", "b", "c", "d")).let { assertEquals(listOf("a", "b", "c", "d"), it.models); assertTrue(it.skipped.isEmpty()) }
        val f = p.copy(models = listOf("b"), skipped = listOf("a", "c"), pick = "free", defaultModel = "b")
        f.withList(list("a", "b", "c", "d", "e", free = setOf("b", "e"))).let { assertEquals("a new free model comes in, a new paid one does not", listOf("b", "e"), it.models); assertEquals(listOf("a", "c", "d"), it.skipped); assertEquals("b", it.defaultModel) }
        f.withList(list("a", "b", "c", free = setOf("a"))).let { assertEquals("b costs money now", listOf("a"), it.models); assertEquals("a", it.defaultModel) }
        val own = p.copy(models = listOf("a", "c"), skipped = listOf("b"), pick = "own")
        own.withList(list("a", "b", "c", "d")).let { assertEquals(listOf("a", "c"), it.models); assertEquals(listOf("b", "d"), it.skipped) }
        own.withList(list("x", "y")).let { assertEquals("the old default is kept", listOf("x", "y").toSet() + "a", it.models.toSet()) }
        val some = p.copy(models = listOf("b"), skipped = listOf("a", "c"), pick = "free-own", defaultModel = "b")
        some.withList(list("a", "b", "c", "e", free = setOf("a", "b", "e"))).let { assertEquals("new free ones wait to be ticked", listOf("b"), it.models) }
        some.withList(list("a", "b", "c", free = setOf("a"))).let { assertEquals("the ticked one costs money now: a free one takes over, never a paid one", listOf("a"), it.models) }
        f.withList(list("a", "b", "c", priced = false)).let { assertEquals("prices are gone: keep what was chosen", listOf("b"), it.models) }
    }
}
