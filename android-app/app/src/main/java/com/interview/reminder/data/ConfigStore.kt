package com.interview.reminder.data

import android.content.Context
import com.interview.reminder.model.InterviewEvent

/**
 * 本地持久化配置与缓存（供主界面、后台 Worker 与 Glance 桌面小组件共享读写）
 */
class ConfigStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var workerBaseUrl: String
        get() = prefs.getString(KEY_BASE_URL, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_BASE_URL, value.trim().trimEnd('/')).apply()

    var apiToken: String
        get() = prefs.getString(KEY_API_TOKEN, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_API_TOKEN, value.trim()).apply()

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

    companion object {
        private const val PREFS_NAME = "interview_reminder_prefs"
        private const val KEY_BASE_URL = "worker_base_url"
        private const val KEY_API_TOKEN = "api_token"
        private const val KEY_AUTO_SYNC_CALENDAR = "auto_sync_calendar"
        private const val KEY_CACHED_EVENTS = "cached_events_json"
        private const val KEY_LAST_SYNC_MSG = "last_sync_msg"
    }
}
