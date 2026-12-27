package dev.pausa.mop.e2e

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pausa.mop.MainActivity
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-Droid screenshot generator (tooling, not a regression test): seeds demo chats
 * through the real notification pipeline, walks the UI, and captures PNGs straight
 * into the Fastlane metadata layout F-Droid reads — publishable as-is, and synthetic
 * content only, so no real chats leak into the store listing.
 *
 * Runs only with `SCREENSHOTS=1 gradle testDebugUnitTest --tests "*ScreenshotsE2E*"`
 * (optionally SHOT_DIR=... to redirect output); skips silently otherwise.
 *
 * Robolectric NATIVE graphics renders real pixels; captureToImage (PixelCopy) stalls
 * under Robolectric, so the window decorView is drawn into a Canvas directly.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class ScreenshotsE2E : MopE2E() {

    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    @Before
    fun onlyWhenRequested() {
        assumeTrue("runs only with SCREENSHOTS=1", System.getenv("SCREENSHOTS") == "1")
    }

    /** Demo WhatsApp-style chat/group notification: MessagingStyle, one message. */
    private fun postChat(
        title: String,
        text: String,
        sender: String = title,
        withReplyAction: Boolean = false,
    ) = post("com.whatsapp") {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
            .setConversationTitle(title)
        style.addMessage(text, System.currentTimeMillis(), Person.Builder().setName(sender).build())
        setStyle(style)
        if (withReplyAction) addAction(replyAction())
    }

    private fun waitUntilText(t: String, exists: Boolean = true, timeout: Long = 5_000) =
        ui.waitUntil(timeoutMillis = timeout) {
            ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() == exists
        }

    /** Draw the current window state to a PNG in the Fastlane screenshots directory.
     *  Night configuration shifts the number (01–03 light / 04–06 dark) and adds "-dark". */
    private fun capture(no: Int, name: String) {
        val night = (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val file = "%02d-%s%s.png".format(if (night) no + 3 else no, name, if (night) "-dark" else "")
        val decor = ui.activity.window.decorView
        val bmp = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bmp))
        val dir = File(System.getenv("SHOT_DIR") ?: "../fastlane/metadata/android/en-US/images/phoneScreenshots")
        dir.mkdirs()
        val out = File(dir, file)
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Blank-render guard: NATIVE graphics off (annotation lost) would draw ~nothing.
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        assertTrue("blank render capturing $file", px.distinct().size > 20)
        println("SHOT night=$night ${out.absolutePath} ${bmp.width}x${bmp.height}")
    }

    @Test
    fun generateStoreScreenshots() {
        // -- seed demo chats (unique per run, like the e2e suite) -----------------
        // Group with several senders.
        val flat = title("Flat group")
        postChat(flat, "Who took my charger?", sender = "Sam")
        postChat(flat, "Sorry, borrowed it for the weekend", sender = "Lena")
        postChat(flat, "Ok, just return it in one piece", sender = "Sam")
        // Chat with a link (the app linkifies URLs in bubbles).
        val mum = title("Mum")
        postChat(mum, "Did you eat the last cookies?")
        postChat(mum, "Look at this https://www.example.com/recipes/cookies")
        // Telegram-style channel post (plain title/text notification).
        post("org.telegram.messenger") {
            setContentTitle(title("Release notes"))
            setContentText("MOP v0.4 rolls out to everyone today")
        }
        // The chat we will open: needs a reply action so we can send from it.
        val anna = title("Anna")
        registerReplySink()
        postChat(anna, "Are we still on for tonight?", withReplyAction = true)
        waitUntilText(flat)
        waitUntilText(mum)
        waitUntilText(title("Release notes"))
        waitUntilText(anna)

        // 01 — conversations list with unread badges
        capture(1, "conversations")

        // -- open Anna's chat: history + a sent reply + a standing draft ------------
        ui.onNodeWithText(anna).performClick()
        waitUntilText("Are we still on for tonight?")
        ui.onNodeWithText("Message").performTextInput("Yes! See you at 7")
        ui.onNodeWithContentDescription("Send").performClick()
        eventually { replyReceiver.received.firstOrNull() } // delivered through RemoteInput
        waitUntilText("Yes! See you at 7") // outgoing bubble composed
        postChat(anna, "Perfect. I'll bring the tickets")
        waitUntilText("Perfect. I'll bring the tickets")
        ui.onNodeWithText("Message").performTextInput("Maybe grab dinner first?")
        waitUntilText("Maybe grab dinner first?") // draft visible in the composer

        // 02 — chat screen with bubbles, the 2-line composer with its action row
        capture(2, "chat")

        // 03 — settings (platforms + API keys)
        ui.onNodeWithContentDescription("Back").performClick()
        waitUntilText(anna)
        ui.onNodeWithContentDescription("Settings").performClick()
        waitUntilText("Platforms")

        capture(3, "settings")
    }
}

/** Dark-variant capture: same flow, night qualifiers; files land as 04–06 *-dark.png. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [34], qualifiers = "w411dp-h891dp-night-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotsE2EDark : ScreenshotsE2E()
