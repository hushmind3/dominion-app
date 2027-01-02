package com.dominion.mobile.data.remote.engine

import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RelayClientTest {
    private val token = "deng_" + "a".repeat(43)
    private val secret = "a".repeat(64)
    private val relay = EngineRelayConfig("http://192.168.0.10:8787", "room12345678", secret)

    private fun session(relay: EngineRelayConfig? = this.relay, route: Boolean = false) = EngineSession(
        origin = "http://192.168.0.5:4317",
        name = "집 PC",
        token = token,
        deviceId = "123e4567-e89b-12d3-a456-426614174000",
        tier = "lan",
        pairedAt = 1L,
        fallbackOrigin = "https://house-pc.tail1234.ts.net",
        relay = relay,
        relayRoute = route
    ).validated()

    @Test
    fun relayConfigValidation() {
        assertEquals(relay, relay.validatedOrNull())
        assertEquals(
            "https://relay.example.com",
            EngineRelayConfig("https://relay.example.com/", "room12345678", secret).validatedOrNull()?.url
        )
        assertNull(EngineRelayConfig("ftp://relay.example.com", "room12345678", secret).validatedOrNull())
        assertNull(EngineRelayConfig("http://relay/../x", "room12345678", secret).validatedOrNull())
        assertNull(EngineRelayConfig("http://relay.example.com", "short", secret).validatedOrNull())
        assertNull(EngineRelayConfig("http://relay.example.com", "room12345678", "short").validatedOrNull())
        assertNull(EngineRelayConfig("http://relay.example.com", "room12345678", secret, "bad token").validatedOrNull())
        assertTrue(runCatching { session(relay = EngineRelayConfig("ftp://x", "room12345678", secret)) }.isFailure)
    }

    @Test
    fun relayIsPersistedButTransientRouteFlagIsNot() {
        val json = Gson().toJson(session(route = true))
        assertFalse(json.contains("relayRoute"))
        assertTrue(json.contains("room12345678"))
        val restored = Gson().fromJson(json, EngineSession::class.java)
        assertEquals(relay, restored.relay)
        assertFalse(restored.relayRoute)
        assertEquals("http://192.168.0.5:4317", restored.origin)
        assertFalse(session().toString().contains(secret))
        // The swapped-origin session keeps the relay config for off-LAN fallback.
        val swapped = session().alternate()
        assertEquals(relay, swapped?.relay)
    }

    @Test
    fun relayRouteSendsEnvelopeThroughTransportAndParsesIdentityRelay() = runBlocking {
        var relayCalls = 0
        var directCalls = 0
        var seenPath = ""
        var seenToken = ""
        val transport = object : EngineHttpTransport {
            override suspend fun execute(
                method: String, url: String, headers: Map<String, String>,
                body: String?, readTimeoutMs: Long, maxBytes: Int
            ): EngineHttpResponse {
                directCalls += 1
                throw IOException("direct_unavailable")
            }

            override suspend fun executeRelay(
                relay: EngineRelayConfig, token: String, method: String, path: String,
                headers: Map<String, String>, body: String?, readTimeoutMs: Long, maxBytes: Int
            ): EngineHttpResponse {
                relayCalls += 1
                seenPath = path
                seenToken = headers["Authorization"].orEmpty()
                assertEquals(this@RelayClientTest.token, token)
                return when (path) {
                    "/v1/identity" -> EngineHttpResponse(
                        200,
                        """{"soul":"S","user":"U","memory":"M","skills":"K","docs":"D","updatedAt":"t",""" +
                            """"relay":{"url":"http://192.168.0.10:8787/","room":"room12345678","secret":"$secret","token":""}}"""
                    )
                    "/v1/pc/memories/sync" -> EngineHttpResponse(200, """{"lamport":3,"items":[],"deletedIds":[]}""")
                    "/v1/pc/sync" -> EngineHttpResponse(200, """{"cursor":0,"lamport":0,"hasMore":false,"ops":[],"docs":{"soul":"S"},"relay":{"url":"http://192.168.0.10:8787","room":"room12345678","secret":"$secret","token":""}}""")
                    "/v1/pc/keys/sync" -> EngineHttpResponse(200, """{"enabled":false,"items":[]}""")
                    else -> EngineHttpResponse(404, """{"error":"not_found"}""")
                }
            }
        }
        val client = EnginePairingClient(transport)
        val routed = session(route = true)
        val docs = client.identityDocs(routed)
        assertEquals(0, directCalls)
        assertEquals(1, relayCalls)
        assertEquals("/v1/identity", seenPath)
        assertEquals("Bearer $token", seenToken)
        assertEquals("S", docs.soul)
        assertEquals(relay, docs.relay)
        // Follow-up paired calls also travel through the relay envelope.
        val synced = client.syncDocs(routed, 0L, 0L, emptyList())
        assertEquals(relay, synced.relay)
        assertEquals("S", synced.docs["soul"])
        val memories = client.syncMemories(routed, 0L, emptyList())
        assertEquals(3L, memories.lamport)
        assertEquals("/v1/pc/memories/sync", seenPath)
        val keys = client.syncKeys(routed)
        assertFalse(keys.enabled)
        assertEquals("/v1/pc/keys/sync", seenPath)
        assertEquals(4, relayCalls)
        // Without relayRoute the direct transport is used (and fails here).
        val failed = runCatching { client.identityDocs(session(route = false)) }
        assertTrue(failed.isFailure)
        assertEquals(1, directCalls)
        assertEquals(4, relayCalls)
    }

    @Test
    fun relayKeyDerivationMatchesPcVector() {
        assertEquals(
            "6df3e811c7386235fa020d3bd3c957ef76d0b6770d751ebfe60d912b2fd559b8",
            RelayCrypto.relayKey(token).joinToString("") { "%02x".format(it) }
        )
    }

    @Test
    fun relayRequestIsEndToEndEncryptedAndResponseOpensOnlyWithSameTokenAndReqId() {
        val reqId = "123e4567-e89b-12d3-a456-426614174000"
        val inner = """{"v":1,"ts":1,"method":"GET","path":"/v1/identity","headers":{"Authorization":"Bearer $token"}}"""
        val sealed = RelayCrypto.sealRequest(token, reqId, inner)
        // Relay-visible JSON leaks neither path nor bearer token.
        assertFalse(sealed.contains("/v1/identity"))
        assertFalse(sealed.contains(token))
        assertTrue(sealed.contains(reqId))
        val json = com.google.gson.JsonParser.parseString(sealed).asJsonObject
        val data = json.get("data").asString
        val key = RelayCrypto.relayKey(token)
        val opened = RelayCrypto.decrypt(key, "dominion-relay-v1:req:$reqId", data)
        assertEquals(inner, String(opened!!, Charsets.UTF_8))
        // Wrong request id (AAD) or wrong token fails authentication.
        assertNull(RelayCrypto.decrypt(key, "dominion-relay-v1:req:other", data))
        val otherKey = RelayCrypto.relayKey(token.dropLast(1) + "b")
        assertNull(RelayCrypto.decrypt(otherKey, "dominion-relay-v1:req:$reqId", data))
        // PC response sealed with the same derived key opens now; AAD prevents replay into another id.
        val responseInner = """{"status":200,"body":"{\"ok\":true}"}"""
        val responseData = RelayCrypto.encrypt(key, "dominion-relay-v1:resp:$reqId", responseInner.toByteArray())
        val responseBody = """{"reqId":"$reqId","data":"$responseData"}"""
        assertEquals(responseInner, RelayCrypto.openResponse(token, reqId, responseBody))
        assertNull(RelayCrypto.openResponse(token, "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", responseBody))
        assertNull(RelayCrypto.openResponse(token.dropLast(1) + "b", reqId, responseBody))
    }
}
