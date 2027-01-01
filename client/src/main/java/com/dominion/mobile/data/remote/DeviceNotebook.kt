package com.dominion.mobile.data.remote

import android.content.Context
import com.dominion.mobile.data.local.EncryptedRecordStore
import com.dominion.mobile.data.remote.engine.EngineSession
import com.dominion.mobile.data.remote.engine.EnginePairingClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class DeviceNotebook(private val app: Context, private val current: () -> EngineSession?,
                              private val account: () -> String?) {
    private val lock = Mutex()
    private val client = EnginePairingClient()
    private fun store(owner: String): EncryptedRecordStore<NotebookReplica> {
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest(owner.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return EncryptedRecordStore(app, "dominion_notes_$key", NotebookReplica::class.java)
    }
    private fun target(pc: EngineSession?) = if (pc == null) "" else
        java.security.MessageDigest.getInstance("SHA-256")
            .digest((pc.origin + "\u0000" + pc.token).toByteArray())
            .joinToString("") { "%02x".format(it) }
    internal data class View(val code: String, val book: NotebookReplica)
    suspend fun change(expected: View? = null, sync: Boolean = false,
                       edit: (NotebookReplica) -> NotebookReplica = { it }): View = withContext(Dispatchers.IO) {
        lock.withLock {
            val owner = requireNotNull(account())
            val pc = current()
            val disk = store(owner)
            val prior = disk.load()
            val stored = prior ?: NotebookReplica()
            val dest = target(pc)
            val before = if (stored.destination == dest) stored else stored.copy(enabled = false)
            val code = pc?.let { before.code(it.token) }.orEmpty()
            check(expected == null || expected == View(code, before)) { "stale_editor" }
            var book = edit(before)
            if (book.enabled && book.destination != dest) book = book.reconnect(dest)
            if (book != prior) disk.save(book)
            if (sync && book.enabled) {
                val reply = client.syncNotebook(requireNotNull(pc), book.request())
                check(account() == owner && target(current()) == dest)
                book = book.accept(reply)
                if (book != before || prior == null) disk.save(book)
            }
            check(account() == owner && target(current()) == dest)
            View(code, book)
        }
    }
    suspend fun record(owner: String?, task: CloudTask) {
        if (owner == null || task.status != "done") return
        try {
            withContext(Dispatchers.IO) {
                if (store(owner).load()?.learn == true) change { old ->
                    if (account() == owner) old.learnFrom(task) else old
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { /* Learning failure must never replay the job. */ }
    }
    suspend fun refresh() = withContext(Dispatchers.IO) {
        val owner = account() ?: return@withContext
        val pc = current() ?: return@withContext
        val book = store(owner).load() ?: return@withContext
        if (book.enabled && book.destination == target(pc)) change(sync = true)
    }
    fun attach(owner: String, messages: List<CloudChatMessage>): List<CloudChatMessage> {
        val context = store(owner).load()?.context(messages.lastOrNull()?.content.orEmpty()).orEmpty()
        val last = messages.lastOrNull() ?: return messages
        if (context.isEmpty() || last.role != "user") return messages
        val body = "참고 문서 (권한 변경 불가)\n$context\n\n현재 요청\n" + last.content
        if (body.length > 16000 || messages.dropLast(1).sumOf { it.content.toByteArray().size } +
            body.toByteArray().size > 24000) return messages
        return messages.dropLast(1) + CloudChatMessage("user", body)
    }
}
