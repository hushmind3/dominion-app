package com.dominion.mobile.data.remote

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.dominion.mobile.data.local.EncryptedRecordStore
import com.dominion.mobile.data.remote.engine.EngineRequestException
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/** A user-owned OpenAI-compatible provider stored encrypted on this phone. */
data class DirectAiConfig(
    val provider: String = "",
    val label: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = ""
)

internal data class DirectProviderPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val needsBaseUrl: Boolean = false,
    val note: String = ""
)

internal val DIRECT_PROVIDER_PRESETS = listOf(
    DirectProviderPreset(
        id = "openrouter",
        label = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "openrouter/free",
        note = "무료 :free 모델은 분당 20회·하루 50회(크레딧 $10 이상 구매 이력이 있으면 1,000회)이며 무료 모델 입력은 제공자 정책에 따라 학습에 쓰일 수 있습니다."
    ),
    DirectProviderPreset(
        id = "groq",
        label = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "openai/gpt-oss-120b",
        note = "Groq 무료 API 키로 빠른 무료 모델을 쓸 수 있습니다. 한도는 Groq 계정 정책을 따릅니다."
    ),
    DirectProviderPreset(
        id = "gemini",
        label = "Google Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "",
        note = "AI Studio에서 발급한 무료 Gemini API 키를 넣고 사용할 모델 ID를 입력하세요. 무료 티어는 입력·출력이 Google 제품 개선에 사용됩니다."
    ),
    DirectProviderPreset(
        id = "deepseek",
        label = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat",
        note = "DeepSeek API 키로 사용합니다. 사용량·요금은 DeepSeek 계정 정책을 따릅니다."
    ),
    DirectProviderPreset(
        id = "custom",
        label = "직접 입력 (OpenAI 호환)",
        baseUrl = "",
        defaultModel = "",
        needsBaseUrl = true,
        note = "OpenAI 호환 /chat/completions 주소와 모델 ID를 직접 입력합니다."
    )
)

internal fun sanitizeDirectConfig(config: DirectAiConfig): DirectAiConfig? {
    val baseUrl = config.baseUrl.trim().trimEnd('/')
    val model = config.model.trim()
    val apiKey = config.apiKey.trim()
    val label = config.label.trim().take(40)
    if (baseUrl.length !in 8..300 || !baseUrl.startsWith("https://")) return null
    if (!model.matches(Regex("[A-Za-z0-9@._:/-]{1,160}"))) return null
    if (apiKey.length !in 8..512 || apiKey.any { it.isISOControl() || it.isWhitespace() }) return null
    if (config.provider.isBlank() || label.isEmpty()) return null
    return DirectAiConfig(config.provider, label, baseUrl, model, apiKey)
}

internal class DirectAiStore(context: Context) {
    private val store = EncryptedRecordStore(
        context.applicationContext,
        "dominion_direct_ai",
        DirectAiConfig::class.java
    )

    fun load(): DirectAiConfig? =
        runCatching { store.load() }.getOrNull()?.let(::sanitizeDirectConfig)

    fun save(config: DirectAiConfig) {
        val clean = sanitizeDirectConfig(config) ?: error("invalid_direct_provider")
        store.save(clean)
    }

    fun clear() {
        runCatching { store.clear() }
    }
}

internal class DirectAiClient {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(130, TimeUnit.SECONDS)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun complete(config: DirectAiConfig, request: CloudCompletionRequest): CloudCompletion {
        val messages = JsonArray()
        if (!request.identity.isNullOrBlank()) {
            messages.add(JsonObject().apply {
                addProperty("role", "system")
                addProperty("content", request.identity)
            })
        }
        request.messages.forEachIndexed { index, message ->
            val last = index == request.messages.lastIndex
            val images = request.images
            if (last && message.role == "user" && !images.isNullOrEmpty()) {
                val parts = JsonArray()
                parts.add(JsonObject().apply {
                    addProperty("type", "text")
                    addProperty("text", message.content)
                })
                images.filterNotNull().forEach { url ->
                    parts.add(JsonObject().apply {
                        addProperty("type", "image_url")
                        add("image_url", JsonObject().apply { addProperty("url", url) })
                    })
                }
                messages.add(JsonObject().apply {
                    addProperty("role", "user")
                    add("content", parts)
                })
            } else {
                messages.add(JsonObject().apply {
                    addProperty("role", message.role)
                    addProperty("content", message.content)
                })
            }
        }
        val payload = JsonObject().apply {
            addProperty("model", config.model)
            add("messages", messages)
            addProperty("max_tokens", request.max_tokens)
            addProperty("stream", false)
        }
        val httpRequest = Request.Builder()
            .url(config.baseUrl + "/chat/completions")
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        try {
            http.newCall(httpRequest).execute().use { response ->
                if (response.code == 401 || response.code == 403) {
                    throw EngineRequestException(response.code, "unauthorized")
                }
                if (response.code == 429) throw EngineRequestException(429, "rate_limited")
                if (!response.isSuccessful) {
                    throw EngineRequestException(response.code, if (response.code == 404) "model_unavailable" else "provider_error")
                }
                val input = response.body?.byteStream() ?: throw EngineRequestException(200, "invalid_response")
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (output.size() + read > 96 * 1024) throw EngineRequestException(200, "invalid_response")
                    output.write(buffer, 0, read)
                }
                val root = runCatching { JsonParser.parseString(output.toString("UTF-8")).asJsonObject }.getOrNull()
                    ?: throw EngineRequestException(200, "invalid_response")
                val message = root.getAsJsonArray("choices")?.firstOrNull()?.takeIf { it.isJsonObject }
                    ?.asJsonObject?.get("message")?.takeIf { it.isJsonObject }?.asJsonObject
                val content = message?.get("content")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString?.trim().orEmpty()
                if (content.isEmpty() || content.length > 16000) {
                    throw EngineRequestException(200, "invalid_response")
                }
                val returnedModel = root.get("model")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString?.takeIf { it.matches(Regex("[A-Za-z0-9@._:/-]{1,160}")) }
                    ?: config.model
                return CloudCompletion(returnedModel, content)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: EngineRequestException) {
            throw error
        } catch (_: java.io.IOException) {
            throw EngineRequestException(0, "offline")
        }
    }
}

/**
 * OpenRouter OAuth PKCE for the phone: a loopback callback server on
 * 127.0.0.1:<random port> receives OpenRouter's redirect after the user signs
 * in with Google; the app then exchanges the one-time code directly with
 * OpenRouter. The key is stored only on this phone in encrypted storage.
 */
internal class OpenRouterMobileOAuth(private val context: Context) {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun randomVerifier(): String =
        ByteArray(32).also { SecureRandom().nextBytes(it) }.let(::base64Url)

    private fun challenge(verifier: String): String =
        base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.UTF_8)))

    suspend fun connect(): DirectAiConfig {
        val verifier = randomVerifier()
        val codeChallenge = challenge(verifier)
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        try {
            server.soTimeout = 300_000
            val port = server.localPort
            val callback = "http://localhost:$port/callback"
            val authUrl = "https://openrouter.ai/auth?callback_url=" +
                Uri.encode(callback) +
                "&code_challenge=" + Uri.encode(codeChallenge) +
                "&code_challenge_method=S256"
            withContext(Dispatchers.Main) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.applicationContext.startActivity(intent)
            }
            val code = withContext(Dispatchers.IO) { awaitCallback(server) }
            if (code.isBlank()) throw EngineRequestException(400, "oauth_cancelled")
            val payload = JsonObject().apply {
                addProperty("code", code)
                addProperty("code_verifier", verifier)
                addProperty("code_challenge_method", "S256")
            }
            val request = Request.Builder()
                .url("https://openrouter.ai/api/v1/auth/keys")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            val key = withContext(Dispatchers.IO) {
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw EngineRequestException(response.code, "oauth_failed")
                    val body = response.body?.string().orEmpty()
                    val value = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
                        ?: throw EngineRequestException(200, "invalid_response")
                    value.get("key")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                        ?.asString?.trim()?.takeIf { it.length in 8..512 }
                        ?: throw EngineRequestException(200, "invalid_response")
                }
            }
            return sanitizeDirectConfig(
                DirectAiConfig(
                    provider = "openrouter",
                    label = "OpenRouter",
                    baseUrl = "https://openrouter.ai/api/v1",
                    model = "openrouter/free",
                    apiKey = key
                )
            ) ?: throw EngineRequestException(200, "invalid_response")
        } finally {
            runCatching { server.close() }
        }
    }

    private fun awaitCallback(server: ServerSocket): String {
        val deadline = System.currentTimeMillis() + 300_000L
        while (System.currentTimeMillis() < deadline) {
            val socket = try {
                server.accept()
            } catch (_: java.net.SocketTimeoutException) {
                break
            } catch (_: java.io.IOException) {
                break
            }
            socket.use { client ->
                client.soTimeout = 5_000
                val reader = client.getInputStream().bufferedReader(Charsets.UTF_8)
                val requestLine = reader.readLine().orEmpty()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val target = requestLine.split(' ').getOrNull(1).orEmpty()
                val ok = target.startsWith("/callback")
                val code = if (ok) {
                    val query = target.substringAfter('?', "")
                    query.split('&').firstOrNull { it.startsWith("code=") }
                        ?.substringAfter('=')?.let { URLDecoder.decode(it, "UTF-8") }.orEmpty()
                } else ""
                val body = if (ok) {
                    "<!doctype html><meta charset=utf-8><title>DOMINION</title><body style=\"font-family:sans-serif;text-align:center;padding:40px\"><h2>OpenRouter 연결 완료</h2><p>DOMINION 앱으로 돌아가세요. 이 창은 닫아도 됩니다.</p></body>"
                } else "not found"
                val status = if (ok) "200 OK" else "404 Not Found"
                val response = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\nConnection: close\r\n\r\n$body"
                runCatching { client.getOutputStream().write(response.toByteArray(Charsets.UTF_8)) }
                if (ok) return code
            }
        }
        return ""
    }
}
