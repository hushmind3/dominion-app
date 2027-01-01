package com.dominion.mobile.data.remote

import java.security.MessageDigest
import java.util.UUID

internal val sharedPaths = listOf("MEMORY.md", "USER.md", "SOUL.md", "skills/shared/SKILL.md")
internal val corePaths = listOf("SOUL.md","USER.md","AGENTS.md","MEMORY.md","GOALS.md","LEARNING.md")
private val projectFiles = setOf("PROJECT.md","ARCHITECTURE.md","DECISIONS.md","TASKS.md","IDEAS.md")
internal fun validNote(path: String): Boolean {
    fun slug(name: String) = name.isNotEmpty() && name.toByteArray().size <= 100 &&
        name.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    val parts = path.split('/')
    return path in corePaths || when (parts.size) {
        2 -> parts[0]=="notes" && parts[1].endsWith(".md") && slug(parts[1].dropLast(3))
        3 -> slug(parts[1]) && ((parts[0]=="skills" && parts[2]=="SKILL.md") ||
            (parts[0]=="projects" && parts[2] in projectFiles))
        else -> false
    }
}
internal data class PageVersion(val rev: Long, val text: String)
internal data class SyncRequest(val nonce: String, val writes: Map<String, PageVersion>, val version: Int = 1, val known: Map<String,Long> = emptyMap())
internal data class SyncResponse(val scope: String, val docs: Map<String, PageVersion>, val version: Int)
internal data class NotebookReplica(
    val nonce: String = UUID.randomUUID().toString().replace("-", ""),
    val scope: String = "",
    val remote: Map<String, PageVersion> = emptyMap(),
    val edits: Map<String, PageVersion> = emptyMap(),
    val destination: String = "",
    val allDocs: Boolean = false,
    val learn: Boolean = false,
    val enabled: Boolean = false,
    val useInChat: Boolean = false
) {
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    fun code(token: String) = hash("dominion-note-v1:${hash(token)}:$nonce").take(16)
    fun text(path: String) = edits[path]?.text ?: remote[path]?.text.orEmpty()
    fun conflict(path: String) = edits[path]?.let { it.rev != (remote[path]?.rev ?: 0L) } ?: false
    fun paths() = (corePaths + remote.keys + edits.keys).distinct()
    fun edit(path: String, text: String): NotebookReplica {
        require(validNote(path) && text.length <= 12000)
        require(path in remote || path in edits || (remote.filterValues { it.rev > 0 }.keys + edits.keys).size < 128)
        val old = remote[path] ?: PageVersion(0, "")
        val clean = text.trim()
        val changed = if (old.text == clean) edits - path else edits + (path to PageVersion(old.rev, clean))
        require(changed.values.sumOf { it.text.toByteArray().size } <= 500000)
        return copy(edits = changed)
    }
    fun request() = SyncRequest(nonce, edits.filterKeys { (allDocs || it in sharedPaths) && !conflict(it) }, if (allDocs) 2 else 1, if (allDocs) remote.mapValues { it.value.rev } else emptyMap())
    fun accept(reply: SyncResponse): NotebookReplica {
        require(reply.version == (if (allDocs) 2 else 1) && reply.scope.isNotBlank() && (scope.isEmpty() || scope == reply.scope))
        if (!allDocs) require(reply.docs.keys == sharedPaths.toSet())
        require(reply.docs.size <= 128 && reply.docs.keys.all(::validNote))
        require((remote.keys + reply.docs.keys).size <= 132)
        reply.docs.forEach { (path, row) ->
            val prior = remote[path] ?: PageVersion(0, "")
            require(row.rev >= prior.rev && (row.rev != prior.rev || row.text == prior.text))
            require(row.text.codePointCount(0, row.text.length) <= 12000)
        }
        return copy(scope = reply.scope, remote = remote + reply.docs,
            edits = edits.filter { (path, page) -> reply.docs[path]?.text != page.text })
    }
    // A new PC has its own revision sequence. Seed only blank pages.
    // Existing PC text always goes through explicit conflict resolution.
    fun reconnect(target: String): NotebookReplica {
        require(target.isNotBlank())
        if (target == destination) return copy(enabled = true)
        require(paths().none(::conflict))
        val pending = paths().filter { text(it).isNotEmpty() }
            .associateWith { PageVersion(0, text(it)) }
        return copy(scope = "", remote = emptyMap(), edits = pending,
            destination = target, enabled = true, useInChat = false)
    }
    fun context(query: String = ""): String {
        if (!useInChat) return ""
        val terms = query.lowercase().split(Regex("[^가-힣a-z0-9_-]+")).filter { it.length >= 2 }.distinct().take(16)
        return paths().filter { !conflict(it) && text(it).isNotBlank() }.map { path ->
            val body = (path + " " + text(path)).lowercase()
            val score = when (path) {
                "SOUL.md", "USER.md" -> 100
                "MEMORY.md" -> 1
                else -> 0
            } + terms.count { body.contains(it) } * 3
            path to score
        }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<String,Int>> { it.second }.thenBy { it.first })
            .take(4).joinToString("\n") { (path,_) -> "[$path] " + text(path).take(300) }
    }
}

// Store only the verified tool sequence. Never promote page content, URLs,
// generated answers or user prompts into persistent instructions.
internal fun NotebookReplica.learnFrom(task: CloudTask): NotebookReplica {
    if (!learn || task.status != "done" || task.result.isNullOrBlank()) return this
    val steps = task.checked().evidence.orEmpty().sortedBy { it.step }
    if (steps.isEmpty() || steps.size != task.steps || steps.any { it.status != "ok" }) return this
    val names = steps.map { it.tool }
    val skill = "skills/조사-" + names.joinToString("-") { it.replace('.', '_') } + "/SKILL.md"
    if (conflict(skill) || conflict("LEARNING.md")) return this
    val log = text("LEARNING.md")
    val record = "- " + task.id + " · " + names.joinToString(" → ")
    if (log.lineSequence().any { it.startsWith("- " + task.id + " · ") }) return this
    val next = listOf(log, record).filter { it.isNotBlank() }.joinToString("\n")
    if (next.length > 12000) return this
    var updated = edit("LEARNING.md", next)
    if (skill !in remote && skill !in edits) {
        val procedure = steps.mapIndexed { i, step ->
            val action = when (step.tool) {
                "web.search", "korea.portal" -> "질문에서 핵심어를 뽑아 후보 출처를 찾는다."
                "browser.links" -> "관련 링크 중 원문으로 이어지는 경로를 확인한다."
                "clock" -> "기준 시각과 시간대를 확인한다."
                else -> "원문을 열어 요청과 관련된 문장과 날짜를 확인한다."
            }
            "${i+1}. ${step.tool} · $action"
        }.joinToString("\n")
        updated = updated.edit(skill, "# 조사 절차\n조사·검색 요청에만 참고. 사용 가능한 도구와 권한을 먼저 확인한다.\n$procedure\n근거가 부족하면 미확인 항목을 구분한다.")
    }
    return updated
}
