package com.interview.reminder.mail

import com.interview.reminder.model.InterviewEvent
import com.sun.mail.imap.IMAPStore
import java.util.Properties
import javax.mail.Address
import javax.mail.FetchProfile
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeUtility

/**
 * 163 邮箱直连 IMAP 客户端（国内 5G/Wi-Fi 免翻墙直连 imap.163.com:993）
 */
object Imap163Client {

    private val FOLDER_HINTS = listOf("INBOX", "Junk", "垃圾邮件", "订阅邮件", "广告邮件")

    /**
     * 连接 163 邮箱并扫描收件箱、垃圾箱与订阅箱中的最新邮件
     */
    fun fetchRecruitEvents(
        emailUser: String,
        authCode: String,
        perFolderLimit: Int = 25
    ): Result<List<InterviewEvent>> = runCatching {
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
        val foundEvents = linkedMapOf<String, InterviewEvent>()

        try {
            store.connect("imap.163.com", emailUser.trim(), authCode.trim())
            // 关键：必须发送 RFC 2971 ID 指令，否则网易服务器会拦截并报 Unsafe Login
            store.id(
                mapOf(
                    "name" to "InterviewReminder",
                    "version" to "1.0.0",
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
                            val body = extractPlainText(msg)
                            val event = RecruitEventExtractor.extract(
                                subject = subject,
                                sender = sender,
                                sentDate = msg.sentDate,
                                bodyText = body
                            )
                            if (event != null) {
                                foundEvents[event.id] = event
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

        foundEvents.values.sortedBy {
            it.targetInstant()?.toEpochMilli() ?: Long.MAX_VALUE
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

    private fun extractPlainText(part: Part): String {
        return runCatching {
            when {
                part.isMimeType("text/plain") -> (part.content as? String).orEmpty()
                part.isMimeType("text/html") -> stripHtml((part.content as? String).orEmpty())
                part.isMimeType("multipart/*") -> {
                    val mp = part.content as Multipart
                    val plainBuilder = StringBuilder()
                    val htmlBuilder = StringBuilder()
                    for (i in 0 until mp.count) {
                        val sub = mp.getBodyPart(i)
                        if (Part.ATTACHMENT.equals(sub.disposition, ignoreCase = true)) continue
                        if (sub.isMimeType("text/plain")) {
                            plainBuilder.append(extractPlainText(sub)).append("\n")
                        } else {
                            htmlBuilder.append(extractPlainText(sub)).append("\n")
                        }
                    }
                    val plain = plainBuilder.toString().trim()
                    plain.ifBlank { htmlBuilder.toString().trim() }
                }
                else -> ""
            }
        }.getOrDefault("")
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
}
