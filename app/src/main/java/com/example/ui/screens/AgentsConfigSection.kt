package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AgentInfo
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import com.example.ui.components.AgentAvatarUiState
import com.example.ui.components.AgentAvatarView
import com.example.ui.components.TermAiCardContainer
import org.json.JSONObject

val AGENT_EDITABLE_FILES = listOf("identity.json", "user.json", "SOUL.md", "AGENTS.md")
val IDENTITY_FIELDS = listOf("nome" to "Nome", "papel" to "Papel", "tom" to "Tom de voz", "emoji" to "Emoji", "avatar" to "Avatar (caminho)")
val USER_FIELDS = listOf("nome" to "Seu nome", "como_chamar" to "Como prefere ser chamado", "fuso" to "Fuso horário", "preferencias" to "Preferências", "notas" to "Notas")

data class AgentConflictState(
    val serverRevision: String,
    val serverContent: String,
    val localContent: String,
)

data class AgentsUiState(
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val agents: List<AgentInfo> = emptyList(),
    val selectedAgentId: String = "main",
    val selectedFile: String = "identity.json",
    val content: String = "",
    val revision: String = "",
    val conflict: AgentConflictState? = null,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null,
    val avatar: AgentAvatarUiState = AgentAvatarUiState(),
)

fun parseJsonFields(raw: String, keys: List<String>): Map<String, String> {
    val obj = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrDefault(JSONObject())
    return keys.associateWith { obj.optString(it, "") }
}

fun buildJsonFromFields(fields: Map<String, String>, keys: List<String>): String {
    val obj = JSONObject()
    keys.forEach { k -> obj.put(k, fields[k] ?: "") }
    return obj.toString(2) + "\n"
}

@Composable
fun AgentsConfigSection(
    state: AgentsUiState,
    onLoadAgents: () -> Unit,
    onSelectAgent: (String) -> Unit,
    onSelectFile: (String) -> Unit,
    onSaveFile: (content: String, revision: String) -> Unit,
    onResolveConflictReload: () -> Unit,
    onResolveConflictOverwrite: () -> Unit,
    onClearFeedback: () -> Unit,
    onUploadAvatar: (ext: String, bytes: ByteArray) -> Unit = { _, _ -> },
    onResetAvatar: () -> Unit = {},
) {
    var draftText by remember(state.selectedAgentId, state.selectedFile, state.revision) {
        mutableStateOf(state.content)
    }
    var formFields by remember(state.selectedAgentId, state.selectedFile, state.revision) {
        val keys = when (state.selectedFile) {
            "identity.json" -> IDENTITY_FIELDS.map { it.first }
            "user.json" -> USER_FIELDS.map { it.first }
            else -> emptyList()
        }
        mutableStateOf(if (keys.isNotEmpty()) parseJsonFields(state.content, keys) else emptyMap())
    }
    var rawMode by remember(state.selectedFile) { mutableStateOf(false) }

    LaunchedEffect(state.selectedAgentId, state.selectedFile, state.content) {
        if (state.conflict == null) {
            draftText = state.content
            val keys = when (state.selectedFile) {
                "identity.json" -> IDENTITY_FIELDS.map { it.first }
                "user.json" -> USER_FIELDS.map { it.first }
                else -> emptyList()
            }
            if (keys.isNotEmpty()) {
                formFields = parseJsonFields(state.content, keys)
            }
        }
    }

    val context = LocalContext.current
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri) ?: ""
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                ?: uri.lastPathSegment?.substringAfterLast('.', "")
                ?: ""
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                onUploadAvatar(ext.ifBlank { "png" }, bytes)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TermAiCardContainer(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AgentAvatarView(
                        avatar = state.avatar,
                        size = 56.dp,
                        contentDescription = "Avatar do agente",
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Avatar do agente",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = if (state.avatar.isDefault) "Padrão (mascote do TermAI)" else "Personalizado (.${state.avatar.ext})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "SVG até 200 KB · foto até 2 MB · vídeo até 5 MB",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { avatarPicker.launch("*/*") },
                        enabled = !state.avatar.isUploading,
                    ) {
                        if (state.avatar.isUploading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Trocar avatar")
                        }
                    }
                    if (!state.avatar.isDefault) {
                        OutlinedButton(
                            onClick = onResetAvatar,
                            enabled = !state.avatar.isUploading,
                        ) {
                            Text("Voltar ao padrão")
                        }
                    }
                }
                state.avatar.feedbackMessage?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                state.avatar.errorMessage?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Agentes e identidade",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onLoadAgents, enabled = !state.isLoading && !state.isSaving) {
                Text(if (state.agents.isEmpty()) "Carregar" else "Atualizar")
            }
        }

        TermAiCardContainer(useLowSurface = true) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.isLoading && state.agents.isEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Carregando agentes da VPS...", style = MaterialTheme.typography.bodySmall)
                    }
                } else if (state.agents.isEmpty()) {
                    Text(
                        text = "Toque em Carregar para editar identidade, perfil do usuário, SOUL.md e AGENTS.md diretamente na VPS.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    // Seletor de agente
                    Text("Agente", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.agents.forEach { agent ->
                            val selected = agent.id == state.selectedAgentId
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant,
                                    )
                                    .clickable { onSelectAgent(agent.id) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = agent.name.ifBlank { agent.id },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Seletor de arquivo
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AGENT_EDITABLE_FILES.forEach { file ->
                            val selected = file == state.selectedFile
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.secondaryContainer
                                        else MaterialTheme.colorScheme.surface,
                                    )
                                    .clickable { onSelectFile(file) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = file,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Conflito de revisão (409)
                    if (state.conflict != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Conflito: este arquivo foi alterado na VPS enquanto você editava.",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text("Sua versão:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(
                                text = state.conflict.localContent.take(600),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text("Versão no servidor:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(
                                text = state.conflict.serverContent.take(600),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onResolveConflictReload) {
                                    Text("Recarregar")
                                }
                                Button(onClick = onResolveConflictOverwrite) {
                                    Text("Sobrescrever")
                                }
                            }
                        }
                    }

                    val fieldDefs = when (state.selectedFile) {
                        "identity.json" -> IDENTITY_FIELDS
                        "user.json" -> USER_FIELDS
                        else -> null
                    }

                    if (fieldDefs != null && !rawMode) {
                        fieldDefs.forEach { (key, label) ->
                            OutlinedTextField(
                                value = formFields[key] ?: "",
                                onValueChange = { v -> formFields = formFields + (key to v) },
                                label = { Text(label) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = key != "papel" && key != "notas" && key != "preferencias",
                                minLines = if (key == "papel" || key == "notas" || key == "preferencias") 2 else 1,
                                maxLines = 6,
                            )
                        }
                    } else {
                        OutlinedTextField(
                            value = draftText,
                            onValueChange = { draftText = it },
                            label = { Text(state.selectedFile) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 140.dp),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            maxLines = 14,
                        )
                    }

                    if (fieldDefs != null) {
                        TextButton(onClick = {
                            val keys = fieldDefs.map { it.first }
                            if (!rawMode) {
                                draftText = buildJsonFromFields(formFields, keys)
                            } else {
                                formFields = parseJsonFields(draftText, keys)
                            }
                            rawMode = !rawMode
                        }) {
                            Text(if (rawMode) "Usar formulário" else "Editar JSON bruto")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                val toSave = if (fieldDefs != null && !rawMode) {
                                    buildJsonFromFields(formFields, fieldDefs.map { it.first })
                                } else {
                                    draftText
                                }
                                onSaveFile(toSave, state.revision)
                            },
                            enabled = !state.isSaving && !state.isLoading,
                        ) {
                            if (state.isSaving) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Salvar na VPS")
                            }
                        }
                        if (state.revision.isNotBlank()) {
                            Text(
                                text = "rev ${state.revision.take(8)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                state.feedbackMessage?.let { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = onClearFeedback) { Text("OK") }
                    }
                }
                state.errorMessage?.let { err ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = onClearFeedback) { Text("OK") }
                    }
                }
            }
        }
    }
}
