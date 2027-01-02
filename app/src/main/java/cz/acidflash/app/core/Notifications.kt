package cz.acidflash.app.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

object Notifications {
    private const val CHANNEL = "operations"

    fun ensureChannel(context: Context) {
        // NotificationChannel existuje až od Androidu 8 (API 26).
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Operace z PC", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Průběh flashování, záloh a instalací z desktopu" }
            )
        }
    }

    fun operation(context: Context, title: String, text: String, progress: Int? = null) {
        ensureChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(progress != null && progress < 100)
        if (progress != null) builder.setProgress(100, progress, false)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(1001, builder.build())
    }
}
