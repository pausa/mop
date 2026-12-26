package dev.pausa.mop.e2e

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import dev.pausa.mop.MainActivity
import dev.pausa.mop.ui.screens.MessengerViewModel
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * Platform icons + fresh source-app list: a package installed while the app is running
 * becomes visible (bottom bar button) without a process restart, and a captured chat's
 * screen gains the "Open in app" action. The loaded-icon rendering path is covered by
 * [AppIconComposableTest] (Robolectric can't resolve PackageManager icons at all);
 * badge/button LOOKS on device = manual (TESTS.org).
 */
class PlatformIconsE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    private fun waitUntilText(t: String, exists: Boolean = true, timeout: Long = 5_000) =
        ui.waitUntil(timeoutMillis = timeout) {
            ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() == exists
        }

    private fun waitUntilDesc(d: String, exists: Boolean = true, timeout: Long = 5_000) =
        ui.waitUntil(timeoutMillis = timeout) {
            ui.onAllNodesWithContentDescription(d).fetchSemanticsNodes().isNotEmpty() == exists
        }

    /** Fake WhatsApp install, announced like a real package manager would. */
    private fun installFakeWhatsApp() {
        shadowOf(app.packageManager).addPackage(
            PackageInfo().apply {
                packageName = "com.whatsapp"
                applicationInfo = ApplicationInfo().apply {
                    packageName = "com.whatsapp"
                    nonLocalizedLabel = "WhatsApp"
                    icon = android.R.drawable.ic_dialog_info
                }
            },
        )
        ui.runOnIdle {
            app.sendBroadcast(Intent(Intent.ACTION_PACKAGE_ADDED, Uri.parse("package:com.whatsapp")))
        }
    }

    @Test
    fun `source app appears on install without restart and chat gets open-in-app`() {
        val t = title("Alice")
        // process started BEFORE WhatsApp was "installed": bar must be empty at first
        post("com.whatsapp") {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(t)
            style.addMessage("hello", System.currentTimeMillis(), Person.Builder().setName(t).build())
            setStyle(style)
        }
        waitUntilText(t)
        ui.onNodeWithContentDescription("Open WhatsApp").assertDoesNotExist()

        installFakeWhatsApp()
        // simulating the user returning to MOP after the install
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        waitUntilDesc("Open WhatsApp") // bottom-bar button appeared (resume refresh), no restart

        // Row avatar badge: platformName is wired; icon bitmap itself = device-manual.
        ui.onNodeWithText(t).performClick()
        waitUntilDesc("Send")
        ui.onNodeWithContentDescription("Open in app").assertExists()
    }
}
