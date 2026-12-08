package com.geminidirect.app.ui.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.geminidirect.app.data.local.AssistantPresetEntity
import com.geminidirect.app.data.local.AttachmentEntity
import com.geminidirect.app.data.local.MessageWithAttachments
import com.geminidirect.app.data.local.UserSettings
import com.geminidirect.app.data.remote.GroundingData
import com.geminidirect.app.data.remote.ModelInfo
import com.geminidirect.app.domain.ApkUpdater
import com.geminidirect.app.ui.theme.GeminiGreetingBrush
import com.geminidirect.app.ui.theme.GeminiSparkleIcon
import com.geminidirect.app.ui.theme.GoogleRingAvatar
import com.geminidirect.app.ui.theme.LocalGeminiColors
import kotlinx.serialization.json.Json
import java.io.File

private val groundingParser = Json { ignoreUnknownKeys = true }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    uiState: ChatUiState,
    settings: UserSettings,
    messages: List<MessageWithAttachments>,
    assistants: List<AssistantPresetEntity>,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAssistants: () -> Unit,
    onNewChat: () -> Unit,
    onSelectAssistant: (AssistantPresetEntity) -> Unit,
    onSelectModel: (ModelInfo) -> Unit,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRegenerate: () -> Unit,
    onToggleSearch: () -> Unit,
    onToggleImageGen: () -> Unit,
    onPickImage: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickDocument: () -> Unit,
    onRemovePendingAttachment: (String) -> Unit,
    onToggleRecord: (String?) -> Unit,
    onCancelRecord: () -> Unit,
    onSwitchVoiceMode: () -> Unit,
    onSpeakMessage: (String) -> Unit,
    onSaveImage: (String, String) -> Unit,
    onCopyToast: (String) -> Unit,
    onDownloadUpdate: () -> Unit
) {
    val geminiColors = LocalGeminiColors.current
    val listState = rememberLazyListState()
    var showModelSheet by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var previewImage by remember { mutableStateOf<AttachmentEntity?>(null) }

    val selectedModel = settings.cachedModels.firstOrNull { it.id == uiState.selectedModelId }
        ?: settings.cachedModels.firstOrNull()
    val shortModelLabel = remember(selectedModel, uiState.selectedModelId) {
        (selectedModel?.displayName ?: uiState.selectedModelId)
            .removePrefix("Gemini ")
            .trim()
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.message?.contentText?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // Official Gemini Mobile Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onOpenDrawer) {
                    Icon(
                        Icons.Rounded.Menu,
                        contentDescription = "菜单",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Gemini + Model Pill Selector
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showModelSheet = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Gemini",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "切换模型",
                            tint = geminiColors.mutedText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = shortModelLabel,
                        fontSize = 11.5.sp,
                        color = geminiColors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.weight(1f))

                if (messages.isNotEmpty()) {
                    IconButton(onClick = onNewChat) {
                        Icon(
                            Icons.Outlined.Edit,
                            contentDescription = "新对话",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                GoogleRingAvatar(
                    initial = uiState.quota?.userName?.firstOrNull()?.toString() ?: "G",
                    onClick = onOpenSettings,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            // Subtle APK update banner if available
            val release = uiState.latestRelease
            if (ApkUpdater.hasNewerVersion(release) && release != null) {
                Surface(
                    color = geminiColors.chipSelectedBackground,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    Icons.Rounded.SystemUpdate,
                                    null,
                                    tint = geminiColors.chipSelectedContent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "新版本 v${release.versionName} 可用",
                                    fontSize = 13.sp,
                                    color = geminiColors.chipSelectedContent
                                )
                            }
                            TextButton(onClick = onDownloadUpdate) {
                                Text("更新", color = geminiColors.chipSelectedContent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        uiState.updateProgress?.let { p ->
                            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            // Setup card when server/token not configured
            if (!settings.isConfigured) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = geminiColors.composerBackground,
                    border = BorderStroke(1.dp, geminiColors.subtleBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable { onOpenSettings() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("连接尚未配置", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            Text(
                                "点击此处填入域名与专属口令，即可免 VPN 直连",
                                fontSize = 12.5.sp,
                                color = geminiColors.mutedText
                            )
                        }
                        Text(
                            "去设置",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            // Main Content: Official Gemini Empty Home OR Conversation Stream
            if (messages.isEmpty()) {
                GeminiWelcomeHome(
                    userName = uiState.quota?.userName.orEmpty(),
                    assistants = assistants,
                    activeAssistant = uiState.activeAssistant,
                    onSelectAssistant = onSelectAssistant,
                    onOpenAssistants = onOpenAssistants,
                    onQuickAction = { text, wantSearch, wantImg ->
                        if (wantSearch && !uiState.enableSearch) onToggleSearch()
                        if (wantImg && !uiState.enableImageGen) onToggleImageGen()
                        onInputChange(text)
                    },
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    itemsIndexed(messages, key = { _, item -> item.message.id }) { idx, item ->
                        GeminiMessageRow(
                            item = item,
                            isLastModel = idx == messages.lastIndex && item.message.role == "model",
                            isStreaming = uiState.isStreaming && idx == messages.lastIndex,
                            onCopy = { onCopyToast("已复制") },
                            onSpeak = { onSpeakMessage(item.message.contentText) },
                            onRegenerate = onRegenerate,
                            onImageClick = { previewImage = it },
                            onSaveImage = onSaveImage
                        )
                    }
                }
            }

            // Official Gemini Floating Capsule Composer
            GeminiBottomComposer(
                uiState = uiState,
                onInputChange = onInputChange,
                onOpenAttachSheet = { showAttachSheet = true },
                onRemoveAttachment = onRemovePendingAttachment,
                onToggleSearch = onToggleSearch,
                onToggleImageGen = onToggleImageGen,
                onOpenAssistants = onOpenAssistants,
                onStartMicTranscribe = { onToggleRecord("transcribe") },
                onStartVoiceDirect = { onToggleRecord("direct_audio") },
                onSend = onSend,
                onStop = onStop
            )
        }
    }

        // Official Gemini Aurora Voice Sheet Overlay
        GeminiVoiceOverlay(
            visible = uiState.isRecording || uiState.isTranscribing,
            isRecording = uiState.isRecording,
            isTranscribing = uiState.isTranscribing,
            amplitude = uiState.recordingAmplitude,
            durationSec = uiState.recordingDurationSec,
            activeVoiceMode = uiState.activeVoiceMode,
            onFinish = { onToggleRecord(null) },
            onCancel = onCancelRecord,
            onSwitchMode = onSwitchVoiceMode
        )
    }

    // Gemini Model Picker BottomSheet
    if (showModelSheet) {
        ModalBottomSheet(
            onDismissRequest = { showModelSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = geminiColors.composerBackground
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "选择你的模型",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                settings.cachedModels.forEach { m ->
                    val selected = m.id == uiState.selectedModelId
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) geminiColors.userBubbleBackground else Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable {
                                showModelSheet = false
                                onSelectModel(m)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GeminiSparkleIcon(size = 20.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = m.displayName,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 15.sp
                                )
                                if (m.description.isNotBlank()) {
                                    Text(
                                        text = m.description,
                                        fontSize = 12.5.sp,
                                        color = geminiColors.mutedText
                                    )
                                }
                            }
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "已选",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Gemini Attachment BottomSheet (+ button)
    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            containerColor = geminiColors.composerBackground
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                AttachSheetTile(
                    icon = Icons.Rounded.CameraAlt,
                    label = "相机",
                    onClick = { showAttachSheet = false; onTakePhoto() }
                )
                AttachSheetTile(
                    icon = Icons.Rounded.AddPhotoAlternate,
                    label = "图库",
                    onClick = { showAttachSheet = false; onPickImage() }
                )
                AttachSheetTile(
                    icon = Icons.Rounded.Description,
                    label = "文档 / 表格 / PPT",
                    onClick = { showAttachSheet = false; onPickDocument() }
                )
            }
        }
    }

    // Fullscreen image preview + Save
    previewImage?.let { img ->
        Dialog(onDismissRequest = { previewImage = null }) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = geminiColors.composerBackground
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    AsyncImage(
                        model = File(img.localPath),
                        contentDescription = img.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(420.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { onSaveImage(img.localPath, img.mimeType) }) {
                            Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("保存到相册")
                        }
                        TextButton(onClick = { previewImage = null }) { Text("关闭") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachSheetTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val geminiColors = LocalGeminiColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = geminiColors.userBubbleBackground,
            modifier = Modifier.size(62.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = label, modifier = Modifier.size(26.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun GeminiWelcomeHome(
    userName: String,
    assistants: List<AssistantPresetEntity>,
    activeAssistant: AssistantPresetEntity?,
    onSelectAssistant: (AssistantPresetEntity) -> Unit,
    onOpenAssistants: () -> Unit,
    onQuickAction: (prompt: String, search: Boolean, imageGen: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val geminiColors = LocalGeminiColors.current
    val greeting = if (userName.isNotBlank()) "你好，$userName" else "你好"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = greeting,
            style = TextStyle(
                brush = GeminiGreetingBrush,
                fontSize = 34.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-0.5).sp
            )
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "今天我可以为你做些什么？",
            fontSize = 22.sp,
            fontWeight = FontWeight.Normal,
            color = geminiColors.mutedText
        )

        Spacer(Modifier.height(28.dp))

        // Official Gemini style pill suggestions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GeminiSuggestionPill(
                icon = Icons.Rounded.Palette,
                iconTint = Color(0xFFF28B82),
                label = "创作图片",
                onClick = { onQuickAction("画一张赛博朋克风格的雨夜霓虹街景", false, true) }
            )
            GeminiSuggestionPill(
                icon = Icons.Rounded.Public,
                iconTint = Color(0xFF8AB4F8),
                label = "搜索最新资讯",
                onClick = { onQuickAction("联网帮我总结今天最重要的科技新闻", true, false) }
            )
            GeminiSuggestionPill(
                icon = Icons.Rounded.EditNote,
                iconTint = Color(0xFF81C995),
                label = "润色文案",
                onClick = { onQuickAction("帮我把下面这段话改写得更自然专业：\n", false, false) }
            )
            GeminiSuggestionPill(
                icon = Icons.Rounded.Code,
                iconTint = Color(0xFFFDD663),
                label = "编写代码",
                onClick = { onQuickAction("用 Python 帮我写一个实用脚本：", false, false) }
            )
        }

        Spacer(Modifier.height(14.dp))

        // Gems / Custom Assistants pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            assistants.take(5).forEach { preset ->
                val selected = activeAssistant?.id == preset.id
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (selected) geminiColors.chipSelectedBackground else geminiColors.chipBackground,
                    modifier = Modifier.clickable { onSelectAssistant(preset) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(preset.icon, fontSize = 14.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = preset.name,
                            fontSize = 13.sp,
                            color = if (selected) geminiColors.chipSelectedContent else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = geminiColors.chipBackground,
                modifier = Modifier.clickable { onOpenAssistants() }
            ) {
                Text(
                    text = "管理 Gems",
                    fontSize = 13.sp,
                    color = geminiColors.mutedText,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun GeminiSuggestionPill(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    onClick: () -> Unit
) {
    val geminiColors = LocalGeminiColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = geminiColors.chipBackground,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun GeminiBottomComposer(
    uiState: ChatUiState,
    onInputChange: (String) -> Unit,
    onOpenAttachSheet: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onToggleImageGen: () -> Unit,
    onOpenAssistants: () -> Unit,
    onStartMicTranscribe: () -> Unit,
    onStartVoiceDirect: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val geminiColors = LocalGeminiColors.current
    val hasContent = uiState.inputText.isNotBlank() || uiState.pendingAttachments.isNotEmpty()

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = geminiColors.composerBackground,
        border = BorderStroke(0.5.dp, geminiColors.subtleBorder),
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            // Pending attachment thumbnails inside capsule
            if (uiState.pendingAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    uiState.pendingAttachments.forEach { att ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = geminiColors.userBubbleBackground
                        ) {
                            Row(
                                modifier = Modifier.padding(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (att.type == "image") {
                                    AsyncImage(
                                        model = File(att.localPath),
                                        contentDescription = att.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                    )
                                } else {
                                    Icon(
                                        if (att.type == "audio") Icons.Rounded.GraphicEq else Icons.Rounded.Description,
                                        null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(att.displayName.take(14), fontSize = 12.sp, maxLines = 1)
                                if (att.isUploading) {
                                    Spacer(Modifier.width(6.dp))
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                }
                                IconButton(
                                    onClick = { onRemoveAttachment(att.id) },
                                    modifier = Modifier.size(22.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, "移除", Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }

            // Clean borderless input field ("问 Gemini")
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                if (uiState.inputText.isEmpty()) {
                    Text(
                        text = "问 Gemini",
                        fontSize = 16.sp,
                        color = geminiColors.mutedText
                    )
                }
                BasicTextField(
                    value = uiState.inputText,
                    onValueChange = onInputChange,
                    textStyle = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                        lineHeight = 23.sp
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(8.dp))

            // Bottom action row inside capsule (+ / Search / Imagen ... Mic / Send)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenAttachSheet,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = "添加图片或文件",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.width(4.dp))

                // Compact tool toggles
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ComposerToggleChip(
                        selected = uiState.enableSearch,
                        icon = Icons.Rounded.Public,
                        label = "联网",
                        onClick = onToggleSearch
                    )
                    ComposerToggleChip(
                        selected = uiState.enableImageGen,
                        icon = Icons.Rounded.Palette,
                        label = "生图",
                        onClick = onToggleImageGen
                    )
                    uiState.activeAssistant?.let { preset ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = geminiColors.userBubbleBackground,
                            modifier = Modifier.clickable { onOpenAssistants() }
                        ) {
                            Text(
                                text = "${preset.icon} ${preset.name}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.width(4.dp))

                // Mic button (Gemini Aurora Transcribe)
                IconButton(
                    onClick = onStartMicTranscribe,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                ) {
                    Icon(
                        Icons.Rounded.Mic,
                        contentDescription = "语音转文字",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(21.dp)
                    )
                }

                if (uiState.isStreaming) {
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onStop,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(geminiColors.userBubbleBackground)
                    ) {
                        Icon(
                            Icons.Rounded.Stop,
                            contentDescription = "停止生成",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else if (hasContent) {
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onSend,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "发送",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    // Iconic Gemini Live-style Waveform circle button (voice direct chat)
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onStartVoiceDirect,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(geminiColors.userBubbleBackground)
                    ) {
                        Icon(
                            Icons.Rounded.GraphicEq,
                            contentDescription = "语音对话",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerToggleChip(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val geminiColors = LocalGeminiColors.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) geminiColors.chipSelectedBackground else Color.Transparent,
        border = if (selected) null else BorderStroke(0.5.dp, geminiColors.subtleBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) geminiColors.chipSelectedContent else geminiColors.mutedText,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = 12.5.sp,
                color = if (selected) geminiColors.chipSelectedContent else geminiColors.mutedText
            )
        }
    }
}

@Composable
private fun GeminiMessageRow(
    item: MessageWithAttachments,
    isLastModel: Boolean,
    isStreaming: Boolean,
    onCopy: () -> Unit,
    onSpeak: () -> Unit,
    onRegenerate: () -> Unit,
    onImageClick: (AttachmentEntity) -> Unit,
    onSaveImage: (String, String) -> Unit
) {
    val geminiColors = LocalGeminiColors.current
    val msg = item.message
    val isUser = msg.role == "user"
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var showThinking by remember { mutableStateOf(false) }

    val grounding = remember(msg.groundingJson) {
        msg.groundingJson?.let {
            runCatching { groundingParser.decodeFromString<GroundingData>(it) }.getOrNull()
        }
    }

    val imageAtts = item.attachments.filter { it.type == "image" || it.type == "generated_image" }
    val fileAtts = item.attachments.filter { it.type != "image" && it.type != "generated_image" }

    if (isUser) {
        // Right-aligned soft neutral pill bubble (authentic Gemini mobile style)
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End
        ) {
            if (fileAtts.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                    fileAtts.forEach { att ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = geminiColors.userBubbleBackground
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (att.type == "audio") Icons.Rounded.GraphicEq else Icons.Rounded.Description,
                                    null,
                                    Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(att.displayName.take(24), fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            if (imageAtts.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                    imageAtts.forEach { img ->
                        AsyncImage(
                            model = File(img.localPath),
                            contentDescription = img.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(130.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onImageClick(img) }
                        )
                    }
                }
            }
            if (msg.contentText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp),
                    color = geminiColors.userBubbleBackground,
                    modifier = Modifier.widthIn(max = 310.dp)
                ) {
                    Text(
                        text = msg.contentText,
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                    )
                }
            }
        }
    } else {
        // Full-width clean Gemini response with Sparkle header (authentic Gemini style)
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 8.dp)
            ) {
                GeminiSparkleIcon(size = 22.dp, animated = isStreaming)
                if (msg.thinkingText.isNotBlank()) {
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.Transparent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { showThinking = !showThinking }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (isStreaming && msg.contentText.isBlank()) "正在思考…" else "显示思考过程",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = geminiColors.mutedText
                            )
                            Icon(
                                if (showThinking) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = geminiColors.mutedText,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else if (isStreaming && msg.contentText.isBlank()) {
                    Spacer(Modifier.width(10.dp))
                    Text("思考中…", fontSize = 13.5.sp, color = geminiColors.mutedText)
                }
            }

            // Collapsible thinking block with subtle left rail
            AnimatedVisibility(visible = showThinking && msg.thinkingText.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, bottom = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .height(20.dp)
                            .background(geminiColors.subtleBorder)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = msg.thinkingText,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        color = geminiColors.mutedText
                    )
                }
            }

            // Generated images
            if (imageAtts.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                    imageAtts.forEach { img ->
                        Box {
                            AsyncImage(
                                model = File(img.localPath),
                                contentDescription = "AI 生成图片",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { onImageClick(img) }
                            )
                            IconButton(
                                onClick = { onSaveImage(img.localPath, img.mimeType) },
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(10.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.55f))
                            ) {
                                Icon(Icons.Rounded.Download, "保存到相册", tint = Color.White)
                            }
                        }
                    }
                }
            }

            if (msg.contentText.isNotBlank()) {
                MarkdownText(
                    markdown = msg.contentText,
                    onCodeCopied = onCopy
                )
            }

            // Google Search Grounding horizontal citation chips
            if (grounding != null && grounding.sources.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    grounding.sources.forEach { src ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = geminiColors.chipBackground,
                            border = BorderStroke(0.5.dp, geminiColors.subtleBorder),
                            modifier = Modifier.clickable {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.url)))
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.Public,
                                    null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = src.title.take(22),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    null,
                                    tint = geminiColors.mutedText,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Minimalist action bar below response
            if (!isStreaming && msg.contentText.isNotBlank()) {
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(msg.contentText))
                            onCopy()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.Outlined.ContentCopy,
                            "复制",
                            tint = geminiColors.mutedText,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    IconButton(
                        onClick = onSpeak,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.VolumeUp,
                            "朗读",
                            tint = geminiColors.mutedText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (isLastModel) {
                        IconButton(
                            onClick = onRegenerate,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Refresh,
                                "重新生成",
                                tint = geminiColors.mutedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
