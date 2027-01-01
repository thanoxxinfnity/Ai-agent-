package com.aura.agent.agent

import com.aura.agent.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Keeps Zauric small on the phone. Temporary files are cleared by themselves; files in chats are never touched while a chat still
 * shows them, and go when the last chat that shows them is deleted.
 */
object PhoneStorage {
    data class Usage(val app: Long, val chatFiles: Long, val temporary: Long, val chats: Long) {
        val total: Long get() = app + chatFiles + temporary + chats
    }

    /** a file nobody has sent yet (still in the message box, or waiting in the queue) is left alone for this long */
    const val ORPHAN_AGE_MS = 3L * 24 * 3600_000L
    private const val TEMP_AGE_MS = 24L * 3600_000L

    /** folders whose files belong to a chat message */
    private fun chatDirs(app: App) = listOf("generated", "attachments", "downloads", "cloud_out").map { File(app.filesDir, it) }
    /** folders that only ever hold passing copies */
    private fun tempDirs(app: App) = listOf(app.cacheDir, File(app.filesDir, "generated/remote"), File(app.filesDir, "generated/browse"))

    private fun size(f: File): Long = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun usage(app: App): Usage {
        val temp = tempDirs(app)
        val inTemp = temp.sumOf { size(it) }
        val inChats = chatDirs(app).sumOf { size(it) } - temp.drop(1).sumOf { size(it) }
        return Usage(
            app = File(app.applicationInfo.sourceDir.orEmpty()).length(),
            chatFiles = inChats.coerceAtLeast(0), temporary = inTemp,
            chats = app.databaseList().sumOf { app.getDatabasePath(it).length() },
        )
    }

    private suspend fun referenced(app: App): String = app.db.dao().allAttachmentJson().joinToString("\n")

    private fun removeEmptyDirs(root: File) = root.walkBottomUp().filter { it.isDirectory && it != root && it.list().isNullOrEmpty() }.forEach { it.delete() }

    /**
     * Deletes temporary files older than [tempAge] and chat files older than [orphanAge] that no message shows any more.
     * Returns the bytes freed.
     */
    suspend fun clean(app: App, tempAge: Long = TEMP_AGE_MS, orphanAge: Long = ORPHAN_AGE_MS): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        var freed = 0L
        fun drop(f: File) { val n = f.length(); if (f.delete()) freed += n }
        val temp = tempDirs(app)
        temp.forEach { root ->
            root.walkTopDown().filter { it.isFile && now - it.lastModified() >= tempAge }.toList().forEach(::drop)
            removeEmptyDirs(root)
        }
        val used = referenced(app)
        chatDirs(app).forEach { root ->
            root.walkTopDown().filter { it.isFile && now - it.lastModified() >= orphanAge && !used.contains(it.absolutePath) && temp.none { t -> it.startsWith(t) } }
                .toList().forEach(::drop)
            removeEmptyDirs(root)
        }
        freed
    }

    /** the files of a chat that is being deleted: call after its messages are gone; files another chat still shows stay */
    suspend fun forget(app: App, attachmentJson: List<String>) = withContext(Dispatchers.IO) {
        val used = referenced(app)
        val roots = chatDirs(app).map { it.canonicalPath + File.separator }
        attachmentJson.flatMap { com.aura.agent.data.Attachments.parse(it) }.map { a -> File(a.path) }
            .filter { f -> f.isFile && roots.any { f.canonicalPath.startsWith(it) } && !used.contains(f.absolutePath) }
            .forEach { f -> f.delete(); f.parentFile?.takeIf { p -> p.list().isNullOrEmpty() && roots.none { r -> r == p.canonicalPath + File.separator } }?.delete() }
    }
}
