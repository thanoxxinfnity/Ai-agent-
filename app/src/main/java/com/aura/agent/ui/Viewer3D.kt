package com.aura.agent.ui

import android.content.res.AssetManager
import android.net.Uri
import java.io.File
import java.io.InputStream

/**
 * Serves the 3D viewer (assets/viewer3d: three.js, bundled in the app) and one model file to the WebView that shows it, at a made-up
 * https address so the page runs as a normal site would. Only the viewer's own files and the files in the model's folder (a glTF's
 * buffers and textures, an OBJ's materials) are served; everything else, the internet included, is refused.
 */
object Viewer3D {
    const val HOST = "appassets.androidplatform.net"
    /** a model bigger than this is not loaded into the phone's browser memory */
    const val MAX_BYTES = 200L * 1024 * 1024

    class Reply(val mime: String, val status: Int, val body: InputStream?) {
        val reason get() = when (status) { 200 -> "OK"; 403 -> "Forbidden"; else -> "Not Found" }
    }

    /** [name] is the file's own name (the copy on the phone may be named differently); its extension picks the loader */
    fun url(model: File, bg: Int, fg: Int, name: String = model.name): String {
        fun hex(c: Int) = String.format("%06x", c and 0xffffff)
        val ext = name.lowercase().substringAfterLast('.', "")
        return "https://$HOST/assets/viewer3d/index.html?model=" + Uri.encode("/model/" + model.name) + "&ext=" + Uri.encode(ext) + "&bg=" + hex(bg) + "&fg=" + hex(fg)
    }

    private val types = mapOf("html" to "text/html", "js" to "text/javascript", "wasm" to "application/wasm", "json" to "application/json",
        "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp", "ktx2" to "image/ktx2", "txt" to "text/plain")

    private fun mime(name: String) = types[name.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"

    fun respond(assets: AssetManager, model: File, url: Uri): Reply {
        if (url.scheme != "https" || url.host != HOST) return Reply("text/plain", 403, null)
        val path = url.path.orEmpty()
        return when {
            path.startsWith("/assets/viewer3d/") -> {
                val rel = path.removePrefix("/assets/")
                if (rel.split('/').any { it == ".." || it.isEmpty() }) return Reply("text/plain", 404, null)
                runCatching { Reply(mime(rel), 200, assets.open(rel)) }.getOrElse { Reply("text/plain", 404, null) }
            }
            path.startsWith("/model/") -> {
                val dir = model.absoluteFile.parentFile?.canonicalFile ?: return Reply("text/plain", 404, null)
                val f = File(dir, path.removePrefix("/model/")).canonicalFile
                // only the model's own folder: a glTF that names "../" files gets nothing
                if (!f.path.startsWith(dir.path + File.separator) || !f.isFile) return Reply("text/plain", 404, null)
                Reply(mime(f.name), 200, f.inputStream())
            }
            else -> Reply("text/plain", 404, null)
        }
    }
}
