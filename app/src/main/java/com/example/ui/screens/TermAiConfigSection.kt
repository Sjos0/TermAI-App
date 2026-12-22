package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.RemoteConfigState
import com.example.data.RemoteTermAiConfig
import com.example.data.RequestConfig
import com.example.data.TermaiApi
import com.example.ui.components.TermAiCardContainer
import com.example.ui.theme.TermAiTheme
import org.json.JSONObject

private enum class ConfigDialog {
    NONE,
    FLUSH,
    REQUEST,
    THINKING,
    HOOKS,
    PERMISSIONS,
    BASH_PATTERNS,
    SKILLS,
    WEB_TOOLS,
    TOOLS,
    SUBAGENTS,
}

@Composable
fun TermAiConfigSection(
    state: RemoteConfigState,
    onRefresh: () -> Unit,
    onUpdate: (JSONObject, String) -> Unit,
    onClearFeedback: () -> Unit,
) {
    var activeDialog by remember { mutableStateOf(ConfigDialog.NONE) }
    val cfg = state.config

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "TermAI config (VPS ao vivo)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRefresh, enabled = !state.isLoading) {
                if (state.isLoading) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(if (state.isLoading) "Sincronizando..." else "Atualizar")
            }
        }

        if (state.feedbackMessage != null) {
            StatusBanner(
                text = state.feedbackMessage,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                onDismiss = onClearFeedback,
            )
        }
        if (state.errorMessage != null) {
            StatusBanner(
                text = state.errorMessage,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                onDismiss = onClearFeedback,
            )
        }

        TermAiCardContainer(useLowSurface = true) {
            if (cfg == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (state.isLoading) {
                            "Carregando configurações reais do TermAI na VPS..."
                        } else {
                            "Toque em Atualizar para ler as configurações reais do TermAI na VPS."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // 1. Memory Flush
                    LiveConfigToggleRow(
                        title = "1. Memory Flush",
                        subtitle = if (cfg.flush.enabled) {
                            "Ativo · a cada ${cfg.flush.tokens} tokens (toque p/ editar)"
                        } else {
                            "Desativado · toque p/ editar"
                        },
                        checked = cfg.flush.enabled,
                        enabled = !state.isSaving,
                        onCheckedChange = {
                            onUpdate(
                                TermaiApi.buildFlushPayload(enabled = it),
                                if (it) "Memory Flush ativado" else "Memory Flush desativado",
                            )
                        },
                        onRowClick = { activeDialog = ConfigDialog.FLUSH },
                    )
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // 2. Requisições
                    LiveConfigRow(
                        title = "2. Requisições",
                        subtitle = "Timeout ${cfg.request.timeout}s · ${cfg.request.maxRetries} tentativas · ${cfg.request.retryMode}",
                        onClick = { activeDialog = ConfigDialog.REQUEST },
                    )
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // 3. Raciocínio
                    LiveConfigToggleRow(
                        title = "3. Raciocínio",
                        subtitle = if (cfg.thinking.enabled) {
                            "Ativo · esforço ${cfg.thinking.effort} · modo ${cfg.thinking.mode}"
                        } else {
                            "Desativado · esforço ${cfg.thinking.effort}"
                        },
                        checked = cfg.thinking.enabled,
                        enabled = !state.isSaving,
                        onCheckedChange = {
                            onUpdate(
                                TermaiApi.buildThinkingPayload(enabled = it),
                                if (it) "Raciocínio ativado" else "Raciocínio desativado",
                            )
                        },
                        onRowClick = { activeDialog = ConfigDialog.THINKING },
                    )
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // 4. Hooks & Automação
                    val alwaysCount = cfg.hooks.permissions.count { it.status == "always" }
                    LiveConfigRow(
                        title = "4. Hooks & Automação",
                        subtitle = "Anti-Burrice ${cfg.hooks.maxToolRetries} · Max iter ${if (cfg.hooks.maxIter == 0) "ilimitado" else cfg.hooks.maxIter} · $alwaysCount/${cfg.hooks.permissions.size} sempre · ${cfg.hooks.bashPatterns.size} bash",
                        onClick = { activeDialog = ConfigDialog.HOOKS },
                    )
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // 5. Skills
                    LiveConfigRow(
                        title = "5. Skills",
                        subtitle = "${cfg.skills.installed.size} instalada(s) · ${cfg.skills.global.size} disponível(is)",
                        onClick = { activeDialog = ConfigDialog.SKILLS },
                    )
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // 6. Pesquisa Web
                    val providerLabel = when (cfg.webTools.provider) {
                        "duckduckgo_search" -> "DuckDuckGo"
                        "tavily_search" -> "Tavily"
                        else -> "Google"
                    }
                    LiveConfigToggleRow(
                        title = "6. Pesquisa Web",
                        subtitle = if (cfg.webTools.enabled) {
                            "Ativo · $providerLabel" + if (cfg.webTools.fallbackEnabled) " + fallback" else ""
                        } else {
                            "Desativado · provedor $providerLabel"
                        },
                        checked = cfg.webTools.enabled,
                        enabled = !state.isSaving,
                        onCheckedChange = {
                            onUpdate(
                                TermaiApi.buildWebToolsPayload(enabled = it),
                                if (it) "Pesquisa Web ativada" else "Pesquisa Web desativada",
                            )
                        },
                        onRowClick = { activeDialog = ConfigDialog.WEB_TOOLS },
                    )
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // 7. Conectores (read-only status from CLI)
                    LiveConfigRow(
                        title = "7. Conectores",
                        subtitle = "${cfg.connectors.label} — ${cfg.connectors.detail}",
                        onClick = {},
                    )
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // 8. Tools
                    val enabledTools = cfg.tools.items.count { it.enabled }
                    LiveConfigRow(
                        title = "8. Tools",
                        subtitle = "$enabledTools/${cfg.tools.items.size} ativas no agente ${cfg.tools.agentName}",
                        onClick = { activeDialog = ConfigDialog.TOOLS },
                    )
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // 9. Subagentes
                    LiveConfigRow(
                        title = "9. Subagentes",
                        subtitle = "Principal: ${cfg.subagents.primary.ifBlank { "herdar global" }} · ${cfg.subagents.fallbacks.size} fallback(s)",
                        onClick = { activeDialog = ConfigDialog.SUBAGENTS },
                    )
                }
            }
        }
    }

    if (cfg != null) {
        when (activeDialog) {
            ConfigDialog.NONE -> Unit
            ConfigDialog.FLUSH -> FlushDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.NONE },
                onSave = { enabled, tokens ->
                    activeDialog = ConfigDialog.NONE
                    onUpdate(
                        TermaiApi.buildFlushPayload(enabled = enabled, tokens = tokens),
                        "Memory Flush atualizado na VPS",
                    )
                },
            )
            ConfigDialog.REQUEST -> RequestDialog(
                cfg = cfg.request,
                onDismiss = { activeDialog = ConfigDialog.NONE },
                onSave = { updated ->
                    activeDialog = ConfigDialog.NONE
                    onUpdate(
                        TermaiApi.buildRequestPayload(updated),
                        "Configuração de requisições salva na VPS",
                    )
                },
            )
            ConfigDialog.THINKING -> ThinkingDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.NONE },
                onSave = { enabled, effort, mode ->
                    activeDialog = ConfigDialog.NONE
                    onUpdate(
                        TermaiApi.buildThinkingPayload(enabled = enabled, effort = effort, mode = mode),
                        "Raciocínio atualizado na VPS",
                    )
                },
            )
            ConfigDialog.HOOKS -> HooksDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.NONE },
                onOpenPermissions = { activeDialog = ConfigDialog.PERMISSIONS },
                onOpenBashPatterns = { activeDialog = ConfigDialog.BASH_PATTERNS },
                onSaveLimits = { retries, maxIter ->
                    activeDialog = ConfigDialog.NONE
                    onUpdate(
                        TermaiApi.buildHooksPayload(maxToolRetries = retries, maxIter = maxIter),
                        "Limites de Hooks salvos na VPS",
                    )
                },
            )
            ConfigDialog.PERMISSIONS -> PermissionsDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.HOOKS },
                onSetPermission = { tool, status ->
                    onUpdate(
                        TermaiApi.buildPermissionSetPayload(tool, status),
                        "$tool → $status",
                    )
                },
                onAllowAll = {
                    onUpdate(
                        TermaiApi.buildPermissionAllowAllPayload(),
                        "Todas as ferramentas (exceto bloqueadas) liberadas",
                    )
                },
            )
            ConfigDialog.BASH_PATTERNS -> BashPatternsDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.HOOKS },
                onAdd = { pattern ->
                    onUpdate(
                        TermaiApi.buildBashPatternPayload("add", pattern),
                        "Padrão Bash adicionado",
                    )
                },
                onRemove = { pattern ->
                    onUpdate(
                        TermaiApi.buildBashPatternPayload("remove", pattern),
                        "Padrão Bash removido",
                    )
                },
                onReset = {
                    onUpdate(
                        TermaiApi.buildBashPatternPayload("reset"),
                        "Padrões Bash resetados",
                    )
                },
            )
            ConfigDialog.SKILLS -> SkillsDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.NONE },
                onInstall = { name ->
                    onUpdate(
                        TermaiApi.buildSkillPayload("install", name),
                        "Skill $name instalada",
                    )
                },
                onUninstall = { name ->
                    onUpdate(
                        TermaiApi.buildSkillPayload("uninstall", name),
                        "Skill $name removida",
                    )
                },
            )
            ConfigDialog.WEB_TOOLS -> WebToolsDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.NONE },
                onSave = { payload ->
                    activeDialog = ConfigDialog.NONE
                    onUpdate(payload, "Pesquisa Web salva na VPS")
                },
            )
            ConfigDialog.TOOLS -> AgentToolsDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.NONE },
                onToggleTool = { name, enabled ->
                    onUpdate(
                        TermaiApi.buildToolTogglePayload(name, enabled),
                        "$name ${if (enabled) "ativada" else "desativada"}",
                    )
                },
            )
            ConfigDialog.SUBAGENTS -> SubagentsDialog(
                cfg = cfg,
                onDismiss = { activeDialog = ConfigDialog.NONE },
                onSave = { primary, fallbacks ->
                    activeDialog = ConfigDialog.NONE
                    onUpdate(
                        TermaiApi.buildSubagentsPayload(primary, fallbacks),
                        "Subagentes atualizados na VPS",
                    )
                },
            )
        }
    }
}

@Composable
private fun StatusBanner(
    text: String,
    containerColor: Color,
    contentColor: Color,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(containerColor)
            .clickable(onClick = onDismiss)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "OK",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
        )
    }
}

@Composable
private fun LiveConfigToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onRowClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onRowClick),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = TermAiTheme.semanticColors.onAccent,
                checkedTrackColor = TermAiTheme.semanticColors.accent,
            ),
        )
    }
}

@Composable
private fun LiveConfigRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun OptionPill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val bg = if (selected) TermAiTheme.semanticColors.accent else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (selected) TermAiTheme.semanticColors.onAccent else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun FlushDialog(cfg: RemoteTermAiConfig, onDismiss: () -> Unit, onSave: (Boolean, Int) -> Unit) {
    var enabled by remember { mutableStateOf(cfg.flush.enabled) }
    var tokensText by remember { mutableStateOf(cfg.flush.tokens.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Memory Flush") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Ativar Memory Flush")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                OutlinedTextField(
                    value = tokensText,
                    onValueChange = { tokensText = it.filter(Char::isDigit) },
                    label = { Text("Intervalo (tokens, mín. ${cfg.flush.minTokens})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val parsed = (tokensText.toIntOrNull() ?: cfg.flush.defaultTokens).coerceAtLeast(cfg.flush.minTokens)
                onSave(enabled, parsed)
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun RequestDialog(cfg: RequestConfig, onDismiss: () -> Unit, onSave: (RequestConfig) -> Unit) {
    var timeout by remember { mutableStateOf(cfg.timeout.toString()) }
    var idleTimeout by remember { mutableStateOf(cfg.idleTimeout.toString()) }
    var maxRetries by remember { mutableStateOf(cfg.maxRetries.toString()) }
    var retryMode by remember { mutableStateOf(cfg.retryMode) }
    var retryMax by remember { mutableStateOf(cfg.retryMax.toString()) }
    var retryStatic by remember { mutableStateOf(cfg.retryStatic.toString()) }
    var mode by remember { mutableStateOf(cfg.mode) }
    var waitTimeout by remember { mutableStateOf(cfg.waitTimeout.toString()) }
    var effort by remember { mutableStateOf(cfg.reasoningEffort) }
    var fallbackTrans by remember { mutableStateOf(cfg.fallbackTransparency) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Requisições") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(value = timeout, onValueChange = { timeout = it.filter(Char::isDigit) }, label = { Text("Timeout (s)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(value = idleTimeout, onValueChange = { idleTimeout = it.filter(Char::isDigit) }, label = { Text("Idle Timeout (s)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(value = maxRetries, onValueChange = { maxRetries = it.filter(Char::isDigit) }, label = { Text("Max tentativas") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Text("Modo de retry", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OptionPill("exponential", retryMode == "exponential", { retryMode = "exponential" })
                    OptionPill("static", retryMode == "static", { retryMode = "static" })
                }
                OutlinedTextField(value = retryMax, onValueChange = { retryMax = it.filter(Char::isDigit) }, label = { Text("Retry max (s)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(value = retryStatic, onValueChange = { retryStatic = it.filter(Char::isDigit) }, label = { Text("Retry estático (s)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Text("Modo de resposta", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OptionPill("stream", mode == "stream", { mode = "stream" })
                    OptionPill("buffer", mode == "buffer", { mode = "buffer" })
                }
                OutlinedTextField(value = waitTimeout, onValueChange = { waitTimeout = it.filter(Char::isDigit) }, label = { Text("Wait timeout (s)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Text("Esforço de raciocínio", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("low", "medium", "high").forEach { e ->
                        OptionPill(e, effort == e, { effort = e })
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Transparência de fallback", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = fallbackTrans, onCheckedChange = { fallbackTrans = it })
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    RequestConfig(
                        timeout = (timeout.toIntOrNull() ?: cfg.timeout).coerceIn(5, 600),
                        idleTimeout = (idleTimeout.toIntOrNull() ?: cfg.idleTimeout).coerceIn(5, 300),
                        maxRetries = (maxRetries.toIntOrNull() ?: cfg.maxRetries).coerceIn(0, 20),
                        retryMode = retryMode,
                        retryMax = (retryMax.toIntOrNull() ?: cfg.retryMax).coerceIn(1, 300),
                        retryStatic = (retryStatic.toIntOrNull() ?: cfg.retryStatic).coerceIn(1, 120),
                        mode = mode,
                        waitTimeout = (waitTimeout.toIntOrNull() ?: cfg.waitTimeout).coerceIn(5, 300),
                        reasoningEffort = effort,
                        fallbackTransparency = fallbackTrans,
                    ),
                )
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ThinkingDialog(cfg: RemoteTermAiConfig, onDismiss: () -> Unit, onSave: (Boolean, String, String) -> Unit) {
    var enabled by remember { mutableStateOf(cfg.thinking.enabled) }
    var effort by remember { mutableStateOf(cfg.thinking.effort) }
    var mode by remember { mutableStateOf(cfg.thinking.mode) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Raciocínio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Thinking protocol")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Text("Esforço", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("low", "medium", "high").forEach { e ->
                        OptionPill(e, effort == e, { effort = e })
                    }
                }
                Text("Exibição", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OptionPill("expanded", mode == "expanded", { mode = "expanded" })
                    OptionPill("compact", mode == "compact", { mode = "compact" })
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(enabled, effort, mode) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun HooksDialog(
    cfg: RemoteTermAiConfig,
    onDismiss: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenBashPatterns: () -> Unit,
    onSaveLimits: (Int, Int) -> Unit,
) {
    var retriesText by remember { mutableStateOf(cfg.hooks.maxToolRetries.toString()) }
    var maxIterText by remember { mutableStateOf(cfg.hooks.maxIter.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hooks & Automação") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Escudo Anti-Burrice", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = retriesText,
                    onValueChange = { retriesText = it.filter(Char::isDigit) },
                    label = { Text("Max tentativas de erro (1–10)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                Text("Limites do Agente", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = maxIterText,
                    onValueChange = { maxIterText = it.filter(Char::isDigit) },
                    label = { Text("Max iterações de tools (0 = ilimitado)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                HorizontalDivider()
                OutlinedButton(onClick = onOpenPermissions, modifier = Modifier.fillMaxWidth()) {
                    Text("Gerenciar permissões (${cfg.hooks.permissions.size})")
                }
                OutlinedButton(onClick = onOpenBashPatterns, modifier = Modifier.fillMaxWidth()) {
                    Text("Padrões Bash (${cfg.hooks.bashPatterns.size})")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val r = (retriesText.toIntOrNull() ?: cfg.hooks.maxToolRetries).coerceIn(1, 10)
                val m = (maxIterText.toIntOrNull() ?: cfg.hooks.maxIter).coerceAtLeast(0)
                onSaveLimits(r, m)
            }) { Text("Salvar limites") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Voltar") } },
    )
}

@Composable
private fun PermissionsDialog(
    cfg: RemoteTermAiConfig,
    onDismiss: () -> Unit,
    onSetPermission: (String, String) -> Unit,
    onAllowAll: () -> Unit,
) {
    var confirmAllowAll by remember { mutableStateOf(false) }
    if (confirmAllowAll) {
        AlertDialog(
            onDismissRequest = { confirmAllowAll = false },
            title = { Text("Liberar todas as ferramentas?") },
            text = { Text("Define [Sempre] para todas as ferramentas, preservando as que estão explicitamente [Bloqueada].") },
            confirmButton = {
                Button(onClick = {
                    confirmAllowAll = false
                    onAllowAll()
                }) { Text("Confirmar") }
            },
            dismissButton = { TextButton(onClick = { confirmAllowAll = false }) { Text("Cancelar") } },
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hooks › Permissões") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { confirmAllowAll = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Sempre para TODAS as ferramentas")
                }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(cfg.hooks.permissions, key = { it.name }) { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OptionPill("Sempre", item.status == "always", { onSetPermission(item.name, "always") })
                                OptionPill("Perguntar", item.status == "ask", { onSetPermission(item.name, "ask") })
                                OptionPill("Bloqueada", item.status == "blocked", { onSetPermission(item.name, "blocked") })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun BashPatternsDialog(
    cfg: RemoteTermAiConfig,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onReset: () -> Unit,
) {
    var newPattern by remember { mutableStateOf("") }
    var confirmReset by remember { mutableStateOf(false) }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Limpar padrões Bash?") },
            text = { Text("Isso remove todos os padrões sempre permitidos e restaura o padrão do TermAI.") },
            confirmButton = {
                Button(onClick = {
                    confirmReset = false
                    onReset()
                }) { Text("Resetar") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancelar") } },
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hooks › Padrões Bash") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = newPattern,
                        onValueChange = { newPattern = it },
                        label = { Text("Novo padrão (ex: ls *)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            if (newPattern.isNotBlank()) {
                                onAdd(newPattern.trim())
                                newPattern = ""
                            }
                        },
                    ) { Text("Add") }
                }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (cfg.hooks.bashPatterns.isEmpty()) {
                        item {
                            Text("Nenhum padrão cadastrado.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        items(cfg.hooks.bashPatterns) { pattern ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = pattern,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { onRemove(pattern) }) { Text("Remover") }
                            }
                        }
                    }
                }
                OutlinedButton(onClick = { confirmReset = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Limpar todos os padrões (Reset)")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun SkillsDialog(
    cfg: RemoteTermAiConfig,
    onDismiss: () -> Unit,
    onInstall: (String) -> Unit,
    onUninstall: (String) -> Unit,
) {
    val installedNames = cfg.skills.installed.map { it.name }.toSet()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Skills (${cfg.skills.agentName})") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item { Text("Instaladas", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold) }
                if (cfg.skills.installed.isEmpty()) {
                    item { Text("Nenhuma skill instalada neste agente.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    items(cfg.skills.installed, key = { "in_${it.name}" }) { s ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(s.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                if (s.description.isNotBlank()) Text(s.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            TextButton(onClick = { onUninstall(s.name) }) { Text("Remover") }
                        }
                    }
                }
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Globais disponíveis", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
                val available = cfg.skills.global.filter { it.name !in installedNames }
                if (available.isEmpty()) {
                    item { Text("Nenhuma outra skill global disponível.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    items(available, key = { "gl_${it.name}" }) { s ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(s.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                if (s.description.isNotBlank()) Text(s.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Button(onClick = { onInstall(s.name) }) { Text("Instalar") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun WebToolsDialog(cfg: RemoteTermAiConfig, onDismiss: () -> Unit, onSave: (JSONObject) -> Unit) {
    val w = cfg.webTools
    var enabled by remember { mutableStateOf(w.enabled) }
    var provider by remember { mutableStateOf(w.provider) }
    var fallbackEnabled by remember { mutableStateOf(w.fallbackEnabled) }
    var googleKey by remember { mutableStateOf("") }
    var tavilyKey by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pesquisa Web") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Ativar pesquisa web")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Text("Provedor ativo", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptionPill("Google", provider == "google_grounding", { provider = "google_grounding" })
                    OptionPill("DDG", provider == "duckduckgo_search", { provider = "duckduckgo_search" })
                    OptionPill("Tavily", provider == "tavily_search", { provider = "tavily_search" })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Fallback de provedores")
                    Switch(checked = fallbackEnabled, onCheckedChange = { fallbackEnabled = it })
                }
                Text(
                    "Google Key: ${if (w.hasGoogleKey) w.googleKeyMasked else "não configurada"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(value = googleKey, onValueChange = { googleKey = it }, label = { Text("Nova Google Key (opcional)") }, singleLine = true)
                Text(
                    "Tavily Key: ${if (w.hasTavilyKey) w.tavilyKeyMasked else "não configurada"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(value = tavilyKey, onValueChange = { tavilyKey = it }, label = { Text("Nova Tavily Key (opcional)") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    TermaiApi.buildWebToolsPayload(
                        enabled = enabled,
                        provider = provider,
                        fallbackEnabled = fallbackEnabled,
                        googleKey = googleKey.ifBlank { null },
                        tavilyKey = tavilyKey.ifBlank { null },
                    ),
                )
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun AgentToolsDialog(cfg: RemoteTermAiConfig, onDismiss: () -> Unit, onToggleTool: (String, Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tools (${cfg.tools.agentName})") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(cfg.tools.items, key = { it.name }) { tool ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tool.name, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            if (tool.description.isNotBlank()) {
                                Text(tool.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Switch(checked = tool.enabled, onCheckedChange = { onToggleTool(tool.name, it) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun SubagentsDialog(cfg: RemoteTermAiConfig, onDismiss: () -> Unit, onSave: (String, List<String>) -> Unit) {
    var primary by remember { mutableStateOf(cfg.subagents.primary) }
    var fallbacksText by remember { mutableStateOf(cfg.subagents.fallbacks.joinToString("\n")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Subagentes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = primary,
                    onValueChange = { primary = it },
                    label = { Text("Modelo principal (vazio = herdar global)") },
                    singleLine = true,
                )
                if (cfg.availableModels.isNotEmpty()) {
                    Text("Modelos disponíveis:", style = MaterialTheme.typography.labelSmall)
                    cfg.availableModels.take(6).forEach { m ->
                        OptionPill(m.ref, primary == m.ref, { primary = m.ref })
                    }
                }
                OutlinedTextField(
                    value = fallbacksText,
                    onValueChange = { fallbacksText = it },
                    label = { Text("Fallbacks (1 por linha)") },
                    minLines = 2,
                    maxLines = 4,
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val fb = fallbacksText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                onSave(primary.trim(), fb)
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
