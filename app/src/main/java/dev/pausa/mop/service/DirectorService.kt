package dev.pausa.mop.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.pausa.mop.MainActivity
import dev.pausa.mop.MasterApp
import dev.pausa.mop.core.PlatformPlugin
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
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
        val registry = (application as MasterApp).container.registry
        registry.all().forEach { plugin ->
            jobs += scope.launch {
                plugin.incoming.collect { msg ->
                    notifyMessage(plugin, msg.text, msg.conversationId)
                }
            }
        }
    }

    private fun notifyMessage(plugin: PlatformPlugin, text: String, conversationId: String) {
        val mgr = getSystemService(NotificationManager::class.java)
        val tap = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(plugin.displayName)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        mgr.notify(notifIdFor(conversationId), n)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Incoming messages", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }

    private fun persistentNotification(): Notification {
        val tap = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("MasterOfPuppets")
            .setContentText("Listening for messages")
            .setOngoing(true)
            .setContentIntent(tap)
            .build()
    }

    private fun notifIdFor(conversationId: String): Int = conversationId.hashCode()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    companion object {
        private const val CHANNEL_ID = "mop.director"
        private const val NOTIF_ID = 1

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
