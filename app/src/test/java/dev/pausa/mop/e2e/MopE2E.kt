package dev.pausa.mop.e2e

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.SystemClock
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pausa.mop.core.Messenger
import dev.pausa.mop.plugins.notification.NotificationBusService
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Before
import org.junit.BeforeClass
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowLog
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * JVM blackbox harness ("the phone"): posts real [Notification]s through the real
 * [NotificationBusService] entry point and asserts on the real app state after.
 *
 * NotificationBus is a process-wide static shared by all test methods (Robolectric
 * recreates the Application but not statics) — titles/texts/convKeys embed the
 * unique [ns] to avoid cross-test dedup/cache collisions.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.LEGACY) // semantics-only; no natives in sandbox
abstract class MopE2E {

    /** Lazily resolved: field-initializer capture can race Robolectric's per-test env swap. */
    protected val app: TestApp get() = ApplicationProvider.getApplicationContext()

    private lateinit var ownedApp: TestApp

    @Before
    fun pinCurrentApp() {
        // @Before is the only safe moment: @After may already see the NEXT env's app.
        ownedApp = ApplicationProvider.getApplicationContext()
    }

    /**
     * Zombie cleanup: Robolectric keeps previous tests' containers/collectors alive on
     * shared JVM threads. They still subscribe to the static NotificationBus flow (their
     * registrations outlive their tests), so kill this test's scopes on teardown.
     */
    @After
    fun killZombieContainers() {
        fun CoroutineScope?.cancelJob() {
            this?.coroutineContext?.get(Job)?.cancel()
        }
        ownedApp.container.registry.all().forEach { plugin ->
            runCatching {
                ReflectionHelpers.getField<CoroutineScope>(plugin, "scope").cancelJob()
            }
        }
        runCatching { ReflectionHelpers.getField<CoroutineScope>(ownedApp.container.messenger, "scope").cancelJob() }
    }
    private val service: NotificationBusService =
        Robolectric.buildService(NotificationBusService::class.java).get().also {
            // Robolectric never hands the listener a base context; give it the test app so
            // picture decoding (framework Icon.loadDrawable) has Resources.
            ReflectionHelpers.setField(it, "mBase", app)
        }

    /** Unique namespace per test instance. */
    protected val ns = UUID.randomUUID().toString().takeLast(8)
    private val ids = AtomicInteger(0)
    // Offset into the past: NotificationBus dedup keys on "message ts == postTime means
    // no real send ts (summary copy)". The harness samples both around wall-now, and on
    // a busy/slow JVM they collide on the same ms → a REAL message stores as a copy
    // (realTs sentinel 0) and any later same-text post re-routes as fresh. postTime is
    // never re-sampled, so a fixed offset keeps style ts != postTime for every post.
    private val clock = AtomicLong(System.currentTimeMillis() - 60_000L)

    /** Distinct conversation title for this test (e.g. `title("Alice")`). */
    protected fun title(name: String) = "$name $ns"

    /** Real in-memory messenger owned by the test application. */
    protected val messenger: Messenger get() = app.container.messenger

    // -- "phone" side: the real notification pipeline entry ------------------

    /** Post a notification through the listener exactly like the system would; [mutate]
     *  tweaks the built Notification directly (extras-level shapes outside the builder API). */
    protected fun post(
        pkg: String,
        shortcutId: String? = null,
        mutate: (Notification) -> Unit = {},
        build: NotificationCompat.Builder.() -> Unit = {},
    ) {
        val n = NotificationCompat.Builder(app, "mop.e2e")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .apply(build)
            .build()
            .apply(mutate)
        if (shortcutId != null) setShortcutId(n, shortcutId)
        val id = ids.incrementAndGet()
        val sbn = newSbn(pkg, id, n, clock.incrementAndGet())
        service.onNotificationPosted(sbn)
    }

    /** StatusBarNotification has no public-API constructor of our shape; build reflectively
     *  (framework @hide ctor), falling back to the channel/shortcutId variant. */
    private fun newSbn(pkg: String, id: Int, n: Notification, postTime: Long): StatusBarNotification {
        val intT = Int::class.javaPrimitiveType!!
        val longT = Long::class.javaPrimitiveType!!
        val base = listOf(
            ClassParameter.from(String::class.java, pkg),
            ClassParameter.from(String::class.java, pkg),
            ClassParameter.from(intT, id),
            ClassParameter.from(String::class.java, null),
            ClassParameter.from(intT, 0),
            ClassParameter.from(intT, 0),
            ClassParameter.from(intT, 0),
            ClassParameter.from(Notification::class.java, n),
            ClassParameter.from(UserHandle::class.java, Runtime.userHandle()),
            ClassParameter.from(longT, postTime),
        )
        val extended = base.take(6) +
            ClassParameter.from(String::class.java, null) +
            ClassParameter.from(String::class.java, null) +
            base.drop(6)
        for (params in listOf(base, extended)) {
            val sbn = runCatching {
                ReflectionHelpers.callConstructor(StatusBarNotification::class.java, *params.toTypedArray())
            }.getOrNull()
            if (sbn != null) return sbn
        }
        error("no StatusBarNotification constructor found")
    }

    /** android.os.UserHandle(int) is @hide-hidden at compile time; build via reflection. */
    private object Runtime {
        fun userHandle(): UserHandle =
            ReflectionHelpers.callConstructor(
                UserHandle::class.java,
                ClassParameter.from(Int::class.javaPrimitiveType!!, 0),
            )
    }

    /** Notification.getShortcutId has no public setter; tests inject via reflection. */
    private fun setShortcutId(n: Notification, value: String) {
        runCatching {
            Notification::class.java.getDeclaredField("mShortcutId").apply {
                isAccessible = true
                set(n, value)
            }
        }
    }

    // -- reply machinery -------------------------------------------------------

    /** BroadcastReceiver capturing the fill-in intents sent to a RemoteInput action. */
    class ReceiverRecorder : BroadcastReceiver() {
        val received = CopyOnWriteArrayList<Intent>()
        override fun onReceive(context: Context?, intent: Intent) { received.add(intent) }
    }

    protected val replyReceiver = ReceiverRecorder()
    protected val replyActionName = "mop.e2e.REPLY.$ns"

    protected fun registerReplySink() {
        app.registerReceiver(replyReceiver, IntentFilter(replyActionName))
    }

    /** RemoteInput reply action whose PendingIntent lands in [replyReceiver]. */
    protected fun replyAction() = NotificationCompat.Action.Builder(
        android.R.drawable.ic_dialog_info, "Reply",
        PendingIntent.getBroadcast(
            app, 0,
            Intent(replyActionName).setPackage(app.packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).addRemoteInput(androidx.core.app.RemoteInput.Builder("text").setLabel("Reply").build())
        .build()

    // -- polling ---------------------------------------------------------------

    /** Poll until [block] returns non-null (default 4s); idles the main looper. */
    protected fun <T> eventually(ms: Long = 4_000, block: () -> T?): T {
        val deadline = System.currentTimeMillis() + ms
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            block()?.let { return it }
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("condition not met within ${ms}ms")
            }
            SystemClock.sleep(25)
        }
    }

    /** Wait until the debounced chats.json write happened (and optionally carries a marker). */
    protected fun awaitPersistedFile(containing: String? = null): File {
        val f = File(app.filesDir, "chats.json")
        eventually(ms = 6_000) {
            val txt = if (f.exists() && f.length() > 0) runCatching { f.readText() }.getOrDefault("") else ""
            when {
                containing == null && f.exists() && f.length() > 0 -> f
                containing != null && txt.contains(containing) -> f
                else -> null
            }
        }
        return f
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun showLogs() {
            // Surface Log.d diagnostics (NotificationBridge tags) in test output.
            ShadowLog.stream = System.out
        }

        /** Extracts the RemoteInput results the reply filled (androidx/platform compatible). */
        fun replyIntentOf(intent: Intent) = androidx.core.app.RemoteInput.getResultsFromIntent(intent)
    }
}
