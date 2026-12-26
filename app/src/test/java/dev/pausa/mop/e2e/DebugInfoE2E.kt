package dev.pausa.mop.e2e

import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import dev.pausa.mop.MainActivity
import org.junit.Rule
import org.junit.Test

/**
 * Chat debug sheet (ISSUES.org "add chat debug info"): the snapshot must expose the
 * facts that triage the open dup/ghost bugs — bound convKeys (duplication suspect),
 * extraction branch per message, and raw style sender (null ⇒ ghost "You" chat).
 */
class DebugInfoE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    private fun waitUntilText(t: String, exists: Boolean = true, timeout: Long = 5_000) =
        ui.waitUntil(timeoutMillis = timeout) {
            ui.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() == exists
        }

    // Same chat arriving under TWO convKeys (individual + extras-only repost), like the
    // single→inbox duplication: both keys, both extraction paths and both senders should
    // be visible in the sheet, incl. the null sender that merges as "You".
    @Test
    fun `debug sheet shows bound convKeys, extraction path and senders`() {
        val t = title("Dbg Chat")

        post("com.whatsapp", shortcutId = "dbg-style") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("styled hello", System.currentTimeMillis(), Person.Builder().setName(t).build())
            setStyle(style)
        }
        post("com.whatsapp", shortcutId = "dbg-extra") {
            setContentTitle(t)
            setContentText("extras repost")
        }
        waitUntilText(t)

        ui.onNodeWithText(t).performClick()
        ui.onNodeWithContentDescription("Debug info").performClick()
        waitUntilText("bound convKeys")

        fun sees(fragment: String) = ui.onAllNodesWithText(fragment, substring = true)
            .fetchSemanticsNodes().isNotEmpty()
        // both keys bound to the merged conversation, with seen counts
        check(sees("com.whatsapp/dbg-style")) { "style key bound missing" }
        check(sees("com.whatsapp/dbg-extra")) { "extras key bound missing" }
        check(sees("seen=")) { "seen counts missing" }
        // extraction branch + raw sender per routed message
        check(sees("via=messaging-style")) { "style path missing" }
        check(sees("via=extras-text")) { "extras path missing" }
        check(sees("sender=$t")) { "named sender missing" }
        check(sees("sender=<null>")) { "null sender missing" }
        check(sees("Copy snapshot")) { "copy action missing" }
        waitUntilText("processStart")
    }
}
