package io.github.lviy.multica.connection

import io.github.lviy.multica.data.ConnectionMode
import io.github.lviy.multica.data.ServerProfile

sealed class ConnectionResolution {
    data class Connected(
        val endpoint: ResolvedEndpoint,
        val fallbackNote: String? = null,
    ) : ConnectionResolution()

    data class Failed(
        val reason: String,
        val attemptErrors: Map<TransportType, String> = emptyMap(),
    ) : ConnectionResolution()
}

data class ConnectivityReport(
    val results: List<ProbeResult>,
) {
    val anyReachable: Boolean
        get() = results.any { it.reachable && it.bridgeConnected != false }
}

/**
 * Coordinates Smart Auto transport selection:
 * probes Direct first (low-latency LAN/VPN/adb reverse), and transparently falls back
 * to HTTPS Relay (with HttpOnly session cookie bootstrap) when Direct is unreachable.
 */
class ConnectionManager(
    private val transports: List<ConnectionTransport> = listOf(
        DirectHttpTransport(),
        HttpsRelayTransport(),
    ),
) {
    suspend fun resolveConnection(profile: ServerProfile): ConnectionResolution {
        val ordered = selectTransports(profile)
        if (ordered.isEmpty()) {
            return ConnectionResolution.Failed(
                reason = "No valid Direct or Relay URL configured for ${profile.name}",
            )
        }

        val errors = linkedMapOf<TransportType, String>()
        var previousFailure: String? = null

        for (transport in ordered) {
            val attempt = transport.resolve(profile)
            if (attempt.isSuccess) {
                val endpoint = attempt.getOrThrow()
                val fallbackNote = if (previousFailure != null && transport.type == TransportType.RELAY) {
                    "Direct unreachable; switched to HTTPS Relay"
                } else {
                    null
                }
                return ConnectionResolution.Connected(
                    endpoint = endpoint,
                    fallbackNote = fallbackNote,
                )
            } else {
                val err = attempt.exceptionOrNull()?.message ?: "${transport.type.displayName} failed"
                errors[transport.type] = err
                previousFailure = err
            }
        }

        val combined = errors.entries.joinToString(" | ") { (type, msg) ->
            "${type.displayName}: $msg"
        }
        return ConnectionResolution.Failed(
            reason = combined.ifBlank { "Unable to reach ${profile.name}" },
            attemptErrors = errors,
        )
    }

    suspend fun testConnectivity(profile: ServerProfile): ConnectivityReport {
        val candidates = transports.filter { it.supports(profile) }
        val results = candidates.map { it.probe(profile) }
        return ConnectivityReport(results)
    }

    private fun selectTransports(profile: ServerProfile): List<ConnectionTransport> {
        val supported = transports.filter { it.supports(profile) }
        return when (profile.connectionMode) {
            ConnectionMode.DIRECT_ONLY -> supported.filter { it.type == TransportType.DIRECT }
            ConnectionMode.RELAY_ONLY -> supported.filter { it.type == TransportType.RELAY }
            ConnectionMode.SMART_AUTO -> {
                val priority = listOf(TransportType.DIRECT, TransportType.P2P, TransportType.RELAY)
                priority.mapNotNull { wanted -> supported.firstOrNull { it.type == wanted } }
            }
        }
    }
}
