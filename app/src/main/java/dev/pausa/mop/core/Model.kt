package dev.pausa.mop.core

import java.time.Instant
import kotlinx.serialization.Serializable

typealias PlatformId = String

typealias ConversationId = String

typealias MessageId = String

/** Local part of a conversation id ("platformId:localId" → "localId"). */
fun ConversationId.localId(): String = substringAfter(':')

@Serializable

data class Conversation(
    val id: ConversationId,
    val platformId: PlatformId,
    val title: String,
    val lastMessage: String? = null,
    val lastTimestamp: Long? = null,
    /** Package of the source app (bridged conversations); used by "open in app". */
    val sourcePackage: String? = null,
    /** Contact/group picture from the notification (path in app storage); null = not
     *  shared by the source app, the UI falls back to the initial letter. Persisted. */
    val avatarPath: String? = null,
)

enum class MessageDirection { INCOMING, OUTGOING }

@Serializable
data class Message(
    val id: MessageId,
    val conversationId: ConversationId,
    val platformId: PlatformId,
    val text: String,
    val direction: MessageDirection,
    val timestamp: Long = Instant.now().toEpochMilli(),
    /** Renderable image attachment (path in app storage, or uri string when the
     *  snapshot failed); null = text-only. Persisted with the message. */
    val attachment: String? = null,
)
