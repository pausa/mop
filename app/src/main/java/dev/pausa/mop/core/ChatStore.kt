package dev.pausa.mop.core

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Everything persisted across app restarts. */
@Serializable
data class ChatSnapshot(
    val conversations: List<Conversation> = emptyList(),
    val messages: Map<ConversationId, List<Message>> = emptyMap(),
    /** Last chat-open time per conversation; incoming messages newer count as unread. */
    val lastOpened: Map<ConversationId, Long> = emptyMap(),
    /** Tombstones of user-deleted conversations (chat id → deletion time). Blocks
     *  resurrection by notification re-captures; a genuinely newer message clears it. */
    val deleted: Map<ConversationId, Long> = emptyMap(),
)

/**
 * JSON-file persistence for conversations and messages ([ChatSnapshot] in
 * filesDir). Writes are debounced; the in-memory snapshot is the single
 * source of truth, owned by [Messenger].
 */
class ChatStore(context: Context) {
    private val file = File(context.filesDir, FILE_NAME)
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(Dispatchers.IO)
    private var saveJob: Job? = null

    private val _snapshot = MutableStateFlow(load())
    val snapshot: StateFlow<ChatSnapshot> = _snapshot.asStateFlow()

    /** Swap in the current state and schedule a debounced disk write. */
    fun replace(snapshot: ChatSnapshot) {
        _snapshot.value = snapshot.capped()
        scheduleSave()
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DEBOUNCE_MS)
            runCatching { file.writeText(json.encodeToString(_snapshot.value)) }
        }
    }

    private fun load(): ChatSnapshot = runCatching {
        json.decodeFromString<ChatSnapshot>(file.readText())
    }.getOrDefault(ChatSnapshot())

    private fun ChatSnapshot.capped() = copy(
        messages = messages.mapValues { (_, list) -> list.takeLast(MAX_MESSAGES_PER_CONVERSATION) },
    )

    companion object {
        private const val FILE_NAME = "chats.json"
        private const val SAVE_DEBOUNCE_MS = 1_500L
        private const val MAX_MESSAGES_PER_CONVERSATION = 500
    }
}
