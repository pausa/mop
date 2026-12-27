package dev.pausa.mop.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import dev.pausa.mop.MainActivity
import dev.pausa.mop.core.Gif
import dev.pausa.mop.core.GifProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * GIF picker (KLIPY phase 1): key-gated button in the chat input bar, bottom-sheet
 * grid from [GifProvider], tap appends the GIF's URL to the draft so the send rides
 * the normal text path. Uses a fake provider — no network in the sandbox.
 */
class GifPickerE2E : MopE2E() {
    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    private class FakeGifProvider : GifProvider {
        override suspend fun search(query: String, limit: Int): List<Gif> =
            listOf(
                Gif("g1", "https://media.example/g1-preview.gif", "https://media.example/g1.gif", "dancing cat"),
                Gif("g2", "https://media.example/g2-preview.gif", "https://media.example/g2.gif", "excited dog"),
            )
    }

    private fun waitGifButton(exists: Boolean, timeout: Long = 5_000) =
        ui.waitUntil(timeoutMillis = timeout) {
            ui.onAllNodesWithContentDescription("GIF").fetchSemanticsNodes().isNotEmpty() == exists
        }

    private fun postChat(title: String, text: String) =
        post("com.whatsapp") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(title)
            style.addMessage(text, System.currentTimeMillis(), Person.Builder().setName(title).build())
            setStyle(style)
            addAction(replyAction())
        }

    @Test
    fun `no klipy key - no gif button`() {
        val t = title("Nokey Chat")
        postChat(t, "hello")
        ui.waitUntil(5_000) { ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(t).performClick()
        ui.onNodeWithText("hello")
        waitGifButton(exists = false)
    }

    @Test
    fun `key set - picker lists fake gifs and tap inserts url into draft and sends it`() {
        app.container.gifProvider = FakeGifProvider()

        // Set the key through the real Settings row (list → Settings → Replace dialog).
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Replace").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Replace KLIPY API key").fetchSemanticsNodes().isNotEmpty() }
        // placeholder used to find the (masked) field deterministically:
        ui.onNodeWithText("paste new key").performTextInput("test-key")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("MasterOfPuppets").fetchSemanticsNodes().isNotEmpty() }

        val t = title("Gif Chat")
        postChat(t, "watch this")
        ui.waitUntil(5_000) { ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(t).performClick()
        ui.onNodeWithText("watch this")
        waitGifButton(exists = true)

        // Open the picker: the fake provider's grid must show up in the sheet.
        ui.onNodeWithContentDescription("GIF").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("dancing cat").fetchSemanticsNodes().isNotEmpty() }

        // Tap a GIF → its content URL lands in the draft (sheet closes), still editable.
        ui.onNodeWithContentDescription("dancing cat").performClick()
        ui.onNodeWithText("https://media.example/g1.gif")

        // Sending rides the plain text path: the reply intent carries the URL.
        registerReplySink()
        ui.onNodeWithContentDescription("Send").performClick()
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("https://media.example/g1.gif", MopE2E.replyIntentOf(sent)?.getCharSequence("text"))
    }

    @Test
    fun `picked gif url combines with typed text`() {
        app.container.gifProvider = FakeGifProvider()
        app.container.secureStore.setAppString("klipyApiKey", "test-key")

        val t = title("Combo Chat")
        postChat(t, "look")
        ui.waitUntil(5_000) { ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(t).performClick()
        ui.onNodeWithText("look")
        waitGifButton(exists = true)
        ui.onNodeWithText("Message").performTextInput("looky ")
        ui.onNodeWithContentDescription("GIF").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithContentDescription("excited dog").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("excited dog").performClick()

        registerReplySink()
        ui.onNodeWithContentDescription("Send").performClick()
        val sent = requireNotNull(eventually { replyReceiver.received.firstOrNull() })
        assertEquals("looky https://media.example/g2.gif", MopE2E.replyIntentOf(sent)?.getCharSequence("text"))
    }
}
