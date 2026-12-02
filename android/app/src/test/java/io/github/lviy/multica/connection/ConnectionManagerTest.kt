package io.github.lviy.multica.connection

import io.github.lviy.multica.data.ConnectionMode
import io.github.lviy.multica.data.ServerProfile
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConnectionManagerTest {

    private lateinit var directServer: MockWebServer
    private lateinit var relayServer: MockWebServer

    @Before
    fun setUp() {
        directServer = MockWebServer()
        relayServer = MockWebServer()
    }

    @After
    fun tearDown() {
        directServer.shutdown()
        relayServer.shutdown()
    }

    @Test
    fun `smart auto prefers direct when direct health succeeds`() = runTest {
        directServer.enqueue(MockResponse().setResponseCode(200).setBody("{\"status\":\"ok\"}"))
        directServer.start()
        relayServer.start()

        val profile = ServerProfile(
            name = "Workstation",
            directUrl = directServer.url("").toString().trimEnd('/'),
            relayUrl = relayServer.url("").toString().trimEnd('/'),
            relayToken = "valid-token",
            connectionMode = ConnectionMode.SMART_AUTO,
        )

        val manager = ConnectionManager()
        val result = manager.resolveConnection(profile)

        assertTrue(result is ConnectionResolution.Connected)
        val connected = result as ConnectionResolution.Connected
        assertEquals(TransportType.DIRECT, connected.endpoint.transportType)
        assertNull(connected.fallbackNote)
        assertEquals(0, relayServer.requestCount)
    }

    @Test
    fun `smart auto falls back to relay and bootstraps HttpOnly session cookie`() = runTest {
        directServer.enqueue(MockResponse().setResponseCode(503))
        directServer.start()

        relayServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/_multica_relay/health" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"status":"ok","bridge_connected":true}""")
                    "/_multica_relay/auth" -> {
                        if (request.getHeader("Authorization") == "Bearer relay-secret") {
                            MockResponse()
                                .setResponseCode(200)
                                .addHeader("Set-Cookie", "multica_relay_session=xyz; HttpOnly; SameSite=Lax; Path=/")
                                .setBody("""{"authenticated":true}""")
                        } else {
                            MockResponse().setResponseCode(401)
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        relayServer.start()

        val profile = ServerProfile(
            name = "Remote Box",
            directUrl = directServer.url("").toString().trimEnd('/'),
            relayUrl = relayServer.url("").toString().trimEnd('/'),
            relayToken = "relay-secret",
            connectionMode = ConnectionMode.SMART_AUTO,
        )

        val manager = ConnectionManager()
        val result = manager.resolveConnection(profile)

        assertTrue(result is ConnectionResolution.Connected)
        val connected = result as ConnectionResolution.Connected
        assertEquals(TransportType.RELAY, connected.endpoint.transportType)
        assertNotNull(connected.fallbackNote)
        assertEquals(1, connected.endpoint.authCookies.size)
        assertTrue(connected.endpoint.authCookies.first().contains("multica_relay_session=xyz"))
    }

    @Test
    fun `relay reports error when bearer token is rejected with 401`() = runTest {
        relayServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/_multica_relay/health" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"status":"ok","bridge_connected":true}""")
                    "/_multica_relay/auth" -> MockResponse().setResponseCode(401)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        relayServer.start()

        val profile = ServerProfile(
            name = "Relay Only",
            relayUrl = relayServer.url("").toString().trimEnd('/'),
            relayToken = "wrong-token",
            connectionMode = ConnectionMode.RELAY_ONLY,
        )

        val result = ConnectionManager().resolveConnection(profile)
        assertTrue(result is ConnectionResolution.Failed)
        val failed = result as ConnectionResolution.Failed
        assertTrue(failed.reason.contains("401"))
    }

    @Test
    fun `relay reports clear error when desktop bridge is offline`() = runTest {
        relayServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"status":"ok","bridge_connected":false}""")
        )
        relayServer.start()

        val profile = ServerProfile(
            name = "Offline Bridge",
            relayUrl = relayServer.url("").toString().trimEnd('/'),
            relayToken = "tok",
            connectionMode = ConnectionMode.RELAY_ONLY,
        )

        val result = ConnectionManager().resolveConnection(profile)
        assertTrue(result is ConnectionResolution.Failed)
        val failed = result as ConnectionResolution.Failed
        assertTrue(failed.reason.contains("bridge", ignoreCase = true))
    }

    @Test
    fun `testConnectivity probes both direct and relay transports`() = runTest {
        directServer.enqueue(MockResponse().setResponseCode(200))
        directServer.start()

        relayServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"status":"ok","bridge_connected":true}""")
        )
        relayServer.start()

        val profile = ServerProfile(
            name = "Dual",
            directUrl = directServer.url("").toString().trimEnd('/'),
            relayUrl = relayServer.url("").toString().trimEnd('/'),
            connectionMode = ConnectionMode.SMART_AUTO,
        )

        val report = ConnectionManager().testConnectivity(profile)
        assertEquals(2, report.results.size)
        assertTrue(report.anyReachable)
        assertTrue(report.results.all { it.reachable })
    }

    @Test
    fun `pluggable P2P transport sits between Direct and Relay in Smart Auto`() = runTest {
        val fakeP2p = object : ConnectionTransport {
            override val type: TransportType = TransportType.P2P
            override fun supports(profile: ServerProfile): Boolean = true
            override suspend fun probe(profile: ServerProfile): ProbeResult =
                ProbeResult(TransportType.P2P, reachable = true, latencyMs = 12L, targetUrl = "http://localhost:9000")
            override suspend fun resolve(profile: ServerProfile): Result<ResolvedEndpoint> =
                Result.success(
                    ResolvedEndpoint(
                        transportType = TransportType.P2P,
                        loadUrl = "http://localhost:9000",
                        originUrl = "http://localhost:9000",
                        latencyMs = 12L,
                    )
                )
        }

        val manager = ConnectionManager(
            transports = listOf(DirectHttpTransport(), fakeP2p, HttpsRelayTransport())
        )
        val profile = ServerProfile(
            name = "Future P2P",
            relayUrl = "https://relay.example.com",
            connectionMode = ConnectionMode.SMART_AUTO,
        )

        val result = manager.resolveConnection(profile)
        assertTrue(result is ConnectionResolution.Connected)
        assertEquals(TransportType.P2P, (result as ConnectionResolution.Connected).endpoint.transportType)
    }
}
