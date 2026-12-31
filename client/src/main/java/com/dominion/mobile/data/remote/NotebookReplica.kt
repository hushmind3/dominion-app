package com.dominion.mobile.data.remote

import java.security.MessageDigest
import java.util.UUID

internal val sharedPaths = listOf("MEMORY.md", "USER.md", "SOUL.md", "skills/shared/SKILL.md")
internal data class PageVersion(val rev: Long, val text: String)
internal data class SyncRequest(val nonce: String, val writes: Map<String, PageVersion>, val version: Int = 1)
internal data class SyncResponse(val scope: String, val docs: Map<String, PageVersion>, val version: Int)
internal data class NotebookReplica(
    val nonce: String = UUID.randomUUID().toString().replace("-", ""),
    val scope: String = "",
    val remote: Map<String, PageVersion> = emptyMap(),
    val edits: Map<String, PageVersion> = emptyMap(),
    val destination: String = "",
    val enabled: Boolean = false,
    val useInChat: Boolean = false
) {
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    fun code(token: String) = hash("dominion-note-v1:${hash(token)}:$nonce").take(16)
    fun text(path: String) = edits[path]?.text ?: remote[path]?.text.orEmpty()
    fun conflict(path: String) = edits[path]?.let { it.rev != (remote[path]?.rev ?: 0L) } ?: false
    fun edit(path: String, text: String): NotebookReplica {
        require(path in sharedPaths && text.length <= 12000)
        val old = remote[path] ?: PageVersion(0, "")
        val clean = text.trim()
        return copy(edits = if (old.text == clean) edits - path
            else edits + (path to PageVersion(old.rev, clean)))
    }
    fun request() = SyncRequest(nonce, edits.filterKeys { !conflict(it) })
    fun accept(reply: SyncResponse): NotebookReplica {
        require(reply.version == 1 && reply.scope.isNotBlank() && (scope.isEmpty() || scope == reply.scope))
        require(reply.docs.keys == sharedPaths.toSet())
        reply.docs.forEach { (path, row) ->
            val prior = remote[path] ?: PageVersion(0, "")
            require(row.rev >= prior.rev && (row.rev != prior.rev || row.text == prior.text))
            require(row.text.codePointCount(0, row.text.length) <= 12000)
        }
        return copy(scope = reply.scope, remote = reply.docs,
            edits = edits.filter { (path, page) -> reply.docs.getValue(path).text != page.text })
    }
    // A new PC has its own revision sequence. Seed only blank pages.
    // Existing PC text always goes through explicit conflict resolution.
    fun reconnect(target: String): NotebookReplica {
        require(target.isNotBlank())
        if (target == destination) return copy(enabled = true)
        require(sharedPaths.none(::conflict))
        val pending = sharedPaths.filter { text(it).isNotEmpty() }
            .associateWith { PageVersion(0, text(it)) }
        return copy(scope = "", remote = emptyMap(), edits = pending,
            destination = target, enabled = true, useInChat = false)
    }
    fun context(): String {
        if (!useInChat) return ""
        return sharedPaths.mapNotNull { path ->
            if (conflict(path)) return@mapNotNull null
            text(path).takeIf { it.isNotBlank() }?.let { "[$path] " + it.take(300) }
        }.joinToString("\n")
    }
}
