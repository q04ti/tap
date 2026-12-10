package dev.tap.app.preferences

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class DeviceVisibility { EVERYONE, TRUSTED_ONLY, HIDDEN }

/**
 * Small, dependency-free preferences store for user-facing sharing controls.
 * Peer trust is pinned to the peer public-key fingerprint; favorites use a
 * stable normalized device name so they remain useful when a session rotates.
 */
class TapPreferencesRepository private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(readEnum(KEY_THEME, ThemeMode.SYSTEM))
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _deviceVisibility = MutableStateFlow(readEnum(KEY_VISIBILITY, DeviceVisibility.EVERYONE))
    val deviceVisibility: StateFlow<DeviceVisibility> = _deviceVisibility.asStateFlow()

    private val _favoriteNames = MutableStateFlow(preferences.getStringSet(KEY_FAVORITES, emptySet()).orEmpty())
    val favoriteNames: StateFlow<Set<String>> = _favoriteNames.asStateFlow()

    val deviceId: String = preferences.getString(KEY_DEVICE_ID, null) ?: "tap_${UUID.randomUUID()}".also {
        preferences.edit { putString(KEY_DEVICE_ID, it) }
    }

    private val _trustedDeviceIds = MutableStateFlow(preferences.getStringSet(KEY_TRUSTED, emptySet()).orEmpty())
    val trustedDeviceIds: StateFlow<Set<String>> = _trustedDeviceIds.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        preferences.edit { putString(KEY_THEME, mode.name) }
        _themeMode.value = mode
    }

    fun setDeviceVisibility(visibility: DeviceVisibility) {
        preferences.edit { putString(KEY_VISIBILITY, visibility.name) }
        _deviceVisibility.value = visibility
    }

    fun isFavorite(deviceName: String): Boolean = normalizeName(deviceName) in _favoriteNames.value

    fun toggleFavorite(deviceName: String) {
        val key = normalizeName(deviceName)
        if (key.isBlank()) return
        val updated = _favoriteNames.value.toMutableSet().apply {
            if (!add(key)) remove(key)
        }.toSet()
        preferences.edit { putStringSet(KEY_FAVORITES, updated) }
        _favoriteNames.value = updated
    }

    fun isTrustedDevice(deviceId: String): Boolean = deviceId.isNotBlank() && deviceId in _trustedDeviceIds.value

    fun trustDevice(deviceId: String) {
        if (deviceId.isBlank()) return
        val updated = _trustedDeviceIds.value + deviceId
        preferences.edit { putStringSet(KEY_TRUSTED, updated) }
        _trustedDeviceIds.value = updated
    }

    fun revokeTrustedDevice(deviceId: String) {
        if (deviceId.isBlank()) return
        val updated = _trustedDeviceIds.value - deviceId
        preferences.edit { putStringSet(KEY_TRUSTED, updated) }
        _trustedDeviceIds.value = updated
    }

    fun clearTrustedDevices() {
        preferences.edit { remove(KEY_TRUSTED) }
        _trustedDeviceIds.value = emptySet()
    }

    private inline fun <reified T : Enum<T>> readEnum(key: String, fallback: T): T {
        return preferences.getString(key, null)?.let { stored ->
            enumValues<T>().firstOrNull { it.name == stored }
        } ?: fallback
    }

    companion object {
        private const val PREFS_NAME = "tap_user_preferences"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_VISIBILITY = "device_visibility"
        private const val KEY_FAVORITES = "favorite_device_names"
        private const val KEY_TRUSTED = "trusted_device_ids"
        private const val KEY_DEVICE_ID = "stable_device_id"

        @Volatile private var instance: TapPreferencesRepository? = null

        fun getInstance(context: Context): TapPreferencesRepository = instance ?: synchronized(this) {
            instance ?: TapPreferencesRepository(context).also { instance = it }
        }

        fun normalizeName(name: String): String = name.trim().lowercase()

        fun shouldAdvertiseNearby(visibility: DeviceVisibility): Boolean =
            visibility == DeviceVisibility.EVERYONE
    }
}
