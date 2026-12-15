package com.interview.reminder.mail

import com.interview.reminder.model.InterviewEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

/**
 * 本地求职邮件规则+正则抽取器（零外部 API Key 依赖，离线运行）
 */
object RecruitEventExtractor {

    private val SUBJECT_HINTS = listOf(
        "面试", "笔试", "测评", "性格测试", "心理测试", "邀约", "Offer", "offer",
        "录用", "在线测试", "牛客", "赛码", "北森", "Moka", "腾讯会议", "招聘", "校招", "实习", "通知"
    )

    private val CORE_KEYWORDS = listOf(
        "面试", "笔试", "测评", "性格测试", "心理测试", "邀约", "Offer", "offer",
        "录用", "在线测试", "牛客", "赛码", "腾讯会议", "机试"
    )

    private val SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai")

    /**
     * 快速预筛主题或发件人，避免下载明显无关邮件的正文
     */
    fun mayBeRecruitHeader(subject: String, sender: String): Boolean {
        val text = "$subject $sender"
        return SUBJECT_HINTS.any { text.contains(it, ignoreCase = true) }
    }

    /**
     * 从邮件主题、发件人、发送时间与正文中抽取求职关键事件
     */
    fun extract(
        subject: String,
        sender: String,
        sentDate: Date?,
        bodyText: String
    ): InterviewEvent? {
        val fullText = "$subject\n$bodyText"
        val snippet = "$subject ${bodyText.take(1200)}"
        if (CORE_KEYWORDS.none { snippet.contains(it, ignoreCase = true) }) {
            return null
        }

        // 1. 事件类型
        val eventType = when {
            Regex("Offer|录用通知|录用意向", RegexOption.IGNORE_CASE).containsMatchIn(fullText) -> "Offer"
            Regex("测评|性格测试|心理测试|胜任力").containsMatchIn(fullText) -> "测评"
            Regex("笔试|机试|在线考试|在线测试").containsMatchIn(fullText) -> "笔试"
            else -> "面试"
        }

        // 2. 公司名称
        val company = extractCompany(subject, sender)

        // 3. 轮次
        val roundRegex = Regex("(一面|二面|三面|四面|终面|HR面|技术面|主管面|统一笔试|在线笔试|在线测评)")
        val round = roundRegex.find(fullText)?.value ?: "${eventType}通知"

        // 4. 绝对时间或相对截止时间（东八区 +08:00）
        val baseInstant = sentDate?.toInstant() ?: Instant.now()
        val baseZoned = baseInstant.atZone(SHANGHAI_ZONE)
        var startTime: String? = null
        var endTime: String? = null
        var deadline: String? = null

        val fullDateRegex = Regex(
            "(20\\d{2})[-年/.](\\d{1,2})[-月/.](\\d{1,2})[日号]?\\s*(?:周[一二三四五六日天]\\s*)?(上午|下午|晚上)?\\s*(\\d{1,2})[:：点时](\\d{1,2})?"
        )
        val shortDateRegex = Regex(
            "(\\d{1,2})月(\\d{1,2})[日号]?\\s*(?:周[一二三四五六日天]\\s*)?(上午|下午|晚上)?\\s*(\\d{1,2})[:：点时](\\d{1,2})?"
        )

        val fullMatch = fullDateRegex.find(fullText)
        val shortMatch = if (fullMatch == null) shortDateRegex.find(fullText) else null

        if (fullMatch != null || shortMatch != null) {
            val year = fullMatch?.groupValues?.get(1)?.toIntOrNull() ?: baseZoned.year
            val month = (fullMatch?.groupValues?.get(2) ?: shortMatch!!.groupValues[1]).toInt()
            val day = (fullMatch?.groupValues?.get(3) ?: shortMatch!!.groupValues[2]).toInt()
            val meridiem = fullMatch?.groupValues?.get(4) ?: shortMatch!!.groupValues[3]
            var hour = (fullMatch?.groupValues?.get(5) ?: shortMatch!!.groupValues[4]).toInt()
            val minute = (fullMatch?.groupValues?.get(6) ?: shortMatch!!.groupValues[5]).toIntOrNull() ?: 0

            if ((meridiem == "下午" || meridiem == "晚上") && hour < 12) {
                hour += 12
            }

            runCatching {
                val startZoned = java.time.ZonedDateTime.of(year, month, day, hour, minute, 0, 0, SHANGHAI_ZONE)
                val isoFmt = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                if (eventType == "测评") {
                    deadline = startZoned.format(isoFmt)
                } else {
                    startTime = startZoned.format(isoFmt)
                    endTime = startZoned.plusHours(1).format(isoFmt)
                }
            }
        } else {
            val relHours = Regex("(\\d{1,3})\\s*(?:个)?小时内").find(fullText)?.groupValues?.get(1)?.toLongOrNull()
            val relDays = Regex("(\\d{1,2})\\s*[天日]内").find(fullText)?.groupValues?.get(1)?.toLongOrNull()
            val addSeconds = when {
                relHours != null -> relHours * 3600L
                relDays != null -> relDays * 86400L
                else -> 0L
            }
            if (addSeconds > 0L) {
                deadline = baseInstant.plusSeconds(addSeconds)
                    .atZone(SHANGHAI_ZONE)
                    .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            }
        }

        // 5. 提取会议号 / 口令 / 准考证号
        val codeRegex = Regex("(?:会议号|房间号|口令|密码|准考证号|验证码|考试码)[：:\\s#]*([A-Za-z0-9-]{4,24})")
        val accessCode = codeRegex.find(fullText)?.groupValues?.get(1).orEmpty()

        // 6. 提取会议或答题链接
        val urlRegex = Regex("https?://[^\\s<>\"')]+")
        val targetUrl = urlRegex.findAll(fullText)
            .map { it.value }
            .firstOrNull { url ->
                !Regex("\\.(png|jpg|jpeg|gif|svg|css|js)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(url) &&
                    !url.contains("unsubscribe", ignoreCase = true)
            }.orEmpty()

        val rawKey = "${company}_${eventType}_$round"
        val eventId = rawKey.replace(Regex("[^\\p{L}\\p{N}_-]"), "_")

        return InterviewEvent(
            id = eventId,
            company = company,
            position = "待确认",
            eventType = eventType,
            round = round,
            startTime = startTime,
            endTime = endTime,
            deadline = deadline,
            locationOrUrl = targetUrl,
            accessCode = accessCode,
            summary = subject.take(40),
            status = "pending",
            updatedAt = Instant.now().toString(),
            mailSubject = subject,
            mailSender = sender
        )
    }

    private fun extractCompany(subject: String, sender: String): String {
        val bracketMatch = Regex("[【\\[]([^【】\\[\\]]{2,20})[】\\]]").find(subject)
        if (bracketMatch != null && !Regex("面试|笔试|测评|通知|邀请|校招|社招").containsMatchIn(bracketMatch.groupValues[1])) {
            return bracketMatch.groupValues[1].trim()
        }
        val senderName = Regex("^([^<@]{2,20})").find(sender)?.groupValues?.get(1)
            ?.replace("\"", "")?.replace("'", "")?.trim()
        if (!senderName.isNullOrBlank()) {
            return senderName
        }
        val domain = Regex("@([a-zA-Z0-9-]+)\\.").find(sender)?.groupValues?.get(1)
        return domain ?: "未知公司"
    }
}
