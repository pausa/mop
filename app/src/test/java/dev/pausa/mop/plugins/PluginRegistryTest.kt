package dev.pausa.mop.plugins

import dev.pausa.mop.core.Contact
import dev.pausa.mop.core.Conversation
import dev.pausa.mop.core.ConversationId
import dev.pausa.mop.core.Message
import dev.pausa.mop.core.MessageId
import dev.pausa.mop.core.PlatformPlugin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginRegistryTest {

    @Test
    fun register_and_get_returns_plugin_by_id() {
        val registry = PluginRegistry()
        val plugin = FakePlugin("a", "Alpha")
        registry.register(plugin)
        assertEquals(plugin, registry.get("a"))
    }

    @Test
    fun get_unknown_id_returns_null() {
        assertNull(PluginRegistry().get("missing"))
    }

    @Test
    fun unregister_removes_plugin() {
        val registry = PluginRegistry()
        registry.register(FakePlugin("a", "Alpha"))
        registry.unregister("a")
        assertNull(registry.get("a"))
    }

    @Test
    fun all_is_sorted_by_display_name() {
        val registry = PluginRegistry()
        registry.register(FakePlugin("z", "Zulu"))
        registry.register(FakePlugin("a", "Alpha"))
        val names = registry.all().map { it.displayName }
        assertEquals(listOf("Alpha", "Zulu"), names)
    }

    @Test
    fun register_replaces_existing_id() {
        val registry = PluginRegistry()
        registry.register(FakePlugin("a", "Alpha"))
        registry.register(FakePlugin("a", "Alpha 2"))
        assertEquals("Alpha 2", registry.get("a")?.displayName)
        assertEquals(1, registry.all().size)
    }

    @Test
    fun all_is_empty_when_nothing_registered() {
        assertTrue(PluginRegistry().all().isEmpty())
    }

    private class FakePlugin(
        override val id: String,
        override val displayName: String,
    ) : PlatformPlugin {
        override val incoming: Flow<Message> = flowOf()
        override suspend fun start() {}
        override suspend fun stop() {}
        override suspend fun sendMessage(conversationId: ConversationId, text: String): MessageId = "x"
        override suspend fun listConversations(): List<Conversation> = emptyList()
        override suspend fun listContacts(): List<Contact> = emptyList()
    }
}
