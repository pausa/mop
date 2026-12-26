package dev.pausa.mop.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import dev.pausa.mop.MainActivity
import dev.pausa.mop.core.ConversationId
import dev.pausa.mop.core.ContainerHost
import dev.pausa.mop.core.Message
import dev.pausa.mop.core.PlatformPlugin
import dev.pausa.mop.ui.nav.Routes
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service backing the README's "Director" role: it collects
 * [PlatformPlugin.incoming] across registered plugins and surfaces each
 * message as a unified notification. The persistent foreground notification
 * keeps the collection alive beyond background-execution limits.
 */
class DirectorService : android.app.Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = mutableListOf<Job>()

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            persistentNotification(),
            // remoteMessaging (API 34): built for message-relay services; unlike dataSync
            // it is exempt from Android 15's 6-hour dataSync FGS runtime timeout.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            } else {
                0
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        jobs.forEach { it.cancel() }
        jobs.clear()
        collectAll()
        return START_STICKY
    }

    private fun collectAll() {
        // Collect every registered plugin; filtering by enabled is a UI concern,
        // but the Director still surfaces incoming for active connections.
        val registry = (application as ContainerHost).container.registry
        registry.all().forEach { plugin ->
            jobs += scope.launch {
                plugin.incoming.collect { msg -> notifyMessage(plugin, msg) }
            }
        }
    }

    private suspend fun notifyMessage(plugin: PlatformPlugin, msg: Message) {
        val convId = msg.conversationId
        val title = titles.getOrPut(convId) {
            plugin.listConversations().firstOrNull { it.id == convId }?.title ?: convId
        }
        val history = histories.getOrPut(convId) { CopyOnWriteArrayList() }
        history.add(Entry(msg.text, msg.timestamp))
        while (history.size > MAX_HISTORY) history.removeAt(0)

        val person = Person.Builder().setName(plugin.displayName).build()
        val style = NotificationCompat.MessagingStyle(person).setConversationTitle(title)
        history.forEach { style.addMessage(it.text, it.timestamp, person) }

        val mgr = getSystemService(NotificationManager::class.java)
        val tap = PendingIntent.getActivity(
            this,
            0,
            Intent(Intent.ACTION_VIEW, Routes.chatUri(convId, title))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, MESSAGE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .setGroup(GROUP_KEY)
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        mgr.notify(notifId(convId), n)

        if (notified.add(convId)) updateGroupSummary(this)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java)
        // Remove the pre-split channel so settings don't show a stale entry.
        mgr.deleteNotificationChannel("mop.director")
        if (mgr.getNotificationChannel(MESSAGE_CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(MESSAGE_CHANNEL_ID, "Incoming messages", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        if (mgr.getNotificationChannel(SERVICE_CHANNEL_ID) == null) {
            NotificationChannel(
                SERVICE_CHANNEL_ID,
                "Background service",
                NotificationManager.IMPORTANCE_LOW,
            )
                .apply { setShowBadge(false) }
                .let(mgr::createNotificationChannel)
        }
    }

    private fun persistentNotification(): Notification {
        val tap = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, SERVICE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("MasterOfPuppets")
            .setContentText("Listening for messages")
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setContentIntent(tap)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    companion object {
        private const val MESSAGE_CHANNEL_ID = "mop.director.messages"
        private const val SERVICE_CHANNEL_ID = "mop.director.service"
        private const val NOTIF_ID = 1
        private const val SUMMARY_ID = 2
        private const val GROUP_KEY = "mop.director.messages"
        private const val MAX_HISTORY = 20

        // Grouping state lives on the companion (the service is single-instance per
        // process) so MessengerViewModel can clear notifications without binding.
        private val histories = ConcurrentHashMap<ConversationId, MutableList<Entry>>()
        private val titles = ConcurrentHashMap<ConversationId, String>()
        private val notified = ConcurrentHashMap.newKeySet<ConversationId>()

        // Stable per-conversation notification ids (hashCode() could collide between
        // chat ids and would clash with the fixed summary/persistent ids).
        private val notifIds = ConcurrentHashMap<ConversationId, Int>()
        private val nextNotifId = AtomicInteger(NOTIF_ID_MAX)

        /** Stable notification id for a conversation; survives process restarts weakly
         *  (ids re-assign on restart, harmless — just a new shade entry). */
        fun notifId(conversationId: ConversationId): Int =
            notifIds.computeIfAbsent(conversationId) { nextNotifId.incrementAndGet() }

        private const val NOTIF_ID_MAX = 10

        private data class Entry(val text: String, val timestamp: Long)

        /** One collapsible summary when ≥2 conversations have live notifications. */
        private fun updateGroupSummary(context: Context) {
            val mgr = context.getSystemService(NotificationManager::class.java)
            if (notified.size < 2) {
                mgr.cancel(SUMMARY_ID)
                return
            }
            val style = NotificationCompat.InboxStyle()
            histories.entries
                .filter { notified.contains(it.key) }
                .forEach { e ->
                    style.addLine("${titles[e.key] ?: e.key} · ${e.value.lastOrNull()?.text.orEmpty()}")
                }
            val summary = NotificationCompat.Builder(context, MESSAGE_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setGroup(GROUP_KEY)
                .setGroupSummary(true)
                .setStyle(style)
                .setAutoCancel(true)
                .build()
            mgr.notify(SUMMARY_ID, summary)
        }

        /** Called when a conversation is opened: cancel its notification + refresh summary. */
        fun clear(context: Context, conversationId: ConversationId) {
            context.getSystemService(NotificationManager::class.java).cancel(notifId(conversationId))
            if (notified.remove(conversationId)) updateGroupSummary(context)
        }

        fun start(ctx: Context) {
            val intent = Intent(ctx, DirectorService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, DirectorService::class.java))
        }
    }
}
