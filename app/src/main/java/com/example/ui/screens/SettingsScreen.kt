package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.FontSizeOption
import com.example.data.RemoteConfigState
import com.example.data.SettingsState
import org.json.JSONObject
import com.example.data.TermaiNotifications
import com.example.ui.components.TermAiCardContainer
import com.example.ui.components.TermAiTopBar
import com.example.ui.theme.TermAiTheme
import java.util.Locale

@Composable
fun SettingsScreen(
    serverUrl: String,
    maskedToken: String,
    settings: SettingsState,
    onEditCredentials: () -> Unit,
    onTestConnection: () -> Unit,
    onToggleDarkTheme: (Boolean) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onSelectFontSize: (FontSizeOption) -> Unit,
    onClearCache: () -> Unit,
    onCheckUpdates: (() -> Unit)? = null,
    remoteConfigState: RemoteConfigState = RemoteConfigState(),
    onRefreshRemoteConfig: () -> Unit = {},
    onUpdateRemoteConfig: (JSONObject, String) -> Unit = { _, _ -> },
    onClearRemoteConfigFeedback: () -> Unit = {},
    agentsState: AgentsUiState = AgentsUiState(),
    onLoadAgents: () -> Unit = {},
    onSelectAgent: (String) -> Unit = {},
    onSelectAgentFile: (String) -> Unit = {},
    onSaveAgentFile: (String, String) -> Unit = { _, _ -> },
    onResolveAgentConflictReload: () -> Unit = {},
    onResolveAgentConflictOverwrite: () -> Unit = {},
    onClearAgentFeedback: () -> Unit = {},
    onUploadAgentAvatar: (ext: String, bytes: ByteArray) -> Unit = { _, _ -> },
    onResetAgentAvatar: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val releasesUrl = stringResource(R.string.github_releases_url)
    val prefs = remember { context.getSharedPreferences("termai_cli_config", Context.MODE_PRIVATE) }
    var memoryFlushEnabled by remember { mutableStateOf(prefs.getBoolean("memory_flush_enabled", true)) }
    var memoryFlushInterval by remember { mutableIntStateOf(prefs.getInt("memory_flush_interval", 15)) }
    var requestTimeoutSec by remember { mutableIntStateOf(prefs.getInt("request_timeout_sec", 60)) }
    var requestRetries by remember { mutableIntStateOf(prefs.getInt("request_retries", 2)) }
    var thinkingEnabled by remember { mutableStateOf(prefs.getBoolean("thinking_enabled", true)) }
    var hooksStrictMode by remember { mutableStateOf(prefs.getBoolean("hooks_strict_mode", true)) }
    var webSearchEnabled by remember { mutableStateOf(prefs.getBoolean("web_search_enabled", true)) }
    var mcpEnabled by remember { mutableStateOf(prefs.getBoolean("mcp_enabled", true)) }
    var agentToolsEnabled by remember { mutableStateOf(prefs.getBoolean("agent_tools_enabled", true)) }
    var subagentDefaultModel by remember { mutableStateOf(prefs.getString("subagent_default_model", "padrão") ?: "padrão") }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onToggleNotifications(granted)
    }

    val handleNotificationToggle: (Boolean) -> Unit = { enable ->
        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !TermaiNotifications.canPost(context)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onToggleNotifications(enable)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        TermAiTopBar(
            title = stringResource(R.string.nav_settings),
            trailing = {
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("settings_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // Seção: Ponte TermAI
            item(key = "section_server") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_section_server),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = onEditCredentials,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("edit_credentials_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_edit_credentials),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    TermAiCardContainer(useLowSurface = true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.conn_server_url_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = serverUrl.ifBlank { "Não configurada" },
                                    style = TermAiTheme.monoTypography.monoSm,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.conn_token_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = maskedToken,
                                    style = TermAiTheme.monoTypography.monoSm,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = settings.testStatusMessage ?: if (settings.lastTestLatencyMs > 0) {
                                        stringResource(R.string.settings_last_test_format, settings.lastTestLatencyMs)
                                    } else {
                                        stringResource(R.string.settings_no_test_yet)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                SecondarySettingsButton(
                                    label = stringResource(R.string.settings_test_connection),
                                    isLoading = settings.isTestingConnection,
                                    onClick = onTestConnection,
                                    testTag = "settings_test_connection_button",
                                )
                            }
                        }
                    }
                }
            }

            // Seção: Aparência e notificações
            item(key = "section_appearance") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_section_appearance),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TermAiCardContainer(useLowSurface = true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { onToggleDarkTheme(!settings.isDarkTheme) }
                                    .testTag("theme_toggle_row"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_dark_theme),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_dark_theme_desc),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Switch(
                                    checked = settings.isDarkTheme,
                                    onCheckedChange = onToggleDarkTheme,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = TermAiTheme.semanticColors.onAccent,
                                        checkedTrackColor = TermAiTheme.semanticColors.accent,
                                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                    modifier = Modifier.testTag("theme_switch"),
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { handleNotificationToggle(!settings.notificationsEnabled) }
                                    .testTag("notifications_toggle_row"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_notifications),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_notifications_desc),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Switch(
                                    checked = settings.notificationsEnabled,
                                    onCheckedChange = handleNotificationToggle,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = TermAiTheme.semanticColors.onAccent,
                                        checkedTrackColor = TermAiTheme.semanticColors.accent,
                                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                    modifier = Modifier.testTag("notifications_switch"),
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_font_size),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                                        .border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant,
                                            shape = RoundedCornerShape(12.dp),
                                        )
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    FontSizeSegment(
                                        label = stringResource(R.string.settings_font_small),
                                        selected = settings.fontSize == FontSizeOption.SMALL,
                                        onClick = { onSelectFontSize(FontSizeOption.SMALL) },
                                        testTag = "font_size_small",
                                        modifier = Modifier.weight(1f),
                                    )
                                    FontSizeSegment(
                                        label = stringResource(R.string.settings_font_medium),
                                        selected = settings.fontSize == FontSizeOption.MEDIUM,
                                        onClick = { onSelectFontSize(FontSizeOption.MEDIUM) },
                                        testTag = "font_size_medium",
                                        modifier = Modifier.weight(1f),
                                    )
                                    FontSizeSegment(
                                        label = stringResource(R.string.settings_font_large),
                                        selected = settings.fontSize == FontSizeOption.LARGE,
                                        onClick = { onSelectFontSize(FontSizeOption.LARGE) },
                                        testTag = "font_size_large",
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Seção: TermAI config (sincronizado ao vivo com a VPS)
            item(key = "section_termai_config") {
                TermAiConfigSection(
                    state = remoteConfigState,
                    onRefresh = onRefreshRemoteConfig,
                    onUpdate = onUpdateRemoteConfig,
                    onClearFeedback = onClearRemoteConfigFeedback,
                )
            }

            // Seção: Agentes e identidade (Fase 3 #31)
            item(key = "section_agents") {
                AgentsConfigSection(
                    state = agentsState,
                    onLoadAgents = onLoadAgents,
                    onSelectAgent = onSelectAgent,
                    onSelectFile = onSelectAgentFile,
                    onSaveFile = onSaveAgentFile,
                    onResolveConflictReload = onResolveAgentConflictReload,
                    onResolveConflictOverwrite = onResolveAgentConflictOverwrite,
                    onClearFeedback = onClearAgentFeedback,
                    onUploadAvatar = onUploadAgentAvatar,
                    onResetAvatar = onResetAgentAvatar,
                )
            }

            // Seção: Cache e aplicativo
            item(key = "section_storage") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_section_storage),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TermAiCardContainer(useLowSurface = true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_local_cache),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.settings_cache_usage_format,
                                            formatBytes(settings.cacheSizeBytes),
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                SecondarySettingsButton(
                                    label = stringResource(R.string.settings_clear_cache),
                                    onClick = onClearCache,
                                    testTag = "clear_cache_button",
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_app_version),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                SecondarySettingsButton(
                                    label = stringResource(R.string.settings_check_updates),
                                    onClick = {
                                        if (onCheckUpdates != null) {
                                            onCheckUpdates()
                                        } else {
                                            runCatching {
                                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(releasesUrl))
                                                context.startActivity(intent)
                                            }
                                        }
                                    },
                                    testTag = "check_updates_button",
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    val locale = Locale.forLanguageTag("pt-BR")
    return when {
        bytes <= 0L -> "0 KB"
        bytes < 1024L * 1024L -> "${(bytes / 1024L).coerceAtLeast(1)} KB"
        else -> String.format(locale, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}

@Composable
private fun FontSizeSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (selected) TermAiTheme.semanticColors.accent
                else MaterialTheme.colorScheme.surfaceContainerLowest
            )
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                TermAiTheme.semanticColors.onAccent
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun SecondarySettingsButton(
    label: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = !isLoading,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(testTag),
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}


@Composable
private fun TermAiConfigToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onCycle: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { if (onCycle != null && checked) onCycle() else onCheckedChange(!checked) },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = TermAiTheme.semanticColors.onAccent,
                checkedTrackColor = TermAiTheme.semanticColors.accent,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
        )
    }
}

@Composable
private fun TermAiConfigValueRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
