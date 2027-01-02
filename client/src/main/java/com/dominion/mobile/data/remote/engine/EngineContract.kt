package com.dominion.mobile.data.remote.engine

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.UUID

/** A contract-level engine refusal. `code` is always a stable ASCII token, never a secret. */
class EngineRequestException(val status: Int, val code: String) : java.io.IOException(code)

/** PC identity/documents projected for the phone's local MD files. */
/** Self-hosted relay coordinates learned from the paired PC. */
data class EngineRelayConfig(
    val url: String,
    val room: String,
    val secret: String,
    val token: String = ""
) {
    fun validatedOrNull(): EngineRelayConfig? {
        val cleanUrl = url.trim().trimEnd('/')
        val okUrl = cleanUrl.length in 8..200 &&
            (cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) &&
            cleanUrl.none { it.isWhitespace() || it.isISOControl() || it == '?' || it == '#' || it == '@' } &&
            !cleanUrl.contains("..")
        val okRoom = room.matches(Regex("^[A-Za-z0-9_-]{8,64}$"))
        val okSecret = secret.matches(Regex("^[A-Za-z0-9_-]{16,128}$"))
        val okToken = token.length <= 256 && token.none { it.isISOControl() || it.isWhitespace() }
        return if (okUrl && okRoom && okSecret && okToken) copy(url = cleanUrl) else null
    }

    override fun toString(): String = "EngineRelayConfig(url=$url, room=$room, secret=[redacted])"
}

data class EngineIdentityDocs(
    val soul: String = "",
    val user: String = "",
    val memory: String = "",
    val skills: String = "",
    val docs: String = "",
    val updatedAt: String = "",
    val relay: EngineRelayConfig? = null
) {
    override fun toString(): String =
        "EngineIdentityDocs(soul=${soul.length}, user=${user.length}, memory=${memory.length}, skills=${skills.length}, docs=${docs.length})"
}

/** One document change in the paired phone <-> PC LWW op-log. */
data class EngineSyncOp(
    val doc: String,
    val value: String,
    val lamport: Long,
    val opId: String,
    val updatedAt: String = ""
)

/** Result of one bidirectional identity/document sync round. */
data class EngineSyncResult(
    val cursor: Long,
    val lamport: Long,
    val hasMore: Boolean,
    val docs: Map<String, String>,
    val ops: List<EngineSyncOp>,
    val relay: EngineRelayConfig? = null
)

/** One structured phone memory pushed to the PC memory ledger. */
data class EngineMemoryPush(
    val id: String,
    val text: String,
    val characterId: String,
    val lamport: Long,
    val opId: String,
    val updatedAt: String,
    val deleted: Boolean
)

/** One live merged memory item returned by the PC ledger. */
data class EngineMemoryItem(
    val id: String,
    val text: String,
    val characterId: String,
    val lamport: Long,
    val source: String,
    val updatedAt: String
)

/** Result of one phone <-> PC structured memory sync round. */
data class EngineMemorySyncResult(
    val lamport: Long,
    val items: List<EngineMemoryItem>,
    val deletedIds: Set<String>
)

/** One end-to-end encrypted API-key item from the PC key-sync ledger. */
data class EngineKeyItem(
    val id: String,
    val ciphertext: String,
    val lamport: Long,
    val updatedAt: String
)

/** One phone-uploaded encrypted key item pushed to the PC key ledger. */
data class EngineKeyPush(val id: String, val ciphertext: String)

/** Result of one phone <- PC encrypted key sync pull. */
data class EngineKeySyncResult(
    val enabled: Boolean,
    val check: String,
    val items: List<EngineKeyItem>
)

/** One PC chat session that the paired phone can list and continue. */
data class EngineConversation(val id: String, val title: String, val updatedAt: Long)
/** One transcript message of a PC chat session. */
data class EngineSessionMessage(val id: String, val role: String, val content: String, val createdAt: Long)

/**
 * Consumer-facing engine URL policy (docs/TAILSCALE-PLAN.md §2.1–2.2).
 *
 * Every engine request URL is derived from an origin that passed [normalize].
 * - `https://<machine>.<tailnet>.ts.net` (no port / 443) is the default Tailscale Serve tier.
 * - `http://<RFC1918 IPv4>:<explicit port>` is allowed only when `lanEnabled`.
 * - Manual `https://` custom domains are allowed only with `allowCustomHttps`.
 * Plain http to tailnet CGNAT or public hosts, ws/wss input, userinfo, query,
 * fragments, control characters and URLs longer than 200 chars are rejected.
 */
object EngineUrlPolicy {
    private val tsNetRegex = Regex(
        "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*\\.ts\\.net$"
    )
    private val domainRegex = Regex("^[a-z0-9.-]{4,253}$")
    private val ipv4Regex = Regex("^(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}$")
    private val portRegex = Regex("^[0-9]{1,5}$")

    private fun parseIpv4(host: String): List<Int>? {
        // Canonical dotted-decimal only: no leading zeros, no shorthand.
        if (!ipv4Regex.matches(host)) return null
        val parts = host.split('.').map { it.toIntOrNull() ?: return null }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return null
        return parts
    }

    private fun isPrivateParts(parts: List<Int>): Boolean {
        val first = parts[0]
        val second = parts[1]
        return first == 10 ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168)
    }

    /** RFC1918 IPv4 literal (10/8, 172.16/12, 192.168/16). */
    fun isPrivateIpv4(host: String): Boolean =
        parseIpv4(host.lowercase())?.let(::isPrivateParts) == true

    /** Tailnet CGNAT literal (100.64.0.0/10). Always rejected for cleartext. */
    fun isTailnetCgnatIpv4(host: String): Boolean {
        val parts = parseIpv4(host.lowercase()) ?: return false
        return parts[0] == 100 && parts[1] in 64..127
    }

    private fun hasControlOrSpace(value: String): Boolean =
        value.any { it.code <= 0x20 || it.code == 0x7f }

    private fun isGeneralIpLiteral(host: String): Boolean =
        parseIpv4(host) != null || host.contains(':') || host.contains('[') || host.contains(']')

    /**
     * Returns the normalized origin (`https://host` or `http://ip:port`) or
     * throws [IllegalArgumentException] without echoing the rejected value.
     */
    fun normalize(raw: String, lanEnabled: Boolean = false, allowCustomHttps: Boolean = false): String {
        require(raw.length in 1..200) { "invalid_url" }
        require(!hasControlOrSpace(raw)) { "invalid_url" }
        val separator = raw.indexOf("://")
        require(separator in 1..8) { "invalid_url" }
        val scheme = raw.substring(0, separator).lowercase()
        require(scheme == "http" || scheme == "https") { "invalid_url" }
        var rest = raw.substring(separator + 3)
        if (rest.endsWith("/")) rest = rest.dropLast(1)
        require(rest.isNotEmpty()) { "invalid_url" }
        // Only scheme://host[:port] is accepted: no path, query, fragment, userinfo.
        require(rest.none { it == '/' || it == '?' || it == '#' || it == '@' || it == '\\' }) { "invalid_url" }
        val colon = rest.indexOf(':')
        val hostRaw: String
        val port: Int?
        if (colon >= 0) {
            require(rest.indexOf(':', colon + 1) < 0) { "invalid_url" }
            hostRaw = rest.substring(0, colon)
            val portText = rest.substring(colon + 1)
            require(portRegex.matches(portText)) { "invalid_url" }
            port = portText.toInt().also { require(it in 1..65535) { "invalid_url" } }
        } else {
            hostRaw = rest
            port = null
        }
        require(hostRaw.isNotEmpty()) { "invalid_url" }
        // Host must be ASCII only (rejects Unicode/IDN input); normalized to lowercase.
        require(hostRaw.all { it.code in 0x21..0x7e }) { "invalid_url" }
        val host = hostRaw.lowercase()
        require(!host.contains('%')) { "invalid_url" }

        if (scheme == "https") {
            if (!isGeneralIpLiteral(host) && host.endsWith(".ts.net") &&
                (port == null || port == 443) && tsNetRegex.matches(host)
            ) {
                return "https://$host"
            }
            require(allowCustomHttps) { "unsupported_url" }
            require(port == null || port == 443) { "unsupported_url" }
            // Tier C is a manually entered general domain only: never IP literals,
            // localhost, or malformed *.ts.net names.
            require(!isGeneralIpLiteral(host)) { "unsupported_url" }
            require(host != "localhost" && !host.endsWith(".localhost")) { "unsupported_url" }
            require(!host.endsWith(".ts.net")) { "unsupported_url" }
            require(domainRegex.matches(host)) { "unsupported_url" }
            require(!host.startsWith('.') && !host.endsWith('.') && !host.startsWith('-') && !host.endsWith('-')) { "unsupported_url" }
            require(host.contains('.')) { "unsupported_url" }
            val labels = host.split('.')
            require(labels.all { label ->
                label.isNotEmpty() && label.length <= 63 &&
                    label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } &&
                    !label.startsWith('-') && !label.endsWith('-')
            }) { "unsupported_url" }
            return "https://$host"
        }

        // http:// is allowed only for an RFC1918 IPv4 literal with an explicit port,
        // and only when the user explicitly enabled LAN cleartext connections.
        val parts = parseIpv4(host)
        require(parts != null) { "unsupported_url" }
        require(port != null) { "port_required" }
        require(isPrivateParts(parts)) { "unsupported_url" }
        require(lanEnabled) { "lan_disabled" }
        return "http://${parts.joinToString(".")}:$port"
    }

    /** Validates a stored origin under the tier it was paired with. */
    fun normalizeForTier(origin: String, tier: String): String = when (tier) {
        "tailscale" -> normalize(origin)
        "lan" -> normalize(origin, lanEnabled = true)
        "https" -> normalize(origin, allowCustomHttps = true)
        else -> throw IllegalArgumentException("invalid_tier")
    }

    /** Tier of an already normalized origin: `tailscale`, `lan` or `https`. */
    fun tierOf(origin: String): String {
        val normalized = normalize(origin, lanEnabled = true, allowCustomHttps = true)
        require(normalized == origin) { "invalid_origin" }
        return when {
            origin.startsWith("http://") -> "lan"
            origin.endsWith(".ts.net") -> "tailscale"
            else -> "https"
        }
    }

    /** WS URLs are derived only from a validated origin. */
    fun websocketUrl(origin: String, path: String): String {
        require(path.startsWith("/") && path.none { it == '?' || it == '#' || it.code <= 0x20 }) { "invalid_path" }
        val normalized = normalize(origin, lanEnabled = true, allowCustomHttps = true)
        require(normalized == origin) { "invalid_origin" }
        return when {
            origin.startsWith("https://") -> "wss://" + origin.removePrefix("https://") + path
            else -> "ws://" + origin.removePrefix("http://") + path
        }
    }

    /** Host portion for compact UI subtitles. */
    fun hostOf(origin: String): String =
        origin.substringAfter("://").substringBefore(':').substringBefore('/')
}

private fun JsonObject.stringValue(key: String): String? {
    val element = get(key) ?: return null
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    return if (primitive.isString) primitive.asString else null
}

private fun JsonObject.strictLong(key: String): Long? {
    val element = get(key) ?: return null
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    if (!primitive.isNumber) return null
    val raw = primitive.asString
    if (!Regex("^-?(0|[1-9][0-9]{0,18})$").matches(raw)) return null
    return raw.toLongOrNull()
}

internal fun validPairCode(code: String): Boolean =
    Regex("^pair_[A-Za-z0-9_-]{43}$").matches(code)

internal fun validDeviceToken(token: String): Boolean =
    Regex("^deng_[A-Za-z0-9_-]{43}$").matches(token)

internal fun validPollToken(token: String): Boolean =
    Regex("^[A-Za-z0-9_-]{43}$").matches(token)

/** Connection mode resolution: an existing Cloud session always wins; local mode
 * applies only when there is no Cloud session and an engine session exists. */
internal fun engineConnectionMode(cloudSessionPresent: Boolean, engineSessionPresent: Boolean): String = when {
    cloudSessionPresent -> "cloud"
    engineSessionPresent -> "local"
    else -> "disconnected"
}

internal fun localAccountIdentity(deviceId: String): String = "local:" + deviceId

internal fun sanitizeDeviceName(raw: String): String? {
    val cleaned = raw.filterNot { it.isISOControl() }.trim()
    if (cleaned.isEmpty() || cleaned.length > 60) return null
    return cleaned
}

/** Setup QR payload `dominion-pair/v1` (docs/TAILSCALE-PLAN.md §2.3). */
data class PairPayload(
    val v: Int,
    val url: String,
    val code: String,
    val exp: Long,
    val name: String
) {
    fun encode(): String {
        require(v == 1) { "invalid_pair" }
        val origin = EngineUrlPolicy.normalize(url)
        require(origin == url) { "invalid_pair" }
        require(validPairCode(code)) { "invalid_pair" }
        require(exp in 1..4_102_444_800L) { "invalid_pair" }
        require(validPairName(name)) { "invalid_pair" }
        return JsonObject().apply {
            addProperty("v", v)
            addProperty("url", origin)
            addProperty("code", code)
            addProperty("exp", exp)
            addProperty("name", name)
        }.toString()
    }

    override fun toString(): String =
        "PairPayload(v=$v, url=$url, code=[redacted], exp=$exp, name=$name)"

    companion object {
        private val keys = setOf("v", "url", "code", "exp", "name")

        private fun validPairName(value: String): Boolean =
            value.isNotEmpty() && value.length <= 40 &&
                value.none { it.isISOControl() } && value.trim() == value

        fun parse(text: String): Result<PairPayload> = runCatching {
            require(text.toByteArray(Charsets.UTF_8).size <= 512) { "invalid_pair" }
            val root = JsonParser.parseString(text)
            require(root.isJsonObject) { "invalid_pair" }
            val obj = root.asJsonObject
            require(obj.keySet() == keys) { "invalid_pair" }
            val v = obj.strictLong("v") ?: throw IllegalArgumentException("invalid_pair")
            require(v == 1L) { "unsupported_pair_version" }
            val rawUrl = obj.stringValue("url") ?: throw IllegalArgumentException("invalid_pair")
            val url = EngineUrlPolicy.normalize(rawUrl)
            val code = obj.stringValue("code") ?: throw IllegalArgumentException("invalid_pair")
            require(validPairCode(code)) { "invalid_pair" }
            val exp = obj.strictLong("exp") ?: throw IllegalArgumentException("invalid_pair")
            require(exp in 1..4_102_444_800L) { "invalid_pair" }
            val name = obj.stringValue("name") ?: throw IllegalArgumentException("invalid_pair")
            require(validPairName(name)) { "invalid_pair" }
            PairPayload(v.toInt(), url, code, exp, name)
        }
    }
}

/** Encrypted-at-rest engine credential. `toString()` never contains the token. */
data class EngineSession(
    val origin: String,
    val name: String,
    val token: String,
    val deviceId: String,
    val tier: String,
    val pairedAt: Long,
    /** Optional second reachable origin (e.g. Tailscale ts.net for a LAN pair). */
    val fallbackOrigin: String? = null,
    /** Self-hosted relay coordinates for off-LAN/off-Tailscale fallback. */
    val relay: EngineRelayConfig? = null,
    /** Transient (not persisted): route this attempt through [relay]. */
    @Transient val relayRoute: Boolean = false
) {
    fun validated(): EngineSession {
        require(validDeviceToken(token)) { "invalid_token" }
        require(tier in setOf("tailscale", "lan", "https")) { "invalid_tier" }
        require(EngineUrlPolicy.normalizeForTier(origin, tier) == origin) { "invalid_origin" }
        require(UUID.fromString(deviceId).toString() == deviceId) { "invalid_device" }
        require(name.isNotEmpty() && name.length <= 40 && name.none { it.isISOControl() }) { "invalid_name" }
        require(pairedAt >= 0) { "invalid_session" }
        relay?.let { require(it.validatedOrNull() == it) { "invalid_relay" } }
        val fallback = fallbackOrigin
        if (fallback != null) {
            require(fallback != origin) { "invalid_fallback" }
            val tailscale = runCatching {
                EngineUrlPolicy.normalizeForTier(fallback, "tailscale") == fallback
            }.getOrDefault(false)
            val lan = runCatching {
                EngineUrlPolicy.normalizeForTier(fallback, "lan") == fallback
            }.getOrDefault(false)
            require(tailscale || lan) { "invalid_fallback" }
        }
        return this
    }

    /** The session with primary/fallback swapped, validated for the other tier. */
    fun alternate(): EngineSession? {
        val fallback = fallbackOrigin ?: return null
        val fallbackTier = when {
            runCatching { EngineUrlPolicy.normalizeForTier(fallback, "tailscale") == fallback }.getOrDefault(false) -> "tailscale"
            runCatching { EngineUrlPolicy.normalizeForTier(fallback, "lan") == fallback }.getOrDefault(false) -> "lan"
            else -> return null
        }
        return runCatching {
            copy(origin = fallback, tier = fallbackTier, fallbackOrigin = origin).validated()
        }.getOrNull()
    }

    override fun toString(): String =
        "EngineSession(origin=$origin, name=$name, token=[redacted], deviceId=$deviceId, tier=$tier, pairedAt=$pairedAt)"

    companion object {
        fun validToken(token: String): Boolean = validDeviceToken(token)
    }
}

data class EngineHealth(
    val status: String,
    val apiVersion: Int,
    val name: String,
    val authenticated: Boolean = false
)

data class PairStartResponse(
    val requestId: String,
    val pollToken: String,
    val expiresIn: Int
) {
    override fun toString(): String =
        "PairStartResponse(requestId=$requestId, pollToken=[redacted], expiresIn=$expiresIn)"
}

data class PairStatusResponse(
    val status: String,
    val deviceToken: String? = null
) {
    override fun toString(): String =
        "PairStatusResponse(status=$status, deviceToken=[redacted])"
}
