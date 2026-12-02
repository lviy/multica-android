package io.github.lviy.multica.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.lviy.multica.connection.ConnectionManager
import io.github.lviy.multica.connection.ConnectionResolution
import io.github.lviy.multica.connection.ConnectivityReport
import io.github.lviy.multica.connection.PairingParseResult
import io.github.lviy.multica.connection.PairingUriParser
import io.github.lviy.multica.connection.ResolvedEndpoint
import io.github.lviy.multica.connection.TransportType
import io.github.lviy.multica.data.AppSettings
import io.github.lviy.multica.data.AssistTriggerMode
import io.github.lviy.multica.data.OrientationMode
import io.github.lviy.multica.data.ServerProfile
import io.github.lviy.multica.data.SettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed class ConnectionUiState {
    data object NoServer : ConnectionUiState()
    data class Probing(val server: ServerProfile) : ConnectionUiState()
    data class Connected(
        val server: ServerProfile,
        val endpoint: ResolvedEndpoint,
        val fallbackNote: String? = null,
        val loadGeneration: Long = 1L,
    ) : ConnectionUiState()

    data class Error(
        val server: ServerProfile,
        val message: String,
    ) : ConnectionUiState()
}

data class MainUiState(
    val settings: AppSettings = AppSettings(),
    val settingsLoaded: Boolean = false,
    val connectionState: ConnectionUiState = ConnectionUiState.NoServer,
    val pageProgress: Int = 100,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val webError: String? = null,
    val showQuickMenu: Boolean = false,
    val showSettings: Boolean = false,
    val showServerManager: Boolean = false,
    val showQrScanner: Boolean = false,
    val pendingPairingProfile: ServerProfile? = null,
    val snackbarMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application.applicationContext)
    private val connectionManager = ConnectionManager()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var connectJob: Job? = null
    private var loadGenerationCounter: Long = 0L
    private var lastReauthGeneration: Long = -1L

    init {
        viewModelScope.launch {
            repository.settingsFlow.collect { settings ->
                _uiState.update { current ->
                    current.copy(
                        settings = settings,
                        settingsLoaded = true,
                        connectionState = if (settings.activeServer == null) {
                            ConnectionUiState.NoServer
                        } else {
                            current.connectionState
                        },
                    )
                }
            }
        }

        // Automatically trigger Smart Auto connect whenever the active server profile changes.
        viewModelScope.launch {
            repository.settingsFlow
                .map { it.activeServer }
                .distinctUntilChanged()
                .collect { activeServer ->
                    if (activeServer == null) {
                        connectJob?.cancel()
                        _uiState.update {
                            it.copy(
                                connectionState = ConnectionUiState.NoServer,
                                webError = null,
                            )
                        }
                    } else {
                        connectToServer(activeServer)
                    }
                }
        }
    }

    fun connectToServer(server: ServerProfile) {
        connectJob?.cancel()
        connectJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    connectionState = ConnectionUiState.Probing(server),
                    webError = null,
                    pageProgress = 10,
                )
            }
            when (val result = connectionManager.resolveConnection(server)) {
                is ConnectionResolution.Connected -> {
                    loadGenerationCounter += 1L
                    _uiState.update {
                        it.copy(
                            connectionState = ConnectionUiState.Connected(
                                server = server,
                                endpoint = result.endpoint,
                                fallbackNote = result.fallbackNote,
                                loadGeneration = loadGenerationCounter,
                            ),
                            webError = null,
                            snackbarMessage = result.fallbackNote ?: it.snackbarMessage,
                        )
                    }
                }
                is ConnectionResolution.Failed -> {
                    _uiState.update {
                        it.copy(
                            connectionState = ConnectionUiState.Error(
                                server = server,
                                message = result.reason,
                            ),
                            pageProgress = 100,
                        )
                    }
                }
            }
        }
    }

    fun reconnectActiveServer() {
        val active = _uiState.value.settings.activeServer ?: return
        connectToServer(active)
    }

    fun onRelayAuthExpired() {
        val state = _uiState.value.connectionState as? ConnectionUiState.Connected ?: return
        if (state.endpoint.transportType != TransportType.RELAY) return
        if (lastReauthGeneration == state.loadGeneration) {
            onWebError("Relay session expired (HTTP 401). Please verify your Bearer token.")
            return
        }
        lastReauthGeneration = state.loadGeneration
        connectToServer(state.server)
    }

    suspend fun testConnectivity(profile: ServerProfile): ConnectivityReport =
        connectionManager.testConnectivity(profile)

    fun setOrientationMode(mode: OrientationMode) {
        viewModelScope.launch { repository.setOrientationMode(mode) }
    }

    fun setLogicalWidth(isLandscape: Boolean, widthPx: Int) {
        viewModelScope.launch { repository.setLogicalWidth(isLandscape, widthPx) }
    }

    fun stepLogicalWidth(isLandscape: Boolean, deltaPx: Int) {
        val current = _uiState.value.settings.logicalWidthFor(isLandscape)
        val base = if (current <= 0) {
            if (isLandscape) 1280 else 960
        } else {
            current
        }
        val next = (base + deltaPx).coerceIn(640, 1920)
        setLogicalWidth(isLandscape, next)
    }

    fun setPinchZoomEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setPinchZoomEnabled(enabled) }
    }

    fun setImmersiveFullscreen(enabled: Boolean) {
        viewModelScope.launch { repository.setImmersiveFullscreen(enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { repository.setKeepScreenOn(enabled) }
    }

    fun setAssistTriggerMode(mode: AssistTriggerMode) {
        viewModelScope.launch { repository.setAssistTriggerMode(mode) }
    }

    fun setFloatingBallPosition(xFraction: Float, yFraction: Float) {
        viewModelScope.launch { repository.setFloatingBallPosition(xFraction, yFraction) }
    }

    fun saveServer(profile: ServerProfile, setActive: Boolean = true) {
        viewModelScope.launch {
            repository.upsertServer(profile, setActive = setActive)
        }
    }

    fun deleteServer(serverId: String) {
        viewModelScope.launch {
            repository.deleteServer(serverId)
        }
    }

    fun selectServer(serverId: String) {
        viewModelScope.launch {
            repository.setActiveServer(serverId)
            _uiState.update { it.copy(showServerManager = false, showQuickMenu = false) }
        }
    }

    fun handlePairingUri(rawUri: String) {
        when (val parsed = PairingUriParser.parse(rawUri)) {
            is PairingParseResult.Success -> {
                _uiState.update {
                    it.copy(
                        showQrScanner = false,
                        pendingPairingProfile = parsed.profile,
                    )
                }
            }
            is PairingParseResult.Error -> {
                showMessage("Invalid pairing QR: ${parsed.message}")
            }
        }
    }

    fun confirmPendingPairing(profile: ServerProfile) {
        _uiState.update { it.copy(pendingPairingProfile = null, showServerManager = false) }
        saveServer(profile, setActive = true)
        showMessage("Added server: ${profile.name}")
    }

    fun dismissPendingPairing() {
        _uiState.update { it.copy(pendingPairingProfile = null) }
    }

    fun onWebPageStarted() {
        _uiState.update { it.copy(webError = null) }
    }

    fun onWebProgressChanged(progress: Int) {
        _uiState.update { it.copy(pageProgress = progress) }
    }

    fun onWebNavigationUpdated(canGoBack: Boolean, canGoForward: Boolean) {
        _uiState.update { it.copy(canGoBack = canGoBack, canGoForward = canGoForward) }
    }

    fun onWebError(message: String) {
        _uiState.update { it.copy(webError = message, pageProgress = 100) }
    }

    fun clearWebError() {
        _uiState.update { it.copy(webError = null) }
    }

    fun toggleQuickMenu(show: Boolean) {
        _uiState.update { it.copy(showQuickMenu = show) }
    }

    fun toggleSettings(show: Boolean) {
        _uiState.update { it.copy(showSettings = show, showQuickMenu = false) }
    }

    fun toggleServerManager(show: Boolean) {
        _uiState.update { it.copy(showServerManager = show, showQuickMenu = false) }
    }

    fun toggleQrScanner(show: Boolean) {
        _uiState.update { it.copy(showQrScanner = show, showQuickMenu = false) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun dismissTopOverlay(): Boolean {
        val state = _uiState.value
        return when {
            state.pendingPairingProfile != null -> {
                dismissPendingPairing()
                true
            }
            state.showQrScanner -> {
                toggleQrScanner(false)
                true
            }
            state.showSettings -> {
                toggleSettings(false)
                true
            }
            state.showServerManager -> {
                toggleServerManager(false)
                true
            }
            state.showQuickMenu -> {
                toggleQuickMenu(false)
                true
            }
            else -> false
        }
    }
}
