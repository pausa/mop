package dev.pausa.mop.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import dev.pausa.mop.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Read-state regression: a message arriving in an OPEN chat must be read, not
 * counted as unread (badge) once the chat is left.
 */
class ReadStateUiE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    private fun waitUntilText(t: String, exists: Boolean = true) =
        ui.waitUntil(timeoutMillis = 5_000) {
            ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() == exists
        }

    private fun postChat(title: String, text: String) = post("com.whatsapp") {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
            .setConversationTitle(title)
        style.addMessage(text, System.currentTimeMillis(), Person.Builder().setName(title).build())
        setStyle(style)
    }

    @Test
    fun `message arriving while its chat is open is not marked unread afterwards`() {
        val openTitle = title("Open Chat")
        postChat(openTitle, "first in open chat")
        waitUntilText(openTitle)
        val closedTitle = title("Closed Chat")
        postChat(closedTitle, "sent while on the list")
        waitUntilText(closedTitle)

        // open the first chat JUST before the message lands
        ui.onNodeWithText(openTitle).performClick()
        waitUntilText("first in open chat")
        postChat(openTitle, "lands while open")
        waitUntilText("lands while open")
        ui.onNodeWithContentDescription("Back").performClick()
        waitUntilText(openTitle)

        // exactly one unread badge — the closed chat's; the open chat read its arrival
        ui.waitUntil(timeoutMillis = 5_000) {
            ui.onAllNodesWithText("1").fetchSemanticsNodes().size == 1
        }
        assertTrue(ui.onAllNodesWithText("2").fetchSemanticsNodes().isEmpty())
    }
}
