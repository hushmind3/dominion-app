package com.dominion.mobile.data.remote.engine

import android.content.Context
import com.dominion.mobile.data.local.LocalIdentityDocs
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Offline-first bidirectional sync for the five identity documents.
 *
 * Local edits are detected against the last synced baseline and pushed as
 * Lamport-stamped ops; the PC merges deterministically (LWW tuple) and returns
 * the effective heads, which are applied locally. Nothing is lost when offline:
 * the baseline stays unchanged until a round-trip succeeds.
 */
object DocsSync {
    private const val PREFS = "dominion_docs_sync"
    private val DOCS = listOf("soul", "user", "memory", "skills", "docs")

    suspend fun sync(context: Context, engine: EngineConnectionRepository): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        if (engine.current() == null) return@withContext false
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val baseline = prefs.getString("baseline", null)?.let { raw ->
            runCatching {
                val root = JsonParser.parseString(raw)
                if (!root.isJsonObject) null else root.asJsonObject
            }.getOrNull()
        }
        val current = LocalIdentityDocs.canonicalDocs(app)
        var cursor = prefs.getLong("cursor", 0L)
        var lamport = prefs.getLong("lamport", 0L)
        val outgoing = ArrayList<EngineSyncOp>()
        if (baseline != null) {
            DOCS.forEach { doc ->
                val now = current[doc] ?: return@forEach
                val previous = baseline.get(doc)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: return@forEach
                if (now != previous) {
                    lamport += 1
                    outgoing.add(
                        EngineSyncOp(
                            doc = doc,
                            value = now,
                            lamport = lamport,
                            opId = java.util.UUID.randomUUID().toString(),
                            updatedAt = java.time.Instant.now().toString()
                        )
                    )
                }
            }
        }
        val result = engine.syncDocs(cursor, lamport, outgoing) ?: return@withContext false
        var nextLamport = maxOf(lamport, result.lamport)
        val merged = current.toMutableMap()
        var soulReset = false
        DOCS.forEach { doc ->
            val remote = result.docs[doc]?.replace("\r\n", "\n")?.trim().orEmpty()
            if (doc == "soul" && remote.isEmpty()) {
                // PC instructions are authoritative even when cleared; restore
                // the built-in persona and record the local default in baseline.
                if ((current["soul"] ?: "").isNotEmpty()) {
                    LocalIdentityDocs.applyCanonical(app, "soul", "")
                    soulReset = true
                }
            } else if (remote.isNotEmpty()) {
                if (remote != (current[doc] ?: "")) {
                    LocalIdentityDocs.applyCanonical(app, doc, remote)
                }
                merged[doc] = remote
            }
            // A blank head for other docs means the PC has no source yet: keep
            // the phone value as baseline so defaults are not pushed as edits.
        }
        if (soulReset) merged["soul"] = LocalIdentityDocs.canonicalDocs(app)["soul"] ?: ""
        val baselineJson = JsonObject().apply {
            DOCS.forEach { doc -> addProperty(doc, merged[doc] ?: "") }
        }
        prefs.edit()
            .putLong("cursor", result.cursor)
            .putLong("lamport", nextLamport)
            .putString("baseline", baselineJson.toString())
            .apply()
        cursor = result.cursor
        true
    }
}
