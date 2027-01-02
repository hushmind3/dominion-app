package com.dominion.mobile.data.remote.engine

import android.content.Context
import java.util.Base64
import com.dominion.mobile.data.local.EncryptedRecordStore
import com.dominion.mobile.data.remote.DIRECT_PROVIDER_PRESETS
import com.dominion.mobile.data.remote.DirectAiConfig
import com.dominion.mobile.data.remote.sanitizeDirectConfig
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** One decrypted PC provider key, kept only in the phone's Keystore-sealed store. */
data class SyncedKey(
    val id: String = "",
    val providerId: String = "",
    val name: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val updatedAt: String = ""
)

data class KeySyncState(
    val enabled: Boolean = false,
    val keyHex: String = "",
    val items: List<SyncedKey> = emptyList(),
    val syncedAt: Long = 0L,
    val pcEnabled: Boolean = false,
    val keyMismatch: Boolean = false
)

/**
 * Opt-in, end-to-end encrypted API-key sync: the PC seals provider keys with a
 * random 256-bit recovery key shown only in PC settings; the phone pulls
 * ciphertext, decrypts locally with the recovery key the owner entered once,
 * and keeps plaintext only in its Android Keystore-sealed store.
 */
object KeySync {
    private const val STORE = "dominion_key_sync"
    private const val CHECK_LABEL = "dominion-key-sync-v1"
    private const val AAD_PREFIX = "dominion-key-sync-v1:"
    private val KEY_RE = Regex("^[0-9a-f]{64}$")

    private fun store(context: Context) =
        EncryptedRecordStore(context.applicationContext, STORE, KeySyncState::class.java)

    internal fun normalizeKey(input: String): String? {
        val clean = input.filterNot { it.isWhitespace() || it == '-' }.lowercase()
        return clean.takeIf { KEY_RE.matches(it) }
    }

    private fun hexToBytes(hex: String): ByteArray? = runCatching {
        ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }.getOrNull()

    internal fun checkFor(key: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(CHECK_LABEL.toByteArray(Charsets.UTF_8))
        digest.update(key)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun decrypt(key: ByteArray, id: String, ciphertext: String): String? = runCatching {
        val raw = Base64.getDecoder().decode(ciphertext)
        if (raw.size < 12 + 16) return null
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "ChaCha20"),
            IvParameterSpec(raw, 0, 12)
        )
        cipher.updateAAD((AAD_PREFIX + id).toByteArray(Charsets.UTF_8))
        String(cipher.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    }.getOrNull()

    fun load(context: Context): KeySyncState {
        val state = runCatching { store(context).load() }.getOrNull() ?: return KeySyncState()
        val normalized = normalizeKey(state.keyHex)
        if (normalized == null || !state.enabled) return state.copy(enabled = false, items = emptyList())
        return state.copy(keyHex = normalized)
    }

    private fun save(context: Context, state: KeySyncState) {
        store(context).save(state)
    }

    /** Enables phone-side key sync with the owner-entered recovery key. */
    fun enable(context: Context, recoveryKey: String): String? {
        val normalized = normalizeKey(recoveryKey) ?: return null
        save(context, KeySyncState(enabled = true, keyHex = normalized))
        return normalized
    }

    fun disable(context: Context) {
        runCatching { store(context).clear() }
    }

    /** Pulls encrypted keys from the paired PC; null means offline/unpaired. */
    suspend fun sync(context: Context, engine: EngineConnectionRepository): KeySyncState? =
        withContext(Dispatchers.IO) {
            val state = load(context)
            if (!state.enabled) return@withContext state
            val key = hexToBytes(state.keyHex) ?: return@withContext null
            val result = engine.syncKeys() ?: return@withContext null
            val now = System.currentTimeMillis()
            if (!result.enabled) {
                return@withContext state.copy(
                    items = emptyList(), syncedAt = now, pcEnabled = false, keyMismatch = false
                ).also { save(context, it) }
            }
            if (!result.check.equals(checkFor(key), ignoreCase = true)) {
                return@withContext state.copy(
                    items = emptyList(), syncedAt = now, pcEnabled = true, keyMismatch = true
                ).also { save(context, it) }
            }
            val items = ArrayList<SyncedKey>()
            var corrupt = false
            for (item in result.items.sortedBy { it.lamport }) {
                val plain = decrypt(key, item.id, item.ciphertext)
                val obj = plain?.let {
                    runCatching {
                        JsonParser.parseString(it).takeIf { root -> root.isJsonObject }?.asJsonObject
                    }.getOrNull()
                }
                if (obj == null) { corrupt = true; continue }
                fun field(name: String): String =
                    obj.get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                items.add(
                    SyncedKey(
                        id = item.id,
                        providerId = field("providerId"),
                        name = field("name"),
                        baseUrl = field("baseUrl"),
                        model = field("model"),
                        apiKey = field("apiKey"),
                        updatedAt = item.updatedAt
                    )
                )
            }
            val next = state.copy(
                items = items, syncedAt = now, pcEnabled = true, keyMismatch = corrupt
            )
            save(context, next)
            next
        }

    /** Builds a phone Direct-AI config from a synced PC provider, if usable. */
    fun directConfigFor(key: SyncedKey): DirectAiConfig? {
        val base = key.baseUrl.trim().trimEnd('/')
        val preset = DIRECT_PROVIDER_PRESETS.firstOrNull {
            it.id != "custom" && it.baseUrl.trimEnd('/') == base
        }
        val provider = preset?.id ?: "custom"
        val label = preset?.label ?: key.name.trim().ifEmpty { "PC 동기화 키" }.take(40)
        return sanitizeDirectConfig(
            DirectAiConfig(
                provider = provider,
                label = label,
                baseUrl = base,
                model = key.model.trim(),
                apiKey = key.apiKey.trim()
            )
        )
    }
}
