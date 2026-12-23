package com.arter.hdcudid

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** This app's latest release, as published in latest.json on GitHub Pages. */
data class AppRelease(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    val sha256: String,
    val size: Long,
    val note: String?,
)

data class UpdateState(
    val checking: Boolean = false,
    val latest: AppRelease? = null,
    /** Set after a check finished; null while never checked. */
    val checked: Boolean = false,
    val error: String? = null,
    /** Download progress 0..1, -1 when the size is unknown, null when not downloading. */
    val progress: Float? = null,
    val apk: File? = null,
    /** The new-version dialog is open. */
    val prompt: Boolean = false,
) {
    val hasUpdate: Boolean get() = latest != null && latest.versionCode > BuildConfig.VERSION_CODE
    val downloading: Boolean get() = progress != null
}

class UpdateViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state
    private var job: Job? = null
    private val dir = File(app.cacheDir, "update")

    init {
        check(silent = true)
    }

    /** Fetches latest.json; [silent] checks only open the dialog when there is an update and never show errors. */
    fun check(silent: Boolean = false) {
        if (_state.value.checking || _state.value.downloading) return
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(checking = true, error = null) }
            val r = runCatching { fetchLatest() }
            _state.update { s ->
                r.fold(
                    onSuccess = { rel ->
                        val newer = rel.versionCode > BuildConfig.VERSION_CODE
                        s.copy(checking = false, checked = true, latest = rel, apk = s.apk?.takeIf { newer }, prompt = newer)
                    },
                    onFailure = { e -> s.copy(checking = false, error = if (silent) null else "检查更新失败：${e.message ?: e}") },
                )
            }
        }
    }

    fun dismiss() = _state.update { it.copy(prompt = false) }

    fun showPrompt() = _state.update { it.copy(prompt = it.hasUpdate) }

    /** Downloads the update (or reuses a finished download), then hands it to the system installer. */
    fun downloadAndInstall(ctx: Context) {
        val s = _state.value
        val rel = s.latest ?: return
        s.apk?.takeIf { it.isFile }?.let { install(ctx, it); return }
        if (s.downloading) return
        job = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(progress = -1f, error = null) }
            val r = runCatching { download(rel) }
            if (r.exceptionOrNull() is CancellationException) return@launch
            _state.update { it.copy(progress = null, apk = r.getOrNull(), error = r.exceptionOrNull()?.let { e -> "下载更新失败：${e.message ?: e}" }) }
            r.getOrNull()?.let { launch(Dispatchers.Main) { install(ctx, it) } }
        }
    }

    fun cancelDownload() {
        job?.cancel()
        _state.update { it.copy(progress = null) }
    }

    private fun fetchLatest(): AppRelease {
        val conn = URL("$LATEST_URL?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
        val o = try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.useCaches = false
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            JSONObject(conn.inputStream.use { String(it.readBytes()) })
        } finally {
            conn.disconnect()
        }
        return AppRelease(
            versionCode = o.getInt("versionCode"),
            versionName = o.getString("versionName"),
            url = URL(URL(LATEST_URL), o.getString("url")).toString(),
            sha256 = o.optString("sha256").lowercase(),
            size = o.optLong("size"),
            note = o.optString("note").ifEmpty { null },
        )
    }

    private suspend fun download(rel: AppRelease): File {
        dir.deleteRecursively()
        dir.mkdirs()
        val dest = File(dir, "harmony-hdc-helper-${rel.versionName}.apk")
        val tmp = File(dir, "download.tmp")
        val md = MessageDigest.getInstance("SHA-256")
        val conn = URL(rel.url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: rel.size
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        done += n
                        if (total > 0) _state.update { it.copy(progress = (done.toFloat() / total).coerceIn(0f, 1f)) }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        val hash = md.digest().joinToString("") { "%02x".format(it) }
        if (rel.sha256.isNotEmpty() && hash != rel.sha256) {
            tmp.delete()
            throw IOException("文件校验失败，请重试")
        }
        if (!tmp.renameTo(dest)) throw IOException("保存安装包失败")
        return dest
    }

    private fun install(ctx: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            _state.update { it.copy(error = "请允许「鸿蒙HDC助手」安装应用，返回后再点「安装」") }
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    companion object {
        const val PAGE_URL = "https://zeehox.github.io/hdcutils/"
        const val LATEST_URL = "${PAGE_URL}latest.json"
    }
}
