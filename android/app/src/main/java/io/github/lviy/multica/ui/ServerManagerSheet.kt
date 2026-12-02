package io.github.lviy.multica.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.lviy.multica.connection.ConnectivityReport
import io.github.lviy.multica.data.ConnectionMode
import io.github.lviy.multica.data.ServerProfile
import io.github.lviy.multica.data.UrlNormalizer
import kotlinx.coroutines.launch

@Composable
fun ServerManagerDialog(
    servers: List<ServerProfile>,
    activeServerId: String?,
    onDismiss: () -> Unit,
    onSelectServer: (String) -> Unit,
    onSaveServer: (ServerProfile) -> Unit,
    onDeleteServer: (String) -> Unit,
    onOpenQrScanner: () -> Unit,
    onTestConnectivity: suspend (ServerProfile) -> ConnectivityReport,
) {
    var editingProfile by remember { mutableStateOf<ServerProfile?>(null) }
    var isCreatingNew by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(min = 320.dp, max = 600.dp)
                .fillMaxHeight(0.92f),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            if (isCreatingNew || editingProfile != null) {
                ServerEditorContent(
                    initial = editingProfile,
                    onCancel = {
                        editingProfile = null
                        isCreatingNew = false
                    },
                    onSave = { saved ->
                        onSaveServer(saved)
                        editingProfile = null
                        isCreatingNew = false
                    },
                    onTestConnectivity = onTestConnectivity,
                )
            } else {
                ServerListContent(
                    servers = servers,
                    activeServerId = activeServerId,
                    onDismiss = onDismiss,
                    onSelectServer = onSelectServer,
                    onAddManual = { isCreatingNew = true },
                    onScanQr = onOpenQrScanner,
                    onEditServer = { editingProfile = it },
                    onDeleteServer = onDeleteServer,
                )
            }
        }
    }
}

@Composable
private fun ServerListContent(
    servers: List<ServerProfile>,
    activeServerId: String?,
    onDismiss: () -> Unit,
    onSelectServer: (String) -> Unit,
    onAddManual: () -> Unit,
    onScanQr: () -> Unit,
    onEditServer: (ServerProfile) -> Unit,
    onDeleteServer: (String) -> Unit,
) {
    Column(modifier = Modifier.padding(20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Multica Servers",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "Close")
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onScanQr, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Scan QR")
            }
            OutlinedButton(onClick = onAddManual, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Add Manually")
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (servers.isEmpty()) {
                Text(
                    text = "No servers configured yet. Scan a multica-bridge QR code or add your self-hosted Multica URL manually.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                servers.forEach { server ->
                    val isActive = server.id == activeServerId
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectServer(server.id) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isActive) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        },
                        border = BorderStroke(
                            width = if (isActive) 1.5.dp else 1.dp,
                            color = if (isActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = server.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (isActive) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Active",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = server.primaryDisplayUrl(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = modeLabel(server.connectionMode),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            IconButton(onClick = { onEditServer(server) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit")
                            }
                            IconButton(onClick = { onDeleteServer(server.id) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Connection Tips",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "• Smart Auto tries Direct first (LAN / VPN / Tailscale / USB adb reverse) and falls back to HTTPS Relay automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "• USB debugging shortcut: run `adb reverse tcp:3000 tcp:3000` on your PC and connect to `http://localhost:3000`.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerEditorContent(
    initial: ServerProfile?,
    onCancel: () -> Unit,
    onSave: (ServerProfile) -> Unit,
    onTestConnectivity: suspend (ServerProfile) -> ConnectivityReport,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var directUrl by remember { mutableStateOf(initial?.directUrl.orEmpty()) }
    var relayUrl by remember { mutableStateOf(initial?.relayUrl.orEmpty()) }
    var relayToken by remember { mutableStateOf(initial?.relayToken.orEmpty()) }
    var showToken by remember { mutableStateOf(false) }
    var connectionMode by remember { mutableStateOf(initial?.connectionMode ?: ConnectionMode.SMART_AUTO) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var connectivityReport by remember { mutableStateOf<ConnectivityReport?>(null) }

    fun buildValidatedProfile(): ServerProfile? {
        val normDirect = if (directUrl.isNotBlank()) {
            UrlNormalizer.normalize(directUrl, defaultScheme = "http") ?: run {
                errorText = "Direct URL must be a valid http:// or https:// address"
                return null
            }
        } else {
            ""
        }
        val normRelay = if (relayUrl.isNotBlank()) {
            UrlNormalizer.normalize(relayUrl, defaultScheme = "https") ?: run {
                errorText = "Relay URL must be a valid https:// or http:// address"
                return null
            }
        } else {
            ""
        }
        if (normDirect.isEmpty() && normRelay.isEmpty()) {
            errorText = "Enter at least a Direct URL or an HTTPS Relay URL"
            return null
        }
        val resolvedName = name.trim().ifEmpty {
            UrlNormalizer.hostOf(normDirect.ifEmpty { normRelay }) ?: "Multica Server"
        }
        errorText = null
        return ServerProfile(
            id = initial?.id ?: java.util.UUID.randomUUID().toString(),
            name = resolvedName,
            directUrl = normDirect,
            relayUrl = normRelay,
            relayToken = relayToken.trim(),
            connectionMode = connectionMode,
        )
    }

    Column(modifier = Modifier.padding(20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (initial == null) "Add Server" else "Edit Server",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            IconButton(onClick = onCancel) {
                Icon(Icons.Default.Close, contentDescription = "Cancel")
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Server Name") },
                placeholder = { Text("My Workstation") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = directUrl,
                onValueChange = { directUrl = it; errorText = null },
                label = { Text("Direct URL (Optional — LAN / VPN / localhost)") },
                placeholder = { Text("http://localhost:3000") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = relayUrl,
                onValueChange = { relayUrl = it; errorText = null },
                label = { Text("HTTPS Relay URL (Optional — 5G / Remote)") },
                placeholder = { Text("https://relay.example.com") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = relayToken,
                onValueChange = { relayToken = it },
                label = { Text("Relay Bearer Token (Optional)") },
                singleLine = true,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showToken = !showToken }) {
                        Icon(
                            imageVector = if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle token visibility",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Connection Strategy",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConnectionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = connectionMode == mode,
                            onClick = { connectionMode = mode },
                            label = { Text(modeLabel(mode)) },
                        )
                    }
                }
            }

            if (errorText != null) {
                Text(
                    text = errorText.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (connectivityReport != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Connectivity Check",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        connectivityReport?.results?.forEach { r ->
                            val status = when {
                                r.reachable && r.bridgeConnected == false -> "Relay OK, bridge offline (${r.latencyMs}ms)"
                                r.reachable -> "Reachable (${r.latencyMs}ms)"
                                else -> r.errorMessage ?: "Unreachable"
                            }
                            Text(
                                text = "• ${r.transportType.displayName}: $status",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (r.reachable && r.bridgeConnected != false) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = {
                    val candidate = buildValidatedProfile() ?: return@OutlinedButton
                    testing = true
                    connectivityReport = null
                    scope.launch {
                        connectivityReport = onTestConnectivity(candidate)
                        testing = false
                    }
                },
                enabled = !testing,
            ) {
                if (testing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text("Test")
            }

            Spacer(modifier = Modifier.weight(1f))

            TextButton(onClick = onCancel) {
                Text("Cancel")
            }

            Button(
                onClick = {
                    val profile = buildValidatedProfile() ?: return@Button
                    onSave(profile)
                },
            ) {
                Text("Save & Connect")
            }
        }
    }
}

@Composable
fun PairingConfirmDialog(
    profile: ServerProfile,
    onConfirm: (ServerProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pair Multica Server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Name: ${profile.name}", fontWeight = FontWeight.Medium)
                if (profile.hasDirect) {
                    Text("Direct: ${profile.directUrl}", style = MaterialTheme.typography.bodySmall)
                }
                if (profile.hasRelay) {
                    Text("HTTPS Relay: ${profile.relayUrl}", style = MaterialTheme.typography.bodySmall)
                }
                if (profile.relayToken.isNotBlank()) {
                    Text("Relay Token: ••••••••", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    text = "Strategy: ${modeLabel(profile.connectionMode)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(profile) }) {
                Text("Connect")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private fun modeLabel(mode: ConnectionMode): String = when (mode) {
    ConnectionMode.SMART_AUTO -> "Smart Auto (Direct -> Relay)"
    ConnectionMode.DIRECT_ONLY -> "Direct Only"
    ConnectionMode.RELAY_ONLY -> "HTTPS Relay Only"
}
