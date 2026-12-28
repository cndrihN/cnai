package com.cndrih.cnai.ui.components.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cndrih.cnai.agent.model.AgentFileReference
import com.cndrih.cnai.agent.model.AgentFileReferenceKind
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class ChatAttachmentPreviewKind {
    Image, Video, Audio, Pdf, Word, Spreadsheet, Presentation, Directory, Other,
}

internal fun chatAttachmentPreviewKind(
    displayName: String,
    directory: Boolean = false,
): ChatAttachmentPreviewKind {
    if (directory) return ChatAttachmentPreviewKind.Directory
    return when (displayName.substringAfterLast('.', "").lowercase()) {
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif" ->
            ChatAttachmentPreviewKind.Image
        "mp4", "m4v", "mov", "mkv", "webm", "avi", "3gp" ->
            ChatAttachmentPreviewKind.Video
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma" ->
            ChatAttachmentPreviewKind.Audio
        "pdf" -> ChatAttachmentPreviewKind.Pdf
        "doc", "docx", "odt", "rtf" -> ChatAttachmentPreviewKind.Word
        "xls", "xlsx", "xlsm", "ods", "csv" -> ChatAttachmentPreviewKind.Spreadsheet
        "ppt", "pptx", "odp" -> ChatAttachmentPreviewKind.Presentation
        else -> ChatAttachmentPreviewKind.Other
    }
}


internal fun extractAssistantPreviewPaths(content: String): List<String> {
    val inlineCode = Regex("`([^`\\n]{1,2048})`")
    val supported = setOf(
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif",
        "mp4", "m4v", "mov", "mkv", "webm", "avi", "3gp",
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma",
        "pdf", "doc", "docx", "odt", "rtf", "xls", "xlsx", "xlsm", "ods", "csv",
        "ppt", "pptx", "odp",
    )
    return inlineCode.findAll(content)
        .map { it.groupValues[1].trim() }
        .filter { it.startsWith("/") && it.substringAfterLast('.', "").lowercase() in supported }
        .distinct()
        .toList()
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun AssistantLocalFilePreviews(
    content: String,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val references by produceState<List<AgentFileReference>>(
        initialValue = emptyList(),
        key1 = content,
        key2 = visible,
    ) {
        if (!visible) {
            value = emptyList()
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val allowedRoots = listOf(
                File("/storage/emulated/0").canonicalFile,
                context.filesDir.canonicalFile,
            )
            extractAssistantPreviewPaths(content).mapNotNull { rawPath ->
                runCatching {
                    val file = File(rawPath).canonicalFile
                    val allowed = allowedRoots.any { root ->
                        file.toPath().startsWith(root.toPath()) && file.path != root.path
                    }
                    if (!allowed || !file.isFile || !file.canRead()) return@runCatching null
                    AgentFileReference(
                        displayName = file.name,
                        absolutePath = file.absolutePath,
                        kind = AgentFileReferenceKind.File,
                    )
                }.getOrNull()
            }.distinctBy { it.absolutePath }
        }
    }
    if (visible && references.isNotEmpty()) {
        FlowRow(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            references.forEach { reference ->
                ChatFileAttachmentPreview(reference = reference)
            }
        }
    }
}

private data class AttachmentPreview(
    val bitmap: Bitmap? = null,
    val detail: String? = null,
)

@Composable
internal fun ChatFileAttachmentPreview(
    reference: AgentFileReference,
    modifier: Modifier = Modifier,
) {
    val kind = chatAttachmentPreviewKind(
        displayName = reference.displayName,
        directory = reference.kind == AgentFileReferenceKind.Directory,
    )
    val path = reference.absolutePath
    val preview by produceState<AttachmentPreview?>(initialValue = null, key1 = path, key2 = kind) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(path)
                if (!file.isFile || !file.canRead()) return@runCatching null
                when (kind) {
                    ChatAttachmentPreviewKind.Image -> AttachmentPreview(decodeImage(file))
                    ChatAttachmentPreviewKind.Video -> AttachmentPreview(decodeVideoFrame(file), "Video preview")
                    ChatAttachmentPreviewKind.Pdf -> AttachmentPreview(decodePdfPage(file), "PDF · first page")
                    ChatAttachmentPreviewKind.Audio -> AttachmentPreview(null, audioDuration(file))
                    else -> null
                }
            }.getOrNull()
        }
    }
    val emoji = when (kind) {
        ChatAttachmentPreviewKind.Image -> "🖼"
        ChatAttachmentPreviewKind.Video -> "🎬"
        ChatAttachmentPreviewKind.Audio -> "🎵"
        ChatAttachmentPreviewKind.Pdf -> "📄"
        ChatAttachmentPreviewKind.Word -> "W"
        ChatAttachmentPreviewKind.Spreadsheet -> "X"
        ChatAttachmentPreviewKind.Presentation -> "P"
        ChatAttachmentPreviewKind.Directory -> "📁"
        ChatAttachmentPreviewKind.Other -> "📎"
    }
    val subtitle = when (kind) {
        ChatAttachmentPreviewKind.Image -> "Image preview"
        ChatAttachmentPreviewKind.Video -> preview?.detail ?: "Video"
        ChatAttachmentPreviewKind.Audio -> listOfNotNull("Audio", preview?.detail).joinToString(" · ")
        ChatAttachmentPreviewKind.Pdf -> preview?.detail ?: "PDF document"
        ChatAttachmentPreviewKind.Word -> "Word document"
        ChatAttachmentPreviewKind.Spreadsheet -> "Spreadsheet"
        ChatAttachmentPreviewKind.Presentation -> "Presentation"
        ChatAttachmentPreviewKind.Directory -> "Folder"
        ChatAttachmentPreviewKind.Other -> "File"
    }
    val file = File(path)
    Row(
        modifier = modifier
            .widthIn(max = 280.dp)
            .heightIn(min = 62.dp)
            .size(width = 260.dp, height = 66.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(MiuixTheme.colorScheme.surface),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val bitmap = preview?.bitmap
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "${reference.displayName} preview",
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(9.dp)),
                contentScale = ContentScale.Crop,
            )
        } else {
            Column(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MiuixTheme.colorScheme.surface),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(text = emoji, style = MiuixTheme.textStyles.body2)
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = reference.displayName + if (kind == ChatAttachmentPreviewKind.Directory) "/" else "",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (file.isFile) "${subtitle} · ${formatBytes(file.length())}" else subtitle,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun decodeImage(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val sample = sampleSize(bounds.outWidth, bounds.outHeight)
    return BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        },
    )
}

private fun decodeVideoFrame(file: File): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    } finally {
        runCatching { retriever.release() }
    }
}

private fun decodePdfPage(file: File): Bitmap? {
    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    descriptor.use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            if (renderer.pageCount <= 0) return null
            renderer.openPage(0).use { page ->
                val width = 360
                val height = (width.toFloat() * page.height / page.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }
}

private fun audioDuration(file: File): String? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val millis = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        millis?.takeIf { it > 0L }?.let {
            val seconds = it / 1_000L
            "Duration ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
        }
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

private fun sampleSize(width: Int, height: Int): Int {
    var sample = 1
    while (width / sample > 720 || height / sample > 720) sample *= 2
    return sample
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1_024L -> "${bytes} B"
    bytes < 1_048_576L -> "${bytes / 1_024L} KB"
    else -> "%.1f MB".format(bytes / 1_048_576.0)
}
