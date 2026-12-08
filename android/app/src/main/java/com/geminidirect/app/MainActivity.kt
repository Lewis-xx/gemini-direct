package com.geminidirect.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geminidirect.app.ui.assistants.AssistantsScreen
import com.geminidirect.app.ui.chat.ChatScreen
import com.geminidirect.app.ui.chat.MainViewModel
import com.geminidirect.app.ui.drawer.DrawerContent
import com.geminidirect.app.ui.settings.SettingsScreen
import com.geminidirect.app.ui.theme.GeminiDirectTheme
import kotlinx.coroutines.launch
import java.io.File

private enum class AppScreen { Chat, Assistants, Settings }

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val settings by viewModel.userSettings.collectAsStateWithLifecycle()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val conversations by viewModel.conversations.collectAsStateWithLifecycle()
            val activeConvId by viewModel.activeConversationId.collectAsStateWithLifecycle()
            val messages by viewModel.messages.collectAsStateWithLifecycle()
            val assistants by viewModel.assistants.collectAsStateWithLifecycle()

            var currentScreen by remember { mutableStateOf(AppScreen.Chat) }
            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
            val scope = rememberCoroutineScope()
            val snackbarHostState = remember { SnackbarHostState() }
            var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
            var pendingVoiceMode by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(Unit) {
                viewModel.toastEvents.collect { msg ->
                    snackbarHostState.showSnackbar(msg)
                }
            }

            // Pick image from gallery
            val imagePicker = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.PickVisualMedia()
            ) { uri ->
                if (uri != null) viewModel.addImageFromUri(uri)
            }

            // Take photo via camera
            val takePictureLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.TakePicture()
            ) { success ->
                if (success) {
                    pendingCameraUri?.let { viewModel.addImageFromUri(it) }
                }
            }

            val cameraPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    val photoFile = File(File(cacheDir, "camera").apply { mkdirs() }, "cam_${System.currentTimeMillis()}.jpg")
                    val uri = FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.fileprovider", photoFile)
                    pendingCameraUri = uri
                    takePictureLauncher.launch(uri)
                } else {
                    viewModel.emitToast("需要相机权限才能拍照提问")
                }
            }

            // Pick PDF / audio / documents
            val documentPicker = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) viewModel.addDocumentFromUri(uri)
            }

            // Microphone permission for no-GMS recording
            val audioPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    viewModel.toggleVoiceRecording(pendingVoiceMode)
                } else {
                    viewModel.emitToast("需要麦克风权限才能使用语音输入")
                }
            }

            fun launchCamera() {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    val photoFile = File(File(cacheDir, "camera").apply { mkdirs() }, "cam_${System.currentTimeMillis()}.jpg")
                    val uri = FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.fileprovider", photoFile)
                    pendingCameraUri = uri
                    takePictureLauncher.launch(uri)
                } else {
                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                }
            }

            fun launchVoice(mode: String?) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    viewModel.toggleVoiceRecording(mode)
                } else {
                    pendingVoiceMode = mode
                    audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }

            GeminiDirectTheme(darkModeSetting = settings.darkMode) {
                Box(modifier = Modifier.fillMaxSize()) {
                    when (currentScreen) {
                        AppScreen.Chat -> {
                            ModalNavigationDrawer(
                                drawerState = drawerState,
                                drawerContent = {
                                    DrawerContent(
                                        conversations = conversations,
                                        activeConversationId = activeConvId,
                                        onNewChat = {
                                            viewModel.startNewChat()
                                            scope.launch { drawerState.close() }
                                        },
                                        onSelectConversation = { conv ->
                                            viewModel.selectConversation(conv)
                                            scope.launch { drawerState.close() }
                                        },
                                        onDeleteConversation = { viewModel.deleteConversation(it) },
                                        onOpenAssistants = {
                                            scope.launch { drawerState.close() }
                                            currentScreen = AppScreen.Assistants
                                        },
                                        onOpenSettings = {
                                            scope.launch { drawerState.close() }
                                            currentScreen = AppScreen.Settings
                                        }
                                    )
                                }
                            ) {
                                ChatScreen(
                                    uiState = uiState,
                                    settings = settings,
                                    messages = messages,
                                    assistants = assistants,
                                    onOpenDrawer = { scope.launch { drawerState.open() } },
                                    onOpenSettings = { currentScreen = AppScreen.Settings },
                                    onOpenAssistants = { currentScreen = AppScreen.Assistants },
                                    onNewChat = { viewModel.startNewChat() },
                                    onSelectAssistant = { viewModel.startNewChat(it) },
                                    onSelectModel = { viewModel.selectModel(it) },
                                    onInputChange = { viewModel.updateInputText(it) },
                                    onSend = { viewModel.sendMessage() },
                                    onStop = { viewModel.stopGeneration() },
                                    onRegenerate = { viewModel.regenerateLastResponse() },
                                    onToggleSearch = { viewModel.toggleSearch() },
                                    onToggleImageGen = { viewModel.toggleImageGen() },
                                    onPickImage = {
                                        imagePicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    onTakePhoto = { launchCamera() },
                                    onPickDocument = {
                                        documentPicker.launch(arrayOf("*/*"))
                                    },
                                    onRemovePendingAttachment = { viewModel.removePendingAttachment(it) },
                                    onToggleRecord = { mode -> launchVoice(mode) },
                                    onCancelRecord = { viewModel.cancelVoiceRecording() },
                                    onSwitchVoiceMode = { viewModel.switchActiveVoiceMode() },
                                    onSpeakMessage = { viewModel.speakMessage(it) },
                                    onSaveImage = { path, mime -> viewModel.saveImageToGallery(path, mime) },
                                    onCopyToast = { viewModel.emitToast(it) },
                                    onDownloadUpdate = {
                                        uiState.latestRelease?.let { viewModel.downloadAndInstallUpdate(it) }
                                    }
                                )
                            }
                        }

                        AppScreen.Assistants -> {
                            AssistantsScreen(
                                assistants = assistants,
                                models = settings.cachedModels,
                                onBack = { currentScreen = AppScreen.Chat },
                                onUseAssistant = { preset ->
                                    viewModel.startNewChat(preset)
                                    currentScreen = AppScreen.Chat
                                },
                                onSaveAssistant = { viewModel.saveAssistant(it) },
                                onDeleteAssistant = { viewModel.deleteAssistant(it) }
                            )
                        }

                        AppScreen.Settings -> {
                            SettingsScreen(
                                settings = settings,
                                uiState = uiState,
                                onBack = { currentScreen = AppScreen.Chat },
                                onSaveConnection = { url, tok -> viewModel.saveConnectionAndSync(url, tok) },
                                onAddBackupEndpoint = { n, u -> viewModel.addManualBackupEndpoint(n, u) },
                                onSwitchActiveEndpoint = { viewModel.switchActiveEndpoint(it) },
                                onProbeEndpoints = { viewModel.probeAllEndpoints() },
                                onRefreshBootstrap = { viewModel.refreshBootstrap(silent = false) },
                                onSetTtsMode = { viewModel.setTtsMode(it) },
                                onSetVoiceInputMode = { viewModel.setVoiceInputMode(it) },
                                onSetDarkMode = { viewModel.setDarkMode(it) },
                                onCheckUpdate = { viewModel.checkForUpdatesManually() },
                                onDownloadUpdate = {
                                    uiState.latestRelease?.let { viewModel.downloadAndInstallUpdate(it) }
                                }
                            )
                        }
                    }

                    // Global Startup / Manual Update Reminder Dialog
                    val updateRel = uiState.latestRelease
                    if (uiState.showUpdateDialog && updateRel != null && com.geminidirect.app.domain.ApkUpdater.hasNewerVersion(updateRel)) {
                        AlertDialog(
                            onDismissRequest = {
                                if (!updateRel.forceUpdate && uiState.updateProgress == null) {
                                    viewModel.dismissUpdateDialog()
                                }
                            },
                            title = { Text("发现新版本 v${updateRel.versionName}") },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("当前版本：v${BuildConfig.VERSION_NAME} → 最新版本：v${updateRel.versionName}")
                                    if (updateRel.changelog.isNotBlank()) {
                                        Text(updateRel.changelog)
                                    }
                                    uiState.updateProgress?.let { progress ->
                                        LinearProgressIndicator(
                                            progress = { progress },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Text("正在下载安装包：${(progress * 100).toInt()}%")
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    onClick = { viewModel.downloadAndInstallUpdate(updateRel) },
                                    enabled = uiState.updateProgress == null
                                ) {
                                    Text(if (uiState.updateProgress != null) "下载中..." else "立即更新")
                                }
                            },
                            dismissButton = if (!updateRel.forceUpdate && uiState.updateProgress == null) {
                                {
                                    TextButton(onClick = { viewModel.dismissUpdateDialog() }) {
                                        Text("稍后再说")
                                    }
                                }
                            } else null
                        )
                    }

                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 84.dp)
                    )
                }
            }
        }
    }
}
