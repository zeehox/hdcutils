package com.arter.hdcudid

import android.app.Activity
import android.content.ClipData
import android.net.Uri
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val mine: MineViewModel by viewModels()
    private val update: UpdateViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme { AppRoot(vm, mine, update) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRoot(vm: MainViewModel, mine: MineViewModel, update: UpdateViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val state by vm.state.collectAsStateWithLifecycle()
    val mineState by mine.state.collectAsStateWithLifecycle()
    val updateState by update.state.collectAsStateWithLifecycle()
    UpdateDialog(updateState, update)
    val onAccountChanged = {
        vm.onLoginFinished()
        mine.onAccountChanged()
    }
    val onLogout = {
        vm.logout()
        mine.onAccountChanged()
    }
    LoginPrompt(loggedIn = vm.loggedIn, show = !updateState.prompt, onAccountChanged)
    Scaffold(
        topBar = { TopAppBar(title = { Text(if (tab == 0) "鸿蒙HDC助手" else "我的") }) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.Home, null) },
                    label = { Text("首页") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.Person, null) },
                    label = { Text("我的") },
                )
            }
        },
    ) { inner ->
        if (tab == 0) {
            HomeScreen(state, vm, onAccountChanged, onLogout, Modifier.padding(inner))
        } else {
            MineScreen(mineState, mine, updateState, update, onAccountChanged, onLogout, Modifier.padding(inner))
        }
    }
}

/** Asks for the Huawei login once per launch when logged out; signing needs it and users tend to forget the Mine tab. */
@Composable
private fun LoginPrompt(loggedIn: Boolean, show: Boolean, onAccountChanged: () -> Unit) {
    val ctx = LocalContext.current
    var pending by rememberSaveable { mutableStateOf(!loggedIn) }
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { onAccountChanged() }
    if (!pending || !show) return
    AlertDialog(
        onDismissRequest = { pending = false },
        title = { Text("登录华为账号") },
        text = {
            Text(
                "签名并安装 .hap 需要用你的华为开发者账号自动申请调试证书和 Profile，建议现在登录。" +
                    "只获取 UDID 或安装已签名的包可以不登录，之后也能在「我的」页登录。",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                pending = false
                login.launch(Intent(ctx, LoginActivity::class.java))
            }) { Text("登录") }
        },
        dismissButton = { TextButton(onClick = { pending = false }) { Text("暂不登录") } },
    )
}

@Composable
private fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme(primary = Color(0xFFFFB4A9))
        else -> lightColorScheme(primary = Color(0xFFC7000B))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun HomeScreen(state: UiState, vm: MainViewModel, onAccountChanged: () -> Unit, onLogout: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GuideCard()
        InputCard(state, vm)
        if (state.step != Step.Idle || state.message.isNotEmpty()) StatusCard(state)
        state.udid?.let { ResultCard(it, state.deviceName) }
        ReleaseCard(state, vm)
        InstallCard(state, vm, onAccountChanged, onLogout)
        LogCard(state.logs)
    }
}

@Composable
private fun GuideCard() {
    var expanded by rememberSaveable { mutableStateOf(true) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("使用步骤", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "展开") }
            }
            if (expanded) {
                Text(
                    """
                    1. 两台手机连同一个 WiFi，或让其中一台开热点、另一台连上。
                    2. 鸿蒙手机：设置 → 关于本机，连续点击「软件版本」7 次，打开开发者模式。
                    3. 鸿蒙手机：设置 → 系统 → 开发者选项，打开「无线调试」，记下显示的 IP 地址和端口。
                    4. 在本 App 填入 IP 和端口，点「获取 UDID」或「签名并安装」。
                    5. 鸿蒙手机弹出调试授权框时点「允许」。
                    """.trimIndent(),
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 22.sp,
                )
                Spacer(Modifier.height(12.dp))
                Text("为什么要把 UDID 发给开发者", style = MaterialTheme.typography.titleSmall)
                Text(
                    "调试签名的应用只能装在 Profile 里登记过 UDID 的手机上。ZeehoX 的导航 / 投屏需要受限权限 ACCESS_VIRTUAL_SCREEN，" +
                        "个人账号生成的调试 Profile 不一定能带上这项权限。把 UDID 发给开发者，开发者登记设备并签好名后，" +
                        "你下载已签名的包用「直接安装」即可，不需要自己的华为开发者账号。",
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 18.sp,
                )
                Text("不发 UDID 的限制", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                Text(
                    "• 只能用「签名并安装」自己签名，需要已实名认证的华为开发者账号。\n" +
                        "• 自己签名时 Profile 里可能没有受限权限：ZeehoX 可能装不上，或装上后导航 / 投屏打不开。\n" +
                        "• 开发者发布的已签名包装不上（这台手机不在白名单里）。\n" +
                        "联系开发者：邮件 arterforyou1206@gmail.com，抖音 ID 79107510411，说明要装投屏版还是完整版。",
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 18.sp,
                )
                Text("手动下载与说明文档", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                DOC_LINKS.forEach { (label, url) -> LinkRow(label, url) }
            }
        }
    }
}

private val DOC_LINKS = listOf(
    "本工具使用教程（UDID、签名安装、常见问题）" to "https://zeehox.github.io/hdcutils/",
    "ZeehoX 完整版下载（HAP 资源站）" to HapReleaseSource.DETAIL_URL,
    "ZeehoX 发布页（投屏版下载、版本说明）" to "https://zeehox.github.io/zeehox-release/",
    "ZeehoX 投屏安装说明" to "https://zeehox.github.io/zeehox-pages/install.html",
    "ZeehoX 投屏连接方式与排查" to "https://zeehox.github.io/zeehox-pages/help.html",
    "ZeehoX 码表主题预览" to "https://zeehox.github.io/zeehox-pages/",
)

@Composable
private fun LinkRow(label: String, url: String) {
    val ctx = LocalContext.current
    Text(
        label,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .padding(vertical = 6.dp),
    )
}

@Composable
private fun InputCard(state: UiState, vm: MainViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.ip,
                    onValueChange = vm::onIpChange,
                    label = { Text("IP 地址") },
                    placeholder = { Text("192.168.1.23") },
                    singleLine = true,
                    enabled = !state.running,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.weight(1.8f),
                )
                OutlinedTextField(
                    value = state.port,
                    onValueChange = vm::onPortChange,
                    label = { Text("端口") },
                    singleLine = true,
                    enabled = !state.running,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    modifier = Modifier.weight(1f),
                )
            }
            if (state.running) {
                OutlinedButton(onClick = vm::cancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
            } else {
                Button(onClick = vm::fetchUdid, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.udid != null) "重新获取 UDID" else "获取 UDID")
                }
            }
        }
    }
}

@Composable
private fun StatusCard(state: UiState) {
    val colors = when (state.step) {
        Step.Failed -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        Step.Done -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else -> CardDefaults.cardColors()
    }
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.running) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.width(12.dp))
            }
            Text(state.message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ResultCard(udid: String, deviceName: String?) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("UDID", style = MaterialTheme.typography.titleMedium)
            if (!deviceName.isNullOrBlank() && deviceName != "unknown...") {
                Text("设备：$deviceName", style = MaterialTheme.typography.bodySmall)
            }
            SelectionContainer {
                Text(
                    udid,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .padding(12.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { copy(ctx, udid) }, modifier = Modifier.weight(1f)) { Text("复制") }
                OutlinedButton(onClick = { share(ctx, udid) }, modifier = Modifier.weight(1f)) { Text("分享") }
            }
            Text(
                "UDID 是这台鸿蒙手机的设备标识。调试签名的应用只能装在 Profile 里登记过 UDID 的手机上。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
            Text(
                "• 自己签名：下方「签名并安装」会自动登记，不用手动处理。\n" +
                    "• 让开发者签名：ZeehoX 的导航 / 投屏需要受限权限，用自己的账号签名装不上或导航打不开时，" +
                    "把 UDID 发给开发者（邮件 arterforyou1206@gmail.com，抖音 ID 79107510411），" +
                    "开发者登记后发你已签名的包，用「直接安装」。\n" +
                    "• 自己在 AppGallery Connect「设备管理」添加设备时，也粘贴此 UDID。",
                style = MaterialTheme.typography.bodySmall,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun ReleaseCard(state: UiState, vm: MainViewModel) {
    val ctx = LocalContext.current
    val r = state.release
    val download = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val url = res.data?.getStringExtra(DownloadActivity.EXTRA_URL)
        if (res.resultCode == Activity.RESULT_OK && url != null) {
            vm.downloadRelease(url, res.data?.getStringExtra(DownloadActivity.EXTRA_UA))
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${r.latest?.name ?: HapReleaseSource.APP_NAME} 安装包",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (r.checking) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = vm::checkLatest, enabled = !state.running) { Text("检查更新") }
                }
            }
            val latest = r.latest
            Text(
                when {
                    latest != null -> "最新版本 ${latest.version}" +
                        listOfNotNull(latest.size.ifEmpty { null }, latest.date).joinToString("，", "（", "）").takeIf { it != "（）" }.orEmpty()
                    r.checking -> "正在检查最新版本 …"
                    else -> r.checkError ?: "未获取到最新版本"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            latest?.note?.let {
                Text("更新内容：$it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
            Text(
                when {
                    r.localVersion == null -> "尚未下载"
                    r.upToDate -> "已下载 ${r.localVersion}，可在下方安装"
                    else -> "已下载 ${r.localVersion}，有新版本可更新"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (r.localVersion != null && !r.upToDate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
            r.progress?.let { p ->
                if (p >= 0) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (r.upToDate) {
                OutlinedButton(
                    onClick = { download.launch(Intent(ctx, DownloadActivity::class.java)) },
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("重新下载") }
            } else {
                Button(
                    onClick = { download.launch(Intent(ctx, DownloadActivity::class.java)) },
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (r.localVersion == null) "下载" else "下载新版") }
            }
            if (latest != null && !r.upToDate) {
                OutlinedButton(
                    onClick = { vm.downloadRelease(latest.backupUrl, null) },
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("备用链路下载（GitHub，免登录）") }
            }
            Text(
                "下载时会打开 HAP 资源站，登录资源站后点网页上的「下载」（有选项时选「原生下载」），安装包在本 App 内下载，" +
                    "下载完成后在下方「安装到鸿蒙手机」中安装。资源站打不开或下载失败时用备用链路。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun InstallCard(state: UiState, vm: MainViewModel, onAccountChanged: () -> Unit, onLogout: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.pick(uris) }
    // Signing needs the Huawei login; when it is missing, log in first and then continue signing.
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        onAccountChanged()
        if (r.resultCode == Activity.RESULT_OK) vm.installSelected(sign = true)
    }
    val ctx = LocalContext.current
    val r = state.release
    val selected = when {
        state.picked.isNotEmpty() -> state.picked.joinToString("、")
        r.localVersion != null -> "${HapReleaseSource.APP_NAME} ${r.localVersion}（已下载）"
        else -> null
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("安装到鸿蒙手机", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "安装包：${selected ?: "未选择"}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (state.picked.isNotEmpty() && r.localVersion != null) {
                    TextButton(onClick = vm::clearPicked, enabled = !state.running) { Text("改用已下载") }
                }
            }
            OutlinedButton(
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = !state.running,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (state.picked.isEmpty()) "从手机里选择安装包" else "重新选择安装包") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "华为账号：${state.account ?: "未登录"}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (state.account != null) {
                    TextButton(onClick = onLogout, enabled = !state.running) { Text("退出") }
                } else {
                    TextButton(
                        onClick = { login.launch(Intent(ctx, LoginActivity::class.java)) },
                        enabled = !state.running,
                    ) { Text("登录") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (vm.loggedIn) vm.installSelected(sign = true) else login.launch(Intent(ctx, LoginActivity::class.java))
                    },
                    enabled = !state.running && selected != null,
                    modifier = Modifier.weight(1f),
                ) { Text("签名并安装") }
                OutlinedButton(
                    onClick = { vm.installSelected(sign = false) },
                    enabled = !state.running && selected != null,
                    modifier = Modifier.weight(1f),
                ) { Text("直接安装") }
            }
            Text(
                "签名并安装：用你的华为开发者账号自动申请调试证书和 Profile，签名后装到鸿蒙手机，未签名的包用这个。" +
                    "直接安装：包已经由开发者用包含这台鸿蒙手机 UDID 的 Profile 签好名时用，不登录、不重新签名。" +
                    "同一应用的多个 .hap / .hsp 可一起选。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
    if (state.notDeveloper) DeveloperGuideCard()
}

@Composable
fun DeveloperGuideCard() {
    val ctx = LocalContext.current
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("注册华为开发者（免费）", style = MaterialTheme.typography.titleMedium)
            Text(
                """
                1. 点下方按钮打开华为开发者联盟，用刚才同一个华为账号登录。
                2. 按页面提示选择「个人开发者」，完成实名认证（身份证 + 人脸或银行卡）。
                3. 认证通过后回到本 App，重新点「选择安装包，签名并安装」。
                """.trimIndent(),
                style = MaterialTheme.typography.bodyMedium,
                lineHeight = 22.sp,
            )
            Button(
                onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.huawei.com/consumer/cn/console")))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("打开开发者注册页面") }
        }
    }
}

@Composable
private fun LogCard(logs: List<String>) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("运行日志", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (logs.isNotEmpty()) TextButton(onClick = { copy(ctx, logs.joinToString("\n")) }) { Text("复制") }
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "展开") }
            }
            if (expanded) {
                Spacer(Modifier.height(4.dp))
                SelectionContainer {
                    Text(
                        if (logs.isEmpty()) "（暂无）" else logs.joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}

private fun copy(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("UDID", text))
    Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
}

private fun share(ctx: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(intent, "分享 UDID"))
}
