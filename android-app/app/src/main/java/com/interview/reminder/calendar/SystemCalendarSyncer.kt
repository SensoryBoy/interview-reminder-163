package com.interview.reminder.calendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.interview.reminder.data.ConfigStore
import com.interview.reminder.model.InterviewEvent
import java.util.TimeZone

/**
 * 将求职事件同步写入荣耀/小米手机原生系统日历，借助系统日历闹钟防止杀后台漏提醒
 */
object SystemCalendarSyncer {

    /**
     * 检查是否具备日历读写权限
     */
    fun hasCalendarPermission(context: Context): Boolean {
        val read = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR)
        val write = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR)
        return read == PackageManager.PERMISSION_GRANTED && write == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 查询一个可用的本地主日历 ID
     */
    private fun findPrimaryCalendarId(context: Context): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
        )
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
            null
        )?.use { cursor ->
            var fallbackId: Long? = null
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val isPrimary = cursor.getInt(1) == 1
                if (isPrimary) return id
                if (fallbackId == null) fallbackId = id
            }
            return fallbackId
        }
        return null
    }

    /**
     * 批量同步事件至系统日历（自动处理新增、改期更新与已完成清理）
     */
    fun syncAll(context: Context, store: ConfigStore, events: List<InterviewEvent>): Int {
        if (!hasCalendarPermission(context)) return 0
        val calendarId = findPrimaryCalendarId(context) ?: return 0
        var changedCount = 0

        for (ev in events) {
            val existingCalId = store.getCalendarEventId(ev.id)

            // 已完成的事件从系统日历移除，避免无效闹钟打扰
            if (ev.status == "done") {
                if (existingCalId > 0) {
                    val deleteUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existingCalId)
                    context.contentResolver.delete(deleteUri, null, null)
                    store.removeCalendarEventId(ev.id)
                    changedCount++
                }
                continue
            }

            // 测评类仅有截止时间时，默认在截止前 2 小时创建提醒块
            var startMs = ev.targetInstant()?.toEpochMilli() ?: continue
            var endMs = ev.endInstant()?.toEpochMilli() ?: (startMs + 3600_000L)
            if (ev.startTime == null && ev.deadline != null) {
                endMs = startMs
                startMs = endMs - 2 * 3600_000L
            }

            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, "[${ev.eventType}] ${ev.company} · ${ev.round}")
                put(
                    CalendarContract.Events.DESCRIPTION,
                    buildString {
                        append("岗位: ${ev.position}\n")
                        if (ev.accessCode.isNotBlank()) append("会议号/口令: ${ev.accessCode}\n")
                        if (ev.locationOrUrl.isNotBlank()) append("入口: ${ev.locationOrUrl}\n")
                        if (ev.summary.isNotBlank()) append("备注: ${ev.summary}")
                    }
                )
                put(CalendarContract.Events.EVENT_LOCATION, ev.locationOrUrl)
                put(CalendarContract.Events.DTSTART, startMs)
                put(CalendarContract.Events.DTEND, endMs)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getTimeZone("Asia/Shanghai").id)
                put(CalendarContract.Events.HAS_ALARM, 1)
            }

            if (existingCalId > 0) {
                val updateUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existingCalId)
                val rows = context.contentResolver.update(updateUri, values, null, null)
                if (rows > 0) {
                    changedCount++
                    continue
                }
            }

            // 插入新日历日程并附加提前 1 天与提前 30 分钟双闹钟
            val insertedUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            val newCalEventId = insertedUri?.lastPathSegment?.toLongOrNull()
            if (newCalEventId != null) {
                store.saveCalendarEventId(ev.id, newCalEventId)
                insertReminder(context, newCalEventId, 24 * 60)
                insertReminder(context, newCalEventId, 30)
                changedCount++
            }
        }
        return changedCount
    }

    private fun insertReminder(context: Context, calendarEventId: Long, minutesBefore: Int) {
        val reminderValues = ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, calendarEventId)
            put(CalendarContract.Reminders.MINUTES, minutesBefore)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }
        context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)
    }
}
