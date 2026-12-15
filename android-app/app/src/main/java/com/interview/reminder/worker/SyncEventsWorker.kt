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
import com.interview.reminder.mail.Imap163Client
import com.interview.reminder.model.InterviewEvent
import com.interview.reminder.notification.ReminderNotifier
import com.interview.reminder.widget.InterviewWidget
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * 后台周期同步任务：优先使用 163 邮箱国内直连 IMAP，刷新桌面小组件并同步系统日历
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
            val user163 = store.mail163User
            val auth163 = store.mail163AuthCode

            // 1. 优先走 163 邮箱国内直连模式（免翻墙）
            if (user163.isNotBlank() && auth163.isNotBlank()) {
                val imapResult = Imap163Client.fetchRecruitEvents(user163, auth163)
                return imapResult.fold(
                    onSuccess = { fetchedItems ->
                        for (item in fetchedItems) {
                            store.saveMailHtml(item.event.id, item.htmlBody)
                        }
                        val merged = store.mergeAndSaveEvents(fetchedItems.map { it.event })
                        applySideEffects(context, store, merged, "163直连已同步 ${merged.size} 条")
                        true
                    },
                    onFailure = { err ->
                        store.lastSyncMessage = "163连接失败: ${err.message}"
                        InterviewWidget().updateAll(context)
                        false
                    }
                )
            }

            // 2. 兼容模式：若未填 163 凭据但配置了 Worker 地址，走 Worker 拉取
            val baseUrl = store.workerBaseUrl
            val token = store.apiToken
            if (baseUrl.isNotBlank() && token.isNotBlank()) {
                val result = WorkerApiClient.fetchEventsJson(baseUrl, token)
                return result.fold(
                    onSuccess = { json ->
                        store.cachedEventsJson = json
                        val events = InterviewEvent.listFromJson(json)
                        applySideEffects(context, store, events, "云端已同步 ${events.size} 条")
                        true
                    },
                    onFailure = { err ->
                        store.lastSyncMessage = "同步失败: ${err.message}"
                        InterviewWidget().updateAll(context)
                        false
                    }
                )
            }

            store.lastSyncMessage = "请先配置 163 邮箱与授权码"
            InterviewWidget().updateAll(context)
            return false
        }

        private suspend fun applySideEffects(
            context: Context,
            store: ConfigStore,
            events: List<InterviewEvent>,
            prefixMsg: String
        ) {
            if (store.autoSyncCalendar) {
                SystemCalendarSyncer.syncAll(context, store, events)
            }
            ReminderNotifier.notifyImminentEvents(context, store, events)
            val timeStr = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            store.lastSyncMessage = "$prefixMsg ($timeStr)"
            InterviewWidget().updateAll(context)
        }
    }
}
