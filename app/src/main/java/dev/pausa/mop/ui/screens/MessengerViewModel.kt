package dev.pausa.mop.ui.screens

import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import android.util.Log
import dev.pausa.mop.core.ContainerHost
import dev.pausa.mop.core.Conversation
import dev.pausa.mop.core.ConversationId
import dev.pausa.mop.core.Gif
import dev.pausa.mop.core.Message
import dev.pausa.mop.core.MessageDirection
import dev.pausa.mop.core.Messenger
import dev.pausa.mop.core.PlatformPlugin
import dev.pausa.mop.core.PlatformId
import dev.pausa.mop.core.localId
import dev.pausa.mop.service.DirectorService
import dev.pausa.mop.plugins.notification.NotificationBus
import dev.pausa.mop.plugins.notification.NotificationBusPlugin
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MessengerViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as ContainerHost).container
    private val messenger = container.messenger
    private val registry = container.registry
    private val secureStore = container.secureStore

    val conversations: StateFlow<List<Conversation>> = messenger.conversationsFlow
    val enabledPlugins: StateFlow<List<PlatformPlugin>> = messenger.enabledPlugins

    private val _messagesByConv = MutableStateFlow<Map<ConversationId, List<Message>>>(emptyMap())
    val messagesByConv: StateFlow<Map<ConversationId, List<Message>>> = _messagesByConv.asStateFlow()

    /** Epoch millis of last open per conversation; owned+persisted by [Messenger]. */

    /** Per-conversation count of incoming messages that arrived after the chat was last opened. */
    val unreadCounts: StateFlow<Map<ConversationId, Int>> = combine(
        messenger.conversationsFlow,
        _messagesByConv,
        messenger.lastOpenedFlow,
    ) { conversations, messagesByConv, lastOpened ->
        conversations.associate { conv ->
            val since = lastOpened[conv.id] ?: 0L
            val unread = messagesByConv[conv.id].orEmpty()
                .count { it.direction == MessageDirection.INCOMING && it.timestamp > since }
            conv.id to unread
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun markOpened(conversationId: ConversationId) {
        // Opening the chat counts the conversation as read (persisted in Messenger)…
        messenger.markOpened(conversationId)
        // …and drops its notification.
        DirectorService.clear(getApplication(), conversationId)
    }

    private val _allPlugins = MutableStateFlow<List<PlatformPlugin>>(emptyList())
    val allPlugins: StateFlow<List<PlatformPlugin>> = _allPlugins.asStateFlow()

    private val _enabledMap = MutableStateFlow<Map<PlatformId, Boolean>>(emptyMap())
    val enabledMap: StateFlow<Map<PlatformId, Boolean>> = _enabledMap.asStateFlow()

    /** Installed source apps (WhatsApp/Telegram/Signal/...) for launching new chats
     *  from the main screen and for platform icons/labels. Refreshed at init and on
     *  package add/remove broadcasts so install/uninstall doesn't need a process restart. */
    private val _sourceApps = MutableStateFlow<List<SourceApp>>(emptyList())
    val sourceApps: StateFlow<List<SourceApp>> = _sourceApps.asStateFlow()

    private val pkgEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_PACKAGE_ADDED || intent?.action == Intent.ACTION_PACKAGE_REMOVED) {
                refreshSourceApps()
            }
        }
    }

    init {
        _allPlugins.value = registry.all()
        refreshEnabled()
        refreshSourceApps()
        getApplication<Application>().registerReceiver(
            pkgEvents,
            IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addAction(Intent.ACTION_PACKAGE_REMOVED) },
        )
        // Mirror the messenger's message store into a VM-owned flow the UI observes.
        viewModelScope.launch {
            messenger.messagesFlow.collect { _messagesByConv.value = it }
        }
        // The listener service reads the "reduce clutter" flag live from the bus object.
        NotificationBus.cancelWhenCaptured = secureStore.appFlag("hideSourceNotifications", false)
    }

    /** Reduce clutter: hide the source app's notification once MOP captured it. */
    private val _hideSourceNotifications = MutableStateFlow(secureStore.appFlag("hideSourceNotifications", false))
    val hideSourceNotifications: StateFlow<Boolean> = _hideSourceNotifications.asStateFlow()

    fun setHideSourceNotifications(on: Boolean) {
        secureStore.setAppFlag("hideSourceNotifications", on)
        NotificationBus.cancelWhenCaptured = on
        _hideSourceNotifications.value = on
    }

    private fun refreshEnabled() {
        _enabledMap.value = registry.all().associate { it.id to secureStore.isEnabled(it.id) }
    }

    fun setPluginEnabled(id: PlatformId, enabled: Boolean) {
        messenger.setPluginEnabled(id, enabled)
        refreshEnabled()
    }

    /** Sends, then reports null on success or the failure reason (shown by the caller). */
    fun send(conversationId: ConversationId, text: String, onDone: (String?) -> Unit = {}) {
        viewModelScope.launch {
            runCatching { messenger.sendMessage(conversationId, text) }
                .fold(
                    // null id = no plugin owns this conversation: report failure, not success
                    onSuccess = { id -> onDone(if (id == null) "no platform owns this conversation; it may have been dropped" else null) },
                    onFailure = { onDone(it.message ?: "Send failed") },
                )
        }
    }

    /** True when the system granted our NotificationListenerService special access. */
    fun deleteConversation(conversationId: ConversationId) {
        messenger.deleteConversation(conversationId)
        DirectorService.clear(getApplication(), conversationId)
    }

    fun hasNotificationAccess(): Boolean {
        val app = getApplication<Application>()
        return NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName)
    }

    fun openNotificationAccessSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        getApplication<Application>().startActivity(intent)
    }

    /** Battery-optimization exemption: without it Doze/the app freezer defers
     *  notification capture until the device wakes. */
    fun isIgnoringBatteryOptimizations(): Boolean {
        val app = getApplication<Application>()
        return app.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(app.packageName) == true
    }

    fun requestIgnoreBatteryOptimizations() {
        val app = getApplication<Application>()
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${app.packageName}"),
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        getApplication<Application>().startActivity(intent)
    }

    /** Plain-text debug snapshot of the notification-bridge state for this chat
    *  (bug triage from the device); null for non-bridged platforms. */
    fun debugSnapshot(conversationId: ConversationId): String? {
        val plugin = registry.get(conversationId.substringBefore(':')) as? NotificationBusPlugin
        return runCatching { plugin?.debug(conversationId) ?: "" }.getOrNull()?.ifEmpty { null }
    }

    /** "Open in app": exact chat via cached contentIntent, else the source app's launcher. */
    fun openSourceApp(conversationId: ConversationId) {
        val conv = messenger.conversationsFlow.value.firstOrNull { it.id == conversationId }
        val failure = NotificationBus.openInApp(getApplication(), conversationId, conv?.sourcePackage)
        failure?.let {
            Toast.makeText(getApplication(), it, Toast.LENGTH_LONG).show()
        }
    }

    /** Main-screen bar order: true = Settings entry at the bottom-left, source apps at the right. */
    private val _barSettingsLeft = MutableStateFlow(secureStore.appFlag("barSettingsLeft", true))
    val barSettingsLeft: StateFlow<Boolean> = _barSettingsLeft.asStateFlow()

    fun setBarSettingsLeft(left: Boolean) {
        secureStore.setAppFlag("barSettingsLeft", left)
        _barSettingsLeft.value = left
    }

    /** Installed source apps visible via package-visibility (empty for none). */
    fun refreshSourceApps() {
        val pm = getApplication<Application>().packageManager
        _sourceApps.value = NotificationBus.SUPPORTED_PACKAGES.mapNotNull { pkg ->
            runCatching {
                val info = pm.getApplicationInfo(pkg, 0)
                SourceApp(pkg, pm.getApplicationLabel(info).toString())
            }.getOrNull()
        }
    }

    /** Launch a source app's front page from the main screen. */
    fun launchSourceApp(pkg: String) {
        val intent = getApplication<Application>().packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(getApplication(), "$pkg not installed", Toast.LENGTH_SHORT).show()
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { getApplication<Application>().startActivity(intent) }
            .onFailure { Toast.makeText(getApplication(), "could not open $pkg", Toast.LENGTH_SHORT).show() }
    }

    fun appIcon(pkg: String): Drawable? =
        runCatching { getApplication<Application>().packageManager.getApplicationIcon(pkg) }.getOrNull()

    /** GIF picker (KLIPY): key present = feature visible; read per composition, so a key
     *  typed in Settings shows up on the next screen navigation. */
    fun klipyKey(): String = secureStore.appString("klipyApiKey")

    fun klipyKeySet(): Boolean = klipyKey().isNotBlank()

    fun setKlipyKey(key: String) {
        secureStore.setAppString("klipyApiKey", key)
    }

    /** Search via the container's [GifProvider] (injected provider read per call) —
     *  null = no key set yet; empty list = search failed or no results. */
    suspend fun searchGifs(query: String): List<Gif>? {
        if (!klipyKeySet()) return null
        return withContext(Dispatchers.IO) {
            runCatching { container.gifProvider.search(query) }
                .getOrElse { e ->
                    Log.w("MopGif", "search failed for '${query.take(40)}': ${e.message}")
                    emptyList()
                }
        }
    }

    /** Display name of a bridged conversation's source app (e.g. "WhatsApp"); null when
     *  the package isn't one of the installed supported apps. */
    fun sourceAppName(pkg: String): String? =
        sourceApps.value.firstOrNull { it.pkg == pkg }?.name
}

/** A bridged source app shown in the main screen's launch menu. */
data class SourceApp(val pkg: String, val name: String)
