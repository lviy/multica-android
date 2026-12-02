package io.github.lviy.multica.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.lviy.multica.data.AppSettings
import io.github.lviy.multica.data.AssistTriggerMode
import io.github.lviy.multica.data.OrientationMode
import io.github.lviy.multica.data.ScalePreset
import io.github.lviy.multica.webview.ViewportScaleEngine
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(
    settings: AppSettings,
    isLandscapeNow: Boolean,
    webViewWidthDp: Float,
    onDismiss: () -> Unit,
    onOrientationChange: (OrientationMode) -> Unit,
    onLogicalWidthChange: (isLandscape: Boolean, widthPx: Int) -> Unit,
    onPinchZoomChange: (Boolean) -> Unit,
    onImmersiveChange: (Boolean) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onAssistModeChange: (AssistTriggerMode) -> Unit,
) {
    var editingLandscape by remember(isLandscapeNow) { mutableStateOf(isLandscapeNow) }
    val editedWidth = settings.logicalWidthFor(editingLandscape)
    val previewSpec = ViewportScaleEngine.compute(
        webViewWidthDp = webViewWidthDp,
        logicalWidthPx = editedWidth,
        pinchZoomEnabled = settings.pinchZoomEnabled,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(min = 320.dp, max = 560.dp)
                .fillMaxHeight(0.92f),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Display & Control Settings",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close Settings")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // 1. Screen Orientation
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Screen Orientation",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = settings.orientationMode == OrientationMode.LANDSCAPE,
                                onClick = { onOrientationChange(OrientationMode.LANDSCAPE) },
                                label = { Text("Landscape (Default)") },
                            )
                            FilterChip(
                                selected = settings.orientationMode == OrientationMode.PORTRAIT,
                                onClick = { onOrientationChange(OrientationMode.PORTRAIT) },
                                label = { Text("Portrait") },
                            )
                            FilterChip(
                                selected = settings.orientationMode == OrientationMode.SYSTEM,
                                onClick = { onOrientationChange(OrientationMode.SYSTEM) },
                                label = { Text("Follow System") },
                            )
                        }
                    }

                    HorizontalDivider()

                    // 2. Proportional Scaling (Independent per orientation)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Proportional Viewport Scale",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (editedWidth == 0) {
                                    "Native (100%)"
                                } else {
                                    "${editedWidth}px · ${(previewSpec.scale * 100f).roundToInt()}%"
                                },
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }

                        Text(
                            text = "Landscape and portrait store independent logical widths. Widths >= 768px render Multica's full desktop layout.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = editingLandscape,
                                onClick = { editingLandscape = true },
                                label = {
                                    val v = settings.landscapeLogicalWidth
                                    Text("Landscape (${if (v == 0) "Native" else "${v}px"})")
                                },
                            )
                            FilterChip(
                                selected = !editingLandscape,
                                onClick = { editingLandscape = false },
                                label = {
                                    val v = settings.portraitLogicalWidth
                                    Text("Portrait (${if (v == 0) "Native" else "${v}px"})")
                                },
                            )
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ScalePreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = editedWidth == preset.logicalWidthPx,
                                    onClick = { onLogicalWidthChange(editingLandscape, preset.logicalWidthPx) },
                                    label = { Text(preset.label) },
                                )
                            }
                        }

                        val sliderValue = if (editedWidth == 0) {
                            if (editingLandscape) 1280f else 960f
                        } else {
                            editedWidth.toFloat()
                        }

                        Slider(
                            value = sliderValue.coerceIn(
                                ViewportScaleEngine.MIN_LOGICAL_WIDTH.toFloat(),
                                ViewportScaleEngine.MAX_LOGICAL_WIDTH.toFloat(),
                            ),
                            onValueChange = { value ->
                                val snapped = ((value / 16f).roundToInt() * 16)
                                    .coerceIn(
                                        ViewportScaleEngine.MIN_LOGICAL_WIDTH,
                                        ViewportScaleEngine.MAX_LOGICAL_WIDTH,
                                    )
                                onLogicalWidthChange(editingLandscape, snapped)
                            },
                            valueRange = ViewportScaleEngine.MIN_LOGICAL_WIDTH.toFloat()..
                                ViewportScaleEngine.MAX_LOGICAL_WIDTH.toFloat(),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("640px (Larger)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("1280px", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("1920px (Wider)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    HorizontalDivider()

                    // 3. Controls & Ergonomics
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Controls & Fullscreen",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        SettingsToggleRow(
                            title = "Pinch-to-Zoom",
                            subtitle = "Allow two-finger zoom on top of proportional scale",
                            checked = settings.pinchZoomEnabled,
                            onCheckedChange = onPinchZoomChange,
                        )

                        SettingsToggleRow(
                            title = "Immersive Fullscreen",
                            subtitle = "Hide system status and navigation bars (swipe edge to reveal)",
                            checked = settings.immersiveFullscreen,
                            onCheckedChange = onImmersiveChange,
                        )

                        SettingsToggleRow(
                            title = "Keep Screen On",
                            subtitle = "Prevent sleep while monitoring live runs and terminals",
                            checked = settings.keepScreenOn,
                            onCheckedChange = onKeepScreenOnChange,
                        )

                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Quick Assist Trigger",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = settings.assistTriggerMode == AssistTriggerMode.FLOATING_BALL,
                                onClick = { onAssistModeChange(AssistTriggerMode.FLOATING_BALL) },
                                label = { Text("Floating Bubble") },
                            )
                            FilterChip(
                                selected = settings.assistTriggerMode == AssistTriggerMode.EDGE_SWIPE,
                                onClick = { onAssistModeChange(AssistTriggerMode.EDGE_SWIPE) },
                                label = { Text("Edge Handle") },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
