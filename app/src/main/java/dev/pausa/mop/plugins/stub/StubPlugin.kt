package dev.pausa.mop.plugins.stub

import dev.pausa.mop.core.Contact
import dev.pausa.mop.core.ContactId
import dev.pausa.mop.core.Conversation
import dev.pausa.mop.core.ConversationId
import dev.pausa.mop.core.Message
import dev.pausa.mop.core.MessageDirection
import dev.pausa.mop.core.MessageId
import dev.pausa.mop.core.PlatformPlugin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Echo-only plugin so the app is demonstrable with no real platform configured.
 * Sent messages bounce back as incoming after a short delay, simulating a peer.
 */
class StubPlugin : PlatformPlugin {
    override val id: String = STUB_ID
    override val displayName: String = "Stub (echo)"

    private val outgoingEcho = MutableSharedFlow<Message>(extraBufferCapacity = 64)
    override val incoming: Flow<Message> = outgoingEcho.asSharedFlow()

    private val seq = AtomicLong(0L)

    private val conversations = listOf(
        Conversation(id = "$id:conv-1", platformId = id, title = "Echo Chamber"),
        Conversation(id = "$id:conv-2", platformId = id, title = "Solo Monologue"),
    )

    private val contacts = listOf(
        Contact(id = "$id:contact-1", platformId = id, displayName = "Echo"),
        Contact(id = "$id:contact-2", platformId = id, displayName = "Self"),
    )

    override suspend fun start() {}

    override suspend fun stop() {}

    override suspend fun sendMessage(conversationId: ConversationId, text: String): MessageId {
        val outgoing = Message(
            id = genId(),
            conversationId = conversationId,
            platformId = id,
            text = text,
            direction = MessageDirection.OUTGOING,
        )
        delay(ECHO_DELAY_MS)
        val echo = outgoing.copy(
            id = genId(),
            text = "echo: $text",
            direction = MessageDirection.INCOMING,
        )
        outgoingEcho.emit(echo)
        return outgoing.id
    }

    override suspend fun listConversations(): List<Conversation> = conversations

    override suspend fun listContacts(): List<Contact> = contacts

    private fun genId(): MessageId = "${id}-${seq.incrementAndGet()}-${UUID.randomUUID()}"

    companion object {
        const val STUB_ID = "stub"
        private const val ECHO_DELAY_MS = 400L
    }
}
