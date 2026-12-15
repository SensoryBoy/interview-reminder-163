package com.interview.reminder.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.interview.reminder.data.ConfigStore
import com.interview.reminder.model.InterviewEvent
import com.interview.reminder.ui.MainActivity
import com.interview.reminder.worker.SyncEventsWorker
import java.time.Instant

/**
 * 荣耀 MagicOS / 小米 HyperOS 桌面小组件（Jetpack Glance 实现）
 */
class InterviewWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = ConfigStore(context)
        val allEvents = store.getCachedEvents()
        val now = Instant.now()
        val pending = allEvents.filter { ev ->
            ev.status != "done" && (ev.targetInstant()?.isAfter(now.minusSeconds(3600)) ?: true)
        }
        val conflictIds = InterviewEvent.detectConflictIds(pending)
        val lastMsg = store.lastSyncMessage

        provideContent {
            WidgetContent(
                pendingEvents = pending.take(3),
                totalPending = pending.size,
                hasConflict = conflictIds.isNotEmpty(),
                conflictIds = conflictIds,
                lastSyncMessage = lastMsg
            )
        }
    }
}

@Composable
private fun WidgetContent(
    pendingEvents: List<InterviewEvent>,
    totalPending: Int,
    hasConflict: Boolean,
    conflictIds: Set<String>,
    lastSyncMessage: String
) {
    val bg = ColorProvider(Color(0xFFF8FAFC))
    val primary = ColorProvider(Color(0xFF0F172A))
    val muted = ColorProvider(Color(0xFF64748B))
    val accentBlue = ColorProvider(Color(0xFF2563EB))
    val urgentRed = ColorProvider(Color(0xFFDC2626))
    val cardBg = ColorProvider(Color(0xFFFFFFFF))

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(bg)
            .cornerRadius(18.dp)
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        // 顶部状态栏
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "面试提醒 · 待办 $totalPending",
                style = TextStyle(color = primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            )
            if (hasConflict) {
                Spacer(modifier = GlanceModifier.width(6.dp))
                Text(
                    text = "⚠️冲突",
                    style = TextStyle(color = urgentRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                )
            }
            Spacer(modifier = GlanceModifier.defaultWeight())
            Box(
                modifier = GlanceModifier
                    .background(ColorProvider(Color(0xFFEFF6FF)))
                    .cornerRadius(8.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clickable(actionRunCallback<RefreshWidgetAction>())
            ) {
                Text(
                    text = "刷新",
                    style = TextStyle(color = accentBlue, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        if (pendingEvents.isEmpty()) {
            Box(
                modifier = GlanceModifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无待办笔面试\n($lastSyncMessage)",
                    style = TextStyle(color = muted, fontSize = 12.sp)
                )
            }
        } else {
            for (ev in pendingEvents) {
                val isConflict = conflictIds.contains(ev.id)
                val badgeColor = when {
                    isConflict || ev.isUrgent() || ev.eventType == "测评" -> urgentRed
                    else -> accentBlue
                }
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .background(cardBg)
                        .cornerRadius(10.dp)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = "${ev.company} · ${ev.eventType}(${ev.round})",
                            style = TextStyle(color = primary, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1
                        )
                        Text(
                            text = ev.formattedTime(),
                            style = TextStyle(color = muted, fontSize = 11.sp),
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Text(
                        text = if (isConflict) "冲突!" else ev.countdownText(),
                        style = TextStyle(color = badgeColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    )
                }
                Spacer(modifier = GlanceModifier.height(4.dp))
            }
        }
    }
}

/**
 * 桌面小组件点击“刷新”回调
 */
class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        SyncEventsWorker.syncOnce(context)
    }
}

/**
 * 桌面小组件系统广播接收器
 */
class InterviewWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = InterviewWidget()
}
