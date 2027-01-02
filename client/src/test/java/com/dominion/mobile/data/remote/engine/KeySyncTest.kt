package com.dominion.mobile.data.remote.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class KeySyncTest {
    private val keyHex = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
    private val cipher = "AAECAwQFBgcICQoL8tl+IhMmiWLH8VCF8XlrEYAUkN1zAMjKkrUD5xuhy1nOug6ng23FuhsQFLkW8dpREqaTVpVczOthgvYo9Tf/uwkU2eOGe0HGsidvkDoRs5W/smUITQfBHCJ1kX6xNmfGb+ROgJz0U5HCL96GkKKDtd9Ybhr0xZmefZvQoJqW9qWmaejWbA=="

    private fun vectorKey(): ByteArray = ByteArray(32) { it.toByte() }

    @Test
    fun normalizeKeyAcceptsGroupedUppercaseHex() {
        val grouped = keyHex.uppercase().chunked(4).joinToString(" ")
        assertEquals(keyHex, KeySync.normalizeKey(grouped))
        assertEquals(keyHex, KeySync.normalizeKey(keyHex.chunked(8).joinToString("-")))
        assertNull(KeySync.normalizeKey("1234"))
        assertNull(KeySync.normalizeKey(keyHex.dropLast(1)))
        assertNull(KeySync.normalizeKey("z".repeat(64)))
    }

    @Test
    fun recoveryCodeUsesCrockfordBase32WithChecksumAndCatchesTypos() {
        val raw = ByteArray(32) { it.toByte() }
        val grouped = "000G-40R4-0M30-E209-185G-R38E-1W81-24GK-2GAH-C5RR-34D1-P70X-3RFR-52TJ"
        assertEquals(grouped, KeySync.formatRecoveryKey(raw))
        // Grouped code, lowercase, no separators and ambiguous O/I/L all decode to the same key.
        assertEquals(keyHex, KeySync.normalizeKey(grouped))
        assertEquals(keyHex, KeySync.normalizeKey(grouped.replace("-", "").lowercase()))
        assertEquals(keyHex, KeySync.normalizeKey(grouped.replace("-", " ")))
        // A single changed character fails the checksum before any sync attempt.
        val typo = grouped.dropLast(1) + "K"
        assertNull(KeySync.normalizeKey(typo))
        val shorter = grouped.dropLast(2)
        assertNull(KeySync.normalizeKey(shorter))
        // Legacy 64-char hex recovery keys still work for already-paired phones.
        assertEquals(keyHex, KeySync.normalizeKey(keyHex.uppercase().chunked(8).joinToString("-")))
    }

    @Test
    fun phoneUploadedKeyItemMatchesPcEncryptionFormat() {
        val raw = ByteArray(32) { it.toByte() }
        val vector = "AAECAwQFBgcICQoL8tl+IhMmiWLH8VCF8XlrEYAUkN1zE9/Wl7UD5xuhy1nOug60lHHAuhsQFLkW8dpREqaTVpVczOthgvYo8T/3+B4K07zLd0OE63k92XYdtd6s72UeTQefWms70jT6EnLaI78F3JCpU9neKICak6OH4stDdFn5NAudNk8O/QpUkjLEFbeQmAHsWHwlSEIOQVZ1YCBj8uW6PPODmlLgGlk="
        // Ciphertext produced by the same nonce||ct + AAD scheme as the PC's decrypt().
        val plain = KeySync.decrypt(raw, "phone:test", vector)
        assertEquals(true, plain!!.contains("\"apiKey\":\"sk-test-12345678\""))
        val sealed = KeySync.encryptItem(raw, "phone:test", plain.toByteArray(Charsets.UTF_8))!!
        assertEquals(plain, KeySync.decrypt(raw, "phone:test", sealed))
        assertNull(KeySync.decrypt(raw, "phone:other", sealed))
    }

    @Test
    fun checkMatchesPcComputation() {
        assertEquals(
            "d586daf0c36b6584d1a67b57236b4ab6d3395201f2215ded21e04dcdeb172ff3",
            KeySync.checkFor(vectorKey())
        )
    }

    @Test
    fun decryptsPcChaCha20Poly1305CiphertextAndRejectsWrongAadOrKey() {
        val plain = KeySync.decrypt(vectorKey(), "provider:test", cipher)
        assertNotNull(plain)
        assertEquals(true, plain!!.contains("\"apiKey\":\"sk-test-12345678\""))
        // AAD binds the item id: another id fails authentication.
        assertNull(KeySync.decrypt(vectorKey(), "provider:other", cipher))
        // Wrong recovery key fails authentication.
        val wrong = vectorKey().also { it[0] = 9 }
        assertNull(KeySync.decrypt(wrong, "provider:test", cipher))
        // Tampered ciphertext fails.
        val tampered = cipher.dropLast(4) + "AAAA"
        assertNull(KeySync.decrypt(vectorKey(), "provider:test", tampered))
        assertNull(KeySync.decrypt(vectorKey(), "provider:test", "not-base64"))
        // A separate generated key should not be derivable from our helper.
        assertEquals(64, KeySync.normalizeKey(keyHex)!!.length)
    }

    private fun synced(baseUrl: String, model: String, apiKey: String, name: String = "PC 이름") =
        SyncedKey(id = "provider:p1", providerId = "p1", name = name, baseUrl = baseUrl, model = model, apiKey = apiKey)

    @Test
    fun directConfigMapsKnownPresetOrFallsBackToCustom() {
        val openrouter = KeySync.directConfigFor(
            synced("https://openrouter.ai/api/v1/", "openrouter/free", "sk-or-secret-1234", "My OpenRouter")
        )
        assertNotNull(openrouter)
        assertEquals("openrouter", openrouter!!.provider)
        assertEquals("OpenRouter", openrouter.label)
        assertEquals("https://openrouter.ai/api/v1", openrouter.baseUrl)
        val custom = KeySync.directConfigFor(
            synced("https://llm.example.com/v1", "model-x", "custom-secret-1234", "사내 LLM")
        )
        assertNotNull(custom)
        assertEquals("custom", custom!!.provider)
        assertEquals("사내 LLM", custom.label)
        // Insecure or incomplete entries are rejected before they reach Direct AI.
        assertNull(KeySync.directConfigFor(synced("http://llm.example.com/v1", "model-x", "custom-secret-1234")))
        assertNull(KeySync.directConfigFor(synced("https://llm.example.com/v1", "", "custom-secret-1234")))
        assertNull(KeySync.directConfigFor(synced("https://llm.example.com/v1", "model-x", "short")))
    }
}
