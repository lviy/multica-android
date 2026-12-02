package io.github.lviy.multica.connection

import io.github.lviy.multica.data.ConnectionMode
import io.github.lviy.multica.data.ServerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingUriParserTest {

    @Test
    fun `parses full Smart Auto pairing URI with direct relay and token`() {
        val uri = "multica://connect?name=Home%20Workstation" +
            "&direct=http%3A%2F%2Flocalhost%3A3000" +
            "&relay=https%3A%2F%2Frelay.example.com" +
            "&token=secret-token-123"

        val result = PairingUriParser.parse(uri)
        assertTrue(result is PairingParseResult.Success)
        val profile = (result as PairingParseResult.Success).profile
        assertEquals("Home Workstation", profile.name)
        assertEquals("http://localhost:3000", profile.directUrl)
        assertEquals("https://relay.example.com", profile.relayUrl)
        assertEquals("secret-token-123", profile.relayToken)
        assertEquals(ConnectionMode.SMART_AUTO, profile.connectionMode)
    }

    @Test
    fun `parses relay-only pairing URI and derives default name from host`() {
        val uri = "multica://connect?relay=https%3A%2F%2Fmultica.example.com%2F&token=abc"
        val result = PairingUriParser.parse(uri)
        assertTrue(result is PairingParseResult.Success)
        val profile = (result as PairingParseResult.Success).profile
        assertEquals("multica.example.com", profile.name)
        assertEquals("", profile.directUrl)
        assertEquals("https://multica.example.com", profile.relayUrl)
        assertEquals("abc", profile.relayToken)
        assertEquals(ConnectionMode.RELAY_ONLY, profile.connectionMode)
    }

    @Test
    fun `parses direct-only pairing URI`() {
        val uri = "multica://connect?name=Local&direct=http%3A%2F%2Flocalhost%3A3000"
        val result = PairingUriParser.parse(uri)
        assertTrue(result is PairingParseResult.Success)
        val profile = (result as PairingParseResult.Success).profile
        assertEquals("Local", profile.name)
        assertEquals("http://localhost:3000", profile.directUrl)
        assertEquals("", profile.relayUrl)
        assertEquals(ConnectionMode.DIRECT_ONLY, profile.connectionMode)
    }

    @Test
    fun `round-trips build and parse cleanly`() {
        val original = ServerProfile(
            name = "Dev Rig",
            directUrl = "http://localhost:3000",
            relayUrl = "https://relay.example.com",
            relayToken = "tok_xyz",
            connectionMode = ConnectionMode.SMART_AUTO,
        )
        val built = PairingUriParser.build(original)
        val parsed = PairingUriParser.parse(built) as PairingParseResult.Success
        assertEquals(original.name, parsed.profile.name)
        assertEquals(original.directUrl, parsed.profile.directUrl)
        assertEquals(original.relayUrl, parsed.profile.relayUrl)
        assertEquals(original.relayToken, parsed.profile.relayToken)
        assertEquals(original.connectionMode, parsed.profile.connectionMode)
    }

    @Test
    fun `rejects invalid scheme host missing endpoints or malformed URLs`() {
        assertTrue(PairingUriParser.parse("") is PairingParseResult.Error)
        assertTrue(PairingUriParser.parse("https://example.com") is PairingParseResult.Error)
        assertTrue(PairingUriParser.parse("multica://other?direct=http://localhost:3000") is PairingParseResult.Error)
        assertTrue(PairingUriParser.parse("multica://connect?name=Empty") is PairingParseResult.Error)
        assertTrue(PairingUriParser.parse("multica://connect?direct=javascript:alert(1)") is PairingParseResult.Error)
        assertTrue(PairingUriParser.parse("multica://connect?relay=ftp://relay.example.com") is PairingParseResult.Error)
    }
}
