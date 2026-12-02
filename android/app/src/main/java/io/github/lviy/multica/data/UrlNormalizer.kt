package io.github.lviy.multica.data

import java.net.URI
import java.util.Locale

object UrlNormalizer {

    fun normalize(raw: String, defaultScheme: String = "http"): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val candidate = if (trimmed.contains("://")) {
            trimmed
        } else {
            "$defaultScheme://$trimmed"
        }

        val uri = try {
            URI(candidate)
        } catch (_: Exception) {
            return null
        }

        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null

        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val port = uri.port
        if (port < -1 || port > 65535) return null

        val normalizedPort = when {
            port == -1 -> ""
            scheme == "http" && port == 80 -> ""
            scheme == "https" && port == 443 -> ""
            else -> ":$port"
        }

        val rawPath = uri.rawPath.orEmpty().trimEnd('/')
        val path = if (rawPath == "/") "" else rawPath
        val formattedHost = if (host.contains(":") && !host.startsWith("[")) {
            "[$host]"
        } else {
            host
        }

        return "$scheme://$formattedHost$normalizedPort$path"
    }

    fun originOf(url: String): String? {
        val uri = try {
            URI(url.trim())
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return null
        val port = uri.port
        val normalizedPort = when {
            port == -1 -> ""
            scheme == "http" && port == 80 -> ""
            scheme == "https" && port == 443 -> ""
            else -> ":$port"
        }
        return "$scheme://$host$normalizedPort"
    }

    fun isSameOrigin(urlA: String?, urlB: String?): Boolean {
        if (urlA.isNullOrBlank() || urlB.isNullOrBlank()) return false
        val originA = originOf(urlA) ?: return false
        val originB = originOf(urlB) ?: return false
        return originA == originB
    }

    fun hostOf(url: String): String? {
        return try {
            URI(url.trim()).host?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
