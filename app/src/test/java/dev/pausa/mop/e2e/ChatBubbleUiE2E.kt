package dev.pausa.mop.e2e

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import dev.pausa.mop.MainActivity
import dev.pausa.mop.ui.screens.linkified
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Chat bubble interactions: long-press copies the message; URLs render as links. */
class ChatBubbleUiE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    private fun openChatWith(msg: String) {
        val title = title("Bubble Chat")
        post("com.whatsapp") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(title)
            style.addMessage(msg, System.currentTimeMillis(), Person.Builder().setName(title).build())
            setStyle(style)
        }
        ui.waitUntil(5_000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(title).performTouchInput { click() }
        ui.waitUntil(5_000) { ui.onAllNodesWithText(msg).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `long-press on a message copies it to the clipboard`() {
        val msg = "long press me $ns"
        openChatWith(msg)
        ui.onNodeWithText(msg).performTouchInput { longClick() }
        eventually {
            val clip = (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
            clip?.getItemAt(0)?.text?.toString()?.takeIf { it == msg }
        }
        assertEquals(msg, (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!.getItemAt(0).text)
    }

    @Test
    fun `url in a message renders and carries a link annotation`() {
        val msg = "see https://example.org/page for details"
        openChatWith(msg)
        val anns = linkified(msg).getStringAnnotations("URL", 0, msg.length)
        assertTrue("URL annotation expected", anns.isNotEmpty())
        assertEquals(msg.substringAfter("see ").substringBefore(" for"), anns.first().item)
    }

    @Test
    fun `bare domain message gets an http-scheme link annotation (feeds preview fetch)`() {
        val msg = "see youtube.com now"
        val anns = linkified(msg).getStringAnnotations("URL", 0, msg.length)
        assertEquals("youtube.com", anns.first().item.removePrefix("http://"))
        assertEquals("http://youtube.com", anns.first().item)
    }
}
