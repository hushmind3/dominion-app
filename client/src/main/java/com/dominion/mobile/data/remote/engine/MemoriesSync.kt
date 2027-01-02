package com.dominion.mobile.data.remote.engine

import android.content.Context
import com.dominion.mobile.data.model.MemoryItem
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/**
 * Offline-first bidirectional sync for the phone's structured `MemoryItem`s
 * (separate from the MEMORY.md identity document).
 *
 * The local list is diffed against the last synced baseline: new/edited items
 * become upsert ops, removals become tombstones. The PC ledger merges them
 * with its own memories (LWW per item) and returns live items + tombstoned ids,
 * which are applied locally. Failures leave the baseline untouched so pending
 * offline edits are pushed on the next successful connection.
 */
object MemoriesSync {
    private const val PREFS = "dominion_memories_sync"
    private const val TEXT_LIMIT = 1200
    private const val PUSH_LIMIT = 300
    private val ID_RE = Regex("^[A-Za-z0-9_.:-]{1,96}$")

    internal data class BaselineEntry(val text: String, val characterId: String)

    internal data class MergeResult(
        val memories: List<MemoryItem>,
        val baseline: Map<String, BaselineEntry>
    )

    internal fun syncable(item: MemoryItem): Boolean =
        ID_RE.matches(item.id) && item.text.isNotBlank() &&
            item.text.length <= TEXT_LIMIT && !item.text.contains('\u0000')

    /**
     * Diff current local memories against the last synced baseline.
     * Returns the new lamport value and the ops to push.
     */
    internal fun buildOps(
        memories: List<MemoryItem>,
        baseline: Map<String, BaselineEntry>,
        startLamport: Long,
        now: String,
        newOpId: () -> String = { UUID.randomUUID().toString() }
    ): Pair<Long, List<EngineMemoryPush>> {
        var lamport = startLamport
        val ops = ArrayList<EngineMemoryPush>()
        val allById = memories.associateBy { it.id }
        val local = LinkedHashMap<String, MemoryItem>()
        memories.forEach { if (syncable(it)) local.putIfAbsent(it.id, it) }
        for ((id, item) in local) {
            val text = item.text.trim()
            val previous = baseline[id]
            if (previous == null || previous.text != text || previous.characterId != item.characterId) {
                if (ops.size >= PUSH_LIMIT) break
                lamport += 1
                ops.add(
                    EngineMemoryPush(
                        id = id, text = text, characterId = item.characterId.take(80),
                        lamport = lamport, opId = newOpId(),
                        updatedAt = now, deleted = false
                    )
                )
            }
        }
        if (ops.size < PUSH_LIMIT) {
            for ((id, previous) in baseline) {
                if (ops.size >= PUSH_LIMIT) break
                // Still present locally (possibly unsyncable right now): not a deletion.
                if (allById.containsKey(id)) continue
                lamport += 1
                ops.add(
                    EngineMemoryPush(
                        id = id, text = previous.text, characterId = previous.characterId,
                        lamport = lamport, opId = newOpId(),
                        updatedAt = now, deleted = true
                    )
                )
            }
        }
        return lamport to ops
    }

    /**
     * Apply the PC ledger result to the local list: server live items replace
     * local copies, tombstones drop local copies, local-only items (never
     * synced, or pushed upserts the server did not accept) stay. Produces the
     * next baseline.
     */
    internal fun merge(
        memories: List<MemoryItem>,
        result: EngineMemorySyncResult,
        pushed: List<EngineMemoryPush>,
        ownerCharacterId: String,
        knownCharacterIds: Set<String>,
        nowMillis: Long
    ): MergeResult {
        val remote = LinkedHashMap<String, EngineMemoryItem>()
        result.items.forEach { remote[it.id] = it }
        val mappedChar: (String) -> String = { raw ->
            if (raw.isNotEmpty() && raw in knownCharacterIds) raw else ownerCharacterId
        }
        val deleted = result.deletedIds
        val output = ArrayList<MemoryItem>()
        val seen = HashSet<String>()
        for (item in memories) {
            if (!seen.add(item.id)) continue
            val itemRemote = remote[item.id]
            if (itemRemote != null) {
                output.add(
                    MemoryItem(
                        id = itemRemote.id,
                        characterId = mappedChar(itemRemote.characterId),
                        text = itemRemote.text,
                        createdAt = item.createdAt,
                        source = if (itemRemote.source == "pc") "PC에서 동기화" else item.source,
                        serverBacked = false,
                        retrievalEligible = true
                    )
                )
            } else if (item.id in deleted) {
                // Tombstone won on the PC ledger: drop the local copy.
            } else {
                output.add(item)
            }
        }
        for (item in remote.values.filter { it.id !in seen }.sortedBy { it.lamport }) {
            output.add(
                MemoryItem(
                    id = item.id,
                    characterId = mappedChar(item.characterId),
                    text = item.text,
                    createdAt = nowMillis,
                    source = if (item.source == "pc") "PC에서 동기화" else "대화에서 저장",
                    serverBacked = false,
                    retrievalEligible = true
                )
            )
        }
        // Pushed upserts the PC did not return (e.g. rejected) stay out of the
        // baseline so they are retried next round.
        val pending = pushed.filter { !it.deleted }.map { it.id }.toSet() - remote.keys - deleted
        val baseline = LinkedHashMap<String, BaselineEntry>()
        for (item in output) {
            if (!syncable(item) || item.id in pending) continue
            baseline[item.id] = BaselineEntry(item.text.trim(), item.characterId)
        }
        return MergeResult(output, baseline)
    }

    private fun readBaseline(prefs: android.content.SharedPreferences): Map<String, BaselineEntry> {
        val raw = prefs.getString("baseline", null) ?: return emptyMap()
        val root = runCatching {
            val parsed = JsonParser.parseString(raw)
            if (parsed.isJsonObject) parsed.asJsonObject else null
        }.getOrNull() ?: return emptyMap()
        val baseline = LinkedHashMap<String, BaselineEntry>()
        root.entrySet().forEach { (id, value) ->
            val obj = value.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val text = obj.get("text")?.takeIf { it.isJsonPrimitive }?.asString ?: return@forEach
            val character = obj.get("characterId")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
            baseline[id] = BaselineEntry(text, character)
        }
        return baseline
    }

    suspend fun sync(
        context: Context,
        engine: EngineConnectionRepository,
        memories: List<MemoryItem>,
        ownerCharacterId: String,
        knownCharacterIds: Set<String>
    ): List<MemoryItem>? = withContext(Dispatchers.IO) {
        if (engine.current() == null) return@withContext null
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val baseline = readBaseline(prefs)
        val startLamport = prefs.getLong("lamport", 0L)
        val now = Instant.now().toString()
        val (nextLamport, ops) = buildOps(memories, baseline, startLamport, now)
        val result = engine.syncMemories(nextLamport, ops) ?: return@withContext null
        val merged = merge(
            memories, result, ops, ownerCharacterId, knownCharacterIds, System.currentTimeMillis()
        )
        val baselineJson = JsonObject()
        merged.baseline.forEach { (id, entry) ->
            baselineJson.add(id, JsonObject().apply {
                addProperty("text", entry.text)
                addProperty("characterId", entry.characterId)
            })
        }
        prefs.edit()
            .putLong("lamport", maxOf(nextLamport, result.lamport))
            .putString("baseline", baselineJson.toString())
            .apply()
        merged.memories
    }
}
