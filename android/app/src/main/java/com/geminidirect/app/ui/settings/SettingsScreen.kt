package com.geminidirect.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.geminidirect.app.BuildConfig
import com.geminidirect.app.data.local.UserSettings
import com.geminidirect.app.domain.ApkUpdater
import com.geminidirect.app.ui.chat.ChatUiState
import com.geminidirect.app.ui.theme.LocalGeminiColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    uiState: ChatUiState,
    onBack: () -> Unit,
    onSaveConnection: (String, String) -> Unit,
    onAddBackupEndpoint: (String, String) -> Unit,
    onSwitchActiveEndpoint: (String) -> Unit,
    onProbeEndpoints: () -> Unit,
    onRefreshBootstrap: () -> Unit,
    onSetTtsMode: (String) -> Unit,
    onSetVoiceInputMode: (String) -> Unit,
    onSetDarkMode: (String) -> Unit,
    onCheckUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit
) {
    val geminiColors = LocalGeminiColors.current
    var serverUrl by remember(settings.primaryServerUrl) { mutableStateOf(settings.primaryServerUrl) }
    var token by remember(settings.accessToken) { mutableStateOf(settings.accessToken) }
    var showToken by remember { mutableStateOf(false) }

    var backupName by remember { mutableStateOf("") }
    var backupUrl by remember { mutableStateOf("") }

    val cardColors = CardDefaults.cardColors(containerColor = geminiColors.composerBackground)
    val cardShape = RoundedCornerShape(20.dp)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Server & Token Config
            Card(shape = cardShape, colors = cardColors, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("中转服务器与专属口令", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("服务器地址 (HTTPS)") },
                        placeholder = { Text("https://api.262821.xyz") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("访问口令 (gd_...)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showToken = !showToken }) {
                                Text(if (showToken) "隐藏" else "显示")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onSaveConnection(serverUrl, token) },
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (uiState.isRefreshingBootstrap) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("保存并测试连接")
                    }
                }
            }

            // 2. Quota Card
            uiState.quota?.let { q ->
                Card(shape = cardShape, colors = cardColors, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${q.userName} · ${uiState.serverRegion}", fontWeight = FontWeight.Medium)
                            IconButton(onClick = onRefreshBootstrap, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Refresh, "刷新")
                            }
                        }
                        val dailyRatio = (q.todayTokens.toFloat() / q.dailyTokenLimit.coerceAtLeast(1)).coerceIn(0f, 1f)
                        Text("今日 Token：${q.todayTokens} / ${q.dailyTokenLimit}", style = MaterialTheme.typography.bodySmall, color = geminiColors.mutedText)
                        LinearProgressIndicator(progress = { dailyRatio }, modifier = Modifier.fillMaxWidth())
                        Text("今日生图：${q.todayImages} / ${q.dailyImageLimit} 张", style = MaterialTheme.typography.bodySmall, color = geminiColors.mutedText)
                        Text("本月累计：${q.monthTokens} / ${q.monthlyTokenLimit} Token", style = MaterialTheme.typography.bodySmall, color = geminiColors.mutedText)
                    }
                }
            }

            // 3. Multi-Endpoint Failover & Latency Probe
            Card(shape = cardShape, colors = cardColors, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("线路与测速", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        OutlinedButton(onClick = onProbeEndpoints, shape = RoundedCornerShape(20.dp)) {
                            Icon(Icons.Default.NetworkCheck, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("一键测速")
                        }
                    }

                    Text(
                        text = "当前活跃：${settings.activeServerUrl.ifBlank { settings.primaryServerUrl.ifBlank { "未配置" } }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )

                    uiState.endpointProbes.forEach { probe ->
                        val isActive = probe.url == settings.activeServerUrl
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${probe.name} (${probe.region ?: "-"})", fontWeight = FontWeight.Medium)
                                Text(probe.url, style = MaterialTheme.typography.bodySmall, color = geminiColors.mutedText)
                            }
                            when {
                                probe.isChecking -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                probe.latencyMs != null -> {
                                    Text("${probe.latencyMs} ms", color = Color(0xFF81C995), fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(6.dp))
                                    TextButton(onClick = { onSwitchActiveEndpoint(probe.url) }) {
                                        Text(if (isActive) "当前" else "切换")
                                    }
                                }
                                else -> Text(probe.error ?: "不可达", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = backupName,
                            onValueChange = { backupName = it },
                            label = { Text("备用名") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(0.35f)
                        )
                        OutlinedTextField(
                            value = backupUrl,
                            onValueChange = { backupUrl = it },
                            label = { Text("备用地址 (HTTPS)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(0.65f)
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onAddBackupEndpoint(backupName, backupUrl)
                            backupName = ""
                            backupUrl = ""
                        },
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("添加备用线路")
                    }
                }
            }

            // 4. Voice & Appearance
            Card(shape = cardShape, colors = cardColors, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("语音与外观", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)

                    Text("语音输入模式", style = MaterialTheme.typography.labelLarge, color = geminiColors.mutedText)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.voiceInputMode == "transcribe",
                            onClick = { onSetVoiceInputMode("transcribe") },
                            label = { Text("转文字进输入框") }
                        )
                        FilterChip(
                            selected = settings.voiceInputMode == "direct_audio",
                            onClick = { onSetVoiceInputMode("direct_audio") },
                            label = { Text("录音直发模型") }
                        )
                    }

                    Text("回复朗读引擎", style = MaterialTheme.typography.labelLarge, color = geminiColors.mutedText)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.ttsMode == "system",
                            onClick = { onSetTtsMode("system") },
                            label = { Text("系统 TTS（免费）") }
                        )
                        FilterChip(
                            selected = settings.ttsMode == "backend",
                            onClick = { onSetTtsMode("backend") },
                            label = { Text("AI 自然语音") }
                        )
                    }

                    Text("主题模式", style = MaterialTheme.typography.labelLarge, color = geminiColors.mutedText)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (k, label) ->
                            FilterChip(
                                selected = settings.darkMode == k,
                                onClick = { onSetDarkMode(k) },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            // 5. Version & Update
            Card(shape = cardShape, colors = cardColors, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("版本与更新", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        OutlinedButton(
                            onClick = onCheckUpdate,
                            enabled = !uiState.isCheckingUpdate,
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            if (uiState.isCheckingUpdate) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("检查更新")
                        }
                    }
                    Text("当前版本：v${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})", color = geminiColors.mutedText)
                    val release = uiState.latestRelease
                    if (ApkUpdater.hasNewerVersion(release) && release != null) {
                        Text("发现新版本：v${release.versionName}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                        if (release.changelog.isNotBlank()) {
                            Text(release.changelog, style = MaterialTheme.typography.bodySmall)
                        }
                        uiState.updateProgress?.let { p ->
                            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                            Text("正在下载：${(p * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = geminiColors.mutedText)
                        }
                        Button(
                            onClick = onDownloadUpdate,
                            enabled = uiState.updateProgress == null,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.SystemUpdate, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (uiState.updateProgress != null) "正在下载..." else "下载并安装新版 APK")
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF81C995), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("已是最新版本", style = MaterialTheme.typography.bodySmall, color = geminiColors.mutedText)
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}
