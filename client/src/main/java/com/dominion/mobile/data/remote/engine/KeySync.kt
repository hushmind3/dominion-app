package com.dominion.mobile.data.remote.engine

import android.content.Context
import java.util.Base64
import com.dominion.mobile.data.local.EncryptedRecordStore
import com.dominion.mobile.data.remote.DIRECT_PROVIDER_PRESETS
import com.dominion.mobile.data.remote.DirectAiConfig
import com.dominion.mobile.data.remote.DirectAiStore
import com.dominion.mobile.data.remote.sanitizeDirectConfig
import com.google.gson.JsonObject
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
    private const val RECOVERY_LABEL = "dominion-recovery-key-v1"
    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val KEY_RE = Regex("^[0-9a-f]{64}$")

    private fun store(context: Context) =
        EncryptedRecordStore(context.applicationContext, STORE, KeySyncState::class.java)

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    /** Decodes the 56-character Crockford Base32 recovery code (32-byte key +
     *  3-byte SHA-256 checksum); ignores case, hyphens, spaces and maps
     *  O→0, I/L→1 like other Crockford implementations. */
    internal fun decodeRecoveryCode(input: String): ByteArray? {
        val cleaned = buildString {
            for (ch in input.uppercase()) {
                when (ch) {
                    '-', ' ', '\n', '\r', '\t' -> {}
                    'O' -> append('0')
                    'I', 'L' -> append('1')
                    else -> append(ch)
                }
            }
        }
        if (cleaned.length != 56) return null
        val bytes = ByteArray(35)
        var buffer = 0
        var bits = 0
        var index = 0
        for (ch in cleaned) {
            val value = CROCKFORD.indexOf(ch)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                bits -= 8
                bytes[index++] = ((buffer shr bits) and 0xFF).toByte()
            }
        }
        if (index != 35) return null
        val key = bytes.copyOfRange(0, 32)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(RECOVERY_LABEL.toByteArray(Charsets.UTF_8))
        digest.update(key)
        val checksum = digest.digest()
        for (i in 0 until 3) if (bytes[32 + i] != checksum[i]) return null
        return key
    }

    /** Formats a 32-byte key as 14 groups of four Crockford Base32 symbols. */
    internal fun formatRecoveryKey(key: ByteArray): String {
        require(key.size == 32) { "invalid_key" }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(RECOVERY_LABEL.toByteArray(Charsets.UTF_8))
        digest.update(key)
        val checksum = digest.digest()
        val bytes = key + checksum.copyOfRange(0, 3)
        val code = StringBuilder(56)
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                code.append(CROCKFORD[(buffer shr bits) and 31])
            }
        }
        return code.chunked(4).joinToString("-")
    }

    /** Accepts the grouped Crockford recovery code or a legacy 64-char hex key. */
    internal fun normalizeKey(input: String): String? {
        val legacy = input.filterNot { it.isWhitespace() || it == '-' }.lowercase()
        if (KEY_RE.matches(legacy)) return legacy
        return decodeRecoveryCode(input)?.let(::bytesToHex)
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

    /** Seals an item as nonce||ciphertext Base64, the same format the PC uses. */
    internal fun encryptItem(key: ByteArray, id: String, plaintext: ByteArray): String? = runCatching {
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        cipher.updateAAD((AAD_PREFIX + id).toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext)
        java.util.Base64.getEncoder().encodeToString(nonce + ciphertext)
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

    private fun applyResult(
        context: Context,
        state: KeySyncState,
        key: ByteArray,
        result: EngineKeySyncResult
    ): KeySyncState {
        val now = System.currentTimeMillis()
        if (!result.enabled) {
            return state.copy(
                items = emptyList(), syncedAt = now, pcEnabled = false, keyMismatch = false
            ).also { save(context, it) }
        }
        if (!result.check.equals(checkFor(key), ignoreCase = true)) {
            return state.copy(
                items = emptyList(), syncedAt = now, pcEnabled = true, keyMismatch = true
            ).also { save(context, it) }
        }
        val items = ArrayList<SyncedKey>()
        var corrupt = false
        for (item in result.items.sortedBy { it.lamport }) {
            // Phone-uploaded source copies (`phone:*`) are excluded from the PC
            // list; the imported provider already appears under `provider:*`.
            if (item.id.startsWith("phone:")) continue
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
        return next
    }

    /** Pulls encrypted keys from the paired PC; null means offline/unpaired. */
    suspend fun sync(context: Context, engine: EngineConnectionRepository): KeySyncState? =
        withContext(Dispatchers.IO) {
            val state = load(context)
            if (!state.enabled) return@withContext state
            val key = hexToBytes(state.keyHex) ?: return@withContext null
            val result = engine.syncKeys() ?: return@withContext null
            applyResult(context, state, key, result)
        }

    /**
     * Encrypts this phone's Direct AI key with the recovery key and uploads it
     * to the PC, which updates a matching provider or creates a new one.
     */
    suspend fun pushDirectKey(context: Context, engine: EngineConnectionRepository): Boolean =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val state = load(app)
            if (!state.enabled || state.keyMismatch) return@withContext false
            val key = hexToBytes(state.keyHex) ?: return@withContext false
            val session = engine.current() ?: return@withContext false
            val config = DirectAiStore(app).load() ?: return@withContext false
            val tokenHash = MessageDigest.getInstance("SHA-256")
                .digest(session.token.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val id = "phone:" + tokenHash.take(12)
            val payload = JsonObject().apply {
                addProperty("v", 1)
                addProperty("providerId", config.provider)
                addProperty("name", config.label)
                addProperty("baseUrl", config.baseUrl)
                addProperty("model", config.model)
                addProperty("apiKey", config.apiKey)
            }
            val ciphertext = encryptItem(key, id, payload.toString().toByteArray(Charsets.UTF_8))
                ?: return@withContext false
            val result = engine.syncKeys(listOf(EngineKeyPush(id, ciphertext)))
                ?: return@withContext false
            applyResult(app, state, key, result)
            true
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
