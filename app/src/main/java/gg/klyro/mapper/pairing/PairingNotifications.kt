package gg.klyro.mapper.pairing

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import gg.klyro.mapper.R

/** Notificações do pareamento: pedir o código, pareado e falhou. */
object PairingNotifications {
    private val showTime = java.util.concurrent.atomic.AtomicLong(0L)
    private const val ID_ENTER_CODE = 100
    private const val ID_PAIRED = 101
    private const val ID_FAILED = 102
    private const val CHANNEL_PAIRING = "pairing"
    private const val CHANNEL_STATUS_LEGACY = "pairing_status"
    private const val CHANNEL_STATUS = "pairing_status_silent_v2"

    fun showEnterCode(context: Context) {
        val now = android.os.SystemClock.uptimeMillis()
        val prev = showTime.get()
        if (prev > 0L && now - prev < 15_000L) return
        showTime.set(now)
        createChannels(context)
        val input = RemoteInput.Builder(ReplyReceiver.KEY_REPLY)
            .setLabel(context.getString(R.string.pairing_code_label))
            .build()
        val pending = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReplyReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val action = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send, context.getString(R.string.pairing_enter_code), pending,
        ).addRemoteInput(input).build()
        notify(
            context, ID_ENTER_CODE,
            NotificationCompat.Builder(context, CHANNEL_PAIRING)
                .setSmallIcon(R.drawable.ic_stat_klyro)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.pairing_service_found))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(action),
        )
    }

    fun showPaired(context: Context) {
        createChannels(context)
        // Stop mDNS pairing detector immediately so it can NEVER trigger phantom sounds in-game!
        runCatching { context.stopService(Intent(context, gg.klyro.mapper.adb.AdbPairingDetector::class.java)) }
        // Only dismiss the pairing prompt once pairing actually succeeds!
        NotificationManagerCompat.from(context).cancel(ID_ENTER_CODE)
        notify(
            context, ID_PAIRED,
            NotificationCompat.Builder(context, CHANNEL_STATUS)
                .setSmallIcon(R.drawable.ic_stat_klyro)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.pairing_done))
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setSound(null)
                .setTimeoutAfter(3_000L)
                .setAutoCancel(true),
        )
        // Belt-and-suspenders dismiss after 3 seconds across all OEM ROMs!
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { NotificationManagerCompat.from(context.applicationContext).cancel(ID_PAIRED) }
        }, 3_000L)
    }

    fun showFailed(context: Context) {
        createChannels(context)
        // Keep ID_ENTER_CODE visible so the user can retry entering the pairing code!
        notify(
            context, ID_FAILED,
            NotificationCompat.Builder(context, CHANNEL_STATUS)
                .setSmallIcon(R.drawable.ic_stat_klyro)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.pairing_failed))
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setSound(null)
                .setTimeoutAfter(3_500L)
                .setAutoCancel(true),
        )
    }

    private fun notify(context: Context, id: Int, builder: NotificationCompat.Builder) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return
        NotificationManagerCompat.from(context).notify(id, builder.build())
    }

    private fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching { nm.deleteNotificationChannel(CHANNEL_STATUS_LEGACY) }
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PAIRING, context.getString(R.string.channel_pairing), NotificationManager.IMPORTANCE_HIGH),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, context.getString(R.string.channel_pairing_status), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
            },
        )
    }
}
