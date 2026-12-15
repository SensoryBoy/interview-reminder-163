package com.interview.reminder.worker

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.interview.reminder.calendar.SystemCalendarSyncer
import com.interview.reminder.data.ConfigStore
import com.interview.reminder.data.WorkerApiClient
import com.interview.reminder.model.InterviewEvent
import com.interview.reminder.notification.ReminderNotifier
import com.interview.reminder.widget.InterviewWidget
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * 后台周期同步任务：拉取 Worker 数据 -> 更新本地缓存 -> 刷新桌面小组件 -> 同步系统日历
 */
class SyncEventsWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ok = syncOnce(applicationContext)
        return if (ok) Result.success() else Result.retry()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "interview_periodic_sync"

        /**
         * 注册 15 分钟周期同步任务（Android WorkManager 允许的最短间隔）
         */
        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncEventsWorker>(15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        /**
         * 执行一次完整同步流程，可供前台、后台与小组件刷新按钮复用
         */
        suspend fun syncOnce(context: Context): Boolean {
            val store = ConfigStore(context)
            val baseUrl = store.workerBaseUrl
            val token = store.apiToken
            if (baseUrl.isBlank() || token.isBlank()) {
                store.lastSyncMessage = "请先配置 Worker 地址与 Token"
                InterviewWidget().updateAll(context)
                return false
            }

            val result = WorkerApiClient.fetchEventsJson(baseUrl, token)
            return result.fold(
                onSuccess = { json ->
                    store.cachedEventsJson = json
                    val events = InterviewEvent.listFromJson(json)
                    if (store.autoSyncCalendar) {
                        SystemCalendarSyncer.syncAll(context, store, events)
                    }
                    ReminderNotifier.notifyImminentEvents(context, store, events)
                    val timeStr = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                    store.lastSyncMessage = "已同步 ${events.size} 条 ($timeStr)"
                    InterviewWidget().updateAll(context)
                    true
                },
                onFailure = { err ->
                    store.lastSyncMessage = "同步失败: ${err.message}"
                    InterviewWidget().updateAll(context)
                    false
                }
            )
        }
    }
}
