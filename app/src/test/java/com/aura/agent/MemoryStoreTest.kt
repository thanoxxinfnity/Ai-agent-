package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.*
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MemoryStoreTest {
    private lateinit var store: MemoryStore
    @Before fun open() { store = MemoryStore(ApplicationProvider.getApplicationContext(), name = null) }   // in memory
    @After fun close() { store.close() }

    @Test fun the_best_matches_for_the_words_of_a_message_come_first_in_english_and_hindi() {
        store.upsert("city", "fact", "city: lives in Pune, India")
        store.upsert("theme", "preference", "theme: prefers dark mode in every app")
        store.upsert("hindi", "fact", "bhasha: उपयोगकर्ता हिंदी में बात करना पसंद करता है")
        store.upsert("pet", "fact", "pet: has a dog named Bruno")
        assertEquals("city", store.search("which city does the user live in, pune?").first().key)
        assertEquals("theme", store.search("can you make the app dark mode").first().key)
        assertEquals("hindi", store.search("हिंदी").first().key)
        assertTrue("nothing matches: nothing is sent", store.search("quantum chromodynamics lattice").isEmpty())
        assertTrue("a sentence of only common words finds nothing", store.search("what is the and").isEmpty())
        assertEquals(1, store.search("dog bruno", limit = 5).size)
    }

    @Test fun updates_replace_deletes_remove_and_weird_text_cannot_break_the_query() {
        store.upsert("k", "fact", "colour: red")
        store.upsert("k", "fact", "colour: blue")
        assertEquals(1, store.count()); assertTrue(store.search("blue").isNotEmpty()); assertTrue(store.search("red").isEmpty())
        store.delete("k"); assertEquals(0, store.count()); assertTrue(store.search("blue").isEmpty())
        store.upsert("q", "fact", "he said \"hello\" (really) AND or NOT near*")
        assertEquals("q", store.search("\"hello\" (really) AND OR NOT near* ' -- ; DROP TABLE facts").first().key)   // quotes, operators and SQL are plain words
        assertEquals(1, store.count())
    }

    @Test fun explicit_memories_are_synced_and_old_session_notes_are_trimmed() {
        val now = System.currentTimeMillis()
        store.syncMemories(listOf(MemoryEntity("a_key", "alpha value", "fact", now), MemoryEntity("b_key", "beta value", "preference", now)))
        assertEquals(2, store.count())
        store.syncMemories(listOf(MemoryEntity("a_key", "alpha value changed", "fact", now + 5)))   // b_key forgotten, a_key changed
        assertEquals(1, store.count()); assertTrue(store.search("changed").isNotEmpty()); assertTrue(store.search("beta").isEmpty())
        repeat(8) { i -> store.upsert("ep:p:$i", MemoryStore.EPISODE, "session $i built a thing number $i", now + i) }
        store.trimKind(MemoryStore.EPISODE, 3)
        assertEquals(3, store.search("session thing", limit = 10, kinds = listOf(MemoryStore.EPISODE)).size)
        assertEquals("explicit memories were not touched by the trim", 1, store.search("alpha", limit = 10, kinds = listOf("fact")).size)
        println("FTS5 available in this test run: " + store.ftsAvailable)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RelevantMemoryPromptTest {
    @Test fun only_what_matches_the_message_reaches_the_prompt_and_the_rest_is_counted() {
        val m = Mock().start(); val app = Env.setup(m)
        runBlocking {
            val dao = app.db.dao(); dao.memoriesOnce().forEach { dao.deleteMemory(it.key) }
            dao.upsertMemory(MemoryEntity("city", "Lives in Pune", "fact", Ids.now()))
            dao.upsertMemory(MemoryEntity("ui_theme", "Likes dark mode", "preference", Ids.now()))
            repeat(20) { i -> dao.upsertMemory(MemoryEntity("noise_$i", "boring unrelated detail number $i about gardening", "note", Ids.now() - 86_400_000L - i)) }
        }
        app.memoryStore.syncMemories(runBlocking { app.db.dao().memoriesOnce() })
        m.script += m.text("ok")
        Env.run(app, "what is the weather in Pune like?")
        val sys = m.mainRequests.first { it.contains("\"messages\"") }
        println("DBGSYS " + sys.substringAfter("Saved memory", "NO-MEMORY-BLOCK").take(700))
        assertTrue(sys, sys.contains("Lives in Pune"))
        assertTrue("a preference is always included", sys.contains("Likes dark mode"))
        assertFalse("unrelated older notes stay out of the prompt", sys.contains("number 7 about gardening") || sys.contains("number 15 about gardening"))
        assertTrue("the rest is counted and can be searched", sys.contains("more saved memories") && sys.contains("search_memory"))
        runBlocking { val dao = app.db.dao(); dao.memoriesOnce().forEach { dao.deleteMemory(it.key) } }
        app.memoryStore.syncMemories(emptyList())
    }

    @Test fun a_finished_session_becomes_a_searchable_note_for_later_chats() {
        val m = Mock().start(); val app = Env.setup(m)
        app.memoryStore.trimKind(MemoryStore.EPISODE, 0)
        m.script += m.text("I built the invoice parser.")
        Env.run(app, "please build an invoice parser for me", repo = "octo/r")
        assertTrue(app.memoryStore.search("invoice parser", kinds = listOf(MemoryStore.EPISODE)).any { it.text.contains("invoice parser") })
        app.memoryStore.trimKind(MemoryStore.EPISODE, 0)
    }
}
