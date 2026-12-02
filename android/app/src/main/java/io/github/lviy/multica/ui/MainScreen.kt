package io.github.lviy.multica.ui

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lviy.multica.connection.TransportType
import io.github.lviy.multica.data.UrlNormalizer
import io.github.lviy.multica.webview.MulticaWebChromeClient
import io.github.lviy.multica.webview.MulticaWebViewClient
import io.github.lviy.multica.webview.MulticaWebViewFactory
import io.github.lviy.multica.webview.ViewportScaleEngine

@Composable
fun MainScreen(
    state: MainUiState,
    viewModel: MainViewModel,
    onWebViewReady: (WebView?) -> Unit,
    onLaunchFileChooser: (Intent, ValueCallback<Array<Uri>>) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val isLandscapeNow = configuration.orientation != Configuration.ORIENTATION_PORTRAIT
    val snackbarHostState = remember { SnackbarHostState() }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewWidthDp by remember { mutableFloatStateOf(configuration.screenWidthDp.toFloat()) }
    var lastLoadedGeneration by remember { mutableLongStateOf(-1L) }

    val currentLogicalWidth = state.settings.logicalWidthFor(isLandscapeNow)
    val currentScaleSpec = remember(webViewWidthDp, currentLogicalWidth, state.settings.pinchZoomEnabled) {
        ViewportScaleEngine.compute(
            webViewWidthDp = webViewWidthDp,
            logicalWidthPx = currentLogicalWidth,
            pinchZoomEnabled = state.settings.pinchZoomEnabled,
        )
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    // Live proportional viewport scale re-injection on slider/preset/orientation/resize changes
    LaunchedEffect(webViewRef, currentScaleSpec) {
        val wv = webViewRef ?: return@LaunchedEffect
        MulticaWebViewFactory.injectViewportScale(wv, currentScaleSpec)
    }

    // Load endpoint into WebView whenever Smart Auto resolves a new connection generation
    val connectedState = state.connectionState as? ConnectionUiState.Connected
    LaunchedEffect(webViewRef, connectedState?.loadGeneration) {
        val wv = webViewRef ?: return@LaunchedEffect
        val connected = connectedState ?: return@LaunchedEffect
        if (lastLoadedGeneration != connected.loadGeneration) {
            lastLoadedGeneration = connected.loadGeneration
            if (connected.endpoint.authCookies.isNotEmpty()) {
                MulticaWebViewFactory.applyRelayCookies(
                    originUrl = connected.endpoint.originUrl,
                    cookies = connected.endpoint.authCookies,
                )
            }
            wv.loadUrl(connected.endpoint.loadUrl)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onWebViewReady(null)
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    val activeServer = state.settings.activeServer

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.ime)),
    ) {
        if (!state.settingsLoaded) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (activeServer == null) {
            OnboardingWelcomeScreen(
                onScanQr = { viewModel.toggleQrScanner(true) },
                onAddManual = { viewModel.toggleServerManager(true) },
                onOpenSettings = { viewModel.toggleSettings(true) },
            )
        } else {
                // Full-screen WebView Host
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { size ->
                            if (size.width > 0) {
                                webViewWidthDp = with(density) { size.width.toDp().value }
                            }
                        },
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val client = MulticaWebViewClient(
                                allowedOriginsProvider = {
                                    val latest = viewModel.uiState.value
                                    buildSet {
                                        val conn = latest.connectionState as? ConnectionUiState.Connected
                                        conn?.endpoint?.originUrl?.let { add(it) }
                                        val srv = latest.settings.activeServer
                                        srv?.directUrl?.let { UrlNormalizer.originOf(it) }?.let { add(it) }
                                        srv?.relayUrl?.let { UrlNormalizer.originOf(it) }?.let { add(it) }
                                    }
                                },
                                isRelayActiveProvider = {
                                    val conn = viewModel.uiState.value.connectionState as? ConnectionUiState.Connected
                                    conn?.endpoint?.transportType == TransportType.RELAY
                                },
                                onInjectViewport = { wv ->
                                    val latestSettings = viewModel.uiState.value.settings
                                    val landscape = wv.width >= wv.height
                                    val widthDp = if (wv.width > 0) {
                                        wv.width / ctx.resources.displayMetrics.density
                                    } else {
                                        webViewWidthDp
                                    }
                                    val spec = ViewportScaleEngine.compute(
                                        webViewWidthDp = widthDp,
                                        logicalWidthPx = latestSettings.logicalWidthFor(landscape),
                                        pinchZoomEnabled = latestSettings.pinchZoomEnabled,
                                    )
                                    MulticaWebViewFactory.injectViewportScale(wv, spec)
                                },
                                onPageStartedCallback = { viewModel.onWebPageStarted() },
                                onPageFinishedCallback = { back, fwd ->
                                    viewModel.onWebNavigationUpdated(back, fwd)
                                },
                                onMainFrameError = { err -> viewModel.onWebError(err) },
                                onRelayAuthExpired = { viewModel.onRelayAuthExpired() },
                                onExternalUrl = onOpenExternalUrl,
                                onPairingUri = { uri -> viewModel.handlePairingUri(uri) },
                            )
                            val chromeClient = MulticaWebChromeClient(
                                onProgressChangedCallback = { viewModel.onWebProgressChanged(it) },
                                onLaunchFileChooser = onLaunchFileChooser,
                            )
                            MulticaWebViewFactory.create(
                                context = ctx,
                                pinchZoomEnabled = state.settings.pinchZoomEnabled,
                                webViewClient = client,
                                webChromeClient = chromeClient,
                            ).also { created ->
                                webViewRef = created
                                onWebViewReady(created)
                            }
                        },
                    )

                    if (state.pageProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { state.pageProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .align(Alignment.TopCenter),
                        )
                    }

                    // Probing overlay
                    val probingState = state.connectionState as? ConnectionUiState.Probing
                    if (probingState != null) {
                        ConnectionStatusOverlay(
                            isProbing = true,
                            title = "Connecting to ${probingState.server.name}",
                            subtitle = "Smart Auto is checking Direct and HTTPS Relay routes…",
                            onRetry = { viewModel.reconnectActiveServer() },
                            onSwitchServer = { viewModel.toggleServerManager(true) },
                            onOpenSettings = { viewModel.toggleSettings(true) },
                        )
                    }

                    // Error / Offline reconnect overlay
                    val errorState = state.connectionState as? ConnectionUiState.Error
                    val activeErrorMessage = errorState?.message ?: state.webError
                    if (probingState == null && activeErrorMessage != null) {
                        ConnectionStatusOverlay(
                            isProbing = false,
                            title = "Unable to reach ${activeServer.name}",
                            subtitle = activeErrorMessage,
                            onRetry = {
                                viewModel.clearWebError()
                                viewModel.reconnectActiveServer()
                            },
                            onSwitchServer = { viewModel.toggleServerManager(true) },
                            onOpenSettings = { viewModel.toggleSettings(true) },
                        )
                    }

                    // Game-style floating assistant bubble & quick menu
                    FloatingAssistOverlay(
                        settings = state.settings,
                        isLandscapeNow = isLandscapeNow,
                        connectionState = state.connectionState,
                        canGoBack = state.canGoBack,
                        canGoForward = state.canGoForward,
                        showQuickMenu = state.showQuickMenu,
                        onToggleQuickMenu = { viewModel.toggleQuickMenu(it) },
                        onPositionCommitted = { x, y -> viewModel.setFloatingBallPosition(x, y) },
                        onSelectScalePreset = { widthPx -> viewModel.setLogicalWidth(isLandscapeNow, widthPx) },
                        onStepScale = { delta -> viewModel.stepLogicalWidth(isLandscapeNow, delta) },
                        onSelectOrientation = { viewModel.setOrientationMode(it) },
                        onBack = { webViewRef?.takeIf { it.canGoBack() }?.goBack() },
                        onForward = { webViewRef?.takeIf { it.canGoForward() }?.goForward() },
                        onReload = {
                            if (state.connectionState is ConnectionUiState.Error) {
                                viewModel.reconnectActiveServer()
                            } else {
                                webViewRef?.reload()
                            }
                        },
                        onToggleKeepScreenOn = { viewModel.setKeepScreenOn(it) },
                        onOpenServers = { viewModel.toggleServerManager(true) },
                        onOpenSettings = { viewModel.toggleSettings(true) },
                    )
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
            )
    }

    if (state.showSettings) {
        SettingsDialog(
            settings = state.settings,
            isLandscapeNow = isLandscapeNow,
            webViewWidthDp = webViewWidthDp,
            onDismiss = { viewModel.toggleSettings(false) },
            onOrientationChange = { viewModel.setOrientationMode(it) },
            onLogicalWidthChange = { landscape, widthPx -> viewModel.setLogicalWidth(landscape, widthPx) },
            onPinchZoomChange = { viewModel.setPinchZoomEnabled(it) },
            onImmersiveChange = { viewModel.setImmersiveFullscreen(it) },
            onKeepScreenOnChange = { viewModel.setKeepScreenOn(it) },
            onAssistModeChange = { viewModel.setAssistTriggerMode(it) },
        )
    }

    if (state.showServerManager) {
        ServerManagerDialog(
            servers = state.settings.servers,
            activeServerId = state.settings.activeServerId,
            onDismiss = { viewModel.toggleServerManager(false) },
            onSelectServer = { viewModel.selectServer(it) },
            onSaveServer = { viewModel.saveServer(it, setActive = true) },
            onDeleteServer = { viewModel.deleteServer(it) },
            onOpenQrScanner = {
                viewModel.toggleServerManager(false)
                viewModel.toggleQrScanner(true)
            },
            onTestConnectivity = { profile -> viewModel.testConnectivity(profile) },
        )
    }

    if (state.showQrScanner) {
        QrScannerDialog(
            onQrScanned = { raw -> viewModel.handlePairingUri(raw) },
            onDismiss = { viewModel.toggleQrScanner(false) },
        )
    }

    val pendingPairing = state.pendingPairingProfile
    if (pendingPairing != null) {
        PairingConfirmDialog(
            profile = pendingPairing,
            onConfirm = { viewModel.confirmPendingPairing(it) },
            onDismiss = { viewModel.dismissPendingPairing() },
        )
    }
}

@Composable
private fun OnboardingWelcomeScreen(
    onScanQr: () -> Unit,
    onAddManual: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(min = 300.dp, max = 520.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "Multica Android",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "Connect to your self-hosted Multica workstation with landscape proportional scaling and Smart Auto connectivity.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(onClick = onScanQr, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan QR Code")
                    }
                    OutlinedButton(onClick = onAddManual, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Server")
                    }
                }
                OutlinedButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Display & Orientation Settings")
                }
            }
        }
    }
}

@Composable
private fun ConnectionStatusOverlay(
    isProbing: Boolean,
    title: String,
    subtitle: String,
    onRetry: () -> Unit,
    onSwitchServer: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(min = 300.dp, max = 480.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isProbing) {
                    CircularProgressIndicator()
                } else {
                    Icon(
                        imageVector = Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(40.dp),
                    )
                }

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                if (!isProbing) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRetry) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry")
                        }
                        OutlinedButton(onClick = onSwitchServer) {
                            Icon(Icons.Default.Dns, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Servers")
                        }
                        OutlinedButton(onClick = onOpenSettings) {
                            Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}
