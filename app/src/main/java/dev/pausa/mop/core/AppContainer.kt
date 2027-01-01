package dev.pausa.mop.core

import android.content.Context
import android.util.Log
import dev.pausa.mop.plugins.PluginRegistry
import dev.pausa.mop.plugins.gif.KlipyGifProvider
import dev.pausa.mop.plugins.notification.NotificationBusPlugin
import dev.pausa.mop.plugins.stub.StubPlugin
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Implemented by the Application so services/tests can reach the DI root. */
interface ContainerHost {
    val container: AppContainer
}

/**
 * Manual DI root: owns the [PluginRegistry], [SecureStore], and the in-memory
 * [Messenger]. Created once in [dev.pausa.mop.MasterApp].
 */
class AppContainer(
    val registry: PluginRegistry,
    val secureStore: SecureStore,
    val messenger: Messenger,
) {
    /** GIF search seam; `var` so tests can inject a fake (read at every search call).
     *  KLIPY: key lives in the store; customer_id is a stable per-install UUID (sent with
     *  every search/trending call, per KLIPY's API contract). */
    var gifProvider: GifProvider =
        KlipyGifProvider(
            apiKey = { secureStore.appString("klipyApiKey") },
            customerId = {
                var id = secureStore.appString("klipyCustomerId")
                if (id.isBlank()) {
                    id = UUID.randomUUID().toString()
                    secureStore.setAppString("klipyCustomerId", id)
                }
                id
            },
        )

    companion object {
        fun create(context: Context, secureStore: SecureStore): AppContainer {
            val chatStore = ChatStore(context)
            val registry = PluginRegistry().apply {
                register(StubPlugin())
                register(NotificationBusPlugin(context.applicationContext))
                // Register real protocol plugins here as they are implemented.
            }
            val messenger = Messenger(registry, secureStore, chatStore)
            return AppContainer(registry, secureStore, messenger)
        }
    }
}

/**
 * Application-level state: conversations, per-conversation message history, and
 * the single send path. Aggregates [PlatformPlugin.incoming] across all
 * registered plugins via [collectIncoming], invoked from [dev.pausa.mop.MasterApp].
 *
 * A conversation id is encoded as "platformId:localId" so sends can be routed
 * back to the owning plugin (see [ConversationId.platformId]).
 */
class Messenger(
    private val registry: PluginRegistry,
    private val secureStore: SecureStore,
    private val chatStore: ChatStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    val conversationsFlow: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _messages = MutableStateFlow<Map<ConversationId, List<Message>>>(emptyMap())
    val messagesFlow: StateFlow<Map<ConversationId, List<Message>>> = _messages.asStateFlow()

    /** Last chat-open time per conversation; unread counts are derived from it (persisted). */
    private val _lastOpened = MutableStateFlow<Map<ConversationId, Long>>(emptyMap())
    val lastOpenedFlow: StateFlow<Map<ConversationId, Long>> = _lastOpened.asStateFlow()

    /** Tombstones of user-deleted conversations (id → deletion time), persisted.
     *  Ghost row from notification re-captures (older than the tombstone) are ignored;
     *  a genuinely newer message removes the tombstone and recreates the conversation. */
    private val _deleted = MutableStateFlow<Map<ConversationId, Long>>(emptyMap())

    private val _enabledPlugins = MutableStateFlow<List<PlatformPlugin>>(emptyList())
    val enabledPlugins: StateFlow<List<PlatformPlugin>> = _enabledPlugins.asStateFlow()

    fun setPluginEnabled(pluginId: PlatformId, enabled: Boolean) {
        secureStore.setEnabled(pluginId, enabled)
        refreshEnabledPlugins()
        if (enabled) {
            scope.launch { registry.get(pluginId)?.start() }
        } else {
            scope.launch { registry.get(pluginId)?.stop() }
        }
        scope.launch { rebuildConversations() }
    }

    private fun refreshEnabledPlugins() {
        _enabledPlugins.value = registry.all().filter { secureStore.isEnabled(it.id) }
    }

    /** Begin collecting incoming flows from every registered plugin. Call once on startup. */
    fun collectIncoming() {
        refreshEnabledPlugins()
        // Restore persisted conversations/messages so state survives restarts.
        val persisted = chatStore.snapshot.value
        _conversations.value = mergeConversations(emptyList(), persisted.conversations)
        _messages.value = persisted.messages
        _lastOpened.value = persisted.lastOpened
        _deleted.value = persisted.deleted
        scope.launch { rebuildConversations() }
        // Started platforms begin emitting; enabled ones are (re)started here.
        registry.all().filter { secureStore.isEnabled(it.id) }.forEach { plugin ->
            scope.launch { runCatching { plugin.start() } }
        }
        registry.all().forEach { plugin ->
            scope.launch {
                plugin.incoming.collect { msg -> recordMessage(msg) }
            }
        }
    }

    private fun recordMessage(msg: Message) {
        _deleted.value[msg.conversationId]?.let { tombAt ->
            if (msg.timestamp <= tombAt) {
                Log.d(TAG, "ignored ghost message for deleted conv=${msg.conversationId}")
                return
            }
            _deleted.update { it - msg.conversationId } // newer message → resurrect
        }
        _messages.update { current ->
            val list = current[msg.conversationId].orEmpty()
            // Skip duplicates re-emitted on listener reconnect with the same style history.
            if (list.takeLast(5).any { it.text == msg.text && it.timestamp == msg.timestamp && it.direction == msg.direction }) {
                current
            } else {
                current + (msg.conversationId to (list + msg))
            }
        }
        // Re-merge plugin listings on EVERY message: avatar/preview updates of an
        // already-listed conversation must reach this listing too (previously only
        // brand-new conversations re-merged — avatars landed for new chats only).
        scope.launch { rebuildConversations() }
        touchConversation(msg)
        persist()
    }

    /** Keep the chat-list preview (lastMessage/lastTimestamp) aligned with the newest
     *  message; older arrivals (dedup/re-emits) don't clobber a newer preview. */
    private fun touchConversation(msg: Message) {
        _conversations.update { list ->
            list.map { conv ->
                if (conv.id != msg.conversationId || (conv.lastTimestamp ?: 0L) > msg.timestamp) conv
                else conv.copy(lastMessage = msg.text, lastTimestamp = msg.timestamp)
            }.sortedByDescending { it.lastTimestamp ?: 0L }
        }
    }

    private fun persist() {
        chatStore.replace(ChatSnapshot(_conversations.value, _messages.value, _lastOpened.value, _deleted.value))
    }

    /** Delete a conversation and its history; tombstoned so notification re-captures
     *  don't resurrect it (messages newer than the tombstone will). */
    fun deleteConversation(conversationId: ConversationId) {
        _deleted.update { it + (conversationId to System.currentTimeMillis()) }
        _conversations.update { list -> list.filterNot { it.id == conversationId } }
        _messages.update { it - conversationId }
        _lastOpened.update { it - conversationId }
        persist()
    }

    fun markOpened(conversationId: ConversationId) {
        _lastOpened.update { it + (conversationId to System.currentTimeMillis()) }
        persist()
    }

    /** Plugin-listed conversations take precedence; persisted ones fill the rest. */
    private fun mergeConversations(listed: List<Conversation>, persisted: List<Conversation>): List<Conversation> {
        val byId = LinkedHashMap<ConversationId, Conversation>()
        persisted.forEach { byId[it.id] = it }
        listed.forEach { byId[it.id] = it }
        return byId.values.sortedByDescending { it.lastTimestamp ?: 0L }
    }

    private suspend fun rebuildConversations() {
        val listed = mutableListOf<Conversation>()
        registry.all().forEach { plugin ->
            if (secureStore.isEnabled(plugin.id)) {
                runCatching { plugin.listConversations() }.getOrNull()?.let { listed += it }
            }
        }
        val merged = mergeConversations(listed, chatStore.snapshot.value.conversations)
            .filterNot { c -> (_deleted.value[c.id] ?: 0L) >= (c.lastTimestamp ?: 0L) }
        if (merged != _conversations.value) {
            // dbg: pinpoint avatar propagation into the listing (strip after diagnosis)
            val oldById = _conversations.value.associateBy { it.id }
            merged.forEach { m ->
                if (m.avatarPath != oldById[m.id]?.avatarPath) Log.d(TAG, "avatar: listing ${m.id} ${oldById[m.id]?.avatarPath} → ${m.avatarPath}")
            }
            _conversations.value = merged
            persist()
        }
    }

    suspend fun sendMessage(conversationId: ConversationId, text: String): MessageId? {
        val plugin = registry.get(conversationId.platformId()) ?: return null
        val id = plugin.sendMessage(conversationId, text)
        val outgoing = Message(
            id = id,
            conversationId = conversationId,
            platformId = conversationId.platformId(),
            text = text,
            direction = MessageDirection.OUTGOING,
        )
        _messages.update { current ->
            val list = current[conversationId].orEmpty()
            current + (conversationId to (list + outgoing))
        }
        touchConversation(outgoing)
        persist()
        return id
    }

    private fun ConversationId.platformId(): PlatformId = substringBefore(':')

    private companion object {
        private const val TAG = "Messenger"
    }
}
