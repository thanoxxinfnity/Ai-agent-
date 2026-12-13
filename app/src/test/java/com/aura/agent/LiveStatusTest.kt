package com.aura.agent

import com.aura.agent.agent.LiveStatus
import org.junit.Assert.*
import org.junit.Test

/** The live thinking line: a short phrase of what the AI is doing, from its own reasoning, never the user's words read back. */
class LiveStatusTest {
    @Test fun what_the_model_says_it_will_do_becomes_a_short_doing_phrase() {
        assertEquals("Finding the anime antagonist known as the king of curses",
            LiveStatus.headline("Okay, so the user is asking who the king of curses is. Let me find the anime antagonist known as the king of curses. I"))
        assertEquals("Searching the web for Jujutsu Kaisen villains", LiveStatus.headline("I'm searching the web for Jujutsu Kaisen villains. Then"))
        assertEquals("Planning the file layout", LiveStatus.headline("First, I'll plan the file layout. "))
        assertEquals("Running the tests again", LiveStatus.headline("Now I need to run the tests again."))
        assertEquals("Writing the summary", LiveStatus.headline("Let me write the summary."))
        assertEquals("Verifying the result", LiveStatus.headline("I should verify the result."))
    }

    @Test fun a_bold_step_title_wins_and_plain_facts_stay_as_they_are() {
        assertEquals("Identifying the King of Curses", LiveStatus.headline("**Identifying the King of Curses**\nThe user wants to know about Sukuna."))
        assertEquals("Sukuna is described as the King of Curses in Jujutsu Kaisen", LiveStatus.headline("Sukuna is described as the King of Curses in Jujutsu Kaisen. "))
        assertEquals("", LiveStatus.headline("Good."))
    }

    @Test fun the_users_request_is_never_read_back_word_for_word() {
        assertEquals("Understanding the request", LiveStatus.headline("The user wants me to fix the build."))
        assertEquals("Working out who the king of curses is", LiveStatus.headline("The user is asking who the king of curses is."))
        assertEquals("an older sandbox's line is shown as plain Thinking", "Thinking", LiveStatus.fromServer("Thinking about Who is the king of all cursess..."))
        assertEquals("Checking the logs", LiveStatus.fromServer("Let me check the logs"))
        assertEquals("tool lines from the server stay as they are", "Running npm test", LiveStatus.fromServer("Running npm test"))
        assertEquals("Next check in 5 min: build", LiveStatus.fromServer("Next check in 5 min: build"))
    }

    @Test fun verbs_take_their_ing_form() {
        assertEquals(listOf("finding", "writing", "planning", "verifying", "dying", "seeing", "debugging", "making", "checking"),
            listOf("find", "write", "plan", "verify", "die", "see", "debug", "make", "check").map(LiveStatus::ing))
    }
}
