package io.github.lviy.multica.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ScreenLockLandscape
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.lviy.multica.data.AppSettings
import io.github.lviy.multica.data.AssistTriggerMode
import io.github.lviy.multica.data.OrientationMode
import io.github.lviy.multica.data.ScalePreset
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun FloatingAssistOverlay(
    settings: AppSettings,
    isLandscapeNow: Boolean,
    connectionState: ConnectionUiState,
    canGoBack: Boolean,
    canGoForward: Boolean,
    showQuickMenu: Boolean,
    onToggleQuickMenu: (Boolean) -> Unit,
    onPositionCommitted: (Float, Float) -> Unit,
    onSelectScalePreset: (Int) -> Unit,
    onStepScale: (Int) -> Unit,
    onSelectOrientation: (OrientationMode) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onOpenServers: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val bubbleSize = 46.dp
        val bubblePx = with(density) { bubbleSize.toPx() }
        val maxX = (constraints.maxWidth - bubblePx).coerceAtLeast(1f)
        val maxY = (constraints.maxHeight - bubblePx).coerceAtLeast(1f)

        var xFraction by remember(settings.floatingBallXFraction) {
            mutableFloatStateOf(settings.floatingBallXFraction)
        }
        var yFraction by remember(settings.floatingBallYFraction) {
            mutableFloatStateOf(settings.floatingBallYFraction)
        }
        var isDragging by remember { mutableStateOf(false) }
        var interactionTick by remember { mutableIntStateOf(0) }
        var isIdle by remember { mutableStateOf(false) }

        LaunchedEffect(interactionTick, isDragging, showQuickMenu) {
            if (isDragging || showQuickMenu) {
                isIdle = false
            } else {
                isIdle = false
                delay(3000L)
                isIdle = true
            }
        }

        val targetAlpha = when {
            showQuickMenu || isDragging -> 0.96f
            isIdle -> 0.30f
            else -> 0.78f
        }
        val animatedAlpha by animateFloatAsState(
            targetValue = targetAlpha,
            animationSpec = tween(durationMillis = 350),
            label = "assistAlpha",
        )

        if (settings.assistTriggerMode == AssistTriggerMode.FLOATING_BALL) {
            val offsetX = (xFraction.coerceIn(0f, 1f) * maxX).roundToInt()
            val offsetY = (yFraction.coerceIn(0.05f, 0.95f) * maxY).roundToInt()

            Box(
                modifier = Modifier
                    .offset { IntOffset(offsetX, offsetY) }
                    .size(bubbleSize)
                    .alpha(animatedAlpha)
                    .shadow(6.dp, CircleShape)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                    .border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                        shape = CircleShape,
                    )
                    .pointerInput(maxX, maxY) {
                        detectDragGestures(
                            onDragStart = {
                                isDragging = true
                                interactionTick += 1
                            },
                            onDragEnd = {
                                isDragging = false
                                val snappedX = if (xFraction < 0.5f) 0.02f else 0.98f
                                val clampedY = yFraction.coerceIn(0.08f, 0.92f)
                                xFraction = snappedX
                                yFraction = clampedY
                                onPositionCommitted(snappedX, clampedY)
                                interactionTick += 1
                            },
                            onDragCancel = {
                                isDragging = false
                                interactionTick += 1
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                xFraction = ((xFraction * maxX) + dragAmount.x).coerceIn(0f, maxX) / maxX
                                yFraction = ((yFraction * maxY) + dragAmount.y).coerceIn(0f, maxY) / maxY
                            },
                        )
                    }
                    .clickable {
                        interactionTick += 1
                        onToggleQuickMenu(!showQuickMenu)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (showQuickMenu) Icons.Default.Close else Icons.Default.Tune,
                    contentDescription = "Quick Controls",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        } else {
            // Subtle right-edge swipe/tap handle when floating bubble is disabled
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp)
                    .width(10.dp)
                    .height(72.dp)
                    .alpha(if (showQuickMenu) 0.9f else 0.35f)
                    .clip(RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable { onToggleQuickMenu(!showQuickMenu) },
            )
        }

        if (showQuickMenu) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { onToggleQuickMenu(false) },
                contentAlignment = Alignment.Center,
            ) {
                QuickControlPanel(
                    settings = settings,
                    isLandscapeNow = isLandscapeNow,
                    connectionState = connectionState,
                    canGoBack = canGoBack,
                    canGoForward = canGoForward,
                    onDismiss = { onToggleQuickMenu(false) },
                    onSelectScalePreset = onSelectScalePreset,
                    onStepScale = onStepScale,
                    onSelectOrientation = onSelectOrientation,
                    onBack = onBack,
                    onForward = onForward,
                    onReload = onReload,
                    onToggleKeepScreenOn = onToggleKeepScreenOn,
                    onOpenServers = onOpenServers,
                    onOpenSettings = onOpenSettings,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickControlPanel(
    settings: AppSettings,
    isLandscapeNow: Boolean,
    connectionState: ConnectionUiState,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onDismiss: () -> Unit,
    onSelectScalePreset: (Int) -> Unit,
    onStepScale: (Int) -> Unit,
    onSelectOrientation: (OrientationMode) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onOpenServers: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val currentLogicalWidth = settings.logicalWidthFor(isLandscapeNow)
    val orientationTag = if (isLandscapeNow) "Landscape" else "Portrait"

    Surface(
        modifier = Modifier
            .padding(16.dp)
            .widthIn(min = 300.dp, max = 440.dp)
            .clickable(enabled = false) {},
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = settings.activeServer?.name ?: "Multica",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val subtitle = when (connectionState) {
                        is ConnectionUiState.Connected -> {
                            "${connectionState.endpoint.transportType.displayName} · ${connectionState.endpoint.latencyMs}ms"
                        }
                        is ConnectionUiState.Probing -> "Probing Smart Auto…"
                        is ConnectionUiState.Error -> "Disconnected"
                        ConnectionUiState.NoServer -> "No server configured"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // WebView Navigation + Quick Actions Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { onBack(); onDismiss() }, enabled = canGoBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                IconButton(onClick = { onForward(); onDismiss() }, enabled = canGoForward) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward")
                }
                IconButton(onClick = { onReload(); onDismiss() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload")
                }
                IconButton(onClick = { onToggleKeepScreenOn(!settings.keepScreenOn) }) {
                    Icon(
                        imageVector = Icons.Default.LightMode,
                        contentDescription = "Keep Screen On",
                        tint = if (settings.keepScreenOn) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                IconButton(onClick = onOpenServers) {
                    Icon(Icons.Default.Dns, contentDescription = "Switch Server")
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings")
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // Quick Scale Control (independent per current orientation)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Scale ($orientationTag): ${if (currentLogicalWidth == 0) "Native" else "${currentLogicalWidth}px"}",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onStepScale(-64) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Remove, contentDescription = "Zoom in (narrower logical width)")
                    }
                    IconButton(onClick = { onStepScale(64) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Add, contentDescription = "Zoom out (wider logical width)")
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ScalePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = currentLogicalWidth == preset.logicalWidthPx,
                        onClick = { onSelectScalePreset(preset.logicalWidthPx) },
                        label = { Text(preset.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Quick Orientation Control
            Text(
                text = "Orientation",
                style = MaterialTheme.typography.labelLarge,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.orientationMode == OrientationMode.LANDSCAPE,
                    onClick = { onSelectOrientation(OrientationMode.LANDSCAPE) },
                    leadingIcon = { Icon(Icons.Default.ScreenLockLandscape, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Landscape") },
                )
                FilterChip(
                    selected = settings.orientationMode == OrientationMode.PORTRAIT,
                    onClick = { onSelectOrientation(OrientationMode.PORTRAIT) },
                    leadingIcon = { Icon(Icons.Default.ScreenLockPortrait, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Portrait") },
                )
                FilterChip(
                    selected = settings.orientationMode == OrientationMode.SYSTEM,
                    onClick = { onSelectOrientation(OrientationMode.SYSTEM) },
                    leadingIcon = { Icon(Icons.Default.ScreenRotation, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Auto") },
                )
            }
        }
    }
}
