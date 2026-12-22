package com.aura.agent

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aura.agent.agent.PhoneStorage
import com.aura.agent.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PhoneStorageTest {
    private val app = ApplicationProvider.getApplicationContext<App>()
    private fun file(path: String, ageDays: Int = 10, base: File = app.filesDir) = File(base, path).also {
        it.parentFile!!.mkdirs(); it.writeBytes(ByteArray(1000)); it.setLastModified(System.currentTimeMillis() - ageDays * 86_400_000L)
    }
    private fun message(chat: String, f: File) = runBlocking {
        app.db.dao().upsertChat(ChatEntity(chat, chat, 1, 1))
        app.db.dao().upsertMessage(MessageEntity(Ids.id(), chat, "user", "x", 1, attachments = Attachments.toJson(listOf(Attachment(f.name, "text/plain", f.length(), f.absolutePath, "text")))))
    }

    @Test fun cleaning_keeps_what_a_chat_shows_and_drops_temporary_and_forgotten_files() {
        val shown = file("generated/app.apk"); message("a", shown)
        val forgotten = file("attachments/ab/old.txt"); val justPicked = file("attachments/cd/new.txt", ageDays = 0)
        val temp = file("x.tmp", base = app.cacheDir); val preview = file("generated/remote/p.bin")
        val project = file("workspace/notes.txt")
        val freed = runBlocking { PhoneStorage.clean(app) }
        assertEquals(3000, freed)
        assertTrue(shown.exists()); assertTrue(justPicked.exists()); assertTrue("the user's workspace is never touched", project.exists())
        assertFalse(forgotten.exists()); assertFalse(temp.exists()); assertFalse(preview.exists())
    }

    @Test fun deleting_a_chat_deletes_its_files_but_not_one_another_chat_shows() {
        val own = file("generated/own.zip"); val shared = file("generated/shared.zip")
        message("gone", own); message("gone", shared); message("kept", shared)
        val json = runBlocking { app.db.dao().attachmentJsonOf("gone") }
        runBlocking { app.db.dao().deleteMessages("gone"); app.db.dao().deleteChat("gone"); PhoneStorage.forget(app, json) }
        assertFalse(own.exists()); assertTrue(shared.exists())
    }
}
