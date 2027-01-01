package dev.pausa.mop.e2e

import android.app.Notification
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val TELEGRAM = "org.telegram.messenger"

/**
 * TESTS.org chat-bubble "attachment": image posts captured from a source notification
 * snapshot into app storage (blackbox: real notification shapes — per-message dataUri
 * and the big-picture extra; generic sender "Alice", placeholder text).
 */
class PhotoAttachmentE2E : MopE2E() {

    private fun conversations() = messenger.conversationsFlow.value
    private fun messagesOf(convId: String) = messenger.messagesFlow.value[convId].orEmpty()

    /** Telegram-photo shape: MessagingStyle whose newest message carries the image dataUri. */
    private fun photoPost(title: String, text: String, image: Uri) {
        post(TELEGRAM) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(title)
            style.addMessage(
                NotificationCompat.MessagingStyle.Message(text, System.currentTimeMillis(), Person.Builder().setName("Alice").build())
                    .setData("image/png", image),
            )
            setStyle(style)
        }
    }

    /** Plain-text post of the same chat (later, non-photo message). */
    private fun textPost(title: String, text: String) {
        post(TELEGRAM) {
            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(title)
            style.addMessage(text, System.currentTimeMillis(), Person.Builder().setName("Alice").build())
            setStyle(style)
        }
    }

    /** WhatsApp big-picture shape: the shade renders EXTRA_PICTURE for the newest message. */
    private fun bigPicturePost(title: String, text: String, bmp: Bitmap) {
        post("com.whatsapp") {
            setContentTitle(title)
            setContentText(text)
            extras.putParcelable(Notification.EXTRA_PICTURE, bmp)
        }
    }

    private fun tinyPng(): Uri {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val f = File(app.filesDir, "fixture-att-${System.nanoTime()}.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(f)
    }

    /** Asserts the newest message of the chat carries a snapshot in filesDir; returns its id. */
    private fun capturedConv(title: String): String {
        val conv = eventually { conversations().firstOrNull { it.title == title } }
            ?: error("conversation '$title' not captured")
        eventually { if (messagesOf(conv.id).lastOrNull()?.attachment != null) true else null }
        val msg = messagesOf(conv.id).last()
        val path = msg.attachment ?: error("attachment null")
        assertTrue(
            "attachment must snapshot into filesDir/attachments, got $path",
            path.startsWith(app.filesDir.path) && path.contains("/attachments/att-"),
        )
        val f = File(path)
        assertTrue("snapshot must exist non-empty", f.exists() && f.length() > 0)
        return conv.id
    }

    @Test
    fun `messaging-style photo uri snapshots into app storage, no dup on repost`() {
        val t = title("Alice")
        val image = tinyPng()
        photoPost(t, "Foto", image)
        val convId = capturedConv(t)

        // re-post of the same notification history must not duplicate the photo message
        photoPost(t, "Foto", image)
        eventually { if (messagesOf(convId).size <= 1) true else null }
        assertEquals(1, messagesOf(convId).size)

        // a later text message of the same chat carries no attachment
        textPost(t, "and the texts")
        eventually { if (messagesOf(convId).size == 2) true else null }
        assertEquals(null, messagesOf(convId).last().attachment)
    }

    @Test
    fun `big-picture extra attaches to the newest message`() {
        val t = title("Alice")
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        bigPicturePost(t, "Foto", bmp)
        capturedConv(t)
    }
}
