package com.interview.reminder.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.interview.reminder.data.ConfigStore
import com.interview.reminder.model.InterviewEvent
import com.interview.reminder.ui.MainActivity
import java.time.Duration
import java.time.Instant

/**
 * 本地高优先级通知管理（针对临近面试/笔试/测评 DDL 发送强横幅提醒）
 */
object ReminderNotifier {

    private const val CHANNEL_ID = "interview_urgent_channel"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "面试笔试强提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "用于临近面试、笔试和测评截止时间的强提醒"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }
    }

    /**
     * 检查待办事件是否进入临近提醒窗口（2小时内或30分钟内）并发送通知
     */
    fun notifyImminentEvents(context: Context, store: ConfigStore, events: List<InterviewEvent>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannel(context)
        val now = Instant.now()

        for (ev in events) {
            if (ev.status == "done") continue
            val target = ev.targetInstant() ?: continue
            val minutes = Duration.between(now, target).toMinutes()

            val windowKey = when {
                minutes in 0..35 -> "30m_${ev.id}_${ev.updatedAt}"
                minutes in 36..130 -> "2h_${ev.id}_${ev.updatedAt}"
                else -> null
            } ?: continue

            if (store.isNotified(windowKey)) continue

            val title = "⏰ ${ev.company} · ${ev.eventType}即将开始"
            val text = "${ev.round} | ${ev.formattedTime()} (${ev.countdownText(now)})"
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                ev.id.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(context).notify(ev.id.hashCode(), notification)
            store.markNotified(windowKey)
        }
    }
}
