package com.interview.reminder.mail

import com.interview.reminder.model.InterviewEvent
import com.sun.mail.imap.IMAPStore
import java.util.Properties
import javax.mail.Address
import javax.mail.FetchProfile
import javax.mail.Folder
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeUtility

/**
 * 单封命中求职邮件的解析结果（含结构化事件与原始 HTML 正文）
 */
data class FetchedMailItem(
    val event: InterviewEvent,
    val htmlBody: String
)

/**
 * 163 邮箱直连 IMAP 客户端（国内 5G/Wi-Fi 免翻墙直连 imap.163.com:993）
 */
object Imap163Client {

    private val FOLDER_HINTS = listOf("INBOX", "Junk", "垃圾邮件", "订阅邮件", "广告邮件")

    /**
     * 连接 163 邮箱并扫描收件箱、垃圾箱与订阅箱中的最新求职邮件
     */
    fun fetchRecruitEvents(
        emailUser: String,
        authCode: String,
        perFolderLimit: Int = 25
    ): Result<List<FetchedMailItem>> = runCatching {
        val props = Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", "imap.163.com")
            put("mail.imaps.port", "993")
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.connectiontimeout", "10000")
            put("mail.imaps.timeout", "15000")
        }

        val session = Session.getInstance(props)
        val store = session.getStore("imaps") as IMAPStore
        val foundItems = linkedMapOf<String, FetchedMailItem>()

        try {
            store.connect("imap.163.com", emailUser.trim(), authCode.trim())
            // 必须发送 RFC 2971 ID 指令，否则网易服务器会拦截并报 Unsafe Login
            store.id(
                mapOf(
                    "name" to "InterviewReminder",
                    "version" to "1.1.0",
                    "vendor" to "personal"
                )
            )

            val folders = store.defaultFolder.list("*").filter { folder ->
                FOLDER_HINTS.any { hint -> folder.fullName.contains(hint, ignoreCase = true) }
            }

            val targets = folders.ifEmpty { listOf(store.getFolder("INBOX")) }
            for (folder in targets) {
                runCatching {
                    folder.open(Folder.READ_ONLY)
                    val total = folder.messageCount
                    if (total > 0) {
                        val start = maxOf(1, total - perFolderLimit + 1)
                        val messages = folder.getMessages(start, total)
                        val profile = FetchProfile().apply {
                            add(FetchProfile.Item.ENVELOPE)
                        }
                        folder.fetch(messages, profile)

                        for (msg in messages.reversed()) {
                            val subject = decodeHeader(msg.subject)
                            val sender = formatAddresses(msg.from)
                            if (!RecruitEventExtractor.mayBeRecruitHeader(subject, sender)) {
                                continue
                            }
                            val (plainText, rawHtml) = extractBodies(msg)
                            val event = RecruitEventExtractor.extract(
                                subject = subject,
                                sender = sender,
                                sentDate = msg.sentDate,
                                bodyText = plainText
                            )
                            if (event != null) {
                                val displayHtml = rawHtml.ifBlank { plainTextToHtml(plainText) }
                                foundItems[event.id] = FetchedMailItem(
                                    event = event,
                                    htmlBody = sanitizeHtml(displayHtml)
                                )
                            }
                        }
                    }
                }
                runCatching {
                    if (folder.isOpen) folder.close(false)
                }
            }
        } finally {
            runCatching { store.close() }
        }

        foundItems.values.sortedBy {
            it.event.targetInstant()?.toEpochMilli() ?: Long.MAX_VALUE
        }
    }

    private fun decodeHeader(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return runCatching { MimeUtility.decodeText(raw) }.getOrDefault(raw)
    }

    private fun formatAddresses(addresses: Array<Address>?): String {
        if (addresses.isNullOrEmpty()) return ""
        return addresses.joinToString(", ") { addr ->
            if (addr is InternetAddress) {
                val personal = addr.personal?.let { decodeHeader(it) }.orEmpty()
                if (personal.isNotBlank()) "$personal <${addr.address}>" else addr.address.orEmpty()
            } else {
                addr.toString()
            }
        }
    }

    /**
     * 同时提取邮件纯文本（用于正则抽取）与原始 HTML（用于原样展示 163 邮件内容）
     */
    private fun extractBodies(part: Part): Pair<String, String> {
        val plainBuilder = StringBuilder()
        val htmlBuilder = StringBuilder()

        fun walk(current: Part) {
            runCatching {
                if (Part.ATTACHMENT.equals(current.disposition, ignoreCase = true)) return
                when {
                    current.isMimeType("text/plain") -> {
                        plainBuilder.append((current.content as? String).orEmpty()).append("\n")
                    }
                    current.isMimeType("text/html") -> {
                        htmlBuilder.append((current.content as? String).orEmpty()).append("\n")
                    }
                    current.isMimeType("multipart/*") -> {
                        val mp = current.content as Multipart
                        for (i in 0 until mp.count) {
                            walk(mp.getBodyPart(i))
                        }
                    }
                }
            }
        }

        walk(part)
        val html = htmlBuilder.toString().trim()
        val plain = plainBuilder.toString().trim().ifBlank { stripHtml(html) }
        return plain to html
    }

    private fun stripHtml(html: String): String {
        if (html.isBlank()) return ""
        return html
            .replace(Regex("<(style|script)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * 清理脚本标签，确保本地 WebView 安全渲染原邮件排版
     */
    private fun sanitizeHtml(html: String): String {
        return html.replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
    }

    /**
     * 纯文本邮件转 HTML，并将 URL 自动转为可点击超链接
     */
    private fun plainTextToHtml(text: String): String {
        val escaped = text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\n", "<br/>")
        val linked = escaped.replace(
            Regex("(https?://[^\\s<\"')]+)")
        ) { match ->
            val url = match.value
            "<a href=\"$url\">$url</a>"
        }
        return "<div>$linked</div>"
    }
}
