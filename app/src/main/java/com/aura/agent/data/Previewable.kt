package com.aura.agent.data

/** Which files the app can show itself, and how. */
object Previewable {
    const val MAX_TEXT = 150_000
    private val markdown = setOf("md", "markdown")
    private val textLike = setOf(
        "txt", "json", "xml", "csv", "tsv", "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "css", "scss", "sass", "less", "yml", "yaml", "toml", "ini", "cfg",
        "sh", "bat", "gradle", "properties", "sql", "c", "h", "cpp", "hpp", "cc", "cs", "go", "rs", "swift", "rb", "php", "dart", "lua", "r", "log", "env", "gitignore",
        "dockerfile", "vue", "svelte", "tf", "gitattributes", "editorconfig", "conf", "rst", "tex", "diff", "patch", "lock", "mk", "cmake",
        // game and 3D work: Godot scenes, resources and scripts, shaders, materials
        "gd", "gdshader", "gdshaderinc", "tscn", "tres", "godot", "import", "cs", "glsl", "vert", "frag", "hlsl", "shader", "wgsl", "mtl",
        // more code and data
        "m", "mm", "scala", "pl", "pm", "ps1", "psm1", "zsh", "fish", "nix", "proto", "graphql", "gql", "jsonc", "json5", "jsonl", "ndjson", "geojson",
        "ipynb", "plist", "xaml", "csproj", "sln", "vcxproj", "pro", "asm", "s", "zig", "nim", "ex", "exs", "erl", "hs", "clj", "elm", "jl", "f90",
        "srt", "vtt", "ass", "sub", "bib", "org", "adoc", "textile", "rtf", "htaccess", "npmrc", "prettierrc", "eslintrc", "babelrc", "nvmrc", "pem", "pub",
    )
    private val raster = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico")
    /** pictures Android itself decodes from 9 (HEIF) and 12 (AVIF) on */
    private val heif = setOf("heic", "heif")
    private val video = setOf("mp4", "webm", "3gp", "mkv", "m4v", "mov")
    private val audio = setOf("mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr", "mid", "midi", "weba", "3ga")
    /** 3D models the viewer (three.js in the app) opens */
    val models = setOf("glb", "gltf", "vrm", "obj", "stl", "fbx", "ply", "dae", "kmz", "3mf", "amf", "3ds", "usdz", "wrl", "vrml", "vox", "pcd", "xyz", "vtk", "vtp", "gcode")
    private val archives = setOf("zip", "jar", "aab", "apks", "xapk", "tar", "tgz", "war", "ear", "cbz", "epub")
    private val documents = setOf("docx", "pptx", "xlsx", "odt", "odp", "ods")
    private val fonts = setOf("ttf", "otf")

    private fun extOf(name: String): String {
        val n = name.lowercase()
        if (n.endsWith(".tar.gz")) return "tgz"
        return n.substringAfterLast('.', "")
    }

    /**
     * How the app shows the file: "image", "pdf", "video", "audio", "markdown", "text", "html", "svg", "model" (3D), "archive"
     * (what is inside), "apk" (the app and what is inside), "document" (the text of an office file) or "font"; null = it cannot.
     */
    fun kind(name: String, mime: String, sample: ByteArray = ByteArray(0), sdk: Int = android.os.Build.VERSION.SDK_INT): String? {
        val ext = extOf(name)
        val base = name.lowercase()
        return when {
            // .ts is TypeScript far more often than a video stream: the bytes decide
            ext == "ts" -> if (sample.isEmpty() || looksText(sample)) "text" else "video"
            ext in models || mime.startsWith("model/") -> "model"
            ext == "svg" || mime == "image/svg+xml" -> "svg"
            ext in heif || mime == "image/heic" || mime == "image/heif" -> if (sdk >= 28) "image" else null
            ext == "avif" || mime == "image/avif" -> if (sdk >= 31) "image" else null
            mime.startsWith("image/") || ext in raster -> "image"
            mime == "application/pdf" || ext == "pdf" -> "pdf"
            mime.startsWith("video/") || ext in video -> "video"
            mime.startsWith("audio/") || ext in audio -> "audio"
            ext in markdown || mime == "text/markdown" -> "markdown"
            ext == "html" || ext == "htm" || ext == "xhtml" || mime == "text/html" -> "html"
            ext == "apk" -> "apk"
            ext in archives -> "archive"
            ext in documents -> "document"
            ext in fonts || mime.startsWith("font/") -> "font"
            ext in textLike || mime.startsWith("text/") || mime == "application/json" || mime == "application/xml" || mime == "application/javascript" ||
                base in setOf("dockerfile", "makefile", "readme", "license", "procfile", "gemfile", "cmakelists.txt", "podfile", "brewfile", "vagrantfile") -> "text"
            ext in setOf("gz", "7z", "rar", "xz", "bz2", "zst", "so", "bin", "exe", "dll", "dmg", "iso", "img", "blend", "psd", "ai", "sketch", "fig") -> null
            // anything else that reads as text (a config file with an unusual name) is shown as text
            sample.isNotEmpty() && looksText(sample) -> "text"
            else -> null
        }
    }

    /** text and Markdown files are edited in place; an HTML page and an SVG picture too (as their code) */
    fun editable(kind: String?) = kind == "text" || kind == "markdown" || kind == "html" || kind == "svg"

    /** The kind of file in a few words, for the preview's header and for a file that cannot be shown. */
    fun label(name: String, mime: String = ""): String {
        val ext = extOf(name)
        val up = ext.uppercase()
        return when (ext) {
            "glb", "gltf" -> "3D model (glTF)"
            "vrm" -> "3D avatar (VRM)"
            "obj", "stl", "fbx", "ply", "dae", "3mf", "amf", "3ds", "usdz", "kmz", "vox", "vtk", "vtp" -> "3D model ($up)"
            "wrl", "vrml" -> "3D model (VRML)"
            "pcd", "xyz" -> "Point cloud ($up)"
            "gcode" -> "3D printer toolpath (G-code)"
            "blend" -> "Blender file"
            "max" -> "3ds Max file"
            "ma", "mb" -> "Maya file"
            "c4d" -> "Cinema 4D file"
            "skp" -> "SketchUp file"
            "unitypackage" -> "Unity package"
            "uasset", "umap" -> "Unreal asset"
            "pck" -> "Godot game data"
            "apk" -> "Android app (APK)"
            "aab" -> "Android app bundle (AAB)"
            "apks", "xapk" -> "Android app set ($up)"
            "zip", "jar", "war", "ear" -> "$up archive"
            "tgz" -> "TAR.GZ archive"
            "tar" -> "TAR archive"
            "gz" -> "GZIP file"
            "7z" -> "7-Zip archive"
            "rar" -> "RAR archive"
            "xz", "bz2", "zst" -> "Compressed file ($up)"
            "epub" -> "E-book (EPUB)"
            "cbz" -> "Comic book (CBZ)"
            "docx", "doc", "odt" -> "Word document ($up)"
            "xlsx", "xls", "ods" -> "Spreadsheet ($up)"
            "pptx", "ppt", "odp" -> "Presentation ($up)"
            "ttf", "otf", "woff", "woff2" -> "Font ($up)"
            "psd" -> "Photoshop file"
            "ai" -> "Illustrator file"
            "sketch", "fig" -> "Design file ($up)"
            "exe", "msi" -> "Windows program"
            "dll" -> "Windows library (DLL)"
            "so" -> "Native library (SO)"
            "dmg" -> "macOS disk image"
            "iso", "img" -> "Disk image ($up)"
            "bin" -> "Binary file"
            "db", "sqlite", "sqlite3" -> "Database file"
            "svg" -> "SVG picture"
            "html", "htm", "xhtml" -> "Web page (HTML)"
            "md", "markdown" -> "Markdown"
            "pdf" -> "PDF document"
            "" -> if (mime.isNotBlank() && mime != "application/octet-stream") mime else "File"
            else -> when {
                mime.startsWith("image/") -> "Picture ($up)"
                mime.startsWith("video/") -> "Video ($up)"
                mime.startsWith("audio/") -> "Audio ($up)"
                else -> "$up file"
            }
        }
    }

    /** A hint for a file that cannot be shown here: what to do with it instead. */
    fun hint(name: String): String = when (extOf(name)) {
        "blend" -> "Export it from Blender as GLB to see it here."
        "max", "ma", "mb", "c4d", "skp" -> "Export it as GLB, FBX or OBJ to see it here."
        "rar", "7z", "xz", "bz2", "zst", "gz" -> "Open it with a file manager app that can unpack it, or ask Zauric to unpack it on your sandbox."
        "exe", "msi", "dll", "dmg" -> "This file is made for a computer, not a phone."
        "psd", "ai", "sketch", "fig" -> "Open it in the design app it came from, or export it as PNG or PDF to see it here."
        else -> "You can still download it, share it, or open it with another app."
    }

    /** True for text that decodes as UTF-8 with no NUL bytes. */
    fun looksText(sample: ByteArray): Boolean {
        if (sample.isEmpty() || sample.any { it.toInt() == 0 }) return false
        val cut = sample.copyOf(minOf(sample.size, 8192))
        return runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(cut)); true }.getOrElse {
            // a multi-byte character may be cut at the end of the sample
            runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(cut.copyOf(cut.size - 3))); true }.getOrDefault(false)
        }
    }
}
