package com.example.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import java.io.File

data class AgentAvatarUiState(
    val isLoading: Boolean = false,
    val isUploading: Boolean = false,
    val isDefault: Boolean = true,
    val ext: String = "",
    val mime: String = "",
    val hash: String = "",
    val sizeBytes: Int = 0,
    val bytes: ByteArray? = null,
    val localPath: String? = null,
    val tooLargeForInline: Boolean = false,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null,
)

private val AVATAR_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif")
private val AVATAR_VIDEO_EXTS = setOf("mp4", "webm")

const val MAX_AVATAR_SVG_BYTES = 200 * 1024
const val MAX_AVATAR_IMAGE_BYTES = 2 * 1024 * 1024
const val MAX_AVATAR_VIDEO_BYTES = 5 * 1024 * 1024
const val MAX_AVATAR_INLINE_BYTES = 1400 * 1024

fun normalizeAvatarExt(ext: String): String = ext.trim().lowercase().removePrefix(".")

fun avatarKindForExt(ext: String): String? {
    val e = normalizeAvatarExt(ext)
    return when {
        e == "svg" -> "svg"
        e in AVATAR_IMAGE_EXTS -> "image"
        e in AVATAR_VIDEO_EXTS -> "video"
        else -> null
    }
}

fun isSupportedAvatarExt(ext: String): Boolean = avatarKindForExt(ext) != null

fun avatarMaxBytesForKind(kind: String): Int = when (kind) {
    "svg" -> MAX_AVATAR_SVG_BYTES
    "image" -> MAX_AVATAR_IMAGE_BYTES
    "video" -> MAX_AVATAR_VIDEO_BYTES
    else -> 0
}

/**
 * Sanitização defensiva no cliente (complementa a sanitização do gateway em Lua).
 * Remove scripts, manipuladores inline on*, foreignObject e referências externas.
 */
fun sanitizeSvgForDisplay(raw: String): String {
    var out = raw
    out = out.replace(Regex("(?is)<script\\b[^>]*>.*?</script>"), "")
    out = out.replace(Regex("(?is)<script\\b[^>]*/>"), "")
    out = out.replace(Regex("(?is)<foreignObject\\b[^>]*>.*?</foreignObject>"), "")
    out = out.replace(Regex("(?is)<foreignObject\\b[^>]*/>"), "")
    out = out.replace(Regex("(?i)\\s+on[a-z0-9_-]+\\s*=\\s*\"[^\"]*\""), "")
    out = out.replace(Regex("(?i)\\s+on[a-z0-9_-]+\\s*=\\s*'[^']*'"), "")
    out = out.replace(Regex("(?i)\\s+on[a-z0-9_-]+\\s*=\\s*[^\\s>]+"), "")
    out = out.replace(Regex("(?i)javascript\\s*:"), "")
    out = out.replace(Regex("(?i)(href|xlink:href|src)\\s*=\\s*[\"']\\s*(https?:|//)[^\"']*[\"']"), "")
    return out.trim()
}

object AgentAvatarCache {
    private fun dir(context: Context): File = File(context.cacheDir, "avatars").apply { mkdirs() }

    fun readHash(context: Context, agentId: String): String {
        val f = File(dir(context), "$agentId.hash")
        return if (f.exists()) runCatching { f.readText().trim() }.getOrDefault("") else ""
    }

    fun readCached(context: Context, agentId: String): Triple<String, String, ByteArray>? {
        val meta = File(dir(context), "$agentId.meta")
        if (!meta.exists()) return null
        val parts = runCatching { meta.readText().trim().split("|") }.getOrNull() ?: return null
        if (parts.size < 2) return null
        val ext = parts[0]
        val hash = parts[1]
        val dataFile = File(dir(context), "$agentId.$ext")
        if (!dataFile.exists()) return null
        val bytes = runCatching { dataFile.readBytes() }.getOrNull() ?: return null
        return Triple(ext, hash, bytes)
    }

    fun write(context: Context, agentId: String, ext: String, hash: String, bytes: ByteArray): File {
        val d = dir(context)
        d.listFiles()?.filter { it.name.startsWith("$agentId.") }?.forEach { it.delete() }
        val dataFile = File(d, "$agentId.$ext")
        dataFile.writeBytes(bytes)
        File(d, "$agentId.hash").writeText(hash)
        File(d, "$agentId.meta").writeText("$ext|$hash")
        return dataFile
    }

    fun clear(context: Context, agentId: String) {
        val d = dir(context)
        d.listFiles()?.filter { it.name.startsWith("$agentId.") }?.forEach { it.delete() }
    }
}

@Composable
fun AgentAvatarView(
    avatar: AgentAvatarUiState,
    size: Dp,
    contentDescription: String = stringResource(R.string.app_name),
    modifier: Modifier = Modifier,
) {
    val kind = remember(avatar.isDefault, avatar.ext) {
        if (avatar.isDefault) null else avatarKindForExt(avatar.ext)
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        when {
            kind == "image" && avatar.bytes != null -> {
                val bitmap = remember(avatar.hash, avatar.bytes) {
                    runCatching { BitmapFactory.decodeByteArray(avatar.bytes, 0, avatar.bytes.size) }.getOrNull()
                }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    DefaultMascotAvatar(contentDescription = contentDescription)
                }
            }
            kind == "svg" && avatar.bytes != null -> {
                val safeSvg = remember(avatar.hash, avatar.bytes) {
                    sanitizeSvgForDisplay(String(avatar.bytes, Charsets.UTF_8))
                }
                if (safeSvg.contains("<svg", ignoreCase = true)) {
                    val html = remember(safeSvg) {
                        "<!doctype html><html><body style=\"margin:0;padding:0;background:transparent;display:flex;align-items:center;justify-content:center;width:100vw;height:100vh;overflow:hidden\">" +
                            safeSvg +
                            "</body></html>"
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                setBackgroundColor(AndroidColor.TRANSPARENT)
                                settings.javaScriptEnabled = false
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.blockNetworkLoads = true
                                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                            }
                        },
                        update = { wv ->
                            wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                        },
                    )
                } else {
                    DefaultMascotAvatar(contentDescription = contentDescription)
                }
            }
            kind == "video" && !avatar.localPath.isNullOrBlank() -> {
                val videoPath = avatar.localPath
                val videoViewRef = remember { arrayOfNulls<VideoView>(1) }
                DisposableEffect(videoPath) {
                    onDispose {
                        runCatching { videoViewRef[0]?.stopPlayback() }
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            videoViewRef[0] = this
                            setOnPreparedListener { mp ->
                                mp.isLooping = true
                                mp.setVolume(0f, 0f)
                                start()
                            }
                            setOnErrorListener { _, _, _ -> true }
                            setVideoURI(Uri.fromFile(File(videoPath)))
                        }
                    },
                    update = { vv ->
                        videoViewRef[0] = vv
                    },
                )
            }
            else -> DefaultMascotAvatar(contentDescription = contentDescription)
        }
    }
}

@Composable
private fun DefaultMascotAvatar(contentDescription: String) {
    Image(
        painter = painterResource(R.drawable.termai_mascot),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(0.84f),
    )
}
