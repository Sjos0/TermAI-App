package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.AppDiagnostics
import com.example.data.ConnectionState
import com.example.data.TermaiApi
import com.example.ui.components.TermAiBrandBadge
import com.example.ui.components.TermAiCardContainer
import com.example.ui.components.TermAiIcons
import com.example.ui.theme.TermAiTheme

@Composable
fun ConnectionScreen(
    connection: ConnectionState,
    canNavigateBack: Boolean,
    onServerUrlChange: (String) -> Unit,
    onAccessTokenChange: (String) -> Unit,
    onConnectClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showToken by rememberSaveable { mutableStateOf(false) }
    var showLogs by rememberSaveable { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    val isRelayCodeInput = connection.serverUrl.startsWith("termai://pair?") ||
        TermaiApi.isRelayEndpoint(connection.serverUrl)

    if (canNavigateBack) {
        BackHandler(onBack = onBackClick)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (canNavigateBack) {
                        IconButton(
                            onClick = onBackClick,
                            modifier = Modifier
                                .testTag("connection_back_button")
                                .padding(end = 4.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = stringResource(R.string.chat_back_cd),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                    TermAiBrandBadge()
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Indicador real de status da ponte
                TermAiCardContainer(
                    modifier = Modifier.testTag("connection_status_card"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            val badgeColor = when {
                                connection.isTesting -> TermAiTheme.semanticColors.accent
                                connection.isConnected -> TermAiTheme.semanticColors.success
                                connection.errorMessage != null -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.surfaceContainerHighest
                            }
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(badgeColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                when {
                                    connection.isTesting -> CircularProgressIndicator(
                                        color = TermAiTheme.semanticColors.onAccent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    connection.isConnected -> Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = TermAiTheme.semanticColors.onSuccess,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    connection.errorMessage != null -> Icon(
                                        imageVector = TermAiIcons.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onError,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    else -> Icon(
                                        imageVector = TermAiIcons.Terminal,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = when {
                                        connection.isTesting -> stringResource(R.string.conn_status_checking)
                                        connection.isConnected -> stringResource(R.string.conn_status_connected)
                                        connection.errorMessage != null -> stringResource(R.string.conn_status_offline)
                                        else -> stringResource(R.string.conn_status_idle)
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = when {
                                        connection.isTesting -> stringResource(R.string.conn_status_sub_checking)
                                        connection.isConnected -> stringResource(
                                            R.string.conn_status_sub_format,
                                            connection.termaiVersion.ifBlank { "TermAI" },
                                            connection.latencyMs,
                                        )
                                        connection.errorMessage != null -> connection.errorMessage
                                        else -> stringResource(R.string.conn_status_sub_idle)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (connection.errorMessage != null) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                connection.isTesting -> stringResource(R.string.conn_status_testing_badge)
                                connection.isConnected -> stringResource(R.string.conn_status_online)
                                else -> ""
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.conn_credentials_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.conn_credentials_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (connection.serverUrl == "relay://saved") "Relay seguro (pareado)" else stringResource(R.string.conn_server_url_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    OutlinedTextField(
                        value = if (connection.serverUrl == "relay://saved") "Relay seguro (pareado)" else connection.serverUrl,
                        onValueChange = onServerUrlChange,
                        singleLine = true,
                        textStyle = TermAiTheme.monoTypography.monoSm.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        placeholder = {
                            Text(
                                text = stringResource(R.string.conn_server_url_placeholder),
                                style = TermAiTheme.monoTypography.monoSm,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedBorderColor = TermAiTheme.semanticColors.accent,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            cursorColor = TermAiTheme.semanticColors.accent,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_url_input"),
                    )
                    Text(
                        text = when {
                            connection.serverUrl.startsWith("termai://pair?") -> "Convite QR opcional. Informe abaixo o código de seis dígitos exibido no Gateway."
                            TermaiApi.isRelayEndpoint(connection.serverUrl) -> "Digite o código de seis dígitos exibido pelo Gateway. O app localiza o convite pelo relay; não precisa escanear QR."
                            connection.serverUrl == "relay://saved" -> "Convite e credenciais do relay estão salvos com proteção do Android."
                            else -> stringResource(R.string.conn_server_url_hint)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (isRelayCodeInput) "Código de pareamento (6 dígitos)" else stringResource(R.string.conn_token_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    OutlinedTextField(
                        value = connection.accessToken,
                        onValueChange = { value ->
                            onAccessTokenChange(if (isRelayCodeInput) value.filter(Char::isDigit).take(6) else value)
                        },
                        singleLine = true,
                        textStyle = TermAiTheme.monoTypography.monoSm.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        placeholder = {
                            Text(
                                text = if (isRelayCodeInput) "123456" else stringResource(R.string.conn_token_placeholder),
                                style = TermAiTheme.monoTypography.monoSm,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = TermAiIcons.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = {
                            if (!isRelayCodeInput) {
                                IconButton(
                                    onClick = { showToken = !showToken },
                                    modifier = Modifier.testTag("toggle_token_visibility_button"),
                                ) {
                                    Icon(
                                        imageVector = if (showToken) {
                                            TermAiIcons.VisibilityOff
                                        } else {
                                            TermAiIcons.Visibility
                                        },
                                        contentDescription = stringResource(R.string.conn_token_toggle_cd),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        },
                        visualTransformation = if (isRelayCodeInput || showToken) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (isRelayCodeInput) KeyboardType.NumberPassword else KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { onConnectClick() },
                        ),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedBorderColor = TermAiTheme.semanticColors.accent,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            cursorColor = TermAiTheme.semanticColors.accent,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("access_token_input"),
                    )
                    Text(
                        text = if (isRelayCodeInput) {
                            "Código de uso único do Gateway. O relay entrega o convite e o token ao app com segurança."
                        } else if (TermaiApi.isPairingCode(connection.accessToken.trim())) {
                            "Código de 6 dígitos detectado — será usado para parear este celular."
                        } else {
                            stringResource(R.string.conn_token_hint)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Button(
                    onClick = onConnectClick,
                    enabled = !connection.isTesting,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TermAiTheme.semanticColors.accent,
                        contentColor = TermAiTheme.semanticColors.onAccent,
                        disabledContainerColor = TermAiTheme.semanticColors.accent.copy(alpha = 0.72f),
                        disabledContentColor = TermAiTheme.semanticColors.onAccent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("connect_test_button"),
                ) {
                    AnimatedContent(
                        targetState = connection.isTesting,
                        label = "connect_btn_state",
                    ) { testing ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (testing) {
                                CircularProgressIndicator(
                                    color = TermAiTheme.semanticColors.onAccent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.conn_button_testing),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            } else {
                                Icon(
                                    imageVector = TermAiIcons.Bolt,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.conn_button_connect),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.app_protocol),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { showLogs = true },
                            modifier = Modifier.testTag("connection_logs_button"),
                        ) {
                            Text(
                                text = "Ver logs",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text(
                            text = "TermAI Remoto v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showLogs) {
        val logText = AppDiagnostics.format()
        AlertDialog(
            onDismissRequest = { showLogs = false },
            title = { Text("Logs de conexão") },
            text = {
                Text(
                    text = logText,
                    style = TermAiTheme.monoTypography.monoSm,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(logText))
                    },
                ) {
                    Text("Copiar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogs = false }) {
                    Text("Fechar")
                }
            },
        )
    }
}
