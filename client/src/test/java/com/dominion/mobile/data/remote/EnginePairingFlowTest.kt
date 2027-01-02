package com.dominion.mobile.data.remote

import com.dominion.mobile.data.remote.engine.EngineConnectionRepository
import com.dominion.mobile.data.remote.engine.EngineHttpResponse
import com.dominion.mobile.data.remote.engine.EngineHttpTransport
import com.dominion.mobile.data.remote.engine.EnginePairingClient
import com.dominion.mobile.data.remote.engine.EngineRequestException
import com.dominion.mobile.data.remote.engine.EngineSession
import com.dominion.mobile.data.remote.engine.EngineSessionStorage
import com.dominion.mobile.data.remote.engine.EngineUiState
import com.dominion.mobile.data.remote.engine.PairPayload
import com.dominion.mobile.data.remote.engine.PcUnreachable
import com.dominion.mobile.data.remote.engine.ProbeResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private const val DEVICE_ID = "8f14e45f-ceea-467a-9e4a-1c8a2b3d4e5f"

private data class RecordedCall(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String?,
    val readTimeoutMs: Long,
    val maxBytes: Int
)

private class FakeTransport(private val handler: suspend (RecordedCall) -> EngineHttpResponse) : EngineHttpTransport {
    val calls = mutableListOf<RecordedCall>()
    override suspend fun execute(
        method: String, url: String, headers: Map<String, String>, body: String?,
        readTimeoutMs: Long, maxBytes: Int
    ): EngineHttpResponse {
        val call = RecordedCall(method, url, headers, body, readTimeoutMs, maxBytes)
        calls.add(call)
        return handler(call)
    }
}

private class MemoryStorage(initial: EngineSession? = null) : EngineSessionStorage {
    var session: EngineSession? = initial
    var clears = 0
    override fun load(): EngineSession? = session
    override fun save(session: EngineSession) { this.session = session }
    override fun clear() { session = null; clears++ }
    override fun deviceId(): String = DEVICE_ID
}

class EnginePairingFlowTest {
    private val origin = "https://house-pc.tailxxxx.ts.net"
    private val pollToken = "C".repeat(43)
    private val code = "pair_" + "D".repeat(43)
    private val deviceToken = "deng_" + "E".repeat(43)
    private val oldToken = "deng_" + "F".repeat(43)
    private val requestId = "0f8f7a52-3c5e-4c2b-9a21-4d5e6f7a8b9c"
    private val oldSession = EngineSession(origin, "old PC", oldToken, DEVICE_ID, "tailscale", 900).validated()
    private fun payload(exp: Long = 1300) = PairPayload(1, origin, code, exp, "집 PC")

    private fun okHealth(name: String = "집 PC", authenticated: Boolean = true) =
        """{"status":"ok","api_version":1,"name":"$name","authenticated":$authenticated}"""

    private fun started() = EngineHttpResponse(
        200, """{"request_id":"$requestId","poll_token":"$pollToken","expires_in":300}"""
    )

    @Test fun pairPendingApprovedStoresTokenAndStateNeverCarriesIt() = runBlocking {
        val statuses = ArrayDeque(listOf(
            EngineHttpResponse(200, """{"status":"pending"}"""),
            EngineHttpResponse(200, """{"status":"approved","device_token":"$deviceToken"}""")
        ))
        val transport = FakeTransport { call ->
            when {
                call.url == "$origin/api/pair/start" -> {
                    assertEquals("POST", call.method)
                    assertEquals("dominion-app", Regex("\"app\":\"([^\"]+)\"").find(call.body!!)?.groupValues?.get(1))
                    assertTrue(call.body!!.contains("\"code\":\"$code\""))
                    assertTrue(call.body!!.contains("\"device_id\":\"$DEVICE_ID\""))
                    started()
                }
                call.url == "$origin/api/pair/status?request_id=$requestId" -> {
                    assertEquals("GET", call.method)
                    assertEquals(pollToken, call.headers["X-Pair-Token"])
                    statuses.removeFirst()
                }
                call.url == "$origin/api/health" -> {
                    assertEquals("Bearer $deviceToken", call.headers["Authorization"])
                    EngineHttpResponse(200, okHealth())
                }
                else -> error("unexpected ${call.url}")
            }
        }
        val storage = MemoryStorage()
        val repo = EngineConnectionRepository(
            storage, EnginePairingClient(transport),
            nowSeconds = { 1000L }, pollIntervalMs = 0L, appVersion = "1.0.0"
        )
        assertTrue(repo.pair(payload(), "내 폰"))
        val saved = storage.session!!
        assertEquals(deviceToken, saved.token)
        assertEquals("tailscale", saved.tier)
        assertEquals(origin, saved.origin)
        assertEquals(DEVICE_ID, saved.deviceId)
        assertEquals("집 PC", saved.name)
        val state = repo.state.value
        assertTrue(state is EngineUiState.Connected)
        assertEquals("집 PC", (state as EngineUiState.Connected).name)
        assertFalse(state.toString().contains(deviceToken))
        assertFalse(repo.current().toString().contains(deviceToken))
        assertEquals(2, transport.calls.count { it.url.startsWith("$origin/api/pair/status") })
        // Tokens never travel in URLs.
        assertTrue(transport.calls.none { it.url.contains(deviceToken) || it.url.contains(pollToken) || it.url.contains(code) })
    }

    @Test fun pairStartAndPollFailuresNeverOverwriteTheExistingSession() = runBlocking {
        fun repoWith(handler: suspend (RecordedCall) -> EngineHttpResponse): Pair<EngineConnectionRepository, MemoryStorage> {
            val storage = MemoryStorage(oldSession)
            val repo = EngineConnectionRepository(
                storage, EnginePairingClient(FakeTransport(handler)),
                nowSeconds = { 1000L }, pollIntervalMs = 0L
            )
            return repo to storage
        }
        // 409 code_in_use
        val (repo409, storage409) = repoWith { EngineHttpResponse(409, """{"error":"code_in_use"}""") }
        assertFalse(repo409.pair(payload(), "폰"))
        assertEquals("code_in_use", (repo409.state.value as EngineUiState.Error).code)
        assertEquals(oldToken, storage409.session?.token)
        // 429 rate_limited
        val (repo429, storage429) = repoWith { EngineHttpResponse(429, """{"error":"rate_limited"}""") }
        assertFalse(repo429.pair(payload(), "폰"))
        assertEquals("rate_limited", (repo429.state.value as EngineUiState.Error).code)
        assertEquals(oldToken, storage429.session?.token)
        // 401 invalid_code
        val (repo401, storage401) = repoWith { EngineHttpResponse(401, """{"error":"invalid_code"}""") }
        assertFalse(repo401.pair(payload(), "폰"))
        assertEquals("invalid_code", (repo401.state.value as EngineUiState.Error).code)
        assertEquals(oldToken, storage401.session?.token)
        // 403 denied after polling
        val (repoDenied, storageDenied) = repoWith { call ->
            if (call.url.endsWith("/api/pair/start")) started()
            else EngineHttpResponse(403, """{"error":"denied"}""")
        }
        assertFalse(repoDenied.pair(payload(), "폰"))
        assertEquals("denied", (repoDenied.state.value as EngineUiState.Error).code)
        assertEquals(oldToken, storageDenied.session?.token)
        assertFalse(repoDenied.state.value.toString().contains(oldToken))
        // 410 after polling (expired/consumed token is never reissued)
        val (repo410, storage410) = repoWith { call ->
            if (call.url.endsWith("/api/pair/start")) started()
            else EngineHttpResponse(410, """{"error":"expired_or_consumed"}""")
        }
        assertFalse(repo410.pair(payload(), "폰"))
        assertEquals("expired_or_consumed", (repo410.state.value as EngineUiState.Error).code)
        assertEquals(oldToken, storage410.session?.token)
    }

    @Test fun localExpiredPayloadFailsBeforeAnyNetworkCall() = runBlocking {
        val transport = FakeTransport { error("no request expected") }
        val storage = MemoryStorage()
        val repo = EngineConnectionRepository(storage, EnginePairingClient(transport), nowSeconds = { 1000L }, pollIntervalMs = 0L)
        assertFalse(repo.pair(payload(exp = 999), "폰"))
        assertEquals("code_expired", (repo.state.value as EngineUiState.Error).code)
        assertTrue(transport.calls.isEmpty())
        assertNull(storage.session)
    }

    @Test fun transientPollFailureRetriesUntilApproved() = runBlocking {
        var polls = 0
        val transport = FakeTransport { call ->
            when {
                call.url.endsWith("/api/pair/start") -> started()
                call.url.contains("/api/pair/status") -> {
                    polls += 1
                    if (polls == 1) throw IOException("offline")
                    EngineHttpResponse(200, """{"status":"approved","device_token":"$deviceToken"}""")
                }
                call.url.endsWith("/api/health") -> EngineHttpResponse(200, okHealth())
                else -> error("unexpected ${call.url}")
            }
        }
        val storage = MemoryStorage()
        val repo = EngineConnectionRepository(storage, EnginePairingClient(transport), nowSeconds = { 1000L }, pollIntervalMs = 0L)
        assertTrue(repo.pair(payload(), "폰"))
        assertEquals(2, polls)
        assertEquals(deviceToken, storage.session?.token)
    }

    @Test fun disconnectRevokesAndClearsEvenWhenPcIsOffline() = runBlocking {
        val transport = FakeTransport { call ->
            assertEquals("$origin/api/pair/revoke", call.url)
            assertEquals("Bearer $oldToken", call.headers["Authorization"])
            EngineHttpResponse(200, """{"status":"revoked"}""")
        }
        val storage = MemoryStorage(oldSession)
        val repo = EngineConnectionRepository(storage, EnginePairingClient(transport), nowSeconds = { 1000L }, pollIntervalMs = 0L)
        assertTrue(repo.state.value is EngineUiState.Connected)
        assertTrue(repo.disconnect())
        assertNull(storage.session)
        assertEquals(EngineUiState.Unpaired, repo.state.value)
        assertEquals(1, transport.calls.size)

        val offlineTransport = FakeTransport { throw IOException("offline") }
        val offlineStorage = MemoryStorage(oldSession)
        val offlineRepo = EngineConnectionRepository(offlineStorage, EnginePairingClient(offlineTransport), nowSeconds = { 1000L })
        assertTrue(offlineRepo.disconnect())
        assertNull(offlineStorage.session)
        assertEquals(EngineUiState.Unpaired, offlineRepo.state.value)
        assertFalse(offlineRepo.state.value.toString().contains(oldToken))
    }

    @Test fun probeClearsOnRevokedAndKeepsSessionWhenOffline() = runBlocking {
        val revokedTransport = FakeTransport { call ->
            assertEquals("$origin/api/health", call.url)
            assertEquals("Bearer $oldToken", call.headers["Authorization"])
            EngineHttpResponse(401, """{"error":"revoked"}""")
        }
        val revokedStorage = MemoryStorage(oldSession)
        val revokedRepo = EngineConnectionRepository(revokedStorage, EnginePairingClient(revokedTransport), nowSeconds = { 1000L })
        assertEquals(ProbeResult.Revoked, revokedRepo.probe())
        assertNull(revokedStorage.session)
        assertEquals("revoked", (revokedRepo.state.value as EngineUiState.Error).code)

        val offlineTransport = FakeTransport { throw IOException("offline") }
        val offlineStorage = MemoryStorage(oldSession)
        val offlineRepo = EngineConnectionRepository(offlineStorage, EnginePairingClient(offlineTransport), nowSeconds = { 1000L })
        assertEquals(ProbeResult.Offline, offlineRepo.probe())
        assertEquals(oldToken, offlineStorage.session?.token)
        assertTrue(offlineRepo.state.value is EngineUiState.Connected)

        val okTransport = FakeTransport { call ->
            assertTrue(call.url.endsWith("/api/health"))
            if (call.headers["Authorization"] == "Bearer $oldToken") EngineHttpResponse(200, okHealth("집 PC"))
            else EngineHttpResponse(401, """{"error":"unauthorized"}""")
        }
        val okStorage = MemoryStorage(oldSession)
        val okRepo = EngineConnectionRepository(okStorage, EnginePairingClient(okTransport), nowSeconds = { 1000L })
        assertEquals(ProbeResult.Connected, okRepo.probe())
        assertEquals(oldToken, okStorage.session?.token)
    }

    @Test fun manualUrlTokenConnectEnforcesPolicyAndVerifiesHealth() = runBlocking {
        val transport = FakeTransport { call ->
            assertEquals("$origin/api/health", call.url)
            assertEquals("Bearer $deviceToken", call.headers["Authorization"])
            EngineHttpResponse(200, okHealth("집 PC"))
        }
        val storage = MemoryStorage()
        val repo = EngineConnectionRepository(storage, EnginePairingClient(transport), nowSeconds = { 1000L })
        assertTrue(repo.connectManual("https://house-pc.tailxxxx.ts.net/", deviceToken, lanEnabled = false, allowCustomHttps = false))
        val saved = storage.session!!
        assertEquals(origin, saved.origin)
        assertEquals("tailscale", saved.tier)
        assertEquals("집 PC", saved.name)
        assertEquals(DEVICE_ID, saved.deviceId)
        assertEquals(deviceToken, saved.token)
        assertTrue(repo.state.value is EngineUiState.Connected)
        assertFalse(repo.state.value.toString().contains(deviceToken))

        // Plain http LAN address is refused before any request when the toggle is off.
        val before = transport.calls.size
        assertFalse(repo.connectManual("http://192.168.0.10:4317", deviceToken, lanEnabled = false, allowCustomHttps = false))
        assertEquals("invalid_input", (repo.state.value as EngineUiState.Error).code)
        assertEquals(before, transport.calls.size)
        // A dapp_ cloud token is never accepted as an engine token.
        assertFalse(repo.connectManual(origin, "dapp_" + "A".repeat(43), lanEnabled = false, allowCustomHttps = false))
        assertEquals(before, transport.calls.size)
        // Stored session stays as the last successful connection.
        assertEquals(deviceToken, storage.session?.token)

        // LAN enabled: allowed and stored with tier "lan".
        val lanOrigin = "http://192.168.0.10:4317"
        val lanTransport = FakeTransport { call ->
            assertEquals("$lanOrigin/api/health", call.url)
            EngineHttpResponse(200, okHealth("집 PC"))
        }
        val lanStorage = MemoryStorage()
        val lanRepo = EngineConnectionRepository(lanStorage, EnginePairingClient(lanTransport), nowSeconds = { 1000L })
        assertTrue(lanRepo.connectManual(lanOrigin, deviceToken, lanEnabled = true, allowCustomHttps = false))
        assertEquals("lan", lanStorage.session?.tier)
        assertEquals(lanOrigin, lanStorage.session?.origin)

        // 401 unauthorized during manual connect does not save anything.
        val deniedTransport = FakeTransport { EngineHttpResponse(401, """{"error":"unauthorized"}""") }
        val deniedStorage = MemoryStorage()
        val deniedRepo = EngineConnectionRepository(deniedStorage, EnginePairingClient(deniedTransport), nowSeconds = { 1000L })
        assertFalse(deniedRepo.connectManual(origin, deviceToken, lanEnabled = false, allowCustomHttps = false))
        assertEquals("unauthorized", (deniedRepo.state.value as EngineUiState.Error).code)
        assertNull(deniedStorage.session)
    }

    @Test fun completeUsesLongTimeoutAndClearsSessionOn401() = runBlocking {
        val completion = """{"id":"chatcmpl-1","model":"mock/model-a","choices":[{"message":{"role":"assistant","content":"안녕하세요"}}]}"""
        var revoked = false
        val transport = FakeTransport { call ->
            assertEquals("$origin/v1/chat/completions", call.url)
            assertEquals("POST", call.method)
            assertEquals("Bearer $oldToken", call.headers["Authorization"])
            if (revoked) EngineHttpResponse(401, """{"error":"revoked"}""")
            else {
                assertEquals(120_000L, call.readTimeoutMs)
                assertTrue(call.maxBytes >= 64 * 1024)
                assertTrue(call.body!!.contains("\"model\":\"dominion/free-auto\""))
                EngineHttpResponse(200, completion)
            }
        }
        val storage = MemoryStorage(oldSession)
        val repo = EngineConnectionRepository(storage, EnginePairingClient(transport), nowSeconds = { 1000L })
        val request = CloudCompletionRequest("dominion/free-auto", listOf(CloudChatMessage("user", "안녕")), max_tokens = 128)
        val answer = repo.complete(request).verified("dominion/free-auto")
        assertEquals("안녕하세요", answer.content)
        assertEquals("mock/model-a", answer.model)
        assertEquals(oldToken, storage.session?.token)

        revoked = true
        val failure = runCatching { repo.complete(request) }.exceptionOrNull()
        assertTrue(failure is EngineRequestException)
        assertEquals(401, (failure as EngineRequestException).status)
        assertEquals("revoked", failure.code)
        assertNull(storage.session)
        assertEquals("revoked", (repo.state.value as EngineUiState.Error).code)
    }

    @Test fun pairDiscoveredUsesLanOriginWithoutQrOrTailscale() = runBlocking {
        val lanOrigin = "http://192.168.0.20:4317"
        val statuses = ArrayDeque(listOf(
            EngineHttpResponse(200, """{"status":"pending"}"""),
            EngineHttpResponse(200, """{"status":"approved","device_token":"$deviceToken"}""")
        ))
        val transport = FakeTransport { call ->
            when (call.url) {
                "$lanOrigin/api/pair/start" -> {
                    assertEquals("POST", call.method)
                    assertTrue(call.body!!.contains("\"code\":\"$code\""))
                    started()
                }
                "$lanOrigin/api/pair/status?request_id=$requestId" -> {
                    assertEquals("$pollToken", call.headers["X-Pair-Token"])
                    statuses.removeFirst()
                }
                "$lanOrigin/api/health" -> {
                    assertEquals("Bearer $deviceToken", call.headers["Authorization"])
                    EngineHttpResponse(200, okHealth("집 PC"))
                }
                else -> error("unexpected request ${call.url}")
            }
        }
        val storage = MemoryStorage()
        val repo = EngineConnectionRepository(
            storage, EnginePairingClient(transport), nowSeconds = { 1000L }, pollIntervalMs = 0L
        )
        assertTrue(repo.pairDiscovered(lanOrigin, code, 1300L, "집 PC", "내 폰"))
        val saved = storage.session!!
        assertEquals(lanOrigin, saved.origin)
        assertEquals("lan", saved.tier)
        assertEquals(deviceToken, saved.token)
        assertEquals("집 PC", saved.name)
        assertTrue(repo.state.value is EngineUiState.Connected)

        // Public, https or malformed discovery origins are rejected before any request.
        val before = transport.calls.size
        for (bad in listOf(
            "http://8.8.8.8:4317",
            "https://house-pc.tailxxxx.ts.net",
            "http://192.168.0.20:4317/path",
            "http://192.168.0.20"
        )) {
            assertFalse(bad, repo.pairDiscovered(bad, code, 1300L, "집 PC", "내 폰"))
            assertEquals("invalid_input", (repo.state.value as EngineUiState.Error).code)
        }
        assertFalse(repo.pairDiscovered(lanOrigin, code, 999L, "집 PC", "내 폰"))
        assertEquals("code_expired", (repo.state.value as EngineUiState.Error).code)
        assertEquals(before, transport.calls.size)
    }


    @Test fun pcConversationIdentityEndpointsAndSessionFieldAreValidated() = runBlocking {
        val session = EngineSession(origin, "집 PC", deviceToken, DEVICE_ID, "lan", 900).validated()
        val pcSessionId = "11111111-2222-4333-8444-555555555555"
        val transport = FakeTransport { call ->
            when (call.url) {
                "$origin/v1/pc/conversations" -> EngineHttpResponse(
                    200,
                    """{"conversations":[{"id":"$pcSessionId","title":"PC 대화","updatedAt":1700000000000},{"id":"not-a-uuid","title":"무시","updatedAt":1}]}"""
                )
                "$origin/v1/pc/conversations/$pcSessionId/messages" -> EngineHttpResponse(
                    200,
                    """{"messages":[{"id":"m1","role":"user","content":"PC 질문","createdAt":1700000000000},{"id":"m2","role":"tool","content":"무시","createdAt":1700000000001},{"id":"m3","role":"assistant","content":"PC 답변","createdAt":1700000001000}]}"""
                )
                "$origin/v1/identity" -> EngineHttpResponse(
                    200,
                    """{"soul":"PC SOUL","user":"# USER","memory":"# MEMORY","skills":"# SKILLS","docs":"# DOCS","updatedAt":"2027-01-02 00:00:00"}"""
                )
                else -> error("unexpected request ${call.url}")
            }
        }
        val client = EnginePairingClient(transport)
        val conversations = client.conversations(session)
        assertEquals(1, conversations.size)
        assertEquals(pcSessionId, conversations[0].id)
        assertEquals("PC 대화", conversations[0].title)
        assertEquals(1700000000000L, conversations[0].updatedAt)

        val messages = client.conversationMessages(session, pcSessionId)
        assertEquals(2, messages.size)
        assertEquals("PC 질문", messages[0].content)
        assertEquals("assistant", messages[1].role)

        val docs = client.identityDocs(session)
        assertEquals("PC SOUL", docs.soul)
        assertEquals("# SKILLS", docs.skills)
        assertEquals("# DOCS", docs.docs)

        val valid = CloudCompletionRequest(
            "dominion/free-auto", listOf(CloudChatMessage("user", "hi")), session_id = pcSessionId
        ).validated()
        assertEquals(pcSessionId, valid.session_id)
        for (bad in listOf("not-a-uuid", "11111111-2222-4333-8444-55555555555G", "")) {
            assertTrue(runCatching {
                CloudCompletionRequest(
                    "dominion/free-auto", listOf(CloudChatMessage("user", "hi")), session_id = bad
                ).validated()
            }.isFailure)
        }
    }


    @Test fun pairDiscoveredStoresTailscaleFallbackAndValidatesIt() = runBlocking {
        val lanOrigin = "http://192.168.0.20:4317"
        val tsOrigin = "https://house-pc.tailxxxx.ts.net"
        val statuses = ArrayDeque(listOf(
            EngineHttpResponse(200, """{"status":"approved","device_token":"$deviceToken"}""")
        ))
        val transport = FakeTransport { call ->
            when (call.url) {
                "$lanOrigin/api/pair/start" -> started()
                "$lanOrigin/api/pair/status?request_id=$requestId" -> statuses.removeFirst()
                "$lanOrigin/api/health" -> EngineHttpResponse(200, okHealth("집 PC"))
                else -> error("unexpected ${call.url}")
            }
        }
        val storage = MemoryStorage()
        val repo = EngineConnectionRepository(storage, EnginePairingClient(transport), nowSeconds = { 1000L }, pollIntervalMs = 0L)
        assertTrue(repo.pairDiscovered(lanOrigin, code, 1300L, "집 PC", "내 폰", tsOrigin))
        assertEquals(tsOrigin, storage.session?.fallbackOrigin)
        assertEquals(lanOrigin, storage.session?.origin)
        assertEquals("lan", storage.session?.tier)
        assertEquals(tsOrigin, storage.session?.alternate()?.origin)
        assertEquals("tailscale", storage.session?.alternate()?.tier)

        val before = transport.calls.size
        assertFalse(repo.pairDiscovered(lanOrigin, code, 1300L, "집 PC", "내 폰", "http://192.168.0.21:4317"))
        assertEquals("invalid_input", (repo.state.value as EngineUiState.Error).code)
        assertEquals(before, transport.calls.size)
    }

    @Test fun completeAndProbeFailOverBetweenLanAndTailscaleOrigins() = runBlocking {
        val lanOrigin = "http://192.168.0.20:4317"
        val tsOrigin = "https://house-pc.tailxxxx.ts.net"
        val session = EngineSession(lanOrigin, "집 PC", deviceToken, DEVICE_ID, "lan", 900, tsOrigin).validated()
        val completion = """{"id":"chatcmpl-1","model":"mock/model-a","choices":[{"message":{"role":"assistant","content":"밖에서도 답변"}}]}"""
        var lanCalls = 0
        var tsCalls = 0
        val transport = FakeTransport { call ->
            when {
                call.url.startsWith(lanOrigin) -> {
                    lanCalls++
                    throw PcUnreachable(IOException("unreachable"))
                }
                call.url == "$tsOrigin/v1/chat/completions" -> {
                    tsCalls++
                    assertEquals("Bearer $deviceToken", call.headers["Authorization"])
                    EngineHttpResponse(200, completion)
                }
                else -> error("unexpected ${call.url}")
            }
        }
        val storage = MemoryStorage(session)
        val repo = EngineConnectionRepository(storage, EnginePairingClient(transport), nowSeconds = { 1000L })
        val request = CloudCompletionRequest("dominion/free-auto", listOf(CloudChatMessage("user", "안녕")))
        assertEquals("밖에서도 답변", repo.complete(request).verified("dominion/free-auto").content)
        assertEquals(1, lanCalls)
        assertEquals(1, tsCalls)
        val active = storage.session!!
        assertEquals(tsOrigin, active.origin)
        assertEquals("tailscale", active.tier)
        assertEquals(lanOrigin, active.fallbackOrigin)

        // The next request uses the reachable Tailscale origin directly.
        assertEquals("밖에서도 답변", repo.complete(request).verified("dominion/free-auto").content)
        assertEquals(1, lanCalls)
        assertEquals(2, tsCalls)

        // Back home, probe falls back to LAN when Tailscale is unavailable.
        val probeTransport = FakeTransport { call ->
            when {
                call.url.startsWith(tsOrigin) -> throw PcUnreachable(IOException("no tailscale"))
                call.url == "$lanOrigin/api/health" -> EngineHttpResponse(200, okHealth("집 PC"))
                else -> error("unexpected ${call.url}")
            }
        }
        val backRepo = EngineConnectionRepository(storage, EnginePairingClient(probeTransport), nowSeconds = { 1000L })
        assertEquals(ProbeResult.Connected, backRepo.probe())
        assertEquals(lanOrigin, storage.session?.origin)
        assertEquals("lan", storage.session?.tier)
        assertEquals(tsOrigin, storage.session?.fallbackOrigin)
    }

}
