package com.dominion.mobile.data.remote

import com.dominion.mobile.data.remote.engine.parseDiscoveredService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EngineDiscoveryTest {
    private val code = "pair_" + "D".repeat(43)
    private fun attrs(
        v: String = "1",
        name: String = "집 PC",
        code: String = this.code,
        exp: String = "1300"
    ) = mapOf(
        "v" to v.toByteArray(),
        "name" to name.toByteArray(),
        "code" to code.toByteArray(),
        "exp" to exp.toByteArray()
    )

    @Test fun parsesPrivateLanDiscoveryWithLiveCode() {
        val pc = parseDiscoveredService("192.168.0.20", 4317, attrs(), nowSeconds = 1000)
        assertEquals("집 PC", pc?.name)
        assertEquals("http://192.168.0.20:4317", pc?.origin)
        assertEquals(code, pc?.code)
        assertEquals(1300L, pc?.exp)
        // Optional Tailscale origin from TXT `url` is kept as a fallback.
        val withFallback = attrs() + ("url" to "https://house-pc.tailxxxx.ts.net".toByteArray())
        assertEquals("https://house-pc.tailxxxx.ts.net", parseDiscoveredService("192.168.0.20", 4317, withFallback, 1000)?.fallbackOrigin)
        val badFallback = attrs() + ("url" to "http://house-pc.tailxxxx.ts.net".toByteArray())
        assertNull(parseDiscoveredService("192.168.0.20", 4317, badFallback, 1000)?.fallbackOrigin)
        // TXT keys are case-insensitive and values may carry UTF-8 names.
        val upper = attrs().entries.associate { it.key.uppercase() to it.value }
        assertEquals("집 PC", parseDiscoveredService("10.0.0.8", 4317, upper, 1000)?.name)
    }

    @Test fun rejectsExpiredMalformedAndNonPrivateServices() {
        assertNull(parseDiscoveredService("192.168.0.20", 4317, attrs(), nowSeconds = 1300))
        assertNull(parseDiscoveredService("8.8.8.8", 4317, attrs(), 1000))
        assertNull(parseDiscoveredService("100.64.1.2", 4317, attrs(), 1000))
        assertNull(parseDiscoveredService(null, 4317, attrs(), 1000))
        assertNull(parseDiscoveredService("192.168.0.20", 0, attrs(), 1000))
        assertNull(parseDiscoveredService("192.168.0.20", 4317, attrs(v = "2"), 1000))
        assertNull(parseDiscoveredService("192.168.0.20", 4317, attrs(code = "pair_short"), 1000))
        assertNull(parseDiscoveredService("192.168.0.20", 4317, attrs(name = ""), 1000))
        assertNull(parseDiscoveredService("192.168.0.20", 4317, attrs(exp = "soon"), 1000))
    }
}
