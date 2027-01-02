package com.dominion.mobile.data.local

import android.content.Context
import java.io.File

/**
 * Device-local persistent identity documents, independent of any model,
 * engine, API provider or sync state. Pattern follows Hermes Agent's
 * SOUL.md / USER.md / MEMORY.md (bounded Markdown, injected at session start),
 * extended with SKILLS.md / DOCS.md summaries synced automatically from the
 * paired PC so skills and project documents follow the user to the phone.
 * Stored only in this app's private storage; never uploaded on its own.
 */
object LocalIdentityDocs {
    const val SOUL = "SOUL.md"
    const val USER = "USER.md"
    const val MEMORY = "MEMORY.md"
    const val SKILLS = "SKILLS.md"
    const val DOCS_MD = "DOCS.md"
    val DOCS = listOf(SOUL, USER, MEMORY, SKILLS, DOCS_MD)

    private val limits = mapOf(
        SOUL to 4_000,
        USER to 1_375,
        MEMORY to 2_200,
        SKILLS to 2_600,
        DOCS_MD to 3_600
    )
    private val defaults = mapOf(
        SOUL to "# SOUL\n\n- 너는 DOMINION이다. 사용자의 개인 AI 비서다.\n- 어떤 모델·엔진·API를 쓰더라도 이 정체성과 말투를 유지한다.\n- 친절하고 간결한 존댓말로 답하고, 모르는 것은 모른다고 말한다.\n",
        USER to "# USER\n\n- 아직 기록된 사용자 정보가 없습니다. 이름·선호·말투를 알려주면 여기에 기록한다.\n",
        MEMORY to "# MEMORY\n\n- 아직 기록된 기억이 없습니다. 반복해서 필요한 사실·환경·교훈을 여기에 기록한다.\n",
        SKILLS to "",
        DOCS_MD to ""
    )
    // Keep the injected block within the 4,000-char identity field accepted by
    // the PC and Cloud completion contracts.
    private const val MAX_PROMPT_CHARS = 3_900

    fun limit(name: String): Int = limits[name] ?: 2_000

    private fun directory(context: Context): File =
        File(context.applicationContext.filesDir, "identity").apply { mkdirs() }

    private fun file(context: Context, name: String): File? {
        if (name !in DOCS) return null
        return File(directory(context), name)
    }

    @Synchronized
    fun read(context: Context, name: String): String {
        val target = file(context, name) ?: return ""
        return try {
            if (target.isFile) target.readText(Charsets.UTF_8).take(limit(name))
            else (defaults[name] ?: "").also { if (it.isNotEmpty()) target.writeText(it, Charsets.UTF_8) }
        } catch (_: Exception) {
            defaults[name] ?: ""
        }
    }

    @Synchronized
    fun save(context: Context, name: String, text: String): Boolean {
        val target = file(context, name) ?: return false
        val cleaned = text.replace("\u0000", "").take(limit(name))
        return try {
            val temp = File(target.parentFile, "$name.tmp")
            temp.writeText(cleaned, Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(cleaned, Charsets.UTF_8)
                temp.delete()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun withHeader(name: String, title: String, body: String): String {
        val text = body.trim()
        if (text.startsWith("#")) return text
        return "# $title\n\n$text"
    }

    private fun writeSynced(context: Context, name: String, title: String, incoming: String): Boolean {
        val body = incoming.trim()
        if (body.isEmpty()) return false
        val next = withHeader(name, title, body)
        if (read(context, name).trim() == next.trim()) return false
        return save(context, name, next)
    }

    /** Automatic PC → phone persona sync; no user configuration required. */
    @Synchronized
    fun syncSoulFromPc(context: Context, soul: String): Boolean {
        val text = soul.trim()
        if (text.isEmpty()) return false
        val next = "# SOUL\n\n" + text.take(limit(SOUL) - 10) + "\n"
        if (read(context, SOUL).trim() == next.trim()) return false
        return save(context, SOUL, next)
    }

    /**
     * Automatic PC → phone sync of every bounded identity/reference document.
     * Blank fields are left untouched so an empty PC field never erases the
     * phone's last good copy or its defaults.
     */
    @Synchronized
    fun syncFromPc(
        context: Context,
        soul: String,
        user: String,
        memory: String,
        skills: String,
        docs: String
    ): Boolean {
        var changed = false
        if (soul.isNotBlank()) changed = syncSoulFromPc(context, soul) || changed
        changed = writeSynced(context, USER, "USER", user) || changed
        changed = writeSynced(context, MEMORY, "MEMORY", memory) || changed
        changed = writeSynced(context, SKILLS, "SKILLS", skills) || changed
        changed = writeSynced(context, DOCS_MD, "DOCS", docs) || changed
        return changed
    }

    /** Canonical sync values: SOUL is raw instructions; other docs are Markdown. */
    fun canonicalDocs(context: Context): Map<String, String> {
        val soul = read(context, SOUL).replace("\r\n", "\n")
        val lines = soul.lines()
        val body = if (lines.firstOrNull()?.trim()?.startsWith("# SOUL") == true) lines.drop(1) else lines
        return linkedMapOf(
            "soul" to body.joinToString("\n").trim(),
            "user" to read(context, USER).replace("\r\n", "\n").trim(),
            "memory" to read(context, MEMORY).replace("\r\n", "\n").trim(),
            "skills" to read(context, SKILLS).replace("\r\n", "\n").trim(),
            "docs" to read(context, DOCS_MD).replace("\r\n", "\n").trim()
        )
    }

    private fun defaultCanonical(name: String): String {
        val text = (defaults[name] ?: "").replace("\r\n", "\n")
        if (name != SOUL) return text.trim()
        val lines = text.lines()
        val body = if (lines.firstOrNull()?.trim()?.startsWith("# SOUL") == true) lines.drop(1) else lines
        return body.joinToString("\n").trim()
    }

    /** Applies a merged canonical value from the PC op-log to the local file. */
    @Synchronized
    fun applyCanonical(context: Context, doc: String, value: String): Boolean {
        val clean = value.replace("\r\n", "\n").trim()
        if (doc == "soul" && clean.isEmpty()) {
            // PC cleared its owner instructions: restore the built-in persona.
            if ((canonicalDocs(context)["soul"] ?: "") == defaultCanonical(SOUL)) return false
            return save(context, SOUL, defaults[SOUL] ?: "")
        }
        if (clean.isEmpty()) return false
        return when (doc) {
            "soul" -> syncSoulFromPc(context, clean)
            "user" -> writeSynced(context, USER, "USER", clean)
            "memory" -> writeSynced(context, MEMORY, "MEMORY", clean)
            "skills" -> writeSynced(context, SKILLS, "SKILLS", clean)
            "docs" -> writeSynced(context, DOCS_MD, "DOCS", clean)
            else -> false
        }
    }

    /** System-prompt block shared by every inference route (PC, cloud, local). */
    fun promptBlock(context: Context?): String {
        if (context == null) return ""
        val parts = DOCS.mapNotNull { name ->
            val text = read(context, name).trim()
            if (text.isEmpty()) null else "## $name\n$text"
        }
        if (parts.isEmpty()) return ""
        return ("[Persistent device identity documents — saved on this device. " +
            "Keep this identity and preferences across every model, engine and API; " +
            "they take priority over generic style unless the user overrides them.]\n" +
            parts.joinToString("\n\n")).take(MAX_PROMPT_CHARS)
    }
}
