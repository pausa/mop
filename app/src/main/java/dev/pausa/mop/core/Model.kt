package dev.pausa.mop.core

import java.time.Instant

typealias PlatformId = String
typealias ContactId = String
typealias ConversationId = String
typealias MessageId = String

data class Contact(
    val id: ContactId,
    val platformId: PlatformId,
    val displayName: String,
)

data class Conversation(
    val id: ConversationId,
    val platformId: PlatformId,
    val title: String,
    val lastMessage: String? = null,
    val lastTimestamp: Long? = null,
)

enum class MessageDirection { INCOMING, OUTGOING }

data class Message(
    val id: MessageId,
    val conversationId: ConversationId,
    val platformId: PlatformId,
    val text: String,
    val direction: MessageDirection,
    val timestamp: Long = Instant.now().toEpochMilli(),
)
