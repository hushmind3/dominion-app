package com.dominion.mobile.data.remote

import com.dominion.mobile.data.remote.engine.EngineSession
import com.dominion.mobile.data.remote.engine.EngineUrlPolicy
import com.dominion.mobile.data.remote.engine.PairPayload
import com.dominion.mobile.data.remote.engine.PairStartResponse
import com.dominion.mobile.data.remote.engine.PairStatusResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineContractTest {
    private fun token(prefix: String, fill: Char = 'A') = prefix + fill.toString().repeat(43)

    @Test fun tailscaleServeOriginsRequireHttpsAndTsNet() {
        assertEquals("https://house-pc.tailxxxx.ts.net",
            EngineUrlPolicy.normalize("https://house-pc.tailxxxx.ts.net"))
        assertEquals("https://house-pc.tailxxxx.ts.net",
            EngineUrlPolicy.normalize("https://House-PC.tailxxxx.ts.net:443/"))
        assertEquals("tailscale", EngineUrlPolicy.tierOf("https://house-pc.tailxxxx.ts.net"))
        for (bad in listOf(
            "http://house-pc.tailxxxx.ts.net",
            "ws://house-pc.tailxxxx.ts.net",
            "wss://house-pc.tailxxxx.ts.net",
            "http://house-pc.tailxxxx.ts.net:4317",
            "https://house-pc.tailxxxx.ts.net/path",
            "https://house-pc.tailxxxx.ts.net:444",
            "https://ts.net",
            "https://bad_host.tailxxxx.ts.net"
        )) {
            assertTrue(bad, runCatching { EngineUrlPolicy.normalize(bad) }.isFailure)
        }
    }

    @Test fun cleartextIsRejectedExceptExplicitPrivateLanWithToggle() {
        // Tailnet CGNAT, public IP and plain domains are always rejected.
        for (bad in listOf("http://100.64.1.2:4317", "http://100.127.255.254:4317", "http://8.8.8.8:4317", "http://example.com", "http://192.168.0.10", "http://10.0.0.1")) {
            assertTrue(bad, runCatching { EngineUrlPolicy.normalize(bad, lanEnabled = true) }.isFailure)
        }
        assertEquals("http://192.168.0.10:4317",
            EngineUrlPolicy.normalize("http://192.168.0.10:4317", lanEnabled = true))
        assertTrue(runCatching { EngineUrlPolicy.normalize("http://192.168.0.10:4317", lanEnabled = false) }.isFailure)
        assertEquals("http://10.1.2.3:8080", EngineUrlPolicy.normalize("http://10.1.2.3:8080", lanEnabled = true))
        assertEquals("http://172.16.0.1:1", EngineUrlPolicy.normalize("http://172.16.0.1:1", lanEnabled = true))
        assertEquals("http://172.31.255.254:65535", EngineUrlPolicy.normalize("http://172.31.255.254:65535", lanEnabled = true))
        assertTrue(runCatching { EngineUrlPolicy.normalize("http://172.32.0.1:4317", lanEnabled = true) }.isFailure)
        assertTrue(runCatching { EngineUrlPolicy.normalize("http://192.168.010.1:4317", lanEnabled = true) }.isFailure)
        assertEquals("lan", EngineUrlPolicy.tierOf("http://192.168.0.10:4317"))
        assertTrue(EngineUrlPolicy.isPrivateIpv4("192.168.0.10"))
        assertFalse(EngineUrlPolicy.isPrivateIpv4("100.64.1.2"))
        assertTrue(EngineUrlPolicy.isTailnetCgnatIpv4("100.64.1.2"))
    }

    @Test fun invalidUrlShapesAreRejected() {
        for (bad in listOf(
            "https://user@host.tailxxxx.ts.net",
            "https://house-pc.tailxxxx.ts.net?q=1",
            "https://house-pc.tailxxxx.ts.net#f",
            "https://house-pc.tailxxxx.ts.net\n",
            "https://house-pc.tailxxxx.ts.net/" + "a".repeat(200),
            "",
            "not a url",
            "ftp://house-pc.tailxxxx.ts.net"
        )) {
            assertTrue(bad, runCatching { EngineUrlPolicy.normalize(bad) }.isFailure)
        }
        assertTrue(runCatching { EngineUrlPolicy.normalize("https://house-pc.tailxxxx.ts.net/" + "a".repeat(180)) }.isFailure)
    }

    @Test fun customHttpsIsManualOnlyAndNeverIpOrLocalhost() {
        assertTrue(runCatching { EngineUrlPolicy.normalize("https://pc.example.com") }.isFailure)
        assertEquals("https://pc.example.com", EngineUrlPolicy.normalize("https://pc.example.com", allowCustomHttps = true))
        assertEquals("https", EngineUrlPolicy.tierOf("https://pc.example.com"))
        for (bad in listOf("https://localhost", "https://127.0.0.1", "https://100.64.1.2", "https://pc_example.com", "https://pc..example.com", "https://-bad.example.com", "https://a..example.com", "https://example")) {
            assertTrue(bad, runCatching { EngineUrlPolicy.normalize(bad, allowCustomHttps = true) }.isFailure)
        }
        assertEquals("wss://house-pc.tailxxxx.ts.net/ws", EngineUrlPolicy.websocketUrl("https://house-pc.tailxxxx.ts.net", "/ws"))
        assertEquals("ws://192.168.0.10:4317/ws", EngineUrlPolicy.websocketUrl("http://192.168.0.10:4317", "/ws"))
    }

    @Test fun engineTokensAndRedaction() {
        val valid = token("deng_")
        val cloud = token("dapp_")
        assertTrue(EngineSession.validToken(valid))
        assertFalse(EngineSession.validToken(cloud))
        assertFalse(EngineSession.validToken("deng_short"))
        assertFalse(EngineSession.validToken("deng_" + "A".repeat(44)))
        assertFalse(MobileSessionProtocol.validToken(valid))
        assertTrue(MobileSessionProtocol.validToken(cloud))

        val session = EngineSession("https://house-pc.tailxxxx.ts.net", "집 PC", valid,
            "8f14e45f-ceea-467a-9e4a-1c8a2b3d4e5f", "tailscale", 100)
        session.validated()
        assertFalse(session.toString().contains(valid))
        assertTrue(session.toString().contains("[redacted]"))
        assertFalse(PairStartResponse("8f14e45f-ceea-467a-9e4a-1c8a2b3d4e5f", "B".repeat(43), 300)
            .toString().contains("B".repeat(43)))
        assertFalse(PairStatusResponse("approved", valid).toString().contains(valid))
        assertTrue(runCatching {
            session.copy(origin = "http://192.168.0.10:4317", tier = "tailscale").validated()
        }.isFailure)
        assertTrue(runCatching { session.copy(deviceId = "not-a-uuid").validated() }.isFailure)
    }

    @Test fun pairPayloadAcceptsExactlyFiveValidatedKeys() {
        val code = token("pair_")
        val json = """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"집 PC"}"""
        val parsed = PairPayload.parse(json).getOrThrow()
        assertEquals(1, parsed.v)
        assertEquals("https://house-pc.tailxxxx.ts.net", parsed.url)
        assertEquals(code, parsed.code)
        assertEquals(1767227400L, parsed.exp)
        assertEquals("집 PC", parsed.name)
        val encoded = parsed.encode()
        assertEquals(json, encoded)
        assertEquals(parsed, PairPayload.parse(encoded).getOrThrow())

        // extra key, missing key, wrong version/type/values are rejected.
        val rejects = listOf(
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"집 PC","token":"deng_x"}""",
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400}""",
            """{"v":2,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"집 PC"}""",
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"집 PC","extra":null}""",
            """{"v":"1","url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"집 PC"}""",
            """{"v":1,"url":"http://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"집 PC"}""",
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"pair_short","exp":1767227400,"name":"집 PC"}""",
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":"1767227400","name":"집 PC"}""",
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":0,"name":"집 PC"}""",
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":""}""",
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"집\u0007PC"}""",
            """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"${"가".repeat(41)}"}""",
            "[]",
            "not json"
        )
        for (bad in rejects) {
            assertTrue(bad, PairPayload.parse(bad).isFailure)
        }
        // oversize payload (>512 bytes) rejected
        val huge = """{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"$code","exp":1767227400,"name":"${"a".repeat(400)}"}"""
        assertTrue(PairPayload.parse(huge).isFailure)
        assertNotNull(PairPayload.parse(json).getOrNull())
    }

    @Test fun pairPayloadAcceptsPrivateLanFallbackUrl() {
        val code = token("pair_")
        val payload = PairPayload(1, "https://house-pc.tailxxxx.ts.net", code, 1767227400L, "집 PC", "http://192.168.1.105:4317")
        val encoded = payload.encode()
        assertTrue(encoded.contains("\"lan_url\":\"http://192.168.1.105:4317\""))
        val parsed = PairPayload.parse(encoded).getOrThrow()
        assertEquals("http://192.168.1.105:4317", parsed.lanUrl)
        // Public IPs, ts.net URLs and wrong keys are rejected as LAN fallback.
        for (bad in listOf(
            encoded.replace("192.168.1.105", "8.8.8.8"),
            encoded.replace("http://192.168.1.105:4317", "https://house-pc.tailxxxx.ts.net"),
            encoded.replace("lan_url", "lanUrl")
        )) {
            assertTrue(bad, PairPayload.parse(bad).isFailure)
        }
    }
}
