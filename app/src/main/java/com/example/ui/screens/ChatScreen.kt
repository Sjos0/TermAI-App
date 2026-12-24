package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.delay
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ApprovalStatus
import com.example.data.ChatItem
import com.example.data.ChatSession
import com.example.data.MessageSendState
import com.example.data.SessionStatus
import com.example.data.ToolIconType
import com.example.ui.components.AgentAvatarUiState
import com.example.ui.components.AgentAvatarView
import com.example.ui.components.BasicMarkdownText
import com.example.ui.components.TermAiCardContainer
import com.example.ui.components.TermAiIcons
import com.example.ui.components.TermAiMonoPill
import com.example.ui.components.TermAiOfflineBanner
import com.example.ui.theme.TermAiTheme
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    session: ChatSession,
    selectedModelName: String,
    draftText: String,
    isLoadingMessages: Boolean,
    offlineBannerMessage: String?,
    onBackClick: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSendClick: () -> Unit,
    onRetrySendClick: (String) -> Unit,
    onStopClick: () -> Unit,
    onApproveClick: (String) -> Unit,
    onRejectClick: (String) -> Unit,
    onMenuClick: (() -> Unit)? = null,
    isOffline: Boolean = false,
    showStatusBarPadding: Boolean = true,
    showNavigationBarPadding: Boolean = true,
    agentAvatar: AgentAvatarUiState = AgentAvatarUiState(),
    agentName: String = "TermAI",
    modifier: Modifier = Modifier,
) {
    if (onMenuClick == null) {
        BackHandler(onBack = onBackClick)
    }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    // Detecta se o usuário está próximo do fim para não roubar a rolagem quando ler mensagens antigas
    val isAtBottom by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            layout.totalItemsCount <= 1 || lastVisible >= layout.totalItemsCount - 2
        }
    }

    val lastMessageLength = remember(session.messages) {
        when (val last = session.messages.lastOrNull()) {
            is ChatItem.AssistantMessage -> last.text.length
            is ChatItem.UserMessage -> last.text.length
            else -> 0
        }
    }

    val isGenerating = session.status == SessionStatus.GENERATING
    // Removido o balão 'TermAI pensando...' do chat (status fica no selo superior e no botão vermelho)
    val showThinkingRow = false
    var selectedTool by remember { mutableStateOf<ChatItem.ToolExecution?>(null) }
    var showActivitiesMenu by remember { mutableStateOf(false) }
    var showActivitiesSheet by remember { mutableStateOf(false) }
    var elapsedSeconds by remember(session.id, session.thinkingStartedAtMs) { mutableLongStateOf(0L) }

    LaunchedEffect(isGenerating, session.thinkingStartedAtMs) {
        if (!isGenerating || session.thinkingStartedAtMs <= 0L) {
            elapsedSeconds = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsedSeconds = ((System.currentTimeMillis() - session.thinkingStartedAtMs) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    LaunchedEffect(session.messages.size, lastMessageLength) {
        if (session.messages.isNotEmpty() && isAtBottom) {
            if (isGenerating) {
                listState.scrollToItem(session.messages.lastIndex)
            } else {
                listState.animateScrollToItem(session.messages.lastIndex)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
        ) {
            // Cabeçalho contextual
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .then(if (showStatusBarPadding) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onMenuClick ?: onBackClick,
                            modifier = Modifier.testTag(if (onMenuClick != null) "chat_menu_button" else "chat_back_button"),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (onMenuClick != null) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_nav_sidebar),
                                            contentDescription = stringResource(R.string.chat_menu_cd),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    } else {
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
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showActivitiesMenu = true },
                            ) {
                            Text(
                                text = session.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    if (isOffline) {
                                        R.string.chat_model_subtitle_offline_format
                                    } else {
                                        R.string.chat_model_subtitle_format
                                    },
                                    selectedModelName,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOffline) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (session.activeActivityLabel.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    Text(
                                        text = session.activeActivityLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            }
                            DropdownMenu(
                                expanded = showActivitiesMenu,
                                onDismissRequest = { showActivitiesMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Atividades") },
                                    onClick = {
                                        showActivitiesMenu = false
                                        showActivitiesSheet = true
                                    },
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusBadge(status = session.status, isOffline = isOffline)
                }
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }

            // Área de mensagens com botão flutuante "Ir para o fim"
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("chat_messages_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (offlineBannerMessage != null) {
                        item(key = "chat_offline_banner") {
                            TermAiOfflineBanner(message = offlineBannerMessage)
                        }
                    }

                    if (isLoadingMessages && session.messages.isEmpty()) {
                        item(key = "loading_messages") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    } else if (session.messages.isEmpty() && !showThinkingRow) {
                        item(key = "empty_chat") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillParentMaxHeight(0.85f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                AgentAvatarView(
                                    avatar = agentAvatar,
                                    size = 84.dp,
                                    contentDescription = agentName,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                                ) {
                                    Text(
                                        text = agentName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.height(18.dp))
                                Text(
                                    text = stringResource(R.string.chat_welcome_title),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = stringResource(R.string.chat_welcome_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    } else {
                        items(
                            items = session.messages.filterNot { it is ChatItem.ToolExecution },
                            key = { it.id },
                        ) { item ->
                            when (item) {
                                is ChatItem.UserMessage -> UserMessageBubble(
                                    message = item,
                                    onRetryClick = { onRetrySendClick(item.id) },
                                )
                                is ChatItem.AssistantMessage -> AssistantMessageBubble(item)
                                is ChatItem.ToolExecution -> {
                                    ToolExecutionChip(
                                        item = item,
                                        onClick = { selectedTool = item },
                                    )
                                }
                                is ChatItem.ApprovalRequest -> ApprovalRequestCard(
                                    request = item,
                                    onApprove = { onApproveClick(item.id) },
                                    onReject = { onRejectClick(item.id) },
                                )
                            }
                        }
                    }

                    // Indicador 'TermAI pensando...' removido — mensagens do usuário ficam sempre visíveis
                }

                // Botão "Ir para o fim" se usuário rolou para cima
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isAtBottom && session.messages.isNotEmpty(),
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp),
                ) {
                    Surface(
                        onClick = {
                            coroutineScope.launch {
                                listState.animateScrollToItem(session.messages.lastIndex)
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("jump_to_bottom_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = TermAiIcons.ArrowDownward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.chat_jump_bottom),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // Rodapé: caixa de texto em formato de pílula (estilo Claude) com botão enviar/parar integrado
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .then(if (showNavigationBarPadding) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier)
                    .imePadding(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    val showStopButton = isGenerating
                    val canSend = draftText.isNotBlank() && !isGenerating && session.status != SessionStatus.WAITING_APPROVAL
                    val placeholderText = if (session.status == SessionStatus.WAITING_APPROVAL) {
                        "Responda a aprovação acima..."
                    } else {
                        stringResource(R.string.chat_input_placeholder)
                    }

                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 38.dp)
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (draftText.isEmpty()) {
                                    Text(
                                        text = placeholderText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicTextField(
                                    value = draftText,
                                    onValueChange = onDraftChange,
                                    singleLine = false,
                                    minLines = 1,
                                    maxLines = 6,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    cursorBrush = SolidColor(TermAiTheme.semanticColors.accent),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { if (canSend) onSendClick() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("chat_message_input"),
                                )
                            }
                            val buttonColor by animateColorAsState(
                                targetValue = when {
                                    showStopButton -> Color(0xFFDC2626)
                                    canSend -> TermAiTheme.semanticColors.accent
                                    else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                animationSpec = tween(180),
                                label = "send_stop_bg",
                            )
                            val buttonContentColor by animateColorAsState(
                                targetValue = when {
                                    showStopButton || canSend -> Color.White
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                },
                                animationSpec = tween(180),
                                label = "send_stop_fg",
                            )
                            Surface(
                                onClick = if (showStopButton) onStopClick else onSendClick,
                                enabled = showStopButton || canSend,
                                shape = CircleShape,
                                color = buttonColor,
                                contentColor = buttonContentColor,
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag(if (showStopButton) "stop_generation_button" else "chat_send_button"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    AnimatedContent(
                                        targetState = showStopButton,
                                        transitionSpec = {
                                            (fadeIn(tween(150)) + scaleIn(initialScale = 0.72f)) togetherWith
                                                (fadeOut(tween(120)) + scaleOut(targetScale = 0.72f))
                                        },
                                        label = "send_stop_icon_morph",
                                    ) { stopping ->
                                        if (stopping) {
                                            Box(
                                                modifier = Modifier
                                                    .size(13.dp)
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(Color.White),
                                            )
                                        } else {
                                            Icon(
                                                imageVector = TermAiIcons.ArrowUpward,
                                                contentDescription = stringResource(R.string.chat_send_cd),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showActivitiesSheet) {
        ActivitiesModalSheet(
            tasks = session.activities,
            onDismiss = { showActivitiesSheet = false },
        )
    }

    val openTool = selectedTool
    if (openTool != null) {
        ToolDetailBottomSheet(
            item = openTool,
            onDismiss = { selectedTool = null },
        )
    }
}

@Composable
private fun StatusBadge(status: SessionStatus, isOffline: Boolean = false) {
    val label = when {
        status == SessionStatus.GENERATING -> stringResource(R.string.chat_status_generating)
        status == SessionStatus.WAITING_APPROVAL -> stringResource(R.string.chat_status_waiting)
        status == SessionStatus.STOPPED -> stringResource(R.string.chat_status_stopped)
        isOffline -> stringResource(R.string.chat_status_offline)
        else -> stringResource(R.string.chat_status_online)
    }
    val textColor = when {
        status == SessionStatus.WAITING_APPROVAL -> MaterialTheme.colorScheme.tertiary
        status == SessionStatus.STOPPED || isOffline -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }

    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun UserMessageBubble(
    message: ChatItem.UserMessage,
    onRetryClick: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp))
                .background(
                    if (message.sendState == MessageSendState.FAILED) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        TermAiTheme.semanticColors.accent
                    }
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val textColor = if (message.sendState == MessageSendState.FAILED) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                TermAiTheme.semanticColors.onAccent
            }
            Text(
                text = com.example.data.TermaiApi.stripLeadingTimestamp(message.text),
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
            )
            Text(
                text = when (message.sendState) {
                    MessageSendState.SENDING -> stringResource(R.string.chat_sending_label)
                    MessageSendState.FAILED -> message.errorMessage ?: "Erro ao enviar"
                    MessageSendState.SENT -> message.timestamp
                },
                style = MaterialTheme.typography.labelMedium,
                color = textColor.copy(alpha = 0.88f),
                modifier = Modifier.align(Alignment.End),
            )
        }

        if (message.sendState == MessageSendState.FAILED) {
            TextButton(
                onClick = onRetryClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("retry_send_button_${message.id}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.chat_retry_send),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun AssistantMessageBubble(message: ChatItem.AssistantMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 330.dp)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicMarkdownText(
                markdown = message.text,
                textColor = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (message.isStreaming) {
                    stringResource(R.string.chat_streaming_label)
                } else {
                    message.timestamp
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (message.isStreaming) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun ApprovalRequestCard(
    request: ChatItem.ApprovalRequest,
    onApprove: () -> Unit,
    onReject: () -> Unit,
) {
    TermAiCardContainer(
        modifier = Modifier.testTag("approval_card_${request.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TermAiIcons.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = stringResource(R.string.approval_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.approval_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = request.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = request.command.ifBlank { "Comando não informado pela ponte." },
                        style = TermAiTheme.monoTypography.monoSm,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (request.errorMessage != null) {
                    Text(
                        text = request.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            AnimatedContent(
                targetState = request.status,
                label = "approval_resolution_state",
            ) { status ->
                when (status) {
                    ApprovalStatus.PENDING, ApprovalStatus.ERROR -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = onReject,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("approval_reject_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.approval_reject),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                            Button(
                                onClick = onApprove,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TermAiTheme.semanticColors.accent,
                                    contentColor = TermAiTheme.semanticColors.onAccent,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("approval_approve_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.approval_approve),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                    ApprovalStatus.SUBMITTING -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.approval_sending),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    ApprovalStatus.APPROVED -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(TermAiTheme.semanticColors.success)
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                                .testTag("approval_approved_banner"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.approval_approved_banner),
                                style = MaterialTheme.typography.labelLarge,
                                color = TermAiTheme.semanticColors.onSuccess,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    ApprovalStatus.REJECTED -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                                .testTag("approval_rejected_banner"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.approval_rejected_banner),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}


private fun formatElapsedLabel(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    return if (safe < 60L) {
        "${safe}s"
    } else {
        val m = safe / 60L
        val s = safe % 60L
        "${m}m ${s.toString().padStart(2, '0')}s"
    }
}

private fun toolIconVector(type: ToolIconType): ImageVector = when (type) {
    ToolIconType.TERMINAL -> TermAiIcons.Terminal
    ToolIconType.READ -> Icons.Rounded.Menu
    ToolIconType.WRITE -> Icons.Rounded.Add
    ToolIconType.EDIT -> Icons.Rounded.Edit
    ToolIconType.SEARCH -> Icons.Rounded.Search
    ToolIconType.WEB -> Icons.Rounded.Search
    ToolIconType.MEMORY -> TermAiIcons.SmartToy
    ToolIconType.SUBAGENT -> TermAiIcons.Tune
    ToolIconType.TODO -> Icons.Rounded.Check
    ToolIconType.CALCULATOR -> TermAiIcons.Bolt
    ToolIconType.BUILD -> Icons.Rounded.Build
    ToolIconType.DATABASE -> TermAiIcons.Storage
    ToolIconType.STORAGE -> TermAiIcons.Storage
}

@Composable
private fun ToolExecutionChip(
    item: ChatItem.ToolExecution,
    onClick: () -> Unit,
) {
    val label = item.toolName.ifBlank {
        item.commandText.removePrefix("usou ").trim().ifBlank { "ferramenta" }
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .animateContentSize(animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f))
            .testTag("tool_chip_${item.id}"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val statusTint = when (item.isSuccess) {
                true -> Color(0xFF22C55E)
                false -> Color(0xFFEF4444)
                null -> MaterialTheme.colorScheme.primary
            }
            Icon(
                imageVector = toolIconVector(item.iconType),
                contentDescription = label,
                tint = statusTint,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolDetailBottomSheet(
    item: ChatItem.ToolExecution,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val title = item.toolName.ifBlank {
        item.commandText.removePrefix("usou ").trim().ifBlank { "Ferramenta" }
    }
    val detailText = when {
        item.detail.isNotBlank() && title.equals("exec", ignoreCase = true) -> "$ ${item.detail.removePrefix("$ ").trim()}"
        item.detail.isNotBlank() -> item.detail
        else -> item.commandText
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = toolIconVector(item.iconType),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Detalhes da ferramenta executada",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = {
                    val copyPayload = buildString {
                        append(detailText)
                        if (item.output.isNotBlank()) {
                            append("\n\n")
                            append(item.output)
                        }
                    }
                    clipboard.setText(AnnotatedString(copyPayload))
                }) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = "Copiar",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (detailText.isNotBlank()) {
                Text(
                    text = "Comando / Parâmetros",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .padding(12.dp),
                ) {
                    Text(
                        text = detailText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            if (item.output.isNotBlank()) {
                Text(
                    text = "Saída / Resultado",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .padding(12.dp),
                ) {
                    Text(
                        text = item.output,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("Fechar")
            }
        }
    }
}
