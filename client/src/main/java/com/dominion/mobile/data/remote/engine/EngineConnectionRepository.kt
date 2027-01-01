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
        val tailscaleOrigin = try {
            EngineUrlPolicy.normalize(payload.url)
        } catch (error: IllegalArgumentException) {
            _state.value = EngineUiState.Error("invalid_input", "invalid_input")
            return@withLock false
        }
        val lanOrigin = payload.lanUrl?.let { raw ->
            runCatching { EngineUrlPolicy.normalize(raw, lanEnabled = true) }.getOrNull()
                ?.takeIf { it == raw && it.startsWith("http://") }
        }
        if (payload.exp <= nowSeconds()) {
            _state.value = EngineUiState.Error("code_expired", "code_expired")
            return@withLock false
        }
        _state.value = EngineUiState.Checking
        try {
            // Prefer same-Wi-Fi LAN (no Tailscale app needed), fall back to ts.net.
            val candidates = buildList {
                if (lanOrigin != null) add(lanOrigin to "lan")
                add(tailscaleOrigin to "tailscale")
            }
            var origin: String? = null
            var tier = "tailscale"
            var start: PairStartResponse? = null
            for ((candidate, candidateTier) in candidates) {
                try {
                    start = client.startPair(candidate, payload, storage.deviceId(), name, appVersion)
                    origin = candidate
                    tier = candidateTier
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: EngineRequestException) {
                    _state.value = EngineUiState.Error(error.code, error.code)
                    return@withLock false
                } catch (_: IOException) {
                    start = null
                }
            }
            if (start == null || origin == null) {
                _state.value = EngineUiState.Error("offline", "offline")
                return@withLock false
            }
            _state.value = EngineUiState.Pending(start.requestId, payload.name, payload.exp)
            var issuedToken: String? = null
            var lastTransient: IOException? = null
            while (issuedToken == null) {
                if (nowSeconds() > payload.exp) break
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
                    return@withLock false
                } catch (error: IOException) {
                    // A dropped phone network does not invalidate the pending code.
                    lastTransient = error
                }
                if (issuedToken != null) break
                val remainingSeconds = payload.exp - nowSeconds()
                if (remainingSeconds < 0) break
                delay(minOf(pollIntervalMs, remainingSeconds * 1000 + 1).coerceAtLeast(0L))
            }
            val token = issuedToken
            if (token == null) {
                val code = if (lastTransient != null) "offline" else "expired"
                _state.value = EngineUiState.Error(code, code)
                return@withLock false
            }
            // Refresh the PC display name with the newly issued token. This is
            // best-effort: token delivery already succeeded, so keep the QR name.
            var finalName = payload.name
            try {
                val health = client.health(origin, token, lanEnabled = tier == "lan")
                if (health.authenticated) finalName = health.name
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // keep payload.name
            }
            val session = EngineSession(
                origin = origin,
                name = finalName,
                token = token,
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
     * 60s session probe. 401 revoked/unauthorized clears the stored session;
     * network errors keep the offline session intact.
     */
    suspend fun probe(): ProbeResult = lock.withLock {
        val session = runCatching { storage.load() }.getOrNull()
        if (session == null) {
            _state.value = EngineUiState.Unpaired
            return@withLock ProbeResult.Unpaired
        }
        try {
            val health = client.health(
                session.origin,
                session.token,
                lanEnabled = session.tier == "lan",
                allowCustomHttps = session.tier == "https"
            )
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

    /** Best-effort PC SOUL fetch; errors never clear a paired session. */
    suspend fun identitySoul(): String? {
        val session = current() ?: return null
        return try {
            client.identitySoul(session)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Local inference call. 401 clears the session; every other failure keeps it. */
    suspend fun complete(request: CloudCompletionRequest, expected: EngineSession? = null): CloudCompletionResponse {
        val session = current() ?: throw EngineRequestException(401, "unauthorized")
        if (expected != null) check(session.token == expected.token && session.origin == expected.origin)
        return try {
            client.complete(session, request)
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
                client.revoke(session)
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
