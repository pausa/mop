package dev.pausa.mop.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import dev.pausa.mop.MainActivity
import dev.pausa.mop.plugins.notification.NotificationBus
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * "Reduce clutter" toggle: hide the source notification once captured. The actual
 * shade cancellation is device-manual (Robolectric cannot observe it); here we
 * verify the setting persists, reaches the bus, and capture keeps working.
 */
class ClutterToggleE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    @After
    fun resetBusFlag() {
        NotificationBus.cancelWhenCaptured = false
    }

    private fun toggleRow(on: Boolean) {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Hide captured notifications").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Hide captured notifications").performClick() // row toggles like the bar-order row
        ui.waitUntil(5_000) { NotificationBus.cancelWhenCaptured == on }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("MasterOfPuppets").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `hide-captured toggle persists, reaches the bus, capture keeps working`() {
        // default: off
        assertFalse(NotificationBus.cancelWhenCaptured)

        // toggle on from Settings; flag lands in the store + the bus hot path
        toggleRow(on = true)
        assertTrue(app.container.secureStore.appFlag("hideSourceNotifications", false))

        // capture still fully functional with hide-on
        val t = title("Hidden Source")
        post("com.whatsapp") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("captured anyway", System.currentTimeMillis(), Person.Builder().setName(t).build())
            setStyle(style)
        }
        eventually { messenger.conversationsFlow.value.firstOrNull { it.title == t } }
        // (the shade cancel itself is verified manually — TESTS.org Notifications 4)
    }
}
