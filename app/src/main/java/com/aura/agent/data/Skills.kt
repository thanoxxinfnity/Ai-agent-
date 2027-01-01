package com.aura.agent.data

import com.aura.agent.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Request

@Serializable
data class Skill(
    val id: String,
    val name: String,
    val description: String,
    val instructions: String,
    val builtin: Boolean = false,
)

/** The GitHub Actions workflow that builds an installable APK for any plain Gradle Android project (no wrapper needed). */
object ApkCi {
    val WORKFLOW = """
name: Android APK
on:
  push:
  workflow_dispatch:
permissions:
  contents: write
concurrency:
  group: apk-${'$'}{{ github.ref }}
  cancel-in-progress: true
jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 30
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.7'
      - name: Build APK
        run: |
          if [ -f gradlew ] && [ -f gradle/wrapper/gradle-wrapper.jar ]; then
            chmod +x gradlew && ./gradlew assembleDebug --stacktrace --no-daemon
          else
            gradle assembleDebug --stacktrace --no-daemon
          fi
      - name: Collect APK
        run: |
          mkdir -p out
          find . -path '*/build/outputs/apk/*' -name '*.apk' -exec cp {} out/ \;
          ls -la out
          ls out/*.apk
      - uses: actions/upload-artifact@v4
        with:
          name: apk
          path: out/*.apk
      - name: Publish release
        uses: softprops/action-gh-release@v2
        with:
          tag_name: build-${'$'}{{ github.run_number }}
          name: Build ${'$'}{{ github.run_number }}
          files: out/*.apk
          prerelease: true
""".trimIndent()
}

object Skills {
    val builtin = listOf(
        Skill(
            "android-app-builder", "android-app-builder",
            "Build a complete Android app (Kotlin + Jetpack Compose), push it to GitHub and produce an installable APK with Actions.",
            """
1. Ask at most one clarifying question, otherwise decide: app name, package id, screens, data storage.
2. Project layout (versions that are known to build together): settings.gradle.kts (pluginManagement and dependencyResolutionManagement with google(), mavenCentral(), gradlePluginPortal(); include(":app")), build.gradle.kts (AGP 8.5.2, Kotlin 1.9.24 - Compose compiler extension 1.5.14), gradle.properties (android.useAndroidX=true, org.gradle.jvmargs=-Xmx3g), app/build.gradle.kts (namespace set, compileSdk 34, minSdk 24, targetSdk 34, Java and jvmTarget 17, Compose BOM 2024.06.00), app/src/main/AndroidManifest.xml (launcher activity with android:exported="true"), res/values (strings, themes), a vector launcher icon, and the Kotlin sources.
3. Use Material 3, one ViewModel per screen, state hoisting, LazyColumn with stable keys, no heavy work on the main thread. Never use emoji.
4. Do NOT add gradlew or the gradle/wrapper folder: the workflow installs Gradle itself (a wrapper without its gradle-wrapper.jar is the most common reason a build never passes).
5. Build assembleDebug: it installs on any phone. assembleRelease without a signing config makes an unsigned APK that will NOT install.
6. Add the workflow from the android-apk-ci skill (use_skill android-apk-ci), exactly as written.
7. Push everything, then follow android-apk-ci: wait for the run, read the logs on failure, fix, push, repeat until it is green.
8. Reply with the repo URL and the direct APK link from the release. Never say it works before the run passed.
""".trimIndent(), true,
        ),
        Skill(
            "android-apk-ci", "android-apk-ci",
            "Make GitHub Actions build an Android APK and keep fixing until the run passes, then hand over the download link.",
            """
Goal: every push builds the APK on GitHub and publishes it as a release the user can download. Do not stop at the first red run.

1. Check the project builds with plain Gradle on Linux: settings.gradle(.kts) with google() + mavenCentral() repositories and include(":app"); android.useAndroidX=true in gradle.properties; namespace in app/build.gradle(.kts); JDK 17 settings; AndroidManifest with an exported launcher activity. Matching versions: AGP 8.5.2 + Gradle 8.7 + Kotlin 1.9.24 (Compose compiler 1.5.14), or Kotlin 2.0.x with the org.jetbrains.kotlin.plugin.compose plugin instead of kotlinCompilerExtensionVersion.
2. If gradlew exists but gradle/wrapper/gradle-wrapper.jar does not, delete gradlew (the workflow below then uses its own Gradle).
3. Write .github/workflows/android.yml with exactly this (it builds on every branch and on demand):
```yaml
${ApkCi.WORKFLOW}
```
4. Push. Then wait for the run (github_wait_run; on the phone without it, check github_list_runs every minute or so). A build takes 4-10 minutes.
5. If it failed: github_run_logs, find the FIRST real error (lines with "What went wrong", "e: ", "error:", "FAILURE", "Could not resolve"), fix the cause in the code, push, and wait again. Repeat up to 6 rounds. Common fixes:
   - "Could not find com.android.tools.build" / plugin not found: add google() to pluginManagement repositories.
   - "Namespace not specified": add namespace = "<package>" in android { }.
   - "This version of the Compose Compiler requires Kotlin": pair Kotlin 1.9.24 with kotlinCompilerExtensionVersion 1.5.14.
   - "AndroidX dependencies ... android.useAndroidX": add it to gradle.properties.
   - "Unresolved reference": a missing import or a typo; read that file and fix it.
   - "Permission denied ./gradlew" or "GradleWrapperMain": remove gradlew (step 2).
   - "Resource not accessible by integration" on the release step: the workflow needs permissions: contents: write (already in the template).
   - "No APK found": the build did not run assembleDebug; check the module name.
6. When the run is green, get the release (github_latest_release) and give the user the release page and the direct .apk link. Never say it works before the run passed.
""".trimIndent(), true,
        ),
        Skill(
            "code-reviewer", "code-reviewer",
            "Review code for bugs, security problems and clarity, and propose concrete fixes.",
            """
Read the code first (github_read_file / github_list_files if it is in a repo). Report findings ordered by severity: correctness bugs, security (secrets, injection, unsafe storage), concurrency and lifecycle problems, performance, then style. For each finding give file, line or snippet, why it matters, and a corrected snippet. Finish with a short summary. Do not rewrite code the user did not ask about.
""".trimIndent(), true,
        ),
        Skill(
            "ui-designer", "ui-designer",
            "Design clean, modern, calm mobile UI with strong typography and spacing.",
            """
Use a warm neutral palette with one accent colour, generous spacing (8dp grid), rounded corners (14-26dp), a serif face for headings and a sans face for body, subtle 1dp borders instead of heavy shadows, and clear empty states. Provide light and dark themes. Use vector drawables, never emoji. Keep animations short (150-300ms) and run them in the draw phase (graphicsLayer) so scrolling stays at 60 fps. Describe the screen hierarchy before writing code.
""".trimIndent(), true,
        ),
        Skill(
            "hinglish-tutor", "hinglish-tutor",
            "Explain things simply in Hinglish (Hindi written in English letters) with short examples.",
            """
Reply in friendly Hinglish when the user writes Hinglish. Explain in small steps, one idea per paragraph, give one small example, and finish with the next action the user can take. Keep code and technical terms in English.
""".trimIndent(), true,
        ),
        Skill(
            "skill-creator", "skill-creator",
            "Create a new reusable skill from what the user describes, then save it so it can be called with @name.",
            """
1. Understand the job: ask at most two short questions (what should the skill do, when should it trigger). If the user already described it, do not ask.
2. Write the skill:
   - name: short lowercase slug with hyphens, for example release-notes.
   - description: ONE sentence saying when to use it. This is what is shown in the skill list, so make it specific.
   - instructions: numbered steps in Markdown. Be concrete: which tools to call, what to check, what the final answer looks like. Include rules that must never be broken. Keep it under 40 lines.
3. Save it by calling the create_skill tool with name, description and instructions. Do not just print it.
4. Tell the user it is saved and that they can use it any time by typing @name in the message box.
5. If the user wants to change a skill later, call create_skill again with the same name; it replaces the old one.
""".trimIndent(), true,
        ),
        Skill(
            "project-planner", "project-planner",
            "Turn a vague idea into a short plan with milestones before building.",
            """
Produce: goal in one sentence, must-have features (max 6), data model, screens or API list, risks, and a numbered build order. Keep it under 25 lines. Ask the user to confirm only if a choice is expensive to change later.
""".trimIndent(), true,
        ),
    )

    private val mention = Regex("(?<![\\w@])@([a-z0-9][a-z0-9-]*)")

    /** Skills named with @name in a message, whether or not they are switched on in Settings. */
    fun mentioned(text: String, all: List<Skill>): List<Skill> =
        mention.findAll(text).mapNotNull { m -> all.firstOrNull { it.name.equals(m.groupValues[1], true) } }.distinctBy { it.name }.toList()

    /** Parses a SKILL.md style document: optional front matter with name and description. */
    fun parse(text: String, fallbackName: String = ""): Skill? {
        var body = text.trim()
        var name = fallbackName
        var desc = ""
        if (body.startsWith("---")) {
            val end = body.indexOf("\n---", 3)
            if (end > 0) {
                body.substring(3, end).lines().forEach { l ->
                    val i = l.indexOf(':')
                    if (i > 0) when (l.substring(0, i).trim().lowercase()) {
                        "name" -> name = l.substring(i + 1).trim().trim('"', '\'')
                        "description" -> desc = l.substring(i + 1).trim().trim('"', '\'')
                    }
                }
                body = body.substring(end + 4).trim()
            }
        }
        if (name.isBlank()) name = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim('#', ' ')?.take(40).orEmpty()
        if (name.isBlank() || body.isBlank()) return null
        val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "skill" }
        if (desc.isBlank()) desc = body.lineSequence().firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.take(140).orEmpty()
        return Skill(Ids.id(), slug, desc, body)
    }

    suspend fun fetch(url: String): Skill? = withContext(Dispatchers.IO) {
        var u = url.trim()
        u = u.replace("https://github.com/", "https://raw.githubusercontent.com/").replace("/blob/", "/")
        Http.client.newCall(Request.Builder().url(u).header("User-Agent", "Zauric-Agent").build()).execute().use { r ->
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            parse(r.body?.string().orEmpty(), u.substringAfterLast('/').substringBefore('.'))
        }
    }
}
