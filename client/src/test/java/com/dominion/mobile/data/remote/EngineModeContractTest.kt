package com.dominion.mobile.data.remote

import com.dominion.mobile.data.remote.engine.EngineSession
import com.dominion.mobile.data.remote.engine.engineConnectionMode
import com.dominion.mobile.data.remote.engine.localAccountIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class EngineModeContractTest {
    @Test fun cloudSessionWinsAndLocalModeRequiresNoCloudSession() {
        assertEquals("cloud", engineConnectionMode(cloudSessionPresent = true, engineSessionPresent = true))
        assertEquals("cloud", engineConnectionMode(cloudSessionPresent = true, engineSessionPresent = false))
        assertEquals("local", engineConnectionMode(cloudSessionPresent = false, engineSessionPresent = true))
        assertEquals("disconnected", engineConnectionMode(cloudSessionPresent = false, engineSessionPresent = false))
    }

    @Test fun localAccountIdentityIsNamespacedByPhoneDeviceId() {
        val id = UUID.randomUUID().toString()
        assertEquals("local:$id", localAccountIdentity(id))
        assertTrue(localAccountIdentity(id).startsWith("local:"))
        assertNotEquals(localAccountIdentity(id), "local:" + UUID.randomUUID())
    }

    @Test fun cloudAndEngineTokensAreDisjoint() {
        val cloud = "dapp_" + "A".repeat(43)
        val engine = "deng_" + "B".repeat(43)
        assertTrue(MobileSessionProtocol.validToken(cloud))
        assertFalse(EngineSession.validToken(cloud))
        assertTrue(EngineSession.validToken(engine))
        assertFalse(MobileSessionProtocol.validToken(engine))
    }

    @Test fun localSessionRedactsTokenInToString() {
        val engine = EngineSession(
            "https://house-pc.tailxxxx.ts.net", "집 PC", "deng_" + "C".repeat(43),
            UUID.randomUUID().toString(), "tailscale", 1
        ).validated()
        assertEquals("tailscale", engine.tier)
        assertFalse(engine.toString().contains(engine.token))
    }
}
