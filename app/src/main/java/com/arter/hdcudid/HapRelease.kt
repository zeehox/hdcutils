package com.arter.hdcudid

import android.content.Context
import android.webkit.CookieManager
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Latest HAP published on the HAP resource site, parsed from its public detail page. */
data class HapRelease(
    val name: String,
    val bundle: String,
    val version: String,
    val size: String,
    val date: String?,
    val note: String?,
    /** Direct download on the backup channel (GitHub Pages, no login). */
    val backupUrl: String,
)

/** Checks and downloads the ZeehoX HAP from the HAP resource site; downloads need the site's login cookies. */
class HapReleaseSource(context: Context) {

    private val dir = File(context.filesDir, "packages").apply { mkdirs() }
    private val metaFile = File(dir, "current.json")

    /** Reads the resource site's detail page, falling back to the backup channel's latest.json. */
    fun fetchLatest(): HapRelease = try {
        fromSite()
    } catch (e: Exception) {
        runCatching { fromBackup() }.getOrElse { throw IOException("资源站：${e.message}；备用链路：${it.message}") }
    }

    private fun fromSite(): HapRelease {
        val html = get(DETAIL_URL)
        val info = Regex("""info-label">\s*(.*?)\s*</span>\s*<span class="info-value">(.*?)</span>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(html)
            .associate { strip(it.groupValues[1]) to strip(it.groupValues[2]) }
        val version = info["版本"]?.takeIf { it.isNotEmpty() } ?: throw IOException("页面上没有找到版本号")
        val name = Regex("""<title>\s*(.*?)\s*-""").find(html)?.groupValues?.get(1)?.trim().orEmpty().ifEmpty { APP_NAME }
        val date = Regex("""version-log-date">\s*(.*?)\s*<""").find(html)?.groupValues?.get(1)
        val note = Regex("""version-log-notes">(.*?)</div>""", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)?.let(::strip)
        return HapRelease(name, info["包名"].orEmpty(), version, info["大小"].orEmpty(), date, note, backupUrl(version))
    }

    private fun fromBackup(): HapRelease {
        val full = JSONObject(get(BACKUP_LATEST)).getJSONObject("full")
        val version = full.getString("versionName")
        return HapRelease(APP_NAME, BUNDLE, version, "", null, full.optString("note").ifEmpty { null }, backupUrl(version))
    }

    private fun backupUrl(version: String) = "$BACKUP_BASE/zeehox-full-$version-unsigned.hap"

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", BROWSER_UA)
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.use { String(it.readBytes()) }
        } finally {
            conn.disconnect()
        }
    }

    /** The downloaded package, if any: (file, version). */
    fun local(): Pair<File, String>? {
        val m = runCatching { JSONObject(metaFile.readText()) }.getOrNull() ?: return null
        val f = File(dir, m.optString("file"))
        return if (f.isFile) f to m.optString("version") else null
    }

    /** Downloads [url] (captured from the site's WebView) with the WebView's cookies, replacing the previous package. */
    fun download(url: String, userAgent: String?, onProgress: (done: Long, total: Long) -> Unit): Pair<File, String> {
        val tmp = File(dir, "download.tmp")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("User-Agent", userAgent ?: BROWSER_UA)
            conn.setRequestProperty("Referer", DETAIL_URL)
            CookieManager.getInstance().getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
            val status = conn.responseCode
            if (status !in 200..299) throw IOException("下载失败：HTTP $status")
            if (conn.contentType.orEmpty().contains("json") || conn.contentType.orEmpty().contains("html")) {
                throw IOException("下载失败，资源站返回：${conn.inputStream.use { String(it.readBytes()) }.take(200)}")
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - last > 512 * 1024) {
                            onProgress(done, total)
                            last = done
                        }
                    }
                    onProgress(done, total)
                }
            }
        } finally {
            conn.disconnect()
        }
        val app = runCatching { AutoSigner.appInfo(tmp) }.getOrElse {
            tmp.delete()
            throw IOException("下载的文件不是有效的鸿蒙安装包")
        }
        val bundle = app.getString("bundleName")
        val version = app.optString("versionName")
        val safe = "${bundle}_$version".replace(Regex("""[^\w.-]"""), "_")
        val dest = File(dir, "$safe.hap")
        dir.listFiles()?.filter { it.extension == "hap" }?.forEach { it.delete() }
        if (!tmp.renameTo(dest)) throw IOException("保存安装包失败")
        metaFile.writeText(JSONObject().put("file", dest.name).put("version", version).put("bundle", bundle).toString())
        return dest to version
    }

    private fun strip(s: String) = s.replace(Regex("<[^>]+>"), "").replace(Regex("""\s+"""), " ").trim()

    companion object {
        const val APP_NAME = "ZeehoX"
        const val BUNDLE = "com.arter.zeehoo"
        const val DETAIL_URL = "https://www.sydxky.cn/detail.php?id=1788"
        const val BACKUP_BASE = "https://zeehox.github.io/zeehox-release"
        const val BACKUP_LATEST = "$BACKUP_BASE/latest.json"
        const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    }
}
