package dev.pausa.mop.plugins

import dev.pausa.mop.core.PlatformId
import dev.pausa.mop.core.PlatformPlugin
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide registry of available [PlatformPlugin]s. A plugin is registered
 * once at app startup; whether it is *active* (started, surfaced in the UI) is
 * controlled by [dev.pausa.mop.core.SecureStore.isEnabled].
 *
 * To add a platform: implement [PlatformPlugin] and [register] it here
 * (see README "Adding a new platform").
 */
class PluginRegistry {
    private val plugins: MutableMap<PlatformId, PlatformPlugin> = ConcurrentHashMap()

    fun register(plugin: PlatformPlugin) {
        plugins[plugin.id] = plugin
    }

    fun unregister(id: PlatformId) {
        plugins.remove(id)
    }

    fun get(id: PlatformId): PlatformPlugin? = plugins[id]

    fun all(): List<PlatformPlugin> = plugins.values.toList().sortedBy { it.displayName }
}
