package com.dominion.mobile.data.remote.engine

import com.dominion.mobile.data.remote.CloudCompletionRequest
import com.dominion.mobile.data.remote.CloudCompletionResponse
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val CONTROL_READ_MS = 15_000L
private const val INFERENCE_READ_MS = 120_000L
private const val JSON_LIMIT = 16 * 1024
// CloudCompletionResponse.content may be up to 16,000 chars (≤ 64 KB UTF-8).
private const val COMPLETION_LIMIT = 96 * 1024
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private val UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

internal data class EngineHttpResponse(val code: Int, val body: String)

/** Seam for pairing-flow tests; production uses [OkHttpEngineTransport]. */
internal interface EngineHttpTransport {
    suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        readTimeoutMs: Long,
        maxBytes: Int
    ): EngineHttpResponse

    /** Sends one end-to-end encrypted request through the self-hosted relay. */
    suspend fun executeRelay(
        relay: EngineRelayConfig,
        token: String,
        method: String,
        path: String,
        headers: Map<String, String>,
        body: String?,
        readTimeoutMs: Long,
        maxBytes: Int
    ): EngineHttpResponse = throw IOException("relay_unsupported")
}

/**
 * The only OkHttp instance used for engine traffic. Redirects and SSL
 * redirects are disabled, connection retries are off and every response body
 * is read with a hard byte cap. URLs are always built from an origin that
 * passed [EngineUrlPolicy].
 */
internal class PcUnreachable(cause: IOException) : IOException("pc_unreachable", cause)

internal class OkHttpEngineTransport : EngineHttpTransport {
    private val baseClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    private val inferenceClient = baseClient.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(130, TimeUnit.SECONDS)
        .build()

    override suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        readTimeoutMs: Long,
        maxBytes: Int
    ): EngineHttpResponse = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url)
        headers.forEach { (name, value) -> builder.header(name, value) }
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(
                (body ?: "{}").toByteArray(Charsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE)
            )
            else -> throw IllegalArgumentException("method")
        }
        val client = if (readTimeoutMs >= INFERENCE_READ_MS) inferenceClient else baseClient
        val connected = java.util.concurrent.atomic.AtomicBoolean(false)
        val call = client.newBuilder().addNetworkInterceptor { chain ->
            connected.set(true)
            chain.proceed(chain.request())
        }.build().newCall(builder.build())
        val result = try { call.execute() } catch (failure: IOException) {
            // Any failure before OkHttp reached its network interceptor happened
            // during DNS/TCP/TLS connect: the request was never sent, so it is
            // safe to surface as PcUnreachable and queue/retry later.
            if (!connected.get() && !call.isCanceled()) {
                throw PcUnreachable(failure)
            }
            throw failure
        }
        result.use { response ->
            val output = java.io.ByteArrayOutputStream()
            response.body?.byteStream()?.use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    if (output.size() + read > maxBytes) throw IOException("response_too_large")
                    output.write(chunk, 0, read)
                }
            }
            EngineHttpResponse(response.code, output.toString("UTF-8"))
        }
    }

    override suspend fun executeRelay(
        relay: EngineRelayConfig,
        token: String,
        method: String,
        path: String,
        headers: Map<String, String>,
        body: String?,
        readTimeoutMs: Long,
        maxBytes: Int
    ): EngineHttpResponse = withContext(Dispatchers.IO) {
        val forwarded = JsonObject()
        headers.forEach { (name, value) ->
            if (name.equals("Accept", true) || name.equals("Content-Type", true) || name.equals("Authorization", true)) {
                forwarded.addProperty(name, value)
            }
        }
        val reqId = java.util.UUID.randomUUID().toString()
        val inner = JsonObject().apply {
            addProperty("v", 1)
            addProperty("ts", System.currentTimeMillis())
            addProperty("method", method)
            addProperty("path", path)
            add("headers", forwarded)
            addProperty("body", body ?: "")
            addProperty("timeoutMs", readTimeoutMs)
        }
        val envelope = JsonObject().apply {
            addProperty("ciphertext", RelayCrypto.sealRequest(token, reqId, inner.toString()))
            addProperty("timeoutMs", readTimeoutMs)
        }
        val builder = Request.Builder()
            .url(relay.url + "/relay/" + relay.room + "/request")
            .header("X-Relay-Secret", relay.secret)
            .post(envelope.toString().toRequestBody(JSON_MEDIA_TYPE))
        if (relay.token.isNotBlank()) builder.header("X-Relay-Token", relay.token)
        val readSeconds = (readTimeoutMs / 1000 + 15).coerceAtLeast(20)
        val client = baseClient.newBuilder()
            .readTimeout(readSeconds, TimeUnit.SECONDS)
            .callTimeout(readSeconds + 10, TimeUnit.SECONDS)
            .build()
        val result = try {
            client.newCall(builder.build()).execute()
        } catch (failure: IOException) {
            throw IOException("relay_unreachable", failure)
        }
        result.use { response ->
            val limit = maxBytes * 2 + 64 * 1024
            val output = java.io.ByteArrayOutputStream()
            response.body?.byteStream()?.use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    if (output.size() + read > limit) throw IOException("response_too_large")
                    output.write(chunk, 0, read)
                }
            }
            if (response.code != 200) throw IOException("relay_http_${response.code}")
            val root = runCatching { JsonParser.parseString(output.toString("UTF-8")) }.getOrNull()
            val obj = root?.takeIf { it.isJsonObject }?.asJsonObject ?: throw IOException("relay_invalid_response")
            val outerStatus = obj.get("status")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                ?: throw IOException("relay_invalid_response")
            if (outerStatus != 200) throw IOException("relay_rejected_$outerStatus")
            val relayBody = obj.get("body")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                ?: throw IOException("relay_invalid_response")
            val plain = RelayCrypto.openResponse(token, reqId, relayBody)
                ?: throw IOException("relay_decrypt_failed")
            val innerRoot = runCatching { JsonParser.parseString(plain) }.getOrNull()
            val innerObj = innerRoot?.takeIf { it.isJsonObject }?.asJsonObject ?: throw IOException("relay_invalid_response")
            val status = innerObj.get("status")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                ?: throw IOException("relay_invalid_response")
            val text = innerObj.get("body")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: ""
            EngineHttpResponse(status, text)
        }
    }
}

class EnginePairingClient internal constructor(
    private val transport: EngineHttpTransport = OkHttpEngineTransport()
) {
    private val gson = Gson()

    private suspend fun send(
        method: String,
        origin: String,
        path: String,
        token: String? = null,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        readTimeoutMs: Long = CONTROL_READ_MS,
        maxBytes: Int = JSON_LIMIT,
        relaySession: EngineSession? = null
    ): EngineHttpResponse {
        val all = linkedMapOf<String, String>()
        all["Accept"] = "application/json"
        if (body != null) all["Content-Type"] = "application/json; charset=utf-8"
        if (token != null) all["Authorization"] = "Bearer $token"
        all.putAll(headers)
        val relay = relaySession?.takeIf { it.relayRoute }?.relay
        if (relay != null) {
            return transport.executeRelay(
                relay, relaySession.token, method, path, all, body, readTimeoutMs, maxBytes
            )
        }
        return transport.execute(method, origin + path, all, body, readTimeoutMs, maxBytes)
    }

    private fun errorCode(response: EngineHttpResponse): String {
        val parsed = runCatching {
            val root = JsonParser.parseString(response.body)
            if (!root.isJsonObject) return@runCatching null
            val element = root.asJsonObject.get("error") ?: return@runCatching null
            if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return@runCatching null
            element.asString.takeIf { it.matches(Regex("[a-z_]{1,64}")) }
        }.getOrNull()
        return parsed ?: "http_error"
    }

    private fun parseObject(body: String): JsonObject {
        val root = runCatching { JsonParser.parseString(body) }.getOrNull()
        if (root == null || !root.isJsonObject) throw EngineRequestException(200, "invalid_response")
        return root.asJsonObject
    }

    private fun JsonObject.string(key: String): String? {
        val element = get(key) ?: return null
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        return if (primitive.isString) primitive.asString else null
    }

    private fun JsonObject.long(key: String): Long? {
        val element = get(key) ?: return null
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        if (!primitive.isNumber) return null
        val raw = primitive.asString
        if (!Regex("^-?(0|[1-9][0-9]{0,18})$").matches(raw)) return null
        return raw.toLongOrNull()
    }

    /**
     * `GET /api/health`. Without a token only the public minimum is read; with
     * a token the PC must answer `authenticated:true`. `api_version != 1` is
     * surfaced as `update_required` so the UI stops with an update message.
     */
    suspend fun health(
        origin: String,
        token: String? = null,
        lanEnabled: Boolean = false,
        allowCustomHttps: Boolean = false,
        relaySession: EngineSession? = null
    ): EngineHealth {
        val base = EngineUrlPolicy.normalize(origin, lanEnabled, allowCustomHttps)
        require(base == origin) { "invalid_origin" }
        if (token != null) require(EngineSession.validToken(token)) { "invalid_token" }
        val response = send("GET", base, "/api/health", token = token, relaySession = relaySession)
        if (response.code == 401) {
            val code = errorCode(response).takeIf { it == "revoked" } ?: "unauthorized"
            throw EngineRequestException(401, code)
        }
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val obj = parseObject(response.body)
        val status = obj.string("status") ?: throw EngineRequestException(200, "invalid_response")
        val apiVersion = obj.long("api_version") ?: throw EngineRequestException(200, "invalid_response")
        val name = obj.string("name") ?: throw EngineRequestException(200, "invalid_response")
        if (status != "ok" || name.isEmpty() || name.length > 64 || name.any { it.isISOControl() }) {
            throw EngineRequestException(200, "invalid_response")
        }
        if (apiVersion != 1L) throw EngineRequestException(200, "update_required")
        val authenticated = obj.get("authenticated")?.let { element ->
            if (element.isJsonPrimitive && element.asJsonPrimitive.isBoolean) element.asBoolean else null
        } ?: false
        if (token != null && !authenticated) throw EngineRequestException(200, "invalid_response")
        return EngineHealth(status, apiVersion.toInt(), name, authenticated)
    }

    /** Tailscale Serve (https ts.net) or same-Wi-Fi LAN http origin. */
    private fun normalizeOrigin(origin: String): String =
        if (origin.startsWith("http://")) EngineUrlPolicy.normalize(origin, lanEnabled = true)
        else EngineUrlPolicy.normalize(origin)

    suspend fun startPair(
        origin: String,
        code: String,
        deviceId: String,
        deviceName: String,
        appVersion: String
    ): PairStartResponse {
        val base = normalizeOrigin(origin)
        require(base == origin) { "invalid_origin" }
        require(validPairCode(code)) { "invalid_pair" }
        require(runCatching { UUID.fromString(deviceId).toString() == deviceId }.getOrDefault(false)) { "invalid_device" }
        val name = sanitizeDeviceName(deviceName) ?: throw IllegalArgumentException("invalid_device_name")
        require(appVersion.matches(Regex("[A-Za-z0-9._-]{1,32}"))) { "invalid_app_version" }
        val body = JsonObject().apply {
            addProperty("v", 1)
            addProperty("code", code)
            addProperty("device_id", deviceId)
            addProperty("device_name", name)
            addProperty("app", "dominion-app")
            addProperty("app_version", appVersion)
        }.toString()
        val response = send("POST", base, "/api/pair/start", body = body)
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val obj = parseObject(response.body)
        val requestId = obj.string("request_id")
            ?.takeIf { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }
            ?: throw EngineRequestException(200, "invalid_response")
        val pollToken = obj.string("poll_token")?.takeIf(::validPollToken)
            ?: throw EngineRequestException(200, "invalid_response")
        val expiresIn = obj.long("expires_in") ?: throw EngineRequestException(200, "invalid_response")
        if (expiresIn !in 1..300) throw EngineRequestException(200, "invalid_response")
        return PairStartResponse(requestId, pollToken, expiresIn.toInt())
    }

    suspend fun pollStatus(origin: String, requestId: String, pollToken: String): PairStatusResponse {
        val base = normalizeOrigin(origin)
        require(base == origin) { "invalid_origin" }
        require(runCatching { UUID.fromString(requestId).toString() == requestId }.getOrDefault(false)) { "invalid_request" }
        require(validPollToken(pollToken)) { "invalid_poll_token" }
        val response = send(
            "GET",
            base,
            "/api/pair/status?request_id=$requestId",
            headers = mapOf("X-Pair-Token" to pollToken)
        )
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val obj = parseObject(response.body)
        return when (val status = obj.string("status")) {
            "pending" -> PairStatusResponse("pending")
            "approved" -> {
                val token = obj.string("device_token")?.takeIf(EngineSession::validToken)
                    ?: throw EngineRequestException(200, "invalid_response")
                PairStatusResponse("approved", token)
            }
            else -> throw EngineRequestException(200, "invalid_response")
        }
    }

    suspend fun revoke(session: EngineSession): Unit {
        require(EngineSession.validToken(session.token)) { "invalid_token" }
        val base = EngineUrlPolicy.normalizeForTier(session.origin, session.tier)
        require(base == session.origin) { "invalid_origin" }
        val response = send("POST", base, "/api/pair/revoke", token = session.token, body = "{}", relaySession = session)
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val status = parseObject(response.body).string("status")
        if (status != "revoked") throw EngineRequestException(200, "invalid_response")
    }

    /** Pulls the PC owner persona and bounded documents for automatic phone sync. */
    suspend fun identityDocs(session: EngineSession): EngineIdentityDocs {
        require(EngineSession.validToken(session.token)) { "invalid_token" }
        val base = EngineUrlPolicy.normalizeForTier(session.origin, session.tier)
        require(base == session.origin) { "invalid_origin" }
        val response = send("GET", base, "/v1/identity", token = session.token, maxBytes = 256 * 1024, relaySession = session)
        if (response.code == 401) {
            val code = errorCode(response).takeIf { it == "revoked" } ?: "unauthorized"
            throw EngineRequestException(401, code)
        }
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val obj = parseObject(response.body)
        fun text(key: String) = obj.string(key)?.takeIf { it.isNotBlank() } ?: ""
        val relay = parseRelay(obj.get("relay"))
        return EngineIdentityDocs(
            soul = text("soul"),
            user = text("user"),
            memory = text("memory"),
            skills = text("skills"),
            docs = text("docs"),
            updatedAt = text("updatedAt"),
            relay = relay
        )
    }

    /** Bidirectional identity/document sync: push local ops, pull merged heads. */
    suspend fun syncDocs(
        session: EngineSession,
        cursor: Long,
        lamport: Long,
        ops: List<EngineSyncOp>
    ): EngineSyncResult {
        require(EngineSession.validToken(session.token)) { "invalid_token" }
        val base = EngineUrlPolicy.normalizeForTier(session.origin, session.tier)
        require(base == session.origin) { "invalid_origin" }
        val payload = JsonObject().apply {
            addProperty("cursor", cursor)
            addProperty("lamport", lamport)
            add("ops", JsonArray().apply {
                ops.take(50).forEach { op ->
                    add(JsonObject().apply {
                        addProperty("doc", op.doc)
                        addProperty("value", op.value)
                        addProperty("lamport", op.lamport)
                        addProperty("opId", op.opId)
                        addProperty("updatedAt", op.updatedAt)
                    })
                }
            })
        }
        val response = send(
            "POST", base, "/v1/pc/sync", token = session.token,
            body = payload.toString(), maxBytes = 512 * 1024, relaySession = session
        )
        if (response.code == 401) {
            val code = errorCode(response).takeIf { it == "revoked" } ?: "unauthorized"
            throw EngineRequestException(401, code)
        }
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val root = parseObject(response.body)
        val nextCursor = root.long("cursor") ?: throw EngineRequestException(200, "invalid_response")
        val nextLamport = root.long("lamport") ?: 0L
        val hasMore = root.get("hasMore")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false
        val docs = LinkedHashMap<String, String>()
        root.get("docs")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (key, value) ->
            if (key in setOf("soul", "user", "memory", "skills", "docs") && value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                docs[key] = value.asString
            }
        }
        if (docs.isEmpty()) throw EngineRequestException(200, "invalid_response")
        val remoteOps = ArrayList<EngineSyncOp>()
        root.get("ops")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val doc = obj.string("doc") ?: return@forEach
            val value = obj.string("value") ?: return@forEach
            val opLamport = obj.long("lamport") ?: return@forEach
            val opId = obj.string("opId") ?: return@forEach
            remoteOps.add(EngineSyncOp(doc, value, opLamport, opId, obj.string("updatedAt") ?: ""))
        }
        val relay = parseRelay(root.get("relay"))
        return EngineSyncResult(nextCursor, nextLamport, hasMore, docs, remoteOps, relay)
    }

    private fun parseRelay(element: com.google.gson.JsonElement?): EngineRelayConfig? {
        val obj = element?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return EngineRelayConfig(
            url = obj.string("url") ?: "",
            room = obj.string("room") ?: "",
            secret = obj.string("secret") ?: "",
            token = obj.string("token") ?: ""
        ).validatedOrNull()
    }

    /** Bidirectional structured memory sync: push local edits/deletes, pull merged live items. */
    suspend fun syncMemories(
        session: EngineSession,
        lamport: Long,
        items: List<EngineMemoryPush>
    ): EngineMemorySyncResult {
        require(EngineSession.validToken(session.token)) { "invalid_token" }
        val base = EngineUrlPolicy.normalizeForTier(session.origin, session.tier)
        require(base == session.origin) { "invalid_origin" }
        val payload = JsonObject().apply {
            addProperty("lamport", lamport)
            add("items", JsonArray().apply {
                items.take(300).forEach { op ->
                    add(JsonObject().apply {
                        addProperty("id", op.id)
                        addProperty("text", op.text)
                        addProperty("characterId", op.characterId)
                        addProperty("lamport", op.lamport)
                        addProperty("opId", op.opId)
                        addProperty("updatedAt", op.updatedAt)
                        addProperty("deleted", op.deleted)
                    })
                }
            })
        }
        val response = send(
            "POST", base, "/v1/pc/memories/sync", token = session.token,
            body = payload.toString(), maxBytes = 2 * 1024 * 1024, readTimeoutMs = 30_000L,
            relaySession = session
        )
        if (response.code == 401) {
            val code = errorCode(response).takeIf { it == "revoked" } ?: "unauthorized"
            throw EngineRequestException(401, code)
        }
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val root = parseObject(response.body)
        val nextLamport = root.long("lamport") ?: 0L
        val remoteItems = ArrayList<EngineMemoryItem>()
        root.get("items")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val id = obj.string("id") ?: return@forEach
            val text = obj.string("text") ?: return@forEach
            remoteItems.add(
                EngineMemoryItem(
                    id = id,
                    text = text,
                    characterId = obj.string("characterId") ?: "",
                    lamport = obj.long("lamport") ?: 0L,
                    source = obj.string("source") ?: "",
                    updatedAt = obj.string("updatedAt") ?: ""
                )
            )
        }
        val deleted = HashSet<String>()
        root.get("deletedIds")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) deleted.add(element.asString)
        }
        return EngineMemorySyncResult(nextLamport, remoteItems, deleted)
    }

    /** Pull end-to-end encrypted API-key items from the paired PC. */
    suspend fun syncKeys(
        session: EngineSession,
        push: List<EngineKeyPush> = emptyList()
    ): EngineKeySyncResult {
        require(EngineSession.validToken(session.token)) { "invalid_token" }
        val base = EngineUrlPolicy.normalizeForTier(session.origin, session.tier)
        require(base == session.origin) { "invalid_origin" }
        val payload = JsonObject().apply {
            add("push", JsonArray().apply {
                push.take(5).forEach { item ->
                    add(JsonObject().apply {
                        addProperty("id", item.id)
                        addProperty("ciphertext", item.ciphertext)
                    })
                }
            })
        }
        val response = send(
            "POST", base, "/v1/pc/keys/sync", token = session.token,
            body = payload.toString(), maxBytes = 512 * 1024, readTimeoutMs = 30_000L, relaySession = session
        )
        if (response.code == 401) {
            val code = errorCode(response).takeIf { it == "revoked" } ?: "unauthorized"
            throw EngineRequestException(401, code)
        }
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val root = parseObject(response.body)
        val enabled = root.get("enabled")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false
        if (!enabled) return EngineKeySyncResult(false, "", emptyList())
        val check = root.string("check") ?: throw EngineRequestException(200, "invalid_response")
        val remote = ArrayList<EngineKeyItem>()
        root.get("items")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val id = obj.string("id") ?: return@forEach
            val ciphertext = obj.string("ciphertext") ?: return@forEach
            remote.add(
                EngineKeyItem(
                    id = id,
                    ciphertext = ciphertext,
                    lamport = obj.long("lamport") ?: 0L,
                    updatedAt = obj.string("updatedAt") ?: ""
                )
            )
        }
        return EngineKeySyncResult(true, check, remote)
    }

    /** Compatibility wrapper for callers that only need the PC SOUL. */
    suspend fun identitySoul(session: EngineSession): String = identityDocs(session).soul

    /** PC chat conversations visible to the paired phone. */
    suspend fun conversations(session: EngineSession): List<EngineConversation> {
        require(EngineSession.validToken(session.token)) { "invalid_token" }
        val base = EngineUrlPolicy.normalizeForTier(session.origin, session.tier)
        require(base == session.origin) { "invalid_origin" }
        val response = send("GET", base, "/v1/pc/conversations", token = session.token, maxBytes = 512 * 1024, relaySession = session)
        if (response.code == 401) {
            val code = errorCode(response).takeIf { it == "revoked" } ?: "unauthorized"
            throw EngineRequestException(401, code)
        }
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val root = parseObject(response.body)
        val array = root.get("conversations")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw EngineRequestException(200, "invalid_response")
        val result = ArrayList<EngineConversation>(array.size())
        for (element in array) {
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val id = obj.string("id") ?: continue
            if (!UUID_REGEX.matches(id)) continue
            val title = (obj.string("title") ?: "새 대화").take(200)
            val updated = obj.get("updatedAt")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong ?: 0L
            result.add(EngineConversation(id, title, updated))
            if (result.size >= 200) break
        }
        return result
    }

    /** Messages of one PC chat conversation (for opening and continuing it). */
    suspend fun conversationMessages(session: EngineSession, sessionId: String): List<EngineSessionMessage> {
        require(EngineSession.validToken(session.token)) { "invalid_token" }
        require(UUID_REGEX.matches(sessionId)) { "invalid_request" }
        val base = EngineUrlPolicy.normalizeForTier(session.origin, session.tier)
        require(base == session.origin) { "invalid_origin" }
        val response = send(
            "GET",
            base,
            "/v1/pc/conversations/$sessionId/messages",
            token = session.token,
            maxBytes = 512 * 1024,
            relaySession = session
        )
        if (response.code == 401) {
            val code = errorCode(response).takeIf { it == "revoked" } ?: "unauthorized"
            throw EngineRequestException(401, code)
        }
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        val root = parseObject(response.body)
        val array = root.get("messages")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw EngineRequestException(200, "invalid_response")
        val result = ArrayList<EngineSessionMessage>(array.size())
        for (element in array) {
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val id = obj.string("id") ?: continue
            val role = obj.string("role") ?: continue
            if (role != "user" && role != "assistant") continue
            val content = obj.string("content") ?: continue
            if (content.isBlank() || content.length > 16000) continue
            val createdAt = obj.get("createdAt")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong ?: 0L
            result.add(EngineSessionMessage(id, role, content, createdAt))
        }
        return result
    }

    suspend fun complete(session: EngineSession, request: CloudCompletionRequest): CloudCompletionResponse {
        require(EngineSession.validToken(session.token)) { "invalid_token" }
        val validated = request.validated()
        val base = EngineUrlPolicy.normalizeForTier(session.origin, session.tier)
        require(base == session.origin) { "invalid_origin" }
        val response = send(
            "POST",
            base,
            "/v1/chat/completions",
            token = session.token,
            body = gson.toJson(validated),
            readTimeoutMs = INFERENCE_READ_MS,
            maxBytes = COMPLETION_LIMIT,
            relaySession = session
        )
        if (response.code == 401) {
            val code = errorCode(response).takeIf { it == "revoked" } ?: "unauthorized"
            throw EngineRequestException(401, code)
        }
        if (response.code == 429) throw EngineRequestException(429, "rate_limited")
        if (response.code != 200) throw EngineRequestException(response.code, errorCode(response))
        return runCatching { gson.fromJson(response.body, CloudCompletionResponse::class.java) }
            .getOrNull()
            ?: throw EngineRequestException(200, "invalid_response")
    }
}
