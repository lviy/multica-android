package io.github.lviy.multica.connection

import io.github.lviy.multica.data.ServerProfile
import io.github.lviy.multica.data.UrlNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class TransportType(val displayName: String) {
    DIRECT("Direct"),
    RELAY("HTTPS Relay"),
    P2P("P2P"),
}

data class ProbeResult(
    val transportType: TransportType,
    val reachable: Boolean,
    val latencyMs: Long = -1L,
    val targetUrl: String = "",
    val bridgeConnected: Boolean? = null,
    val errorMessage: String? = null,
)

data class ResolvedEndpoint(
    val transportType: TransportType,
    val loadUrl: String,
    val originUrl: String,
    val latencyMs: Long,
    val authCookies: List<String> = emptyList(),
    val bridgeConnected: Boolean? = null,
)

/**
 * Pluggable transport abstraction for Multica connectivity.
 * Implementations cover Direct HTTP(S), HTTPS/WSS Relay, and reserve extension points for P2P.
 */
interface ConnectionTransport {
    val type: TransportType
    fun supports(profile: ServerProfile): Boolean
    suspend fun probe(profile: ServerProfile): ProbeResult
    suspend fun resolve(profile: ServerProfile): Result<ResolvedEndpoint>
}

class DirectHttpTransport(
    private val httpClient: OkHttpClient = defaultDirectClient(),
) : ConnectionTransport {

    override val type: TransportType = TransportType.DIRECT

    override fun supports(profile: ServerProfile): Boolean =
        UrlNormalizer.normalize(profile.directUrl, defaultScheme = "http") != null

    override suspend fun probe(profile: ServerProfile): ProbeResult = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.normalize(profile.directUrl, defaultScheme = "http")
            ?: return@withContext ProbeResult(
                transportType = TransportType.DIRECT,
                reachable = false,
                errorMessage = "Invalid direct URL",
            )

        val startNs = System.nanoTime()
        try {
            val healthCode = executeStatusCode("$baseUrl/health")
            val reachable = when {
                healthCode in 200..399 || healthCode == 401 || healthCode == 403 -> true
                healthCode == 404 -> {
                    val rootCode = executeStatusCode("$baseUrl/")
                    rootCode in 200..399 || rootCode == 401 || rootCode == 403
                }
                else -> false
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs).coerceAtLeast(1L)
            if (reachable) {
                ProbeResult(
                    transportType = TransportType.DIRECT,
                    reachable = true,
                    latencyMs = elapsedMs,
                    targetUrl = baseUrl,
                )
            } else {
                ProbeResult(
                    transportType = TransportType.DIRECT,
                    reachable = false,
                    latencyMs = elapsedMs,
                    targetUrl = baseUrl,
                    errorMessage = "Server responded with HTTP $healthCode",
                )
            }
        } catch (e: IOException) {
            ProbeResult(
                transportType = TransportType.DIRECT,
                reachable = false,
                targetUrl = baseUrl,
                errorMessage = e.message ?: "Direct host unreachable",
            )
        }
    }

    override suspend fun resolve(profile: ServerProfile): Result<ResolvedEndpoint> {
        val result = probe(profile)
        if (!result.reachable) {
            return Result.failure(IOException(result.errorMessage ?: "Direct host unreachable"))
        }
        val origin = UrlNormalizer.originOf(result.targetUrl) ?: result.targetUrl
        return Result.success(
            ResolvedEndpoint(
                transportType = TransportType.DIRECT,
                loadUrl = result.targetUrl,
                originUrl = origin,
                latencyMs = result.latencyMs,
            )
        )
    }

    private fun executeStatusCode(url: String): Int {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json, text/html")
            .build()
        httpClient.newCall(request).execute().use { response ->
            return response.code
        }
    }

    companion object {
        fun defaultDirectClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(1800, TimeUnit.MILLISECONDS)
            .readTimeout(2000, TimeUnit.MILLISECONDS)
            .callTimeout(2500, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .build()
    }
}

class HttpsRelayTransport(
    private val httpClient: OkHttpClient = defaultRelayClient(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) : ConnectionTransport {

    override val type: TransportType = TransportType.RELAY

    override fun supports(profile: ServerProfile): Boolean =
        UrlNormalizer.normalize(profile.relayUrl, defaultScheme = "https") != null

    override suspend fun probe(profile: ServerProfile): ProbeResult = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.normalize(profile.relayUrl, defaultScheme = "https")
            ?: return@withContext ProbeResult(
                transportType = TransportType.RELAY,
                reachable = false,
                errorMessage = "Invalid relay URL",
            )

        val startNs = System.nanoTime()
        try {
            val relayHealthRequest = Request.Builder()
                .url("$baseUrl/_multica_relay/health")
                .get()
                .header("Accept", "application/json")
                .build()

            httpClient.newCall(relayHealthRequest).execute().use { response ->
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs).coerceAtLeast(1L)
                if (response.isSuccessful) {
                    val bodyStr = response.body?.string().orEmpty()
                    val bridgeConnected = parseBridgeConnected(bodyStr)
                    return@withContext ProbeResult(
                        transportType = TransportType.RELAY,
                        reachable = true,
                        latencyMs = elapsedMs,
                        targetUrl = baseUrl,
                        bridgeConnected = bridgeConnected,
                        errorMessage = if (bridgeConnected == false) {
                            "Relay is reachable, but desktop bridge is offline"
                        } else {
                            null
                        },
                    )
                }

                // Generic HTTPS reverse proxy (e.g. Cloudflare Tunnel / Caddy) without /_multica_relay/health
                if (response.code == 404) {
                    val fallbackCode = probeGenericHttps(baseUrl)
                    val fallbackElapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs).coerceAtLeast(1L)
                    val ok = fallbackCode in 200..399 || fallbackCode == 401 || fallbackCode == 403
                    return@withContext ProbeResult(
                        transportType = TransportType.RELAY,
                        reachable = ok,
                        latencyMs = fallbackElapsed,
                        targetUrl = baseUrl,
                        errorMessage = if (ok) null else "Relay responded with HTTP $fallbackCode",
                    )
                }

                return@withContext ProbeResult(
                    transportType = TransportType.RELAY,
                    reachable = false,
                    latencyMs = elapsedMs,
                    targetUrl = baseUrl,
                    errorMessage = "Relay health check failed (HTTP ${response.code})",
                )
            }
        } catch (e: IOException) {
            ProbeResult(
                transportType = TransportType.RELAY,
                reachable = false,
                targetUrl = baseUrl,
                errorMessage = e.message ?: "Relay unreachable",
            )
        }
    }

    override suspend fun resolve(profile: ServerProfile): Result<ResolvedEndpoint> = withContext(Dispatchers.IO) {
        val baseUrl = UrlNormalizer.normalize(profile.relayUrl, defaultScheme = "https")
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid relay URL"))

        val origin = UrlNormalizer.originOf(baseUrl) ?: baseUrl
        val probeResult = probe(profile)
        if (!probeResult.reachable) {
            return@withContext Result.failure(
                IOException(probeResult.errorMessage ?: "Relay unreachable")
            )
        }

        if (probeResult.bridgeConnected == false) {
            return@withContext Result.failure(
                IOException("Relay is online, but desktop bridge is not connected")
            )
        }

        val token = profile.relayToken.trim()
        if (token.isEmpty()) {
            return@withContext Result.success(
                ResolvedEndpoint(
                    transportType = TransportType.RELAY,
                    loadUrl = baseUrl,
                    originUrl = origin,
                    latencyMs = probeResult.latencyMs,
                    bridgeConnected = probeResult.bridgeConnected,
                )
            )
        }

        // Bootstrap HttpOnly relay session cookie via GET /_multica_relay/auth
        try {
            val authRequest = Request.Builder()
                .url("$baseUrl/_multica_relay/auth")
                .get()
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()

            httpClient.newCall(authRequest).execute().use { response ->
                when {
                    response.code in 200..399 -> {
                        val cookies = response.headers("Set-Cookie")
                        Result.success(
                            ResolvedEndpoint(
                                transportType = TransportType.RELAY,
                                loadUrl = baseUrl,
                                originUrl = origin,
                                latencyMs = probeResult.latencyMs,
                                authCookies = cookies,
                                bridgeConnected = probeResult.bridgeConnected,
                            )
                        )
                    }
                    response.code == 401 || response.code == 403 -> {
                        Result.failure(IOException("Relay authentication failed (HTTP ${response.code}): check Bearer token"))
                    }
                    else -> {
                        Result.failure(IOException("Relay auth endpoint returned HTTP ${response.code}"))
                    }
                }
            }
        } catch (e: IOException) {
            Result.failure(IOException("Relay authentication error: ${e.message ?: "network failure"}", e))
        }
    }

    private fun probeGenericHttps(baseUrl: String): Int {
        val healthReq = Request.Builder().url("$baseUrl/health").get().build()
        val code = httpClient.newCall(healthReq).execute().use { it.code }
        if (code != 404) return code
        val rootReq = Request.Builder().url("$baseUrl/").get().build()
        return httpClient.newCall(rootReq).execute().use { it.code }
    }

    private fun parseBridgeConnected(body: String): Boolean? {
        if (body.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            obj["bridge_connected"]?.jsonPrimitive?.booleanOrNull
        }.getOrNull()
    }

    companion object {
        fun defaultRelayClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4000, TimeUnit.MILLISECONDS)
            .readTimeout(4500, TimeUnit.MILLISECONDS)
            .callTimeout(6000, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .build()
    }
}
