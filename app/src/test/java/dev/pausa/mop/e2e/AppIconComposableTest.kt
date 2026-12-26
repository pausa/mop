package dev.pausa.mop.e2e

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pausa.mop.ui.screens.AppIcon
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * AppIcon composable paths (Robolectric can't load PackageManager icons, so the
 * loaded path is driven with a synthetic drawable): a resolvable icon renders as an
 * Image under the given description; null icon or null package renders the fallback.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class AppIconComposableTest {

    @get:Rule
    val compose = createComposeRule()

    private fun fakeIcon() = BitmapDrawable(
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources,
        Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888),
    )

    @Test
    fun `resolvable icon renders with description instead of fallback`() {
        compose.setContent {
            AppIcon("com.example", { fakeIcon() }, "platform icon") { Text("fallback") }
        }
        compose.onNodeWithContentDescription("platform icon").assertExists()
        compose.onAllNodesWithText("fallback").fetchSemanticsNodes().isEmpty()
    }

    @Test
    fun `unresolved icon or missing package renders fallback`() {
        compose.setContent {
            Column {
                AppIcon("com.example", { null }, "a") { Text("fallback-null-icon") }
                AppIcon(null, { fakeIcon() }, "b") { Text("fallback-null-pkg") }
            }
        }
        compose.onAllNodesWithText("fallback-null-icon").fetchSemanticsNodes().size == 1
        compose.onAllNodesWithText("fallback-null-pkg").fetchSemanticsNodes().size == 1
    }
}
