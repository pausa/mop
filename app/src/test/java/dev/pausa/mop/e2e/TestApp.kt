package dev.pausa.mop.e2e

import android.app.Application
import android.content.Context
import dev.pausa.mop.core.AppContainer
import dev.pausa.mop.core.ContainerHost
import dev.pausa.mop.core.SecureStore
import dev.pausa.mop.service.DirectorService
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Production-like startup for JVM tests (Robolectric): identical steps to
 * MasterApp, but SecureStore gets a plain SharedPreferences (no Keystore on JVM).
 *
 * filesDir/SharedPreferences are scoped per TestApp instance: Robolectric reuses
 * the same app directory for every test of a class, so the debounced ChatStore
 * writer of one test would otherwise resurrect conversations inside the next.
 */
class TestApp : Application(), ContainerHost {
    override lateinit var container: AppContainer
        private set

    /** Per-test scope name; reused by PersistenceE2E.restart() to re-open the same store. */
    val prefsName: String = "mop-test-${TestAppCounter.next()}"

    override fun getFilesDir(): File = File(super.getFilesDir(), prefsName).apply { mkdirs() }

    override fun onCreate() {
        super.onCreate()
        val store = SecureStore(this, getSharedPreferences(prefsName, Context.MODE_PRIVATE))
        // Setup parity with production: enable the notification bridge before startup
        // (otherwise its collector never attaches and nothing is captured).
        store.setEnabled("notification", true)
        container = AppContainer.create(this, store)
        container.messenger.collectIncoming()
        DirectorService.start(this)
    }
}

private object TestAppCounter {
    private val n = AtomicInteger(0)
    fun next() = n.incrementAndGet()
}
