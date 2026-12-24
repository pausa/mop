package dev.pausa.mop.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Keystore-backed credential store. One encrypted preference file holds a
 * per-plugin key/value namespace, plus an enabled flag per plugin.
 *
 * No plaintext credentials are written to disk; the master key lives in the
 * Android Keystore and never leaves the device.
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

    fun setCredential(pluginId: PlatformId, key: String, value: String) {
        prefs.edit().putString(credKey(pluginId, key), value).apply()
    }

    fun getCredential(pluginId: PlatformId, key: String): String? =
        prefs.getString(credKey(pluginId, key), null)

    fun clearCredentials(pluginId: PlatformId) {
        val toRemove = prefs.all.keys.filter { it.startsWith("$pluginId.cred.") }
        if (toRemove.isEmpty()) return
        prefs.edit().apply { toRemove.forEach { remove(it) } }.apply()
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

    private fun credKey(pluginId: PlatformId, key: String) = "$pluginId.cred.$key"
}
