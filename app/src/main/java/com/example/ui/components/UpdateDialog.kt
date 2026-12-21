package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.ReleaseInfo
import com.example.data.UpdateUiState
import java.util.Locale

@Composable
fun UpdateDialog(
    state: UpdateUiState,
    onStartDownload: (ReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onOpenInstallPermission: () -> Unit,
    onInstallNow: (ReleaseInfo, java.io.File) -> Unit,
    onDismiss: () -> Unit,
) {
    when (state) {
        UpdateUiState.Idle -> Unit

        UpdateUiState.Checking -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Verificando atualizações") },
                text = {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 3.dp,
                    )
                },
                confirmButton = {
                    TextButton(onClick = onDismiss) { Text("Fechar") }
                },
            )
        }

        is UpdateUiState.UpToDate -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("App atualizado") },
                text = { Text("Você já está usando a versão mais recente (v${state.currentVersion}).") },
                confirmButton = {
                    TextButton(onClick = onDismiss) { Text("OK") }
                },
            )
        }

        is UpdateUiState.Available -> {
            val sizeLabel = if (state.release.sizeBytes > 0L) {
                "Tamanho: ${formatUpdateBytes(state.release.sizeBytes)}"
            } else {
                ""
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Nova versão disponível: v${state.release.versionName}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (sizeLabel.isNotEmpty()) {
                            Text(
                                text = sizeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (state.release.releaseNotes.isNotBlank()) {
                            Text(
                                text = state.release.releaseNotes,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            Text(
                                text = "O APK será baixado dentro do aplicativo e você confirmará a instalação no sistema.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { onStartDownload(state.release) }) {
                        Text("Baixar e atualizar")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Agora não") }
                },
            )
        }

        is UpdateUiState.Downloading -> {
            val fraction = state.progressFraction
            val pctText = fraction?.let { "${(it * 100).toInt()}%" } ?: ""
            val bytesText = if (state.totalBytes > 0L) {
                "${formatUpdateBytes(state.bytesDownloaded)} / ${formatUpdateBytes(state.totalBytes)}"
            } else {
                formatUpdateBytes(state.bytesDownloaded)
            }
            AlertDialog(
                onDismissRequest = { },
                title = { Text("Baixando v${state.release.versionName}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Text(
                            text = if (pctText.isNotEmpty()) "$pctText • $bytesText" else bytesText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = onCancelDownload) { Text("Cancelar") }
                },
            )
        }

        is UpdateUiState.NeedsInstallPermission -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Permissão necessária") },
                text = {
                    Text(
                        "Para instalar a atualização v${state.release.versionName} sem abrir o navegador, " +
                            "permita que o TermAI Remoto instale aplicativos de fontes desconhecidas. " +
                            "Ao voltar, a instalação continuará automaticamente.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = onOpenInstallPermission) {
                        Text("Abrir configurações")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Cancelar") }
                },
            )
        }

        is UpdateUiState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Pronto para instalar") },
                text = {
                    Text("A versão v${state.release.versionName} foi baixada e validada. Deseja abrir o instalador do Android?")
                },
                confirmButton = {
                    TextButton(onClick = { onInstallNow(state.release, state.apkFile) }) {
                        Text("Instalar agora")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Depois") }
                },
            )
        }

        is UpdateUiState.Error -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Atualização") },
                text = { Text(state.message) },
                confirmButton = {
                    if (state.retryRelease != null) {
                        TextButton(onClick = { onStartDownload(state.retryRelease) }) {
                            Text("Tentar novamente")
                        }
                    } else {
                        TextButton(onClick = onDismiss) { Text("Fechar") }
                    }
                },
                dismissButton = if (state.retryRelease != null) {
                    { TextButton(onClick = onDismiss) { Text("Cancelar") } }
                } else {
                    null
                },
            )
        }
    }
}

private fun formatUpdateBytes(bytes: Long): String {
    val locale = Locale.forLanguageTag("pt-BR")
    return when {
        bytes <= 0L -> "0 KB"
        bytes < 1024L * 1024L -> "${(bytes / 1024L).coerceAtLeast(1)} KB"
        else -> String.format(locale, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
