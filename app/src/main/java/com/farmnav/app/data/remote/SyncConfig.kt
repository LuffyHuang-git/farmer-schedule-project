package com.farmnav.app.data.remote

import android.content.Context
import com.farmnav.app.data.model.AuthSession
import com.farmnav.app.data.model.UserRole
import com.farmnav.app.data.model.VehicleRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SyncSettings(
    val enabled: Boolean = true,
    val serverUrl: String = DEFAULT_PUBLIC_URL
) {
    companion object {
        const val DEFAULT_PUBLIC_URL = "https://throwing-portland-transmit-phpbb.trycloudflare.com"
        const val DEFAULT_LAN_URL = "http://192.168.50.70:3000"
        const val DEFAULT_EMULATOR_URL = "http://10.0.2.2:3000"
    }
}

data class SyncStatus(
    val enabled: Boolean = true,
    val serverUrl: String = SyncSettings.DEFAULT_PUBLIC_URL,
    val isConnected: Boolean = false,
    val lastSyncTimeMillis: Long? = null,
    val lastError: String? = null
)

class SyncPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("farm_nav_sync_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<SyncSettings> = _settings.asStateFlow()

    private val _authSession = MutableStateFlow(loadSession())
    val authSession: StateFlow<AuthSession?> = _authSession.asStateFlow()

    private val _voiceAlertEnabled = MutableStateFlow(prefs.getBoolean(KEY_VOICE_ENABLED, true))
    val voiceAlertEnabled: StateFlow<Boolean> = _voiceAlertEnabled.asStateFlow()

    private fun loadSettings(): SyncSettings {
        val enabled = prefs.getBoolean(KEY_ENABLED, true)
        val rawUrl = prefs.getString(KEY_URL, SyncSettings.DEFAULT_PUBLIC_URL)?.trim().orEmpty()
        // 若先前存成模擬器預設 10.0.2.2 且尚未開啟同步，自動升級為外網網址避免實體手機連不上
        val url = when {
            rawUrl.isBlank() -> SyncSettings.DEFAULT_PUBLIC_URL
            !enabled && rawUrl == SyncSettings.DEFAULT_EMULATOR_URL -> SyncSettings.DEFAULT_PUBLIC_URL
            else -> rawUrl
        }
        return SyncSettings(enabled = enabled, serverUrl = normalizeUrl(url))
    }

    private fun loadSession(): AuthSession? {
        val username = prefs.getString(KEY_AUTH_USERNAME, null) ?: return null
        val userId = prefs.getString(KEY_AUTH_USER_ID, "") ?: ""
        val displayName = prefs.getString(KEY_AUTH_DISPLAY_NAME, username) ?: username
        val role = UserRole.fromName(prefs.getString(KEY_AUTH_ROLE, UserRole.USER.name) ?: UserRole.USER.name)
        val vehicleRole = VehicleRole.fromName(
            prefs.getString(KEY_AUTH_VEHICLE_ROLE, VehicleRole.HARVESTER.name) ?: VehicleRole.HARVESTER.name
        )
        val groupId = prefs.getString(KEY_AUTH_GROUP_ID, null)?.ifBlank { null }
        val token = prefs.getString(KEY_AUTH_TOKEN, "") ?: ""
        val isOffline = prefs.getBoolean(KEY_AUTH_OFFLINE, false)
        return AuthSession(
            token = token,
            userId = userId,
            username = username,
            displayName = displayName,
            role = role,
            vehicleRole = vehicleRole,
            groupId = groupId,
            isOffline = isOffline
        )
    }

    fun update(enabled: Boolean, serverUrl: String) {
        val normalized = normalizeUrl(serverUrl)
        prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_URL, normalized)
            .apply()
        _settings.value = SyncSettings(enabled = enabled, serverUrl = normalized)
    }

    fun saveSession(session: AuthSession) {
        prefs.edit()
            .putString(KEY_AUTH_TOKEN, session.token)
            .putString(KEY_AUTH_USER_ID, session.userId)
            .putString(KEY_AUTH_USERNAME, session.username)
            .putString(KEY_AUTH_DISPLAY_NAME, session.displayName)
            .putString(KEY_AUTH_ROLE, session.role.name)
            .putString(KEY_AUTH_VEHICLE_ROLE, session.vehicleRole.name)
            .putString(KEY_AUTH_GROUP_ID, session.groupId)
            .putBoolean(KEY_AUTH_OFFLINE, session.isOffline)
            .apply()
        _authSession.value = session
    }

    fun clearSession() {
        prefs.edit()
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_AUTH_USER_ID)
            .remove(KEY_AUTH_USERNAME)
            .remove(KEY_AUTH_DISPLAY_NAME)
            .remove(KEY_AUTH_ROLE)
            .remove(KEY_AUTH_VEHICLE_ROLE)
            .remove(KEY_AUTH_GROUP_ID)
            .remove(KEY_AUTH_OFFLINE)
            .apply()
        _authSession.value = null
    }

    fun setVoiceAlertEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_ENABLED, enabled).apply()
        _voiceAlertEnabled.value = enabled
    }

    fun isDemoSeeded(): Boolean = prefs.getBoolean(KEY_DEMO_SEEDED, false)

    fun markDemoSeeded() {
        prefs.edit().putBoolean(KEY_DEMO_SEEDED, true).apply()
    }

    companion object {
        private const val KEY_ENABLED = "sync_enabled"
        private const val KEY_URL = "server_url"
        private const val KEY_DEMO_SEEDED = "demo_seeded"
        private const val KEY_VOICE_ENABLED = "voice_alert_enabled"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_AUTH_USER_ID = "auth_user_id"
        private const val KEY_AUTH_USERNAME = "auth_username"
        private const val KEY_AUTH_DISPLAY_NAME = "auth_display_name"
        private const val KEY_AUTH_ROLE = "auth_role"
        private const val KEY_AUTH_VEHICLE_ROLE = "auth_vehicle_role"
        private const val KEY_AUTH_GROUP_ID = "auth_group_id"
        private const val KEY_AUTH_OFFLINE = "auth_offline"

        fun normalizeUrl(raw: String): String {
            var trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return SyncSettings.DEFAULT_PUBLIC_URL
            if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                trimmed = "http://$trimmed"
            }
            return trimmed
        }
    }
}
