package dev.pausa.mop.e2e

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.runtime.Composable
import dev.pausa.mop.ui.theme.MasterOfPuppetsTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Fixed accents survive into the color scheme (light + dark); dynamic color off by default. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ThemeE2E {
    @get:Rule
    val ui = createComposeRule()

    /** colorScheme is a compositional read: assert from inside the themed content. */
    @Composable
    private fun assertAccents() {
        assertEquals(Color(0xFFFF9241), MaterialTheme.colorScheme.primary)
        assertEquals(Color(0xFF5CBFBB), MaterialTheme.colorScheme.secondary)
        // accent backgrounds are bright → foreground must stay dark in BOTH themes
        // (stock dark onPrimary is the purple baseline #381E72 — the visible-bug guard)
        assertEquals(Color(0xFF1B1B1B), MaterialTheme.colorScheme.onPrimary)
        assertEquals(Color(0xFF1B1B1B), MaterialTheme.colorScheme.onSecondary)
    }

    @Test
    fun lightUsesFixedAccents() {
        ui.setContent { MasterOfPuppetsTheme(darkTheme = false) { assertAccents() } }
    }

    @Test
    fun darkUsesFixedAccents() {
        ui.setContent { MasterOfPuppetsTheme(darkTheme = true) { assertAccents() } }
    }

    @Test
    fun dynamicColorOffByDefault() {
        // would fail on API 31+ if dynamic color leaked back in
        ui.setContent { MasterOfPuppetsTheme { assertAccents() } }
    }
}
