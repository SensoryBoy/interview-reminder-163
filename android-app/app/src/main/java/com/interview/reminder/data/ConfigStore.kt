package com.interview.reminder.data

import android.content.Context
import com.interview.reminder.model.InterviewEvent

/**
 * 本地持久化配置与缓存（供主界面、后台 Worker 与 Glance 桌面小组件共享读写）
 */
class ConfigStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    // 独立存储原邮件 HTML 正文，避免桌面小组件读取主配置时体积过大
    private val mailBodyPrefs = context.getSharedPreferences(MAIL_BODY_PREFS_NAME, Context.MODE_PRIVATE)

    var mail163User: String
        get() = prefs.getString(KEY_163_USER, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_163_USER, value.trim()).apply()

    var mail163AuthCode: String
        get() = prefs.getString(KEY_163_AUTH_CODE, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_163_AUTH_CODE, value.trim()).apply()

    var workerBaseUrl: String
        get() = prefs.getString(KEY_BASE_URL, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_BASE_URL, value.trim().trimEnd('/')).apply()

    var apiToken: String
        get() = prefs.getString(KEY_API_TOKEN, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_API_TOKEN, value.trim()).apply()

    var giteeRepo: String
        get() = prefs.getString(KEY_GITEE_REPO, DEFAULT_GITEE_REPO)
            ?.trim()
            ?.ifBlank { DEFAULT_GITEE_REPO }
            ?: DEFAULT_GITEE_REPO
        set(value) = prefs.edit().putString(KEY_GITEE_REPO, value.trim().ifBlank { DEFAULT_GITEE_REPO }).apply()

    var giteeToken: String
        get() = prefs.getString(KEY_GITEE_TOKEN, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_GITEE_TOKEN, value.trim()).apply()

    var autoSyncCalendar: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SYNC_CALENDAR, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SYNC_CALENDAR, value).apply()

    var cachedEventsJson: String
        get() = prefs.getString(KEY_CACHED_EVENTS, "[]").orEmpty()
        set(value) = prefs.edit().putString(KEY_CACHED_EVENTS, value).apply()

    var lastSyncMessage: String
        get() = prefs.getString(KEY_LAST_SYNC_MSG, "尚未同步").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_SYNC_MSG, value).apply()

    fun getCachedEvents(): List<InterviewEvent> = InterviewEvent.listFromJson(cachedEventsJson)

    fun saveEvents(events: List<InterviewEvent>) {
        cachedEventsJson = InterviewEvent.listToJson(events)
    }

    /**
     * 合并新拉取的事件并保留本地已完成状态（若时间/入口发生实质变更则重新唤醒）
     */
    fun mergeAndSaveEvents(incoming: List<InterviewEvent>): List<InterviewEvent> {
        val existingMap = getCachedEvents().associateBy { it.id }.toMutableMap()
        for (ev in incoming) {
            val prev = existingMap[ev.id]
            if (prev == null) {
                existingMap[ev.id] = ev
            } else {
                val unchanged = prev.startTime == ev.startTime &&
                    prev.deadline == ev.deadline &&
                    prev.locationOrUrl == ev.locationOrUrl &&
                    prev.accessCode == ev.accessCode
                existingMap[ev.id] = if (unchanged) {
                    ev.copy(status = prev.status, updatedAt = prev.updatedAt)
                } else {
                    ev.copy(status = "pending")
                }
            }
        }
        val merged = existingMap.values.sortedBy {
            it.targetInstant()?.toEpochMilli() ?: Long.MAX_VALUE
        }
        saveEvents(merged)
        return merged
    }

    fun toggleEventStatus(eventId: String): List<InterviewEvent> {
        val updated = getCachedEvents().map { ev ->
            if (ev.id == eventId) {
                ev.copy(status = if (ev.status == "done") "pending" else "done")
            } else {
                ev
            }
        }
        saveEvents(updated)
        return updated
    }

    fun getCalendarEventId(eventId: String): Long {
        return prefs.getLong("cal_id_$eventId", -1L)
    }

    fun saveCalendarEventId(eventId: String, calendarEventId: Long) {
        prefs.edit().putLong("cal_id_$eventId", calendarEventId).apply()
    }

    fun removeCalendarEventId(eventId: String) {
        prefs.edit().remove("cal_id_$eventId").apply()
    }

    fun isNotified(notifyKey: String): Boolean {
        return prefs.getBoolean("notified_$notifyKey", false)
    }

    fun markNotified(notifyKey: String) {
        prefs.edit().putBoolean("notified_$notifyKey", true).apply()
    }

    fun saveMailHtml(eventId: String, html: String) {
        if (eventId.isBlank() || html.isBlank()) return
        mailBodyPrefs.edit().putString("html_$eventId", html.take(40_000)).apply()
    }

    fun getMailHtml(eventId: String): String {
        return mailBodyPrefs.getString("html_$eventId", "").orEmpty()
    }

    companion object {
        private const val PREFS_NAME = "interview_reminder_prefs"
        private const val MAIL_BODY_PREFS_NAME = "interview_mail_bodies_prefs"
        private const val KEY_163_USER = "mail_163_user"
        private const val KEY_163_AUTH_CODE = "mail_163_auth_code"
        private const val KEY_BASE_URL = "worker_base_url"
        private const val KEY_API_TOKEN = "api_token"
        private const val KEY_GITEE_REPO = "gitee_repo"
        private const val KEY_GITEE_TOKEN = "gitee_token"
        private const val DEFAULT_GITEE_REPO = "pbshine/interview-reminder-163"
        private const val KEY_AUTO_SYNC_CALENDAR = "auto_sync_calendar"
        private const val KEY_CACHED_EVENTS = "cached_events_json"
        private const val KEY_LAST_SYNC_MSG = "last_sync_msg"
    }
}
