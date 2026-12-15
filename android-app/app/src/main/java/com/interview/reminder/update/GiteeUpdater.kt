package com.interview.reminder.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Gitee 发行版检查结果
 */
data class GiteeReleaseInfo(
    val tagName: String,
    val title: String,
    val changelog: String,
    val apkDownloadUrl: String,
    val releaseWebUrl: String,
    val hasUpdate: Boolean
)

/**
 * 基于 Gitee API v5 Releases 的国内免翻墙应用内在线更新器
 */
object GiteeUpdater {

    /**
     * 获取当前已安装 App 的 versionName（如 1.2.0）
     */
    fun getLocalVersionName(context: Context): String {
        return runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
    }

    /**
     * 支持解析 "owner/repo" 或完整 URL "https://gitee.com/owner/repo"
     */
    fun parseOwnerRepo(rawInput: String): Pair<String, String>? {
        val cleaned = rawInput.trim()
            .removePrefix("https://gitee.com/")
            .removePrefix("http://gitee.com/")
            .removePrefix("gitee.com/")
            .removeSuffix(".git")
            .trim('/')
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        return parts[0] to parts[1]
    }

    /**
     * 语义化版本号比对（例如 v1.3.0 > 1.2.0 返回正数）
     */
    fun compareVersion(remoteTag: String, localVersion: String): Int {
        fun parseParts(ver: String): List<Int> {
            return ver.trim()
                .removePrefix("v")
                .removePrefix("V")
                .split(Regex("[^0-9]+"))
                .filter { it.isNotBlank() }
                .map { it.toIntOrNull() ?: 0 }
        }
        val r = parseParts(remoteTag)
        val l = parseParts(localVersion)
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv.compareTo(lv)
        }
        return 0
    }

    /**
     * 查询 Gitee 仓库最新 Release 及关联的 .apk 下载地址
     */
    fun checkLatestRelease(
        context: Context,
        repoInput: String,
        accessToken: String = ""
    ): Result<GiteeReleaseInfo> = runCatching {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: error("仓库格式不正确，请填写 用户名/仓库名")

        val tokenQuery = if (accessToken.isNotBlank()) {
            "?access_token=${URLEncoder.encode(accessToken.trim(), "UTF-8")}"
        } else {
            ""
        }

        val latestApi = "https://gitee.com/api/v5/repos/$owner/$repo/releases/latest$tokenQuery"
        val latestJson = httpGetText(latestApi)
        val releaseObj = JSONObject(latestJson)

        val releaseId = releaseObj.optLong("id", -1L)
        val tagName = releaseObj.optString("tag_name", "")
        if (tagName.isBlank()) {
            error("该 Gitee 仓库尚未发布任何 Release 发行版")
        }
        val title = releaseObj.optString("name", tagName).ifBlank { tagName }
        val changelog = releaseObj.optString("body", "暂无更新说明").ifBlank { "暂无更新说明" }
        val releaseWebUrl = "https://gitee.com/$owner/$repo/releases/tag/$tagName"

        // 1. 先从 releases/latest 的 assets 字段查找 .apk
        var apkUrl = findApkFromAssets(releaseObj.optJSONArray("assets"))

        // 2. 若 assets 未包含上传附件，调用 Gitee attach_files 接口查询二进制附件列表
        if (apkUrl.isBlank() && releaseId > 0) {
            val attachApi = "https://gitee.com/api/v5/repos/$owner/$repo/releases/$releaseId/attach_files$tokenQuery"
            runCatching {
                val attachArray = JSONArray(httpGetText(attachApi))
                for (i in 0 until attachArray.length()) {
                    val item = attachArray.getJSONObject(i)
                    val name = item.optString("name", "")
                    val attachId = item.optLong("id", -1L)
                    val browserUrl = item.optString("browser_download_url", "")
                    if (name.endsWith(".apk", ignoreCase = true) || browserUrl.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = if (accessToken.isNotBlank() && attachId > 0) {
                            "https://gitee.com/api/v5/repos/$owner/$repo/releases/$releaseId/attach_files/$attachId/download$tokenQuery"
                        } else if (browserUrl.isNotBlank()) {
                            browserUrl
                        } else if (attachId > 0) {
                            "https://gitee.com/api/v5/repos/$owner/$repo/releases/$releaseId/attach_files/$attachId/download"
                        } else {
                            ""
                        }
                        if (apkUrl.isNotBlank()) break
                    }
                }
            }
        }

        val localVersion = getLocalVersionName(context)
        val hasUpdate = compareVersion(tagName, localVersion) > 0

        GiteeReleaseInfo(
            tagName = tagName,
            title = title,
            changelog = changelog,
            apkDownloadUrl = apkUrl,
            releaseWebUrl = releaseWebUrl,
            hasUpdate = hasUpdate
        )
    }

    private fun findApkFromAssets(assets: JSONArray?): String {
        if (assets == null) return ""
        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            val name = item.optString("name", "")
            val url = item.optString("browser_download_url", "")
            if (name.endsWith(".apk", ignoreCase = true) || url.endsWith(".apk", ignoreCase = true)) {
                return url
            }
        }
        return ""
    }

    private fun httpGetText(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 12000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "InterviewReminder-Android/1.2")
        }
        return try {
            val code = conn.responseCode
            if (code == 404) error("未找到仓库或尚未创建 Release (HTTP 404)")
            if (code == 401 || code == 403) error("仓库访问受限，私有仓库请填写 Gitee 私人令牌 (HTTP $code)")
            if (code !in 200..299) error("请求 Gitee 失败 (HTTP $code)")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 下载新版 APK 到本地缓存并校验 ZIP/APK 魔数文件头（防止误把防盗链网页当成安装包）
     */
    fun downloadApk(
        context: Context,
        apkUrl: String,
        accessToken: String = "",
        onProgress: (Int) -> Unit = {}
    ): Result<File> = runCatching {
        if (apkUrl.isBlank()) error("该 Release 中未找到 .apk 附件，请点击浏览器打开下载页查看")

        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val outFile = File(dir, "interview-reminder-update.apk")

        var currentUrl = apkUrl
        var redirects = 0
        var conn: HttpURLConnection? = null

        try {
            while (redirects < 5) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) InterviewReminder/1.2")
                    if (accessToken.isNotBlank() && currentUrl.contains("gitee.com")) {
                        setRequestProperty("Authorization", "token ${accessToken.trim()}")
                    }
                }
                val code = c.responseCode
                if (code in 301..308) {
                    val location = c.getHeaderField("Location") ?: error("重定向缺少目标地址")
                    val nextUrl = URL(URL(currentUrl), location).toString()
                    c.disconnect()
                    currentUrl = nextUrl
                    redirects++
                    continue
                }
                conn = c
                break
            }

            val activeConn = conn ?: error("重定向次数过多")
            if (activeConn.responseCode !in 200..299) {
                error("下载失败 HTTP ${activeConn.responseCode}")
            }

            val total = activeConn.contentLengthLong
            var downloaded = 0L

            activeConn.inputStream.use { input ->
                outFile.outputStream().use { output ->
                    val buf = ByteArray(8192)
                    var len: Int
                    var lastReported = -1
                    while (input.read(buf).also { len = it } != -1) {
                        output.write(buf, 0, len)
                        downloaded += len
                        if (total > 0) {
                            val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
        } finally {
            conn?.disconnect()
        }

        // 校验文件体积与 PK (0x50, 0x4B) APK 文件头，避免 Gitee 登录页 HTML 导致系统报“解析包错误”
        if (outFile.length() < 100_000L || !hasZipMagicHeader(outFile)) {
            outFile.delete()
            error("Gitee 附件外链触发网页鉴权拦截，请点右侧「浏览器下载」直接安装（或配置私人令牌）")
        }

        outFile
    }

    private fun hasZipMagicHeader(file: File): Boolean {
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.read()
                val b1 = raf.read()
                b0 == 0x50 && b1 == 0x4B
            }
        }.getOrDefault(false)
    }

    /**
     * 校验未知来源应用安装权限并调起荣耀/小米系统安装器覆盖升级
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists()) {
            Toast.makeText(context, "安装包不存在，请重新下载", Toast.LENGTH_SHORT).show()
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(context, "请开启「允许安装应用」开关后返回再点一次立即安装", Toast.LENGTH_LONG).show()
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return false
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileProvider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setDataAndType(contentUri, "application/vnd.android.package-archive")
        }
        context.startActivity(installIntent)
        return true
    }
}
