package dev.pausa.mop.core

import dev.pausa.mop.plugins.PluginRegistry
import dev.pausa.mop.plugins.stub.StubPlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Manual DI root: owns the [PluginRegistry], [SecureStore], and the in-memory
 * [Messenger]. Created once in [dev.pausa.mop.MasterApp].
 */
class AppContainer(
    val registry: PluginRegistry,
    val secureStore: SecureStore,
    val messenger: Messenger,
) {
    companion object {
        fun create(secureStore: SecureStore): AppContainer {
            val registry = PluginRegistry().apply {
                register(StubPlugin())
                // Register real platform plugins here as they are implemented.
            }
            val messenger = Messenger(registry, secureStore)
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
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    val conversationsFlow: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _messages = MutableStateFlow<Map<ConversationId, List<Message>>>(emptyMap())
    val messagesFlow: StateFlow<Map<ConversationId, List<Message>>> = _messages.asStateFlow()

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
        scope.launch { rebuildConversations() }
        registry.all().forEach { plugin ->
            scope.launch {
                plugin.incoming.collect { msg ->
                    _messages.update { current ->
                        val list = current[msg.conversationId].orEmpty()
                        current + (msg.conversationId to (list + msg))
                    }
                }
            }
        }
    }

    suspend fun refreshConversations() {
        rebuildConversations()
    }

    private suspend fun rebuildConversations() {
        val all = mutableListOf<Conversation>()
        registry.all().forEach { plugin ->
            if (secureStore.isEnabled(plugin.id)) {
                runCatching { plugin.listConversations() }.getOrNull()?.let { all += it }
            }
        }
        _conversations.value = all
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
        return id
    }

    fun messagesFor(conversationId: ConversationId): List<Message> =
        _messages.value[conversationId].orEmpty()

    private fun ConversationId.platformId(): PlatformId = substringBefore(':')
}
