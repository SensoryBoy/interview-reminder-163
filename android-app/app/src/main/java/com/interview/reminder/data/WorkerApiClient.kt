package com.interview.reminder.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cloudflare Worker API 客户端
 */
object WorkerApiClient {

    /**
     * 校验连通性并检查服务健康状态
     */
    fun checkHealth(baseUrl: String): Result<Boolean> = runCatching {
        val url = URL("${baseUrl.trimEnd('/')}/health")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
        }
        try {
            if (conn.responseCode !in 200..299) {
                error("HTTP ${conn.responseCode}")
            }
            true
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 拉取事件列表原始 JSON
     */
    fun fetchEventsJson(baseUrl: String, token: String): Result<String> = runCatching {
        val url = URL("${baseUrl.trimEnd('/')}/events.json")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                error("拉取失败 HTTP $code")
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 更新事件状态（done / pending）
     */
    fun updateEventStatus(baseUrl: String, token: String, eventId: String, status: String): Result<Unit> =
        runCatching {
            val url = URL("${baseUrl.trimEnd('/')}/events/status")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            try {
                val payload = JSONObject().apply {
                    put("id", eventId)
                    put("status", status)
                }.toString()
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) {
                    error("状态更新失败 HTTP ${conn.responseCode}")
                }
            } finally {
                conn.disconnect()
            }
        }
}
