package com.geminidirect.app.ui.assistants

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.geminidirect.app.data.local.AssistantPresetEntity
import com.geminidirect.app.data.remote.ModelInfo
import com.geminidirect.app.ui.theme.LocalGeminiColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantsScreen(
    assistants: List<AssistantPresetEntity>,
    models: List<ModelInfo>,
    onBack: () -> Unit,
    onUseAssistant: (AssistantPresetEntity) -> Unit,
    onSaveAssistant: (AssistantPresetEntity) -> Unit,
    onDeleteAssistant: (AssistantPresetEntity) -> Unit
) {
    val geminiColors = LocalGeminiColors.current
    var editingPreset by remember { mutableStateOf<AssistantPresetEntity?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("Gems 管理器") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                onClick = {
                    editingPreset = AssistantPresetEntity(
                        name = "",
                        icon = "✨",
                        systemPrompt = "",
                        defaultModel = models.firstOrNull { it.isDefault }?.id ?: "gemini-2.5-flash"
                    )
                }
            ) {
                Icon(Icons.Default.Add, "新建 Gem")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(assistants, key = { it.id }) { preset ->
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = geminiColors.composerBackground),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUseAssistant(preset) }
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(preset.icon, style = MaterialTheme.typography.headlineMedium)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        ) {
                            Text(preset.name, fontWeight = FontWeight.Medium)
                            Text(
                                text = preset.systemPrompt,
                                style = MaterialTheme.typography.bodySmall,
                                color = geminiColors.mutedText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${preset.defaultModel} · 联网 ${if (preset.defaultSearchEnabled) "开" else "关"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { editingPreset = preset }) {
                            Icon(Icons.Default.Edit, "编辑", tint = geminiColors.mutedText)
                        }
                        if (!preset.isBuiltin) {
                            IconButton(onClick = { onDeleteAssistant(preset) }) {
                                Icon(Icons.Default.Delete, "删除", tint = geminiColors.mutedText)
                            }
                        }
                    }
                }
            }
        }
    }

    editingPreset?.let { initial ->
        AssistantEditDialog(
            initial = initial,
            models = models,
            onDismiss = { editingPreset = null },
            onSave = {
                onSaveAssistant(it)
                editingPreset = null
            }
        )
    }
}

@Composable
private fun AssistantEditDialog(
    initial: AssistantPresetEntity,
    models: List<ModelInfo>,
    onDismiss: () -> Unit,
    onSave: (AssistantPresetEntity) -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var icon by remember { mutableStateOf(initial.icon) }
    var prompt by remember { mutableStateOf(initial.systemPrompt) }
    var modelId by remember { mutableStateOf(initial.defaultModel) }
    var searchEnabled by remember { mutableStateOf(initial.defaultSearchEnabled) }
    var temperature by remember { mutableFloatStateOf(initial.temperature) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "新建 Gem" else "编辑 Gem") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = icon,
                        onValueChange = { icon = it.take(4) },
                        label = { Text("图标") },
                        modifier = Modifier.weight(0.3f)
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("名称") },
                        modifier = Modifier.weight(0.7f)
                    )
                }
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("指令 (System Prompt)") },
                    minLines = 4,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text("默认模型 ID") },
                    supportingText = { Text("可选: ${models.joinToString { it.id }}") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("默认开启 Google 联网")
                    Switch(checked = searchEnabled, onCheckedChange = { searchEnabled = it })
                }
                Text("创造力 Temperature: ${"%.1f".format(temperature)}")
                Slider(
                    value = temperature,
                    onValueChange = { temperature = it },
                    valueRange = 0f..1.5f
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isNotBlank() && prompt.isNotBlank()) {
                        onSave(
                            initial.copy(
                                name = name.trim(),
                                icon = icon.ifBlank { "✨" },
                                systemPrompt = prompt.trim(),
                                defaultModel = modelId.trim().ifBlank { "gemini-2.5-flash" },
                                defaultSearchEnabled = searchEnabled,
                                temperature = temperature
                            )
                        )
                    }
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
