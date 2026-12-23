package com.arter.hdcudid

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MineScreen(
    state: MineState,
    vm: MineViewModel,
    updateState: UpdateState,
    update: UpdateViewModel,
    onAccountChanged: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier,
) {
    val ctx = LocalContext.current
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { onAccountChanged() }
    var pending by remember { mutableStateOf<CloudItem?>(null) }

    LaunchedEffect(state.account) {
        if (state.account != null && state.team == null && !state.loading) vm.refresh()
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AccountCard(
            state,
            onLogin = { login.launch(Intent(ctx, LoginActivity::class.java)) },
            onLogout = onLogout,
            onRefresh = vm::refresh,
        )
        state.error?.let { ErrorCard(it) }
        if (state.notDeveloper) DeveloperGuideCard()
        if (state.account != null && state.team != null) {
            CloudSection(
                "调试证书", state.certs,
                hint = "每个账号最多 3 个调试证书。名称以 hdcudid_ 开头的是本 App 自动申请的，删除后下次签名会重新申请。",
                onDelete = { pending = it },
            )
            CloudSection(
                "Profile", state.profiles,
                hint = "调试 Profile 有数量上限，不用的可以删掉。删除不影响已经装好的应用。",
                onDelete = { pending = it },
            )
            CloudSection(
                "调试设备", state.devices,
                hint = "每个账号每年最多登记 100 台调试设备。删除设备请到 AppGallery Connect「设备管理」。",
                onDelete = null,
            )
        }
        AboutCard(updateState, update)
    }

    pending?.let { item ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(if (item.kind == CloudKind.Cert) "删除调试证书？" else "删除 Profile？") },
            text = {
                Text(
                    "「${item.title}」会从你的华为开发者账号中删除，无法恢复。" +
                        if (item.kind == CloudKind.Cert) "用这个证书签名的 Profile 会一起失效。" else ""
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.delete(item); pending = null }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun AccountCard(state: MineState, onLogin: () -> Unit, onLogout: () -> Unit, onRefresh: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(48.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Person, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(state.account ?: "未登录", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        state.account == null -> "登录华为账号后可管理证书、Profile 和设备"
                        state.team != null -> "团队 ID：${state.team}"
                        state.loading -> "正在读取开发者信息 …"
                        else -> "华为账号"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            } else if (state.account == null) {
                Button(onClick = onLogin) { Text("登录") }
            } else {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = onRefresh) { Text("刷新") }
                    TextButton(onClick = onLogout) { Text("退出") }
                }
            }
        }
    }
}

@Composable
private fun ErrorCard(msg: String) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Text(msg, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CloudSection(title: String, items: List<CloudItem>, hint: String, onDelete: ((CloudItem) -> Unit)?) {
    var expanded by rememberSaveable(title) { mutableStateOf(true) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$title（${items.size}）", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "展开") }
            }
            if (expanded) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(end = 8.dp, bottom = 4.dp))
                if (items.isEmpty()) {
                    Text("（暂无）", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
                }
                items.forEachIndexed { i, item ->
                    if (i > 0) HorizontalDivider()
                    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.title + if (item.ours) "（本 App）" else "",
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            item.details.forEach {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    fontFamily = if (item.kind == CloudKind.Device) FontFamily.Monospace else null,
                                    fontSize = if (item.kind == CloudKind.Device) 10.sp else MaterialTheme.typography.bodySmall.fontSize,
                                )
                            }
                        }
                        if (onDelete != null && item.id.isNotEmpty()) {
                            IconButton(onClick = { onDelete(item) }) {
                                Icon(Icons.Filled.Delete, "删除", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutCard(updateState: UpdateState, update: UpdateViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("关于", style = MaterialTheme.typography.titleMedium)
            UpdateSection(updateState, update)
            Text("开发者：arter", style = MaterialTheme.typography.bodyMedium)
            Text("邮箱：arterforyou1206@gmail.com", style = MaterialTheme.typography.bodyMedium)
            Text(
                "获取 UDID 与直接安装仅在局域网内与你的鸿蒙手机通信；签名和管理证书时会用你登录的华为账号访问华为开发者服务，" +
                    "账号凭据只保存在本机，不会上传到其他服务器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}