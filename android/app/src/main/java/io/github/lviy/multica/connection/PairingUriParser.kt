package io.github.lviy.multica.connection

import io.github.lviy.multica.data.ConnectionMode
import io.github.lviy.multica.data.ServerProfile
import io.github.lviy.multica.data.UrlNormalizer
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

sealed class PairingParseResult {
    data class Success(val profile: ServerProfile) : PairingParseResult()
    data class Error(val message: String) : PairingParseResult()
}

object PairingUriParser {

    private const val SCHEME = "multica"
    private const val HOST = "connect"

    fun parse(rawUri: String): PairingParseResult {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) {
            return PairingParseResult.Error("Pairing URI is empty")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return PairingParseResult.Error("Invalid URI format")
        }

        if (!SCHEME.equals(uri.scheme, ignoreCase = true)) {
            return PairingParseResult.Error("Expected multica:// URI scheme")
        }

        val host = uri.host?.lowercase(Locale.US)
        if (host != HOST) {
            return PairingParseResult.Error("Expected multica://connect pairing URI")
        }

        val params = parseQueryParams(uri.rawQuery.orEmpty())
        val rawDirect = (params["direct"] ?: params["direct_url"]).orEmpty().trim()
        val rawRelay = (params["relay"] ?: params["relay_url"]).orEmpty().trim()
        val token = params["token"].orEmpty().trim()
        val rawName = params["name"].orEmpty().trim()

        val normalizedDirect = if (rawDirect.isNotEmpty()) {
            UrlNormalizer.normalize(rawDirect, defaultScheme = "http")
                ?: return PairingParseResult.Error("Invalid direct URL in pairing URI")
        } else {
            ""
        }

        val normalizedRelay = if (rawRelay.isNotEmpty()) {
            UrlNormalizer.normalize(rawRelay, defaultScheme = "https")
                ?: return PairingParseResult.Error("Invalid relay URL in pairing URI")
        } else {
            ""
        }

        if (normalizedDirect.isEmpty() && normalizedRelay.isEmpty()) {
            return PairingParseResult.Error("Pairing URI must contain a direct or relay URL")
        }

        val fallbackName = UrlNormalizer.hostOf(normalizedDirect.ifEmpty { normalizedRelay })
            ?: "Multica Server"
        val resolvedName = rawName.ifEmpty { fallbackName }

        val mode = when {
            normalizedDirect.isNotEmpty() && normalizedRelay.isNotEmpty() -> ConnectionMode.SMART_AUTO
            normalizedDirect.isNotEmpty() -> ConnectionMode.DIRECT_ONLY
            else -> ConnectionMode.RELAY_ONLY
        }

        return PairingParseResult.Success(
            ServerProfile(
                name = resolvedName,
                directUrl = normalizedDirect,
                relayUrl = normalizedRelay,
                relayToken = token,
                connectionMode = mode,
            )
        )
    }

    fun build(profile: ServerProfile): String {
        val parts = mutableListOf<String>()
        if (profile.name.isNotBlank()) {
            parts.add("name=${encode(profile.name)}")
        }
        if (profile.directUrl.isNotBlank()) {
            parts.add("direct=${encode(profile.directUrl)}")
        }
        if (profile.relayUrl.isNotBlank()) {
            parts.add("relay=${encode(profile.relayUrl)}")
        }
        if (profile.relayToken.isNotBlank()) {
            parts.add("token=${encode(profile.relayToken)}")
        }
        return "$SCHEME://$HOST?${parts.joinToString("&")}"
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) decode(pair.substring(0, eq)) else decode(pair)
            val value = if (eq >= 0) decode(pair.substring(eq + 1)) else ""
            if (key.isNotEmpty()) {
                result[key.lowercase(Locale.US)] = value
            }
        }
        return result
    }

    private fun decode(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
