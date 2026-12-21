package com.cloudscrape.app.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import com.cloudscrape.app.R

internal val TaskKind.title get() = when (this) {
    TaskKind.SCAN -> R.string.task_scan
    TaskKind.APPLY -> R.string.task_apply
    TaskKind.RESTORE -> R.string.task_restore
}

// Android 13+ keeps the required foreground-service record in its active-apps
// panel when the app has no notification permission. Older OS versions use
// ordinary scheduled work so that no status-bar notification is required.
internal fun quietForeground(context: Context, kind: TaskKind): ForegroundInfo? {
    if (Build.VERSION.SDK_INT < 33) return null
    val manager = context.getSystemService(NotificationManager::class.java)
    if (manager.areNotificationsEnabled()) return null
    val channel = "library_background"
    manager.createNotificationChannel(NotificationChannel(channel,
        context.getString(R.string.task_channel), NotificationManager.IMPORTANCE_LOW).apply {
        setShowBadge(false)
        setSound(null, null)
        enableVibration(false)
    })
    val record = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_task).setContentTitle(context.getString(kind.title))
        .setSilent(true).setOngoing(true).setShowWhen(false).build()
    return ForegroundInfo(16001, record, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
}
