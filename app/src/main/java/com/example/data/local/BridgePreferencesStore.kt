package com.example.data.local

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.studioPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "ghosteraser_studio_prefs")

enum class EraseEngineMode {
    LOCAL_GPU_SHADER,
    REMOTE_LAMA_GPU
}

enum class ColabConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

data class ActiveBackendEndpoint(
    val baseUrl: String,
    val apiKey: String,
    val hfToken: String,
    val isColabSession: Boolean,
    val isGradioSpace: Boolean
) {
    val isConfigured: Boolean
        get() = baseUrl.startsWith("https://") && baseUrl.length > 10
    val hasApiKey: Boolean
        get() = apiKey.isNotBlank()
    val hasHfToken: Boolean
        get() = hfToken.isNotBlank()
}

data class ColabConnectionPrefs(
    val tunnelUrl: String = "",
    val sessionKey: String = "",
    val notebookUrl: String = ""
)

object PrewiredBackendConfig {
    const val isConfigured: Boolean = false

    fun isValidPublicHttpsUrl(raw: String): Boolean {
        val cleaned = raw.trim()
        if (!cleaned.startsWith("https://", ignoreCase = true)) return false
        val uri = runCatching { Uri.parse(cleaned) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.trim().orEmpty()
        if (host.isBlank() || !host.contains('.')) return false
        if (host == "localhost" || host == "0.0.0.0" || host == "::1" ||
            host.startsWith("127.") || host.startsWith("10.") ||
            host.startsWith("192.168.") || host.startsWith("169.254.")
        ) {
            return false
        }
        val parts = host.split('.')
        if (parts.size == 4 && parts[0] == "172") {
            val second = parts[1].toIntOrNull()
            if (second != null && second in 16..31) return false
        }
        return true
    }
}

data class StudioBackendStatus(
    val isConfigured: Boolean = false,
    val isOnline: Boolean = false,
    val isColabConnected: Boolean = false,
    val connectionState: ColabConnectionState = ColabConnectionState.DISCONNECTED,
    val activeTunnelUrl: String = "",
    val activeSessionKey: String = "",
    val notebookUrl: String = "",
    val hardwareLabel: String = "Disconnected",
    val lastLatencyMs: Long = 0L,
    val lastError: String? = null,
    val preferredEngine: EraseEngineMode = EraseEngineMode.REMOTE_LAMA_GPU
) {
    val hasNotebookLink: Boolean
        get() = PrewiredBackendConfig.isValidPublicHttpsUrl(notebookUrl)
}

data class InpaintEngineSettings(
    val modelApiValue: String = "lama",
    val featherPx: Int = 9,
    val dilatePx: Int = 6
)

class BridgePreferencesStore(private val context: Context) {
    private object Keys {
        val ENGINE_MODE = stringPreferencesKey("preferred_engine_mode")
        val COLAB_TUNNEL_URL = stringPreferencesKey("colab_tunnel_url")
        val COLAB_SESSION_KEY = stringPreferencesKey("colab_session_key")
        val COLAB_NOTEBOOK_URL = stringPreferencesKey("colab_notebook_url")
        val INPAINT_MODEL = stringPreferencesKey("inpaint_model")
        val INPAINT_FEATHER_PX = androidx.datastore.preferences.core.intPreferencesKey("inpaint_feather_px")
        val INPAINT_DILATE_PX = androidx.datastore.preferences.core.intPreferencesKey("inpaint_dilate_px")
    }

    val colabPrefsFlow: Flow<ColabConnectionPrefs> = context.studioPrefsDataStore.data.map { prefs ->
        ColabConnectionPrefs(
            tunnelUrl = prefs[Keys.COLAB_TUNNEL_URL].orEmpty(),
            sessionKey = prefs[Keys.COLAB_SESSION_KEY].orEmpty(),
            notebookUrl = prefs[Keys.COLAB_NOTEBOOK_URL].orEmpty()
        )
    }

    val inpaintSettingsFlow: Flow<InpaintEngineSettings> = context.studioPrefsDataStore.data.map { prefs ->
        InpaintEngineSettings(
            modelApiValue = prefs[Keys.INPAINT_MODEL]?.lowercase()?.takeIf { it in setOf("lama", "telea", "ns") } ?: "lama",
            featherPx = (prefs[Keys.INPAINT_FEATHER_PX] ?: 9).coerceIn(0, 24),
            dilatePx = (prefs[Keys.INPAINT_DILATE_PX] ?: 6).coerceIn(0, 20)
        )
    }

    val preferredEngineFlow: Flow<EraseEngineMode> = context.studioPrefsDataStore.data.map { prefs ->
        val saved = prefs[Keys.ENGINE_MODE]
        val hasColab = !prefs[Keys.COLAB_TUNNEL_URL].isNullOrBlank()
        if (saved != null) {
            runCatching { EraseEngineMode.valueOf(saved) }.getOrDefault(EraseEngineMode.REMOTE_LAMA_GPU)
        } else if (hasColab) {
            EraseEngineMode.REMOTE_LAMA_GPU
        } else {
            EraseEngineMode.LOCAL_GPU_SHADER
        }
    }

    suspend fun getActiveEndpoint(): ActiveBackendEndpoint {
        val colab = colabPrefsFlow.first()
        if (PrewiredBackendConfig.isValidPublicHttpsUrl(colab.tunnelUrl)) {
            return ActiveBackendEndpoint(
                baseUrl = colab.tunnelUrl.trim().trimEnd('/'),
                apiKey = colab.sessionKey.trim(),
                hfToken = "",
                isColabSession = true,
                isGradioSpace = false
            )
        }
        return ActiveBackendEndpoint("", "", "", isColabSession = false, isGradioSpace = false)
    }

    suspend fun saveColabConnection(tunnelUrl: String, sessionKey: String) {
        val cleanUrl = tunnelUrl.trim().trimEnd('/')
        context.studioPrefsDataStore.edit { prefs ->
            prefs[Keys.COLAB_TUNNEL_URL] = cleanUrl
            prefs[Keys.COLAB_SESSION_KEY] = sessionKey.trim()
            prefs[Keys.ENGINE_MODE] = EraseEngineMode.REMOTE_LAMA_GPU.name
        }
    }

    suspend fun clearColabConnection() {
        context.studioPrefsDataStore.edit { prefs ->
            prefs.remove(Keys.COLAB_TUNNEL_URL)
            prefs.remove(Keys.COLAB_SESSION_KEY)
        }
    }

    suspend fun saveColabNotebookUrl(notebookUrl: String) {
        val trimmed = notebookUrl.trim()
        context.studioPrefsDataStore.edit { prefs ->
            if (trimmed.isBlank()) {
                prefs.remove(Keys.COLAB_NOTEBOOK_URL)
            } else {
                prefs[Keys.COLAB_NOTEBOOK_URL] = trimmed
            }
        }
    }

    suspend fun setPreferredEngine(mode: EraseEngineMode) {
        context.studioPrefsDataStore.edit { prefs ->
            prefs[Keys.ENGINE_MODE] = mode.name
        }
    }

    suspend fun saveInpaintSettings(modelApiValue: String, featherPx: Int, dilatePx: Int) {
        context.studioPrefsDataStore.edit { prefs ->
            prefs[Keys.INPAINT_MODEL] = modelApiValue.lowercase()
            prefs[Keys.INPAINT_FEATHER_PX] = featherPx.coerceIn(0, 24)
            prefs[Keys.INPAINT_DILATE_PX] = dilatePx.coerceIn(0, 20)
        }
    }
}
