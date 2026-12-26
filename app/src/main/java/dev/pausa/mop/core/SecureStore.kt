package dev.pausa.mop.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Keystore-backed store for per-plugin enable flags and app-level flags.
 * The master key lives in the Android Keystore and never leaves the device.
 */
open class SecureStore(
    context: Context,
    /** Injectable for tests: JVM tests pass a plain SharedPreferences (no Keystore on JVM). */
    prefs: SharedPreferences = encryptedPrefs(context),
) {
    private val prefs: SharedPreferences = prefs

    companion object {
        private fun encryptedPrefs(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                "mop-secrets",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }

    fun setEnabled(pluginId: PlatformId, enabled: Boolean) {
        prefs.edit().putBoolean("$pluginId.enabled", enabled).apply()
    }

    fun isEnabled(pluginId: PlatformId): Boolean =
        prefs.getBoolean("$pluginId.enabled", false)

    /** Generic app-level (non-credential) boolean flags, e.g. UI preference toggles. */
    fun setAppFlag(key: String, value: Boolean) {
        prefs.edit().putBoolean("app.$key", value).apply()
    }

    fun appFlag(key: String, default: Boolean): Boolean =
        prefs.getBoolean("app.$key", default)

    /** Generic app-level string secret (e.g. the GIF-picker API key), encrypted like everything else. */
    fun setAppString(key: String, value: String) {
        prefs.edit().putString("app.$key", value).apply()
    }

    fun appString(key: String): String = prefs.getString("app.$key", "") ?: ""
}
