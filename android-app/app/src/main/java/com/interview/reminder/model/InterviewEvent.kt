package com.interview.reminder.model

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 求职关键事件数据模型
 */
data class InterviewEvent(
    val id: String,
    val company: String,
    val position: String,
    val eventType: String,
    val round: String,
    val startTime: String?,
    val endTime: String?,
    val deadline: String?,
    val locationOrUrl: String,
    val accessCode: String,
    val summary: String,
    val status: String,
    val updatedAt: String,
    val mailSubject: String = "",
    val mailSender: String = ""
) {
    /**
     * 获取核心目标时间戳（毫秒）：面试/笔试优先取 startTime，测评取 deadline
     */
    fun targetInstant(): Instant? {
        val raw = startTime ?: deadline ?: return null
        return runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()
    }

    /**
     * 获取结束时间戳（毫秒），默认在开始时间后推 1 小时
     */
    fun endInstant(): Instant? {
        val start = targetInstant() ?: return null
        if (endTime != null) {
            return runCatching { OffsetDateTime.parse(endTime).toInstant() }.getOrNull()
                ?: start.plusSeconds(3600)
        }
        return if (startTime != null) start.plusSeconds(3600) else start
    }

    /**
     * 格式化为人类可读的北京时间字符串
     */
    fun formattedTime(): String {
        val instant = targetInstant() ?: return "时间待定"
        val shanghai = ZoneId.of("Asia/Shanghai")
        val formatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        val prefix = if (startTime == null && deadline != null) "截止 " else ""
        return prefix + instant.atZone(shanghai).format(formatter)
    }

    /**
     * 计算距离当前时间的倒计时文案
     */
    fun countdownText(now: Instant = Instant.now()): String {
        val target = targetInstant() ?: return "待定"
        val minutes = Duration.between(now, target).toMinutes()
        return when {
            minutes < -60 -> "已结束"
            minutes < 0 -> "进行中"
            minutes < 60 -> "${minutes}分钟后"
            minutes < 24 * 60 -> {
                val hours = minutes / 60
                val remMin = minutes % 60
                if (remMin > 0) "${hours}小时${remMin}分" else "${hours}小时"
            }
            else -> {
                val days = minutes / (24 * 60)
                val remHours = (minutes % (24 * 60)) / 60
                if (remHours > 0) "${days}天${remHours}小时" else "${days}天"
            }
        }
    }

    /**
     * 是否属于紧急事件（剩余不足 6 小时）
     */
    fun isUrgent(now: Instant = Instant.now()): Boolean {
        val target = targetInstant() ?: return false
        val minutes = Duration.between(now, target).toMinutes()
        return minutes in 0..360
    }

    companion object {
        /**
         * 将事件列表序列化为 JSON 数组文本
         */
        fun listToJson(events: List<InterviewEvent>): String {
            val array = JSONArray()
            for (ev in events) {
                val obj = JSONObject().apply {
                    put("id", ev.id)
                    put("company", ev.company)
                    put("position", ev.position)
                    put("event_type", ev.eventType)
                    put("round", ev.round)
                    put("start_time", ev.startTime ?: JSONObject.NULL)
                    put("end_time", ev.endTime ?: JSONObject.NULL)
                    put("deadline", ev.deadline ?: JSONObject.NULL)
                    put("location_or_url", ev.locationOrUrl)
                    put("access_code", ev.accessCode)
                    put("summary", ev.summary)
                    put("status", ev.status)
                    put("updated_at", ev.updatedAt)
                    put("mail_subject", ev.mailSubject)
                    put("mail_sender", ev.mailSender)
                }
                array.put(obj)
            }
            return array.toString()
        }

        /**
         * 从 JSON 数组文本反序列化事件列表
         */
        fun listFromJson(jsonText: String): List<InterviewEvent> {
            if (jsonText.isBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(jsonText)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        add(fromJsonObject(obj))
                    }
                }
            }.getOrDefault(emptyList())
        }

        private fun fromJsonObject(obj: JSONObject): InterviewEvent {
            return InterviewEvent(
                id = obj.optString("id"),
                company = obj.optString("company", "未知公司"),
                position = obj.optString("position", "待定"),
                eventType = obj.optString("event_type", "面试"),
                round = obj.optString("round", "通知"),
                startTime = obj.optString("start_time").takeIf { it.isNotBlank() && it != "null" },
                endTime = obj.optString("end_time").takeIf { it.isNotBlank() && it != "null" },
                deadline = obj.optString("deadline").takeIf { it.isNotBlank() && it != "null" },
                locationOrUrl = obj.optString("location_or_url", ""),
                accessCode = obj.optString("access_code", ""),
                summary = obj.optString("summary", ""),
                status = obj.optString("status", "pending"),
                updatedAt = obj.optString("updated_at", ""),
                mailSubject = obj.optString("mail_subject", obj.optString("summary", "")),
                mailSender = obj.optString("mail_sender", "")
            )
        }

        /**
         * 检测待办列表中是否存在时间重叠的冲突事件 ID 集合
         */
        fun detectConflictIds(events: List<InterviewEvent>): Set<String> {
            val active = events.filter { it.status != "done" && it.startTime != null }
            val conflictIds = mutableSetOf<String>()
            for (i in active.indices) {
                val aStart = active[i].targetInstant() ?: continue
                val aEnd = active[i].endInstant() ?: continue
                for (j in i + 1 until active.size) {
                    val bStart = active[j].targetInstant() ?: continue
                    val bEnd = active[j].endInstant() ?: continue
                    // 两段时间存在交集即判定为冲突
                    if (aStart.isBefore(bEnd) && bStart.isBefore(aEnd)) {
                        conflictIds.add(active[i].id)
                        conflictIds.add(active[j].id)
                    }
                }
            }
            return conflictIds
        }
    }
}
