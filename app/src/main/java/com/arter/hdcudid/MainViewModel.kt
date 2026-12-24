package com.arter.hdcudid

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

enum class Step { Idle, Connecting, WaitingAuth, Reading, Downloading, Signing, Installing, Done, Failed }

data class ReleaseState(
    val latest: HapRelease? = null,
    val checking: Boolean = false,
    val checkError: String? = null,
    val localVersion: String? = null,
    /** 0..1 while downloading, null otherwise; -1 when the total size is unknown. */
    val progress: Float? = null,
) {
    val upToDate: Boolean get() = localVersion != null && (latest == null || latest.version == localVersion)
}

data class UiState(
    val ip: String = "",
    val port: String = "",
    val step: Step = Step.Idle,
    val message: String = "",
    val udid: String? = null,
    val deviceName: String? = null,
    val account: String? = null,
    val notDeveloper: Boolean = false,
    /** Display names of packages picked from the phone; empty means the downloaded package is used. */
    val picked: List<String> = emptyList(),
    val release: ReleaseState = ReleaseState(),
    val logs: List<String> = emptyList(),
) {
    val running: Boolean
        get() = step in setOf(Step.Connecting, Step.WaitingAuth, Step.Reading, Step.Downloading, Step.Signing, Step.Installing)
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val hdc = Hdc(app)
    private val api = HwApi(app)
    private val signer = AutoSigner(app, api, ::log)
    private val source = HapReleaseSource(app)
    private val prefs = app.getSharedPreferences("main", Context.MODE_PRIVATE)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    private val _state = MutableStateFlow(
        UiState(
            ip = prefs.getString("ip", "") ?: "",
            port = prefs.getString("port", "") ?: "",
            account = accountLabel(),
            release = ReleaseState(localVersion = source.local()?.second),
        )
    )
    val state: StateFlow<UiState> = _state

    private var job: Job? = null

    init {
        checkLatest()
    }

    fun checkLatest() {
        viewModelScope.launch(Dispatchers.IO) {
            updateRelease { it.copy(checking = true, checkError = null) }
            val r = runCatching { source.fetchLatest() }
            updateRelease {
                it.copy(checking = false, latest = r.getOrNull() ?: it.latest, checkError = r.exceptionOrNull()?.let { e -> "检查更新失败：${e.message}" })
            }
        }
    }

    private fun updateRelease(f: (ReleaseState) -> ReleaseState) = _state.update { it.copy(release = f(it.release)) }

    /** Downloads the URL captured on the resource site (or the backup URL) and selects it for installing. */
    fun downloadRelease(url: String, userAgent: String?) {
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(step = Step.Downloading, message = "正在下载安装包 …", logs = emptyList()) }
            log("下载 $url")
            val result = runCatching {
                source.download(url, userAgent) { done, total ->
                    ensureActive()
                    val p = if (total > 0) done.toFloat() / total else -1f
                    updateRelease { it.copy(progress = p) }
                    _state.update {
                        it.copy(message = "正在下载安装包 … ${done / 1048576} MB" + if (total > 0) " / ${total / 1048576} MB" else "")
                    }
                }
            }
            updateRelease { it.copy(progress = null) }
            val (file, version) = result.getOrElse {
                if (it is CancellationException) throw it
                log("下载失败：$it")
                fail("下载失败：${it.message}")
                return@launch
            }
            log("已下载 ${file.name} (${file.length() / 1048576} MB)")
            updateRelease { it.copy(localVersion = version) }
            pickedUris = emptyList()
            _state.update {
                it.copy(
                    step = Step.Done, picked = emptyList(),
                    message = "已下载 ${HapReleaseSource.APP_NAME} $version，请在下方选择「签名并安装」或「直接安装」",
                )
            }
        }
    }

    private var pickedUris: List<Uri> = emptyList()

    /** Selects packages from the phone instead of the downloaded one. */
    fun pick(uris: List<Uri>) {
        if (uris.isEmpty()) return
        pickedUris = uris
        _state.update { it.copy(picked = uris.map { u -> displayName(u) ?: "安装包" }) }
    }

    fun clearPicked() {
        pickedUris = emptyList()
        _state.update { it.copy(picked = emptyList()) }
    }

    /** Installs the selected packages (picked ones, else the downloaded one); with [sign] they are debug-signed first. */
    fun installSelected(sign: Boolean) {
        val uris = pickedUris
        if (uris.isNotEmpty()) {
            runInstall(sign) { copyPackages(uris, it) }
            return
        }
        val (file, _) = source.local() ?: run {
            fail("请先选择安装包，或在上方下载 ${HapReleaseSource.APP_NAME}")
            return
        }
        runInstall(sign) { listOf(file) }
    }

    val loggedIn: Boolean get() = api.loggedIn

    private fun accountLabel(): String? = if (api.loggedIn) api.userName?.ifBlank { null } ?: "已登录" else null

    fun onLoginFinished() {
        _state.update { it.copy(account = accountLabel(), notDeveloper = false) }
    }

    fun logout() {
        api.logout()
        _state.update { it.copy(account = null) }
    }

    fun onIpChange(value: String) {
        // Allow pasting "ip:port" in one go.
        val m = Regex("""^\s*([\d.]+)\s*[:：]\s*(\d{1,5})\s*$""").find(value)
        if (m != null) {
            _state.update { it.copy(ip = m.groupValues[1], port = m.groupValues[2]) }
        } else {
            _state.update { it.copy(ip = value.trim()) }
        }
    }

    fun onPortChange(value: String) {
        _state.update { it.copy(port = value.filter(Char::isDigit).take(5)) }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.update { it.copy(step = Step.Idle, message = "已取消") }
    }

    fun fetchUdid() = launchWithTarget { key ->
        if (readUdid(key) != null) _state.update { it.copy(step = Step.Done, message = "获取成功") }
    }

    /** Reads the target's UDID; on failure updates state and returns null. */
    private fun readUdid(key: String): String? {
        _state.update { it.copy(step = Step.Reading, message = "已连接，正在读取 UDID …") }
        val r = exec("-t", key, "shell", "bm", "get", "--udid")
        val udid = Regex("""\b[0-9A-Fa-f]{64}\b""").find(r.output)?.value?.uppercase()
        if (udid != null) {
            _state.update { it.copy(udid = udid) }
        } else {
            fail(
                if (r.output.contains("unauthorized", true) || r.output.contains("未授权"))
                    "鸿蒙手机未授权本次调试，请重新连接并在鸿蒙手机上点「允许」"
                else "没有读到 UDID，请查看下方运行日志"
            )
        }
        return udid
    }

    /** Connects, optionally signs the files produced by [prepare] (given a scratch dir), then installs them. */
    private fun runInstall(sign: Boolean, prepare: (workDir: File) -> List<File>) {
        if (sign && !signer.available) {
            fail("内置签名工具不可执行，当前设备 CPU 架构可能不受支持")
            return
        }
        launchWithTarget { key ->
            _state.update { it.copy(step = Step.Installing, message = "正在准备安装包 …", notDeveloper = false) }
            val workDir = File(getApplication<Application>().cacheDir, "install").apply { deleteRecursively() }
                .let { File(it, System.currentTimeMillis().toString()).apply { mkdirs() } }
            var files = runCatching { prepare(workDir) }.getOrElse {
                fail("读取安装包失败：${it.message}")
                return@launchWithTarget
            }
            if (files.isEmpty()) {
                fail("没有找到 .hap / .hsp 文件，请选择鸿蒙安装包")
                return@launchWithTarget
            }
            try {
                if (sign) {
                    val udid = readUdid(key) ?: return@launchWithTarget
                    _state.update { it.copy(step = Step.Signing, message = "正在签名 …") }
                    files = signer.sign(files, udid, File(workDir, "signed")) { msg ->
                        _state.update { it.copy(message = msg) }
                    }
                }
                val names = files.joinToString("、") { it.name }
                _state.update { it.copy(step = Step.Installing, message = "正在安装 $names …") }
                // Several packages of one bundle (entry + feature/hsp) must be installed together, hdc does that for a dir.
                val src = if (files.size == 1) files[0] else files[0].parentFile!!
                val r = exec("-t", key, "install", "-r", src.absolutePath, timeoutMs = 900_000)
                val ok = r.output.contains("install bundle successfully", true) &&
                    !r.output.contains("error:", true) && !r.output.contains("[Fail]")
                if (ok) {
                    _state.update { it.copy(step = Step.Done, message = "安装成功：$names") }
                } else {
                    fail(explainInstallError(r))
                }
            } catch (e: HwApi.NotDeveloper) {
                log("签名失败：${e.message}")
                _state.update {
                    it.copy(step = Step.Failed, notDeveloper = true, message = "${e.message}。请先注册华为开发者并完成实名认证，见下方说明。")
                }
            } catch (e: HwApi.TokenExpired) {
                api.logout()
                _state.update { it.copy(account = null) }
                fail("华为账号登录已失效，请重新登录后再试")
            } catch (e: Exception) {
                log("签名失败：$e")
                fail("签名失败：${e.message}")
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    /** Validates input, connects and waits for authorization, then runs [block] with the connect key. */
    private fun launchWithTarget(block: suspend (key: String) -> Unit) {
        val s = _state.value
        val ip = s.ip.trim()
        val port = s.port.trim()
        if (!Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(ip)) {
            fail("IP 地址格式不对，应类似 192.168.1.23")
            return
        }
        val portNum = port.toIntOrNull()
        if (portNum == null || portNum !in 1..65535) {
            fail("端口不对，请填写鸿蒙手机「无线调试」页面显示的端口")
            return
        }
        if (!hdc.available) {
            fail("内置 hdc 不可执行，当前设备 CPU 架构可能不受支持")
            return
        }
        prefs.edit().putString("ip", ip).putString("port", port).apply()

        val key = "$ip:$port"
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(step = Step.Connecting, message = "正在连接 $key …", logs = emptyList()) }
            val target = hdc.listTargets().firstOrNull { it.key == key && it.status == "Connected" }
                ?: run {
                    exec("start")
                    exec("tconn", key, timeoutMs = 15_000)
                    waitConnected(key)
                }
                ?: return@launch
            _state.update { it.copy(deviceName = target.devName) }
            block(key)
        }
    }

    /** Polls until the target is Connected and authorized. Returns null on failure (state already updated). */
    private suspend fun waitConnected(key: String): Hdc.Target? {
        val started = System.currentTimeMillis()
        var lastTconn = started
        var seenOnce = false
        while (System.currentTimeMillis() - started < 120_000) {
            val target = hdc.listTargets().firstOrNull { it.key == key }
            log("list targets -> ${target?.let { "${it.status} ${it.devName}" } ?: "(无)"}")
            when (target?.status) {
                "Connected" -> return target
                "Unauthorized" -> {
                    seenOnce = true
                    _state.update {
                        it.copy(step = Step.WaitingAuth, message = "请在鸿蒙手机上弹出的调试授权框中点「允许」")
                    }
                }
                else -> {
                    if (!seenOnce && System.currentTimeMillis() - started > 30_000) {
                        fail(
                            "连不上 $key。请检查：\n" +
                                "1. 两台手机连的是同一个 WiFi（或一台开热点、另一台连上）\n" +
                                "2. 鸿蒙手机「无线调试」已开启，IP 和端口填写正确\n" +
                                "3. 无线调试端口可能每次重开都会变化，请以当前页面显示为准"
                        )
                        return null
                    }
                    if (System.currentTimeMillis() - lastTconn > 6_000) {
                        exec("tconn", key, timeoutMs = 15_000)
                        lastTconn = System.currentTimeMillis()
                    }
                }
            }
            delay(2_000)
        }
        fail("等待授权超时，请重试")
        return null
    }

    /** Copies picked documents into [dir], keeping only .hap/.hsp. */
    private fun copyPackages(uris: List<Uri>, dir: File): List<File> {
        val app = getApplication<Application>()
        return uris.mapIndexedNotNull { i, uri ->
            val name = displayName(uri) ?: "package$i.hap"
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext != "hap" && ext != "hsp") {
                log("跳过非安装包：$name")
                return@mapIndexedNotNull null
            }
            // hdc splits its command line on spaces, keep file names plain.
            val safe = name.substringBeforeLast('.').replace(Regex("""[^\w.-]"""), "_") + "_$i.$ext"
            val out = File(dir, safe)
            app.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
            log("已读取 $name (${out.length() / 1024} KB)")
            out
        }
    }

    private fun displayName(uri: Uri): String? =
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: uri.lastPathSegment

    private fun explainInstallError(r: NativeTool.Result): String {
        val out = r.output
        val code = Regex("""code:\s*(\d+)""").find(out)?.groupValues?.get(1)
        val hint = when {
            r.timedOut -> "安装超时，请确认网络稳定后重试"
            out.contains("no signature file", true) || code == "9568320" ->
                "安装包没有签名（可能选了 unsigned 包），请选择已签名的 .hap"
            code == "9568289" || out.contains("permission", true) ->
                "安装包申请了受限权限（如 ZeehoX 导航投屏用的 ACCESS_VIRTUAL_SCREEN），签名用的调试 Profile 里没有。" +
                    "请把上方 UDID 发给开发者（邮件 arterforyou1206@gmail.com，抖音 ID 79107510411），拿到已签名的包后用「直接安装」。"
            out.contains("not trusted app source", true) || code == "9568322" ->
                "签名校验失败：这台鸿蒙手机的 UDID 不在签名用的调试 Profile 里，或安装包没有签名。" +
                    "请把 UDID 加到 AppGallery Connect，重新生成调试 Profile 并重新签名。"
            out.contains("signature", true) || out.contains("verify", true) ->
                "签名校验失败：请确认安装包已用调试证书和包含本机 UDID 的调试 Profile 签名，且证书未过期。"
            out.contains("version", true) && out.contains("down", true) ->
                "手机上已安装更高版本，请先卸载旧版本再安装"
            out.contains("inconsistent", true) ->
                "与手机上已安装的同名应用签名不一致，请先卸载旧版本再安装"
            else -> "安装失败，请查看下方运行日志"
        }
        return if (code != null) "$hint（错误码 $code）" else hint
    }

    private fun exec(vararg args: String, timeoutMs: Long = 20_000): NativeTool.Result {
        log("$ hdc ${args.joinToString(" ")}")
        val r = hdc.run(*args, timeoutMs = timeoutMs)
        if (r.output.isNotEmpty()) log(r.output)
        if (r.timedOut) log("(超时)")
        return r
    }

    private fun fail(msg: String) {
        _state.update { it.copy(step = Step.Failed, message = msg) }
    }

    private fun log(line: String) {
        val stamped = "[${timeFmt.format(Date())}] $line"
        _state.update { it.copy(logs = (it.logs + stamped).takeLast(300)) }
    }

    override fun onCleared() {
        thread { runCatching { hdc.run("kill", timeoutMs = 5_000) } }
    }
}
