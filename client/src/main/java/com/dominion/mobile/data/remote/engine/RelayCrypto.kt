package com.dominion.mobile.data.remote.engine

import com.google.gson.JsonParser
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption for self-hosted relay envelopes.
 *
 * The phone and the PC derive the same key from the paired device token's
 * SHA-256 hash (the PC stores only that hash): the PC never knows the token,
 * and the relay only sees `{deviceId, reqId, data}` ciphertext plus room
 * metadata. Requests bind `reqId` and responses bind their own AAD; the PC
 * additionally checks freshness and replays.
 */
internal object RelayCrypto {
    private const val KEY_LABEL = "dominion-relay-key-v1"
    private const val REQUEST_AAD = "dominion-relay-v1:req:"
    private const val RESPONSE_AAD = "dominion-relay-v1:resp:"

    internal fun relayKey(token: String): ByteArray {
        val tokenHash = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return MessageDigest.getInstance("SHA-256")
            .digest((KEY_LABEL + tokenHash).toByteArray(Charsets.UTF_8))
    }

    internal fun encrypt(key: ByteArray, aad: String, plaintext: ByteArray): String {
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext)
        return Base64.getEncoder().encodeToString(nonce + ciphertext)
    }

    internal fun decrypt(key: ByteArray, aad: String, encoded: String): ByteArray? = runCatching {
        val raw = Base64.getDecoder().decode(encoded)
        if (raw.size < 12 + 16) return null
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(raw, 0, 12))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        cipher.doFinal(raw, 12, raw.size - 12)
    }.getOrNull()

    /** Seals the inner request JSON as `{reqId, data}` for the relay. */
    internal fun sealRequest(token: String, reqId: String, inner: String): String {
        val data = encrypt(relayKey(token), REQUEST_AAD + reqId, inner.toByteArray(Charsets.UTF_8))
        return "{\"reqId\":\"$reqId\",\"data\":\"$data\"}"
    }

    /** Opens the PC's sealed response body; null on wrong token, id or tamper. */
    internal fun openResponse(token: String, reqId: String, relayBody: String): String? {
        val root = runCatching { JsonParser.parseString(relayBody) }.getOrNull()
        val obj = root?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val id = obj.get("reqId")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        if (id != reqId) return null
        val data = obj.get("data")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        val plain = decrypt(relayKey(token), RESPONSE_AAD + reqId, data) ?: return null
        return String(plain, Charsets.UTF_8)
    }
}
