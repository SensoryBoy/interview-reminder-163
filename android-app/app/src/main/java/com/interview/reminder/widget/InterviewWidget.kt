package com.interview.reminder.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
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
import com.interview.reminder.calendar.SystemCalendarSyncer
import com.interview.reminder.data.ConfigStore
import com.interview.reminder.model.InterviewEvent
import com.interview.reminder.ui.MainActivity
import com.interview.reminder.worker.SyncEventsWorker
import java.time.Instant

private val KEY_EVENT_ID = ActionParameters.Key<String>("event_id")
private val KEY_OPEN_EVENT_ID = ActionParameters.Key<String>("open_event_id")

/**
 * 荣耀 MagicOS / 小米 HyperOS 可自由上下滑动的桌面小组件（基于 Glance LazyColumn）
 */
class InterviewWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = ConfigStore(context)
        val allEvents = store.getCachedEvents()
        val now = Instant.now()
        // 展示全部未完成待办（不再截断前 3 条，支持手指在桌面小组件内上下自由滑动浏览）
        val pending = allEvents.filter { ev ->
            ev.status != "done" && (ev.targetInstant()?.isAfter(now.minusSeconds(7200)) ?: true)
        }
        val conflictIds = InterviewEvent.detectConflictIds(pending)
        val syncHint = store.lastSyncMessage

        provideContent {
            WidgetSurface(
                pendingEvents = pending,
                conflictIds = conflictIds,
                lastSyncMessage = syncHint
            )
        }
    }
}

@Composable
private fun WidgetSurface(
    pendingEvents: List<InterviewEvent>,
    conflictIds: Set<String>,
    lastSyncMessage: String
) {
    val surfaceBg = ColorProvider(Color(0xFFFFFFFF))
    val headerBg = ColorProvider(Color(0xFFF1F5F9))
    val inkPrimary = ColorProvider(Color(0xFF0F172A))
    val inkSecondary = ColorProvider(Color(0xFF334155))
    val inkMuted = ColorProvider(Color(0xFF475569))
    val brandBlue = ColorProvider(Color(0xFF1D4ED8))
    val brandBlueBg = ColorProvider(Color(0xFFDBEAFE))
    val alertRed = ColorProvider(Color(0xFFB91C1C))
    val alertRedBg = ColorProvider(Color(0xFFFEE2E2))

    // 外层容器不绑定全局点击，确保荣耀/小米桌面上下滑动手势顺畅不冲突
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(surfaceBg)
            .cornerRadius(16.dp)
    ) {
        // 顶部固定工具栏：左侧点标题打开 App，右侧点刷新拉取 163 邮箱
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(headerBg)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(actionStartActivity<MainActivity>()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "面试笔试日程",
                    style = TextStyle(
                        color = inkPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(modifier = GlanceModifier.width(6.dp))
                Box(
                    modifier = GlanceModifier
                        .background(if (pendingEvents.isEmpty()) ColorProvider(Color(0xFFE2E8F0)) else brandBlueBg)
                        .cornerRadius(99.dp)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${pendingEvents.size} 待办",
                        style = TextStyle(
                            color = if (pendingEvents.isEmpty()) inkSecondary else brandBlue,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                if (conflictIds.isNotEmpty()) {
                    Spacer(modifier = GlanceModifier.width(5.dp))
                    Box(
                        modifier = GlanceModifier
                            .background(alertRedBg)
                            .cornerRadius(99.dp)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "时间冲突",
                            style = TextStyle(
                                color = alertRed,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }
            }

            Box(
                modifier = GlanceModifier
                    .background(brandBlueBg)
                    .cornerRadius(8.dp)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .clickable(actionRunCallback<RefreshWidgetAction>())
            ) {
                Text(
                    text = if (lastSyncMessage == "同步中...") "同步中" else "刷新",
                    style = TextStyle(
                        color = brandBlue,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }

        // 主体区域：空状态 或 原生可上下自由滚动的 LazyColumn 列表
        if (pendingEvents.isEmpty()) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight()
                    .padding(14.dp)
                    .clickable(actionStartActivity<MainActivity>()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "近期暂无待办面试或笔试",
                    style = TextStyle(
                        color = inkPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
                Spacer(modifier = GlanceModifier.height(4.dp))
                Text(
                    text = "$lastSyncMessage · 点此查看或配置邮箱",
                    style = TextStyle(color = inkMuted, fontSize = 11.sp)
                )
            }
        } else {
            LazyColumn(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                items(
                    items = pendingEvents,
                    itemId = { it.id.hashCode().toLong() }
                ) { ev ->
                    // Glance LazyColumn 要求每个条目仅有单一根节点，用外层 Box 承载垂直间距
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                    ) {
                        WidgetEventRow(
                            ev = ev,
                            isFirst = pendingEvents.firstOrNull()?.id == ev.id,
                            isConflict = conflictIds.contains(ev.id)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetEventRow(
    ev: InterviewEvent,
    isFirst: Boolean,
    isConflict: Boolean
) {
    val inkPrimary = ColorProvider(Color(0xFF0F172A))
    val inkSecondary = ColorProvider(Color(0xFF334155))
    val rowBg = when {
        isConflict -> ColorProvider(Color(0xFFFEF2F2))
        isFirst -> ColorProvider(Color(0xFFF8FAFC))
        else -> ColorProvider(Color(0xFFF8FAFC))
    }

    val (typeBg, typeFg) = when (ev.eventType) {
        "面试" -> ColorProvider(Color(0xFFDBEAFE)) to ColorProvider(Color(0xFF1E40AF))
        "笔试" -> ColorProvider(Color(0xFFEDE9FE)) to ColorProvider(Color(0xFF5B21B6))
        "测评" -> ColorProvider(Color(0xFFFFEDD5)) to ColorProvider(Color(0xFF9A3412))
        else -> ColorProvider(Color(0xFFDCFCE7)) to ColorProvider(Color(0xFF166534))
    }

    val urgent = isConflict || ev.isUrgent() || ev.eventType == "测评"
    val countdownFg = if (urgent) ColorProvider(Color(0xFFB91C1C)) else ColorProvider(Color(0xFF1D4ED8))
    val countdownBg = if (urgent) ColorProvider(Color(0xFFFEE2E2)) else ColorProvider(Color(0xFFEFF6FF))

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(rowBg)
            .cornerRadius(12.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧主体信息：点击直接打开 App 并定位展示该封 163 原邮件详情
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(
                    actionStartActivity<MainActivity>(
                        actionParametersOf(KEY_OPEN_EVENT_ID to ev.id)
                    )
                )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = GlanceModifier
                        .background(typeBg)
                        .cornerRadius(5.dp)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = ev.eventType,
                        style = TextStyle(
                            color = typeFg,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Spacer(modifier = GlanceModifier.width(6.dp))
                Text(
                    text = ev.company,
                    style = TextStyle(
                        color = inkPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )
            }

            Spacer(modifier = GlanceModifier.height(3.dp))

            val metaLine = buildString {
                append(ev.round)
                append(" · ")
                append(ev.formattedTime())
                if (ev.accessCode.isNotBlank()) {
                    append(" · #")
                    append(ev.accessCode)
                }
            }
            Text(
                text = metaLine,
                style = TextStyle(color = inkSecondary, fontSize = 11.sp),
                maxLines = 1
            )
        }

        Spacer(modifier = GlanceModifier.width(6.dp))

        // 右侧倒计时胶囊
        Box(
            modifier = GlanceModifier
                .background(countdownBg)
                .cornerRadius(6.dp)
                .padding(horizontal = 6.dp, vertical = 3.dp)
                .clickable(
                    actionStartActivity<MainActivity>(
                        actionParametersOf(KEY_OPEN_EVENT_ID to ev.id)
                    )
                )
        ) {
            Text(
                text = if (isConflict) "冲突" else ev.countdownText(),
                style = TextStyle(
                    color = countdownFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
        }

        Spacer(modifier = GlanceModifier.width(5.dp))

        // 桌面一键打卡“完成”按钮，无需进 App 即可划掉已参加场次
        Box(
            modifier = GlanceModifier
                .background(ColorProvider(Color(0xFFE2E8F0)))
                .cornerRadius(6.dp)
                .padding(horizontal = 7.dp, vertical = 3.dp)
                .clickable(
                    actionRunCallback<MarkDoneWidgetAction>(
                        actionParametersOf(KEY_EVENT_ID to ev.id)
                    )
                )
        ) {
            Text(
                text = "✓",
                style = TextStyle(
                    color = inkPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            )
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
        val store = ConfigStore(context)
        store.lastSyncMessage = "同步中..."
        InterviewWidget().updateAll(context)
        SyncEventsWorker.syncOnce(context)
    }
}

/**
 * 桌面小组件单条日程一键标记“已完成”回调
 */
class MarkDoneWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val eventId = parameters[KEY_EVENT_ID] ?: return
        val store = ConfigStore(context)
        val updated = store.toggleEventStatus(eventId)
        if (store.autoSyncCalendar) {
            SystemCalendarSyncer.syncAll(context, store, updated)
        }
        InterviewWidget().updateAll(context)
    }
}

/**
 * 桌面小组件系统广播接收器
 */
class InterviewWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = InterviewWidget()
}
