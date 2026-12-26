package dev.pausa.mop.e2e

import android.content.ComponentName
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pausa.mop.MainActivity
import dev.pausa.mop.service.DirectorService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * Doze-while-asleep capture fix: the Settings row requests the battery-optimization
 * exemption for our package, and the Director runs as a remoteMessaging foreground
 * service (dataSync would hit Android 15's 6-hour FGS timeout overnight).
 * Actual capture while the device sleeps is device-manual (TESTS.org Notifications 7).
 */
class SleepCaptureE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun `settings row requests battery-optimization exemption for our package`() {
        val pm = app.getSystemService(PowerManager::class.java)
        assertFalse(pm.isIgnoringBatteryOptimizations(app.packageName))

        ui.onNodeWithContentDescription("Settings").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Run while device sleeps").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Exempt").performClick()

        val intent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, intent.action)
        assertEquals("package:${app.packageName}", intent.data.toString())
    }

    @Test
    fun `DirectorService is a remoteMessaging foreground service`() {
        val info = app.packageManager.getServiceInfo(ComponentName(app, DirectorService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, info.foregroundServiceType)
    }
}
