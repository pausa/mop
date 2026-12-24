package dev.pausa.mop.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import dev.pausa.mop.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * One-handed layout regression: newest conversation at the bottom of the list,
 * newest message at the bottom of the chat, "open in app" embedded in the input
 * bar (bottom, not top bar), and IME send action delivering the reply.
 */
class OneHandedUiE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    private fun waitUntilText(t: String, exists: Boolean = true, timeout: Long = 5_000) =
        ui.waitUntil(timeoutMillis = timeout) {
            ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() == exists
        }

    private fun yOf(t: String) =
        ui.onNodeWithText(t).fetchSemanticsNode().positionInRoot.y

    /** WhatsApp-style chat notification. */
    private fun postChat(title: String, text: String, withReplyAction: Boolean = false) = post("com.whatsapp") {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
            .setConversationTitle(title)
        style.addMessage(text, System.currentTimeMillis(), Person.Builder().setName(title).build())
        setStyle(style)
        if (withReplyAction) addAction(replyAction())
    }

    // Conversations list: later post → lower on screen (newest at the bottom)
    @Test
    fun `conversation list shows most recent at the bottom`() {
        val first = title("First")
        postChat(first, "a")
        waitUntilText(first)
        val second = title("Second")
        postChat(second, "b")
        waitUntilText(second)
        assertTrue("newer conversation must sit below the older one", yOf(second) > yOf(first))
    }

    // Chat view: newest bubble lowest + "open in app" below the message list (input row)
    @Test
    fun `chat shows newest message at the bottom with open-in-app in the input bar`() {
        val t = title("Order Chat")
        postChat(t, "old message", withReplyAction = true)
        waitUntilText(t)
        ui.onNodeWithText(t).performClick()
        waitUntilText("old message")
        postChat(t, "new message") // arrives while the chat is open
        waitUntilText("new message")
        assertTrue("newer message must sit below the older one", yOf("new message") > yOf("old message"))
        // open-in-app no longer lives in the top bar: it sits below the newest bubble
        val openInApp =
            ui.onNodeWithContentDescription("Open in app").fetchSemanticsNode().positionInRoot.y
        assertTrue("open-in-app must be in the bottom input row", openInApp > yOf("new message"))
    }

    // Bottom bar order setting: default Settings-left; flipping the Settings row moves it
    @Test
    fun `bottom bar order flips with the bar-order setting`() {
        fun settingsX() =
            ui.onNodeWithContentDescription("Settings").fetchSemanticsNode().positionInRoot.x
        val width = ui.onRoot().fetchSemanticsNode().size.width
        waitUntilText("MasterOfPuppets")
        assertTrue("default: Settings at the left", settingsX() < width / 2f)

        ui.onNodeWithContentDescription("Settings").performClick() // open settings
        waitUntilText("Settings entry at bottom-left")
        ui.onNodeWithText("Settings entry at bottom-left").performClick() // toggle via row
        ui.onNodeWithContentDescription("Back").performClick()
        waitUntilText("MasterOfPuppets")
        assertTrue("after toggle: Settings at the right", settingsX() > width / 2f)
    }

    // ImeAction.Send on the text field delivers the reply without aiming at the button
    @Test
    fun `ime send action delivers the reply`() {
        val t = title("Ime Chat")
        registerReplySink()
        postChat(t, "incoming", withReplyAction = true)
        waitUntilText(t)
        ui.onNodeWithText(t).performClick()
        waitUntilText("incoming")
        ui.onNodeWithText("Message").performTextInput("ime reply")
        // placeholder gone once text is present; match the edited text for the IME action
        ui.onNodeWithText("ime reply").performImeAction()
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("ime reply", MopE2E.replyIntentOf(sent)?.getCharSequence("text"))
    }
}
