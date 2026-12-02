package io.github.lviy.multica.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class OrientationMode {
    LANDSCAPE,
    PORTRAIT,
    SYSTEM,
}

@Serializable
enum class AssistTriggerMode {
    FLOATING_BALL,
    EDGE_SWIPE,
}

@Serializable
enum class ConnectionMode {
    SMART_AUTO,
    DIRECT_ONLY,
    RELAY_ONLY,
}

enum class ScalePreset(val logicalWidthPx: Int, val label: String) {
    NATIVE(0, "Native"),
    COMPACT(1024, "1024px"),
    STANDARD(1280, "1280px"),
    WIDE(1440, "1440px"),
}

@Serializable
data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val directUrl: String = "",
    val relayUrl: String = "",
    val relayToken: String = "",
    val connectionMode: ConnectionMode = ConnectionMode.SMART_AUTO,
) {
    val hasDirect: Boolean
        get() = directUrl.isNotBlank()

    val hasRelay: Boolean
        get() = relayUrl.isNotBlank()

    val isValid: Boolean
        get() = name.isNotBlank() && (hasDirect || hasRelay)

    fun primaryDisplayUrl(): String = when {
        hasDirect && hasRelay -> "$directUrl  |  $relayUrl"
        hasDirect -> directUrl
        hasRelay -> relayUrl
        else -> ""
    }
}

@Serializable
data class AppSettings(
    val orientationMode: OrientationMode = OrientationMode.LANDSCAPE,
    val landscapeLogicalWidth: Int = 1280,
    val portraitLogicalWidth: Int = 960,
    val pinchZoomEnabled: Boolean = true,
    val immersiveFullscreen: Boolean = true,
    val keepScreenOn: Boolean = false,
    val assistTriggerMode: AssistTriggerMode = AssistTriggerMode.FLOATING_BALL,
    val floatingBallXFraction: Float = 0.94f,
    val floatingBallYFraction: Float = 0.50f,
    val servers: List<ServerProfile> = emptyList(),
    val activeServerId: String? = null,
) {
    val activeServer: ServerProfile?
        get() = servers.firstOrNull { it.id == activeServerId } ?: servers.firstOrNull()

    fun logicalWidthFor(isLandscape: Boolean): Int =
        if (isLandscape) landscapeLogicalWidth else portraitLogicalWidth
}
