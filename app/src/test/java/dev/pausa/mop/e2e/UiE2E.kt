package dev.pausa.mop.e2e

import android.app.PendingIntent
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipeUp
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import dev.pausa.mop.MainActivity
import dev.pausa.mop.ui.screens.ChatScreen
import dev.pausa.mop.ui.screens.MessengerViewModel
import dev.pausa.mop.ui.theme.MasterOfPuppetsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Blackbox UI flow over the real MainActivity/Compose UI: conversations list,
 * delete flow, unread badges, reply (incl. failure path) and the main-screen app bar.
 */
class UiE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    private fun waitUntilText(t: String, exists: Boolean = true, timeout: Long = 5_000) =
        ui.waitUntil(timeoutMillis = timeout) {
            ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() == exists
        }

    /** WhatsApp-style chat notification. */
    private fun postChat(title: String, text: String, withReplyAction: Boolean = false) = post("com.whatsapp") {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
            .setConversationTitle(title)
        style.addMessage(text, System.currentTimeMillis(), Person.Builder().setName(title).build())
        setStyle(style)
        if (withReplyAction) {
            addAction(
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_dialog_info, "Reply",
                    PendingIntent.getBroadcast(
                        app, 0, Intent("mop.e2e.REPLY.$ns").setPackage(app.packageName),
                        PendingIntent.FLAG_MUTABLE,
                    ),
                ).addRemoteInput(androidx.core.app.RemoteInput.Builder("text").setLabel("Reply").build())
                    .build(),
            )
        }
    }

    // Conversations 1 and 5: long-press → Delete → confirm with the chat name → row gone
    @Test
    fun `delete conversation flow`() {
        val t = title("Remove Me")
        postChat(t, "hello")
        waitUntilText(t)
        ui.onNodeWithText(t).performTouchInput { longClick() }
        waitUntilText("Delete") // menu item
        ui.onNodeWithText("Delete").performClick()
        waitUntilText("Delete conversation") // dialog
        waitUntilText(t) // dialog names the chat
        ui.onNodeWithText("Delete").performClick() // confirm (menu item is gone)
        waitUntilText(t, exists = false)
        assertTrue(messenger.conversationsFlow.value.none { it.title == t })
    }

    // Conversations 5: cancel keeps everything
    @Test
    fun `delete dialog cancel keeps the chat`() {
        val t = title("Keep Me")
        postChat(t, "hello")
        waitUntilText(t)
        ui.onNodeWithText(t).performTouchInput { longClick() }
        waitUntilText("Delete")
        ui.onNodeWithText("Delete").performClick()
        waitUntilText("Delete conversation")
        ui.onNodeWithText("Cancel").performClick()
        waitUntilText(t, exists = true)
        assertTrue(messenger.conversationsFlow.value.any { it.title == t })
        waitUntilText("Delete conversation", exists = false)
    }

    // Persistence 1.1 + unread badge: incoming → badge; open → clears
    @Test
    fun `unread badge appears and clears on open`() {
        val t = title("Badge Chat")
        postChat(t, "ping")
        waitUntilText(t)
        ui.waitUntil(timeoutMillis = 5_000) {
            ui.onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() // unread badge
        }
        ui.onNodeWithText(t).performClick() // open the chat
        waitUntilText("ping") // message bubble visible
        ui.onNodeWithContentDescription("Back").performClick()
        waitUntilText(t)
        ui.waitUntil(timeoutMillis = 5_000) {
            ui.onAllNodesWithText("1").fetchSemanticsNodes().isEmpty() // badge cleared
        }
    }

    // Reply 3/6 via UI + Director clear-on-open
    @Test
    fun `reply typed in the chat is delivered through the notification action`() {
        val t = title("Reply Chat")
        registerReplySink()
        postChat(t, "question", withReplyAction = true)
        waitUntilText(t)
        ui.onNodeWithText(t).performClick()
        waitUntilText("question")
        ui.onNodeWithText("Message").performTextInput("ui reply") // placeholder text field
        ui.onNodeWithContentDescription("Send").performClick()
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("ui reply", MopE2E.replyIntentOf(sent)?.getCharSequence("text"))
        ui.waitUntil(timeoutMillis = 5_000) {
            ui.onAllNodesWithText("ui reply").fetchSemanticsNodes().isNotEmpty() // outgoing bubble
        }
    }

    // Reply 5 (crash regression): send with no cached reply action → dialog, draft kept
    @Test
    fun `reply without cached action shows failure dialog and keeps draft`() {
        val t = title("No Action Chat")
        postChat(t, "incoming") // no reply RemoteInput action at all
        waitUntilText(t)
        ui.onNodeWithText(t).performClick()
        waitUntilText("incoming")
        ui.onNodeWithText("Message").performTextInput("doomed draft")
        ui.onNodeWithContentDescription("Send").performClick()
        waitUntilText("Reply failed") // dialog instead of crash
        waitUntilText("Open in app")
        ui.onNodeWithText("Cancel").performClick()
        waitUntilText("Reply failed", exists = false)
        // draft preserved for pasting into the source app
        assertTrue(ui.onAllNodesWithText("doomed draft").fetchSemanticsNodes().isNotEmpty())
    }

    // Audit #2: a conversation whose owning platform is not registered must show the
    // failure dialog (previously the send "succeeded" and the draft vanished)
    @Test
    fun `send in a chat without an owning plugin reports failure`() {
        val vm = MessengerViewModel(app)
        ui.activity.setContent {
            MasterOfPuppetsTheme {
                ChatScreen(conversationId = "ghost:1", title = "Ghost", viewModel = vm, onBack = {})
            }
        }
        ui.onNodeWithText("Message").performTextInput("ghost reply")
        ui.onNodeWithContentDescription("Send").performClick()
        waitUntilText("Reply failed")
        // draft kept for pasting elsewhere
        assertTrue(ui.onAllNodesWithText("ghost reply").fetchSemanticsNodes().isNotEmpty())
    }

    // Scroll-to-newest: sending while deep in older history pulls the list back down
    @Test
    fun `sending while scrolled up scrolls back to the newest message`() {
        val t = title("Scroll Chat")
        val who = Person.Builder().setName(t).build()
        post("com.whatsapp") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            repeat(60) { style.addMessage("h$it $ns", System.currentTimeMillis(), who) }
            setStyle(style)
            addAction(
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_dialog_info, "Reply",
                    PendingIntent.getBroadcast(
                        app, 0, Intent("mop.e2e.REPLY.$ns").setPackage(app.packageName),
                        PendingIntent.FLAG_MUTABLE,
                    ),
                ).addRemoteInput(androidx.core.app.RemoteInput.Builder("text").setLabel("Reply").build())
                    .build(),
            )
        }
        registerReplySink()
        waitUntilText(t)
        ui.onNodeWithText(t).performClick()
        val newest = "h59 $ns"
        waitUntilText(newest) // newest bubble composed at the bottom
        // Read older history: deterministic semantics scroll (injected drags don't move the
        // list reliably under Robolectric LEGACY)
        ui.onNode(hasScrollAction()).performScrollToIndex(19) // ≈ h40: deep in history
        waitUntilText(newest, exists = false) // newest no longer even composed
        ui.onNodeWithText("Message").performTextInput("jump $ns")
        ui.onNodeWithContentDescription("Send").performClick()
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("jump $ns", MopE2E.replyIntentOf(sent)?.getCharSequence("text"))
        waitUntilText("jump $ns") // sent bubble composed → the list jumped back to the newest
    }

    // Main-screen app bar: Settings entry navigates (no source apps installed in Robolectric,
    // so the app-icon buttons can't be asserted here — manual check on device)
    @Test
    fun `source app bar settings entry opens settings`() {
        waitUntilText("MasterOfPuppets") // bar settled
        ui.onNodeWithContentDescription("Settings").performClick()
        waitUntilText("Platforms")
    }
}
