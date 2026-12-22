package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppRoute
import com.example.data.AppUpdateManager
import com.example.data.UpdateUiState
import com.example.ui.components.UpdateDialog
import com.example.data.MainTab
import com.example.data.TermAiUiState
import com.example.ui.components.TermAiBottomNavBar
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.ConnectionScreen
import com.example.ui.screens.ConversationsScreen
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.TermAiTheme
import com.example.viewmodel.TermAiViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val appViewModel: TermAiViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        intent.data?.takeIf { it.scheme == "termai" && it.host == "pair" }?.let { appViewModel.updateServerUrl(it.toString()) }
        setContent {
            val viewModel = appViewModel
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val lifecycleOwner = LocalLifecycleOwner.current
            val scope = rememberCoroutineScope()
            val updateManager = remember { AppUpdateManager(applicationContext) }
            var updateState by remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }

            LaunchedEffect(Unit) {
                val result = updateManager.checkForUpdate(BuildConfig.VERSION_NAME)
                if (result is UpdateUiState.Available) {
                    updateState = result
                }
            }

            // Fecha SSE em segundo plano e reconecta ao voltar (seção 5 do PRD)
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> viewModel.onAppBackground()
                        Lifecycle.Event.ON_START -> {
                            viewModel.onAppForeground()
                            val pending = updateState
                            if (pending is UpdateUiState.NeedsInstallPermission && updateManager.canRequestPackageInstalls()) {
                                val launched = updateManager.launchInstaller(this@MainActivity, pending.apkFile)
                                updateState = if (launched) UpdateUiState.Idle else UpdateUiState.Error("Não foi possível abrir o instalador do Android.")
                            }
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            LaunchedEffect(uiState.settings.isDarkTheme) {
                if (uiState.settings.isDarkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    )
                }
            }

            TermAiTheme(
                darkTheme = uiState.settings.isDarkTheme,
                fontScale = uiState.settings.fontSize.scale,
            ) {
                TermAiAppRoot(
                    uiState = uiState,
                    viewModel = viewModel,
                    onCheckUpdates = {
                        if (updateState !is UpdateUiState.Downloading) {
                            updateState = UpdateUiState.Checking
                            lifecycleOwner.lifecycle.let { _ -> }
                            checkUpdatesAsync(scope, updateManager) { updateState = it }
                        }
                    },
                )
                UpdateDialog(
                    state = updateState,
                    onStartDownload = { release ->
                        updateManager.startDownload(release, scope) { next ->
                            updateState = next
                            if (next is UpdateUiState.ReadyToInstall) {
                                val launched = updateManager.launchInstaller(this@MainActivity, next.apkFile)
                                if (launched) updateState = UpdateUiState.Idle
                            }
                        }
                    },
                    onCancelDownload = {
                        updateManager.cancelDownload()
                        updateState = UpdateUiState.Idle
                    },
                    onOpenInstallPermission = {
                        runCatching {
                            startActivity(updateManager.buildUnknownSourcesSettingsIntent())
                        }
                    },
                    onInstallNow = { _, apkFile ->
                        val launched = updateManager.launchInstaller(this@MainActivity, apkFile)
                        updateState = if (launched) UpdateUiState.Idle else UpdateUiState.Error("Não foi possível abrir o instalador do Android.")
                    },
                    onDismiss = { updateState = UpdateUiState.Idle },
                )
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.takeIf { it.scheme == "termai" && it.host == "pair" }?.let { appViewModel.updateServerUrl(it.toString()) }
    }
}

private fun checkUpdatesAsync(
    scope: kotlinx.coroutines.CoroutineScope,
    updateManager: AppUpdateManager,
    onResult: (UpdateUiState) -> Unit,
) {
    scope.launch {
        onResult(updateManager.checkForUpdate(BuildConfig.VERSION_NAME))
    }
}

@Composable
internal fun TermAiAppRoot(
    uiState: TermAiUiState,
    viewModel: TermAiViewModel,
    onCheckUpdates: () -> Unit = {},
) {
    AnimatedContent(
        targetState = uiState.route,
        transitionSpec = {
            fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
        },
        label = "app_route_transition",
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) { route ->
        when (route) {
            is AppRoute.Connection -> {
                ConnectionScreen(
                    connection = uiState.connection,
                    canNavigateBack = route.fromSettings,
                    onServerUrlChange = viewModel::updateServerUrl,
                    onAccessTokenChange = viewModel::updateAccessToken,
                    onConnectClick = viewModel::connectAndTest,
                    onBackClick = viewModel::navigateBack,
                )
            }

            AppRoute.MainShell -> {
                MainShellContainer(
                    uiState = uiState,
                    viewModel = viewModel,
                    onCheckUpdates = onCheckUpdates,
                )
            }

            is AppRoute.Chat -> {
                val session = uiState.sessionById(route.sessionId)
                if (session != null) {
                    ChatScreen(
                        session = session,
                        selectedModelName = uiState.selectedModel?.name ?: "TermAI",
                        draftText = uiState.chatDraft,
                        isLoadingMessages = uiState.isLoadingMessages,
                        offlineBannerMessage = uiState.offlineBannerMessage,
                        onBackClick = viewModel::navigateBack,
                        onDraftChange = viewModel::updateChatDraft,
                        onSendClick = { viewModel.sendMessage(session.id) },
                        onRetrySendClick = { msgId -> viewModel.retryMessage(session.id, msgId) },
                        onStopClick = { viewModel.stopGeneration(session.id) },
                        onApproveClick = { approvalId ->
                            viewModel.resolveApproval(session.id, approvalId, approved = true)
                        },
                        onRejectClick = { approvalId ->
                            viewModel.resolveApproval(session.id, approvalId, approved = false)
                        },
                    )
                } else {
                    MainShellContainer(
                        uiState = uiState,
                        viewModel = viewModel,
                        onCheckUpdates = onCheckUpdates,
                    )
                }
            }
        }
    }
}

@Composable
private fun MainShellContainer(
    uiState: TermAiUiState,
    viewModel: TermAiViewModel,
    onCheckUpdates: () -> Unit = {},
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            AnimatedContent(
                targetState = uiState.selectedTab,
                transitionSpec = {
                    fadeIn(animationSpec = tween(150)) togetherWith fadeOut(animationSpec = tween(120))
                },
                label = "main_tab_transition",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { tab ->
                when (tab) {
                    MainTab.CONVERSATIONS -> {
                        ConversationsScreen(
                            sessions = uiState.sessions,
                            isRefreshing = uiState.isRefreshingSessions,
                            isCreatingSession = uiState.isCreatingSession,
                            offlineBannerMessage = uiState.offlineBannerMessage,
                            lastSyncTime = uiState.lastSyncTime,
                            onRefresh = viewModel::refreshSessions,
                            onNewChatClick = viewModel::createNewConversation,
                            onSessionClick = viewModel::openSession,
                        )
                    }

                    MainTab.MODELS -> {
                        ModelsScreen(
                            models = uiState.models,
                            isLoading = uiState.isLoadingModels,
                            errorMessage = uiState.modelsError,
                            onSelectModel = viewModel::selectModel,
                            onRetry = viewModel::loadModels,
                        )
                    }

                    MainTab.SETTINGS -> {
                        SettingsScreen(
                            serverUrl = uiState.connection.serverUrl,
                            maskedToken = uiState.maskedToken,
                            settings = uiState.settings,
                            onEditCredentials = viewModel::openConnectionEditor,
                            onTestConnection = viewModel::testConnectionFromSettings,
                            onToggleDarkTheme = viewModel::toggleDarkTheme,
                            onToggleNotifications = viewModel::setNotificationsEnabled,
                            onSelectFontSize = viewModel::selectFontSize,
                            onClearCache = viewModel::clearCache,
                            onCheckUpdates = onCheckUpdates,
                            remoteConfigState = uiState.remoteConfig,
                            onRefreshRemoteConfig = viewModel::loadRemoteConfig,
                            onUpdateRemoteConfig = viewModel::updateRemoteConfig,
                            onClearRemoteConfigFeedback = viewModel::clearRemoteConfigFeedback,
                        )
                    }
                }
            }

            TermAiBottomNavBar(
                selectedTab = uiState.selectedTab,
                onSelectTab = viewModel::selectTab,
            )
        }
    }
}
