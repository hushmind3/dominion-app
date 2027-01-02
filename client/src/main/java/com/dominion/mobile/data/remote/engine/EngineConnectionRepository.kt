package com.dominion.mobile.data.remote.engine

import com.dominion.mobile.data.remote.CloudCompletionRequest
import com.dominion.mobile.data.remote.CloudCompletionResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * UI-facing engine connection state. Deliberately carries no token: the only
 * credential lives in [EngineSessionStorage] (encrypted) and inside the
 * repository's in-flight calls. `toString()` of every variant is token-free.
 */
sealed interface EngineUiState {
    data object Unpaired : EngineUiState
    data object Checking : EngineUiState
    data class Pending(val requestId: String, val name: String, val expiresAt: Long) : EngineUiState
    data class Connected(val name: String, val origin: String, val tier: String) : EngineUiState
    data class Error(val code: String, val message: String) : EngineUiState
}

enum class ProbeResult { Connected, Offline, Revoked, Unpaired }

/** Local engine connection state machine (docs/TAILSCALE-PLAN.md 부록 A). */
class EngineConnectionRepository(
    private val storage: EngineSessionStorage,
    private val client: EnginePairingClient = EnginePairingClient(),
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    private val pollIntervalMs: Long = 2_000L,
    private val appVersion: String = "0.1.0"
) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<EngineUiState> = _state.asStateFlow()

    private fun connected(session: EngineSession): EngineUiState =
        EngineUiState.Connected(session.name, session.origin, session.tier)

    private fun initialState(): EngineUiState =
        runCatching { storage.load() }.getOrNull()?.let(::connected) ?: EngineUiState.Unpaired

    private fun restoreState() {
        _state.value = runCatching { storage.load() }.getOrNull()?.let(::connected) ?: EngineUiState.Unpaired
    }

    /** Current stored session including its token; never expose this to UI state or logs. */
    fun current(): EngineSession? = runCatching { storage.load() }.getOrNull()

    /** Local account namespace `"local:<deviceId>"` for the current engine session. */
    fun localAccountId(): String? = current()?.let { "local:" + it.deviceId }

    /**
     * Step 1 manual URL + token. Validates through [EngineUrlPolicy], verifies
     * `GET /api/health` with the bearer token, then saves the session.
     */
    suspend fun connectManual(
        url: String,
        token: String,
        lanEnabled: Boolean,
        allowCustomHttps: Boolean
    ): Boolean = lock.withLock {
        _state.value = EngineUiState.Checking
        val trimmedToken = token.trim()
        val origin: String
        val tier: String
        try {
            origin = EngineUrlPolicy.normalize(url.trim(), lanEnabled, allowCustomHttps)
            require(EngineSession.validToken(trimmedToken)) { "invalid_token" }
            tier = EngineUrlPolicy.tierOf(origin)
        } catch (error: IllegalArgumentException) {
            _state.value = EngineUiState.Error("invalid_input", "invalid_input")
            return@withLock false
        }
        try {
            val health = client.health(origin, trimmedToken, lanEnabled, allowCustomHttps)
            if (!health.authenticated) throw EngineRequestException(200, "invalid_response")
            val session = EngineSession(
                origin = origin,
                name = health.name,
                token = trimmedToken,
                deviceId = storage.deviceId(),
                tier = tier,
                pairedAt = nowSeconds()
            ).validated()
            storage.save(session)
            _state.value = connected(session)
            true
        } catch (cancelled: CancellationException) {
            restoreState()
            throw cancelled
        } catch (error: EngineRequestException) {
            _state.value = EngineUiState.Error(error.code, error.code)
            false
        } catch (error: IOException) {
            _state.value = EngineUiState.Error("offline", "offline")
            false
        } catch (error: Exception) {
            _state.value = EngineUiState.Error("invalid_response", "invalid_response")
            false
        }
    }

    /**
     * Step 2 QR/direct-code pairing: start → 2s polling until approved/denied/
     * expired. An existing session is replaced only after the new token was
     * received and stored; any failure keeps the previous stored session.
     */
    suspend fun pair(payload: PairPayload, deviceName: String): Boolean = lock.withLock {
        val name = sanitizeDeviceName(deviceName)
        if (name == null) {
            _state.value = EngineUiState.Error("invalid_input", "invalid_input")
            return@withLock false
        }
        val origin = try {
            EngineUrlPolicy.normalize(payload.url)
        } catch (error: IllegalArgumentException) {
            _state.value = EngineUiState.Error("invalid_input", "invalid_input")
            return@withLock false
        }
        performPairLocked(origin, "tailscale", payload.code, payload.exp, payload.name, name)
    }

    /**
     * Same-Wi-Fi pairing from mDNS discovery: no QR, no Tailscale app, no typed
     * address. The discovered origin is already an RFC1918 `http://ip:port`
     * address produced by the PC's own `_dominion._tcp` advertisement.
     */
    suspend fun pairDiscovered(
        origin: String,
        code: String,
        exp: Long,
        name: String,
        deviceName: String,
        fallbackOrigin: String? = null
    ): Boolean = lock.withLock {
        val device = sanitizeDeviceName(deviceName)
        if (device == null) {
            _state.value = EngineUiState.Error("invalid_input", "invalid_input")
            return@withLock false
        }
        val normalized = runCatching { EngineUrlPolicy.normalize(origin, lanEnabled = true) }.getOrNull()
        if (normalized == null || normalized != origin || !origin.startsWith("http://")) {
            _state.value = EngineUiState.Error("invalid_input", "invalid_input")
            return@withLock false
        }
        val pairName = name.takeIf {
            it.isNotEmpty() && it.length <= 40 && it.none(Char::isISOControl) && it.trim() == it
        }
        if (pairName == null || !validPairCode(code) || exp !in 1..4_102_444_800L) {
            _state.value = EngineUiState.Error("invalid_input", "invalid_input")
            return@withLock false
        }
        val fallback = if (fallbackOrigin == null) null else {
            val valid = runCatching {
                EngineUrlPolicy.normalizeForTier(fallbackOrigin, "tailscale") == fallbackOrigin
            }.getOrDefault(false)
            if (!valid || fallbackOrigin == normalized) {
                _state.value = EngineUiState.Error("invalid_input", "invalid_input")
                return@withLock false
            }
            fallbackOrigin
        }
        performPairLocked(normalized, "lan", code, exp, pairName, device, fallback)
    }

    private suspend fun performPairLocked(
        origin: String,
        tier: String,
        code: String,
        exp: Long,
        displayName: String,
        deviceName: String,
        fallbackOrigin: String? = null
    ): Boolean {
        if (exp <= nowSeconds()) {
            _state.value = EngineUiState.Error("code_expired", "code_expired")
            return false
        }
        _state.value = EngineUiState.Checking
        try {
            val start = client.startPair(origin, code, storage.deviceId(), deviceName, appVersion)
            _state.value = EngineUiState.Pending(start.requestId, displayName, exp)
            var issuedToken: String? = null
            var lastTransient: IOException? = null
            while (issuedToken == null) {
                if (nowSeconds() > exp) break
                try {
                    val status = client.pollStatus(origin, start.requestId, start.pollToken)
                    lastTransient = null
                    if (status.status == "approved") {
                        issuedToken = status.deviceToken
                            ?: throw EngineRequestException(200, "invalid_response")
                    }
                } catch (error: EngineRequestException) {
                    // Terminal answers: 403 denied/bad_poll_token, 410 expired_or_consumed, 429...
                    _state.value = EngineUiState.Error(error.code, error.code)
                    return false
                } catch (error: IOException) {
                    // A dropped phone network does not invalidate the pending code.
                    lastTransient = error
                }
                if (issuedToken != null) break
                val remainingSeconds = exp - nowSeconds()
                if (remainingSeconds < 0) break
                delay(minOf(pollIntervalMs, remainingSeconds * 1000 + 1).coerceAtLeast(0L))
            }
            val token = issuedToken
            if (token == null) {
                val code = if (lastTransient != null) "offline" else "expired"
                _state.value = EngineUiState.Error(code, code)
                return false
            }
            // Refresh the PC display name with the newly issued token. This is
            // best-effort: token delivery already succeeded, so keep the QR name.
            var finalName = displayName
            try {
                val health = client.health(origin, token, lanEnabled = tier == "lan")
                if (health.authenticated) finalName = health.name
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // keep displayName
            }
            val session = EngineSession(
                origin = origin,
                name = finalName,
                token = token,
                deviceId = storage.deviceId(),
                tier = tier,
                pairedAt = nowSeconds(),
                fallbackOrigin = fallbackOrigin
            ).validated()
            storage.save(session)
            _state.value = connected(session)
            return true
        } catch (cancelled: CancellationException) {
            restoreState()
            throw cancelled
        } catch (error: EngineRequestException) {
            _state.value = EngineUiState.Error(error.code, error.code)
            return false
        } catch (error: IOException) {
            _state.value = EngineUiState.Error("offline", "offline")
            return false
        } catch (error: Exception) {
            _state.value = EngineUiState.Error("invalid_response", "invalid_response")
            return false
        }
    }

    /** Remember which of the session's two origins is currently reachable. */
    private fun persistActive(session: EngineSession) {
        runCatching { storage.save(session) }
        _state.value = connected(session)
    }

    /**
     * Try the stored origin first; on a network failure (never on an HTTP
     * error) retry the alternate origin (LAN ↔ Tailscale ts.net). A working
     * alternate becomes the new primary for subsequent calls.
     */
    private suspend fun <T> withFailover(
        session: EngineSession,
        block: suspend (EngineSession) -> T
    ): T {
        return try {
            block(session)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: EngineRequestException) {
            throw error
        } catch (error: IOException) {
            var last = error
            val alternate = session.alternate()
            if (alternate != null) {
                try {
                    val result = block(alternate)
                    persistActive(alternate)
                    return result
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (request: EngineRequestException) {
                    throw request
                } catch (retry: IOException) {
                    last = retry
                }
            }
            // Off-LAN and without Tailscale: use the self-hosted relay learned
            // from the PC's /v1/identity response.
            if (session.relay != null) {
                return block(session.copy(relayRoute = true))
            }
            throw last
        }
    }

    /**
     * 60s session probe. 401 revoked/unauthorized clears the stored session;
     * network errors keep the offline session intact, while the alternate
     * origin (e.g. Tailscale) is tried automatically outside the home Wi-Fi.
     */
    suspend fun probe(): ProbeResult = lock.withLock {
        val session = runCatching { storage.load() }.getOrNull()
        if (session == null) {
            _state.value = EngineUiState.Unpaired
            return@withLock ProbeResult.Unpaired
        }
        try {
            val health = try {
                client.health(
                    session.origin,
                    session.token,
                    lanEnabled = session.tier == "lan",
                    allowCustomHttps = session.tier == "https"
                )
            } catch (error: EngineRequestException) {
                throw error
            } catch (error: IOException) {
                val alternate = session.alternate()
                if (alternate != null) {
                    try {
                        val reachable = client.health(
                            alternate.origin,
                            alternate.token,
                            lanEnabled = alternate.tier == "lan",
                            allowCustomHttps = alternate.tier == "https"
                        )
                        persistActive(alternate)
                        reachable
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (request: EngineRequestException) {
                        throw request
                    } catch (retry: IOException) {
                        if (session.relay == null) throw retry
                        client.health(
                            session.origin, session.token,
                            lanEnabled = session.tier == "lan",
                            allowCustomHttps = session.tier == "https",
                            relaySession = session.copy(relayRoute = true)
                        )
                    }
                } else if (session.relay != null) {
                    client.health(
                        session.origin, session.token,
                        lanEnabled = session.tier == "lan",
                        allowCustomHttps = session.tier == "https",
                        relaySession = session.copy(relayRoute = true)
                    )
                } else {
                    throw error
                }
            }
            if (!health.authenticated) throw EngineRequestException(401, "unauthorized")
            if (_state.value !is EngineUiState.Connected) _state.value = connected(session)
            ProbeResult.Connected
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: EngineRequestException) {
            if (error.status == 401) {
                storage.clear()
                _state.value = EngineUiState.Error(error.code, error.code)
                ProbeResult.Revoked
            } else {
                if (_state.value !is EngineUiState.Connected) _state.value = connected(session)
                ProbeResult.Connected
            }
        } catch (error: IOException) {
            ProbeResult.Offline
        } catch (error: Exception) {
            ProbeResult.Offline
        }
    }

    /** Best-effort PC identity/documents fetch; errors never clear a paired session. */
    suspend fun identityDocs(): EngineIdentityDocs? {
        val session = current() ?: return null
        return try {
            val docs = withFailover(session) { client.identityDocs(it) }
            updateRelayConfig(docs.relay)
            docs
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Stores or clears the PC-advertised relay config on the paired session. */
    private fun updateRelayConfig(relay: EngineRelayConfig?) {
        val stored = runCatching { storage.load() }.getOrNull() ?: return
        if (stored.relay == relay) return
        runCatching { storage.save(stored.copy(relay = relay, relayRoute = false).validated()) }
    }

    /** Best-effort bidirectional document sync; null keeps local state and cursor. */
    suspend fun syncDocs(cursor: Long, lamport: Long, ops: List<EngineSyncOp>): EngineSyncResult? {
        val session = current() ?: return null
        return try {
            val result = withFailover(session) { client.syncDocs(it, cursor, lamport, ops) }
            updateRelayConfig(result.relay)
            result
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Best-effort structured memory sync; null keeps local memories and baseline. */
    suspend fun syncMemories(lamport: Long, items: List<EngineMemoryPush>): EngineMemorySyncResult? {
        val session = current() ?: return null
        return try {
            withFailover(session) { client.syncMemories(it, lamport, items) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Best-effort encrypted API-key pull; null keeps the local synced keys. */
    suspend fun syncKeys(push: List<EngineKeyPush> = emptyList()): EngineKeySyncResult? {
        val session = current() ?: return null
        return try {
            withFailover(session) { client.syncKeys(it, push) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Compatibility wrapper for callers that only need SOUL. */
    suspend fun identitySoul(): String? = identityDocs()?.soul?.takeIf { it.isNotBlank() }

    /** Best-effort PC conversation list; null means offline/unpaired, keep local state. */
    suspend fun conversations(): List<EngineConversation>? {
        val session = current() ?: return null
        return try {
            withFailover(session) { client.conversations(it) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Best-effort transcript of one PC conversation; null keeps local messages. */
    suspend fun conversationMessages(sessionId: String): List<EngineSessionMessage>? {
        val session = current() ?: return null
        if (!UUID_REGEX.matches(sessionId)) return null
        return try {
            withFailover(session) { client.conversationMessages(it, sessionId) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        val UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }

    /** Local inference call. 401 clears the session; every other failure keeps it. */
    suspend fun complete(request: CloudCompletionRequest, expected: EngineSession? = null): CloudCompletionResponse {
        val session = current() ?: throw EngineRequestException(401, "unauthorized")
        if (expected != null) check(session.token == expected.token && session.origin == expected.origin)
        return try {
            withFailover(session) { client.complete(it, request) }
        } catch (error: EngineRequestException) {
            if (error.status == 401) {
                lock.withLock {
                    storage.clear()
                    _state.value = EngineUiState.Error(error.code, error.code)
                }
            }
            throw error
        }
    }

    /** Disconnect: best-effort revoke on the PC, then always clear local storage. */
    suspend fun disconnect(): Boolean = lock.withLock {
        val session = runCatching { storage.load() }.getOrNull()
        if (session != null) {
            try {
                withFailover(session) { client.revoke(it) }
            } catch (cancelled: CancellationException) {
                storage.clear()
                _state.value = EngineUiState.Unpaired
                throw cancelled
            } catch (_: Exception) {
                // PC unreachable: local clear is authoritative; revoke on PC later.
            }
        }
        storage.clear()
        _state.value = EngineUiState.Unpaired
        true
    }
}
