package io.github.lviy.multica.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.multicaDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "multica_settings"
)

class SettingsRepository(
    private val dataStore: DataStore<Preferences>,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
) {
    constructor(context: Context) : this(context.applicationContext.multicaDataStore)

    private object Keys {
        val ORIENTATION_MODE = stringPreferencesKey("orientation_mode")
        val LANDSCAPE_LOGICAL_WIDTH = intPreferencesKey("landscape_logical_width")
        val PORTRAIT_LOGICAL_WIDTH = intPreferencesKey("portrait_logical_width")
        val PINCH_ZOOM_ENABLED = booleanPreferencesKey("pinch_zoom_enabled")
        val IMMERSIVE_FULLSCREEN = booleanPreferencesKey("immersive_fullscreen")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val ASSIST_TRIGGER_MODE = stringPreferencesKey("assist_trigger_mode")
        val FLOATING_BALL_X = floatPreferencesKey("floating_ball_x")
        val FLOATING_BALL_Y = floatPreferencesKey("floating_ball_y")
        val SERVERS_JSON = stringPreferencesKey("servers_json")
        val ACTIVE_SERVER_ID = stringPreferencesKey("active_server_id")
    }

    val settingsFlow: Flow<AppSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val servers = decodeServers(prefs[Keys.SERVERS_JSON])
            val savedActiveId = prefs[Keys.ACTIVE_SERVER_ID]
            val resolvedActiveId = savedActiveId?.takeIf { id -> servers.any { it.id == id } }
                ?: servers.firstOrNull()?.id

            AppSettings(
                orientationMode = prefs[Keys.ORIENTATION_MODE]
                    ?.let { runCatching { OrientationMode.valueOf(it) }.getOrNull() }
                    ?: OrientationMode.LANDSCAPE,
                landscapeLogicalWidth = prefs[Keys.LANDSCAPE_LOGICAL_WIDTH] ?: 1280,
                portraitLogicalWidth = prefs[Keys.PORTRAIT_LOGICAL_WIDTH] ?: 960,
                pinchZoomEnabled = prefs[Keys.PINCH_ZOOM_ENABLED] ?: true,
                immersiveFullscreen = prefs[Keys.IMMERSIVE_FULLSCREEN] ?: true,
                keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false,
                assistTriggerMode = prefs[Keys.ASSIST_TRIGGER_MODE]
                    ?.let { runCatching { AssistTriggerMode.valueOf(it) }.getOrNull() }
                    ?: AssistTriggerMode.FLOATING_BALL,
                floatingBallXFraction = (prefs[Keys.FLOATING_BALL_X] ?: 0.94f).coerceIn(0f, 1f),
                floatingBallYFraction = (prefs[Keys.FLOATING_BALL_Y] ?: 0.50f).coerceIn(0.05f, 0.95f),
                servers = servers,
                activeServerId = resolvedActiveId,
            )
        }

    suspend fun setOrientationMode(mode: OrientationMode) {
        dataStore.edit { it[Keys.ORIENTATION_MODE] = mode.name }
    }

    suspend fun setLogicalWidth(isLandscape: Boolean, widthPx: Int) {
        val sanitized = sanitizeLogicalWidth(widthPx)
        dataStore.edit { prefs ->
            if (isLandscape) {
                prefs[Keys.LANDSCAPE_LOGICAL_WIDTH] = sanitized
            } else {
                prefs[Keys.PORTRAIT_LOGICAL_WIDTH] = sanitized
            }
        }
    }

    suspend fun setPinchZoomEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.PINCH_ZOOM_ENABLED] = enabled }
    }

    suspend fun setImmersiveFullscreen(enabled: Boolean) {
        dataStore.edit { it[Keys.IMMERSIVE_FULLSCREEN] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        dataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setAssistTriggerMode(mode: AssistTriggerMode) {
        dataStore.edit { it[Keys.ASSIST_TRIGGER_MODE] = mode.name }
    }

    suspend fun setFloatingBallPosition(xFraction: Float, yFraction: Float) {
        dataStore.edit { prefs ->
            prefs[Keys.FLOATING_BALL_X] = xFraction.coerceIn(0f, 1f)
            prefs[Keys.FLOATING_BALL_Y] = yFraction.coerceIn(0.05f, 0.95f)
        }
    }

    suspend fun upsertServer(profile: ServerProfile, setActive: Boolean = false) {
        dataStore.edit { prefs ->
            val current = decodeServers(prefs[Keys.SERVERS_JSON]).toMutableList()
            val index = current.indexOfFirst { it.id == profile.id }
            if (index >= 0) {
                current[index] = profile
            } else {
                current.add(profile)
            }
            prefs[Keys.SERVERS_JSON] = json.encodeToString(current)
            if (setActive || prefs[Keys.ACTIVE_SERVER_ID].isNullOrBlank()) {
                prefs[Keys.ACTIVE_SERVER_ID] = profile.id
            }
        }
    }

    suspend fun deleteServer(serverId: String) {
        dataStore.edit { prefs ->
            val updated = decodeServers(prefs[Keys.SERVERS_JSON]).filterNot { it.id == serverId }
            prefs[Keys.SERVERS_JSON] = json.encodeToString(updated)
            if (prefs[Keys.ACTIVE_SERVER_ID] == serverId) {
                val nextId = updated.firstOrNull()?.id
                if (nextId != null) {
                    prefs[Keys.ACTIVE_SERVER_ID] = nextId
                } else {
                    prefs.remove(Keys.ACTIVE_SERVER_ID)
                }
            }
        }
    }

    suspend fun setActiveServer(serverId: String?) {
        dataStore.edit { prefs ->
            if (serverId.isNullOrBlank()) {
                prefs.remove(Keys.ACTIVE_SERVER_ID)
            } else {
                prefs[Keys.ACTIVE_SERVER_ID] = serverId
            }
        }
    }

    private fun decodeServers(raw: String?): List<ServerProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<ServerProfile>>(raw) }
            .getOrDefault(emptyList())
    }

    companion object {
        fun sanitizeLogicalWidth(widthPx: Int): Int =
            if (widthPx <= 0) 0 else widthPx.coerceIn(640, 1920)
    }
}
