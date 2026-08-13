package dev.pausa.mop.core

import kotlinx.coroutines.flow.Flow

/**
 * Single contract for a messaging platform integration, combining the README's
 * Puppet (user-initiated actions) and Director (background receive) roles.
 *
 * Implementations are responsible for bridging to a concrete platform
 * (WhatsApp Web, Telegram, Teams, ...). The included [dev.pausa.mop.plugins.stub.StubPlugin]
 * is an echo-only stand-in.
 */
interface PlatformPlugin {
    val id: PlatformId
    val displayName: String

    /** Background-received messages. Collected by [dev.pausa.mop.service.DirectorService]. */
    val incoming: Flow<Message>

    /** Begin background work (connect, poll, etc.). Idempotent. */
    suspend fun start()

    /** Stop background work and release resources. Idempotent. */
    suspend fun stop()

    /** User-initiated send. Returns the outgoing message id. */
    suspend fun sendMessage(conversationId: ConversationId, text: String): MessageId

    suspend fun listConversations(): List<Conversation>

    suspend fun listContacts(): List<Contact>
}
