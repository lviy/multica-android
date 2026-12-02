package io.github.lviy.multica.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createRepo(scope: TestScope): SettingsRepository {
        val store = PreferenceDataStoreFactory.create(
            scope = scope.backgroundScope,
            produceFile = { File(tempFolder.newFolder(), "test_settings.preferences_pb") },
        )
        return SettingsRepository(store)
    }

    @Test
    fun `defaults have zero hardcoded servers and landscape 1280px`() = runTest(UnconfinedTestDispatcher()) {
        val repo = createRepo(this)
        val settings = repo.settingsFlow.first()

        assertTrue(settings.servers.isEmpty())
        assertNull(settings.activeServer)
        assertEquals(OrientationMode.LANDSCAPE, settings.orientationMode)
        assertEquals(1280, settings.landscapeLogicalWidth)
        assertEquals(960, settings.portraitLogicalWidth)
        assertTrue(settings.immersiveFullscreen)
        assertTrue(settings.pinchZoomEnabled)
        assertEquals(AssistTriggerMode.FLOATING_BALL, settings.assistTriggerMode)
    }

    @Test
    fun `landscape and portrait logical widths persist independently`() = runTest(UnconfinedTestDispatcher()) {
        val repo = createRepo(this)

        repo.setLogicalWidth(isLandscape = true, widthPx = 1440)
        repo.setLogicalWidth(isLandscape = false, widthPx = 0)

        val settings = repo.settingsFlow.first()
        assertEquals(1440, settings.landscapeLogicalWidth)
        assertEquals(0, settings.portraitLogicalWidth)

        // Boundary clamping check
        repo.setLogicalWidth(isLandscape = true, widthPx = 9999)
        assertEquals(1920, repo.settingsFlow.first().landscapeLogicalWidth)
    }

    @Test
    fun `server CRUD updates activeServerId safely`() = runTest(UnconfinedTestDispatcher()) {
        val repo = createRepo(this)
        val serverA = ServerProfile(id = "a", name = "Alpha", directUrl = "http://localhost:3000")
        val serverB = ServerProfile(id = "b", name = "Beta", relayUrl = "https://relay.example.com")

        repo.upsertServer(serverA, setActive = true)
        repo.upsertServer(serverB, setActive = false)

        var settings = repo.settingsFlow.first()
        assertEquals(2, settings.servers.size)
        assertEquals("a", settings.activeServerId)

        // Update existing server in place
        repo.upsertServer(serverA.copy(name = "Alpha Updated"), setActive = false)
        settings = repo.settingsFlow.first()
        assertEquals(2, settings.servers.size)
        assertEquals("Alpha Updated", settings.servers.first { it.id == "a" }.name)

        // Delete active server falls back to remaining server
        repo.deleteServer("a")
        settings = repo.settingsFlow.first()
        assertEquals(1, settings.servers.size)
        assertEquals("b", settings.activeServerId)

        // Delete last server clears activeServerId
        repo.deleteServer("b")
        settings = repo.settingsFlow.first()
        assertTrue(settings.servers.isEmpty())
        assertNull(settings.activeServerId)
    }

    @Test
    fun `url normalizer cleans valid URLs and rejects unsafe schemes`() {
        assertEquals("http://localhost:3000", UrlNormalizer.normalize("localhost:3000/", "http"))
        assertEquals("https://relay.example.com", UrlNormalizer.normalize("https://relay.example.com:443/"))
        assertEquals("http://multica.example.com/app", UrlNormalizer.normalize("http://multica.example.com:80/app/"))
        assertNull(UrlNormalizer.normalize("javascript:alert(1)"))
        assertNull(UrlNormalizer.normalize("file:///etc/passwd"))
        assertNull(UrlNormalizer.normalize("   "))

        assertTrue(UrlNormalizer.isSameOrigin("https://relay.example.com/issues/1", "https://relay.example.com:443/chat"))
        assertFalse(UrlNormalizer.isSameOrigin("https://relay.example.com/issues/1", "https://github.com/lviy/multica-android"))
    }
}
