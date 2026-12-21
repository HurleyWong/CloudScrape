package com.cloudscrape.app.work

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import com.cloudscrape.app.MainActivity
import com.cloudscrape.app.R
import com.cloudscrape.app.data.Progress
import java.util.UUID

class StopTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = runCatching { UUID.fromString(intent.getStringExtra("task")) }.getOrNull() ?: return
        TaskFiles(context,id).stop()
    }
}

internal fun canNotify(context: Context) =
    (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context,
        Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

internal val TaskKind.title get() = when (this) {
    TaskKind.SCAN -> R.string.task_scan
    TaskKind.APPLY -> R.string.task_apply
    TaskKind.RESTORE -> R.string.task_restore
}

internal class TaskNotifications(private val context: Context, private val id: UUID, private val kind: TaskKind) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val channel = "library_work"
    private val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private val open = PendingIntent.getActivity(context,id.hashCode(),Intent(context,MainActivity::class.java)
        .setAction(OPEN).putExtra("page", if (kind == TaskKind.SCAN) 1 else 2)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
    private val stop = PendingIntent.getBroadcast(context,id.hashCode(), Intent(context,StopTaskReceiver::class.java)
        .putExtra("task",id.toString()), flags)

    init {
        manager.createNotificationChannel(NotificationChannel(channel, context.getString(R.string.task_channel),
            NotificationManager.IMPORTANCE_LOW))
        manager.cancel(FINISHED)
    }

    private fun base() = NotificationCompat.Builder(context,channel).setSmallIcon(R.drawable.ic_task)
        .setContentIntent(open).setOnlyAlertOnce(true).setShowWhen(false)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

    fun foreground(p: Progress): ForegroundInfo {
        val message = if (p.total > 0) context.getString(R.string.task_progress,p.count,p.total)
            else context.getString(R.string.task_preparing)
        val notification = base().setContentTitle(context.getString(kind.title)).setContentText(message)
            .setProgress(p.total.coerceAtLeast(1),p.count,p.total <= 0).setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0,context.getString(R.string.label_cancel),stop).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(RUNNING,notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(RUNNING,notification)
    }

    fun completed(outcome: TaskResult, p: Progress) {
        if (!canNotify(context)) return
        val title = when {
            outcome.stopped -> R.string.task_cancelled
            outcome.error != null -> R.string.label_action_incomplete
            else -> R.string.task_complete
        }
        val body = context.getString(R.string.task_summary,p.ok,p.failed,p.skipped)
        try {
            manager.notify(FINISHED,base().setContentTitle(context.getString(title))
                .setContentText(body).setAutoCancel(true).build())
        } catch (_: SecurityException) { /* Notification permission may have changed. */ }
    }

    companion object {
        const val OPEN = "com.cloudscrape.app.OPEN_TASK"
        const val FINISHED = 16002
        private const val RUNNING = 16001
    }
}
