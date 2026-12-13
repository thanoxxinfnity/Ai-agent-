package com.aura.agent

import com.aura.agent.ui.Typewriter
import org.junit.Assert.*
import org.junit.Test

/** The typing effect's pace: a person's speed for a little text, faster with a long backlog, and a letter is never cut in two. */
class TypewriterTest {
    @Test fun the_pace_follows_what_is_left_and_never_splits_a_letter() {
        assertEquals(45.0, Typewriter.speed(0), 0.01)
        assertTrue(Typewriter.speed(100) > Typewriter.speed(10))
        assertEquals(900.0, Typewriter.speed(100_000), 0.01)
        val s = "ab\uD83D\uDE00cd"   // an emoji is two chars
        assertEquals(4, Typewriter.safeCut(s, 3))
        assertEquals(2, Typewriter.safeCut(s, 2))
        assertEquals(s.length, Typewriter.safeCut(s, 99))
    }
}
