package com.arter.hdcudid

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
fun UpdateDialog(state: UpdateState, vm: UpdateViewModel) {
    val rel = state.latest
    if (!state.prompt || rel == null) return
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { if (!state.downloading) vm.dismiss() },
        title = { Text("发现新版本 ${rel.versionName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "当前版本 ${BuildConfig.VERSION_NAME}" + if (rel.size > 0) "，安装包约 ${mb(rel.size)}" else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                rel.note?.let { Text("更新内容：$it", style = MaterialTheme.typography.bodySmall) }
                state.progress?.let { p ->
                    if (p >= 0) {
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        Text("正在下载 ${(p * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.downloadAndInstall(ctx) }, enabled = !state.downloading) {
                Text(if (state.apk != null) "安装" else "立即更新")
            }
        },
        dismissButton = {
            if (state.downloading) {
                TextButton(onClick = vm::cancelDownload) { Text("取消下载") }
            } else {
                TextButton(onClick = vm::dismiss) { Text("以后再说") }
            }
        },
    )
}

/** Version line + manual update check, shown in the About card. */
@Composable
fun UpdateSection(state: UpdateState, vm: UpdateViewModel) {
    val ctx = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("鸿蒙HDC助手 v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
            Text(
                when {
                    state.checking -> "正在检查更新 …"
                    state.hasUpdate -> "有新版本 ${state.latest?.versionName}"
                    state.error != null -> state.error
                    state.checked -> "已是最新版本"
                    else -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (state.hasUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
        }
        when {
            state.checking -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            state.hasUpdate -> OutlinedButton(onClick = vm::showPrompt) { Text("更新") }
            else -> TextButton(onClick = { vm.check() }) { Text("检查更新") }
        }
    }
    TextButton(
        onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateViewModel.PAGE_URL))) },
    ) { Text("打开下载页") }
}

private fun mb(bytes: Long) = String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0)
