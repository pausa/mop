package dev.pausa.mop.e2e

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import dev.pausa.mop.core.AppContainer
import dev.pausa.mop.core.ChatStore
import dev.pausa.mop.core.SecureStore
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.util.ReflectionHelpers

/**
 * Persistence & dedup checks: "force-stop → reopen" is emulated by constructing a
 * fresh AppContainer over the same files (exactly what a restarted process does).
 */
class PersistenceE2E : MopE2E() {

    private fun conversations() = messenger.conversationsFlow.value
    private fun messagesOf(convId: String) = messenger.messagesFlow.value[convId].orEmpty()

    private fun chatPost(title: String, vararg msgs: Pair<String, String>, at: (() -> Long)? = null) = post("com.whatsapp") {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
            .setConversationTitle(title)
        msgs.forEach { (sender, text) ->
            style.addMessage(text, at?.invoke() ?: System.currentTimeMillis(), Person.Builder().setName(sender).build())
        }
        setStyle(style)
    }

    private companion object {
        /** Replaces fresh timestamps so a re-captured shade notification posts "old" style history. */
        private fun historic(ts: Long) = { ts }
    }

    /** Fresh process: same storage, same secure store, brand-new container/messenger. */
    private fun restart(): AppContainer {
        val store = SecureStore(app, app.getSharedPreferences(app.prefsName, Context.MODE_PRIVATE))
        return AppContainer.create(app, store).also { it.messenger.collectIncoming() }
    }

    /**
     * Force the debounced chats.json write NOW from the live in-memory snapshot —
     * Production flushes via debounce; here we flush deterministically (no races).
     */
    private fun forceWriteSnapshot() {
        val chat = ReflectionHelpers.getField<ChatStore>(messenger, "chatStore")
        val json = ReflectionHelpers.getField<Json>(chat, "json")
        val file = ReflectionHelpers.getField<File>(chat, "file")
        file.writeText(json.encodeToString(chat.snapshot.value))
    }

    // Persistence 1 + 1.1
    @Test
    fun `chats, messages and read-state survive a restart`() {
        val t = title("Persisted")
        chatPost(t, "Someone" to "kept after restart")
        val conv = requireNotNull(eventually { conversations().firstOrNull { it.title == t } })
        messenger.markOpened(conv.id) // read

        forceWriteSnapshot()
        val fresh = restart()

        val restored = eventually { fresh.messenger.conversationsFlow.value.firstOrNull { it.title == t } }
        assertEquals(listOf("kept after restart"), fresh.messenger.messagesFlow.value[restored.id]!!.map { it.text })
        // no unread badge after such a reopen (previously-read chats stay read)
        val since = fresh.messenger.lastOpenedFlow.value[restored.id] ?: 0L
        assertTrue(since > 0)
        assertTrue(fresh.messenger.messagesFlow.value[restored.id]!!.none {
            it.direction == dev.pausa.mop.core.MessageDirection.INCOMING && it.timestamp > since
        })
    }

    // Conversations 2 across restarts + 3 (fresh resurrect)
    @Test
    fun `deletion tombstone survives restart, resurrection is fresh`() {
        val t = title("Doomed")
        val historicTs = System.currentTimeMillis()
        chatPost(t, "Someone" to "old", at = historic(historicTs))
        val conv = requireNotNull(eventually { conversations().firstOrNull { it.title == t } })
        runBlocking { messenger.deleteConversation(conv.id) }
        forceWriteSnapshot()

        val fresh = restart()
        // the still-in-shade notification re-captures with its ORIGINAL (old) timestamps: dead
        chatPost(t, "Someone" to "old (re-captured)", at = historic(historicTs))
        eventually { if (fresh.messenger.conversationsFlow.value.none { it.title == t }) true else null }
        assertTrue(conversations().none { it.title == t })

        // genuinely new message → fresh conversation, only the new message
        chatPost(t, "Someone" to "new lease on life")
        val resurrected = eventually { fresh.messenger.conversationsFlow.value.firstOrNull { it.title == t } }
        assertEquals(listOf("new lease on life"), fresh.messenger.messagesFlow.value[resurrected.id]!!.map { it.text })
    }
}
