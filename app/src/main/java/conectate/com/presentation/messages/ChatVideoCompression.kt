package conectate.com.presentation.messages

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// A chat video is re-encoded only when sending it as it is would be heavy: from 16 MB and either
// larger than 720p or well above the target bitrate. 720p at 2.5 Mbps is about 19 MB per minute,
// so a phone's 4K or 1080p recording is sent and received several times faster.
internal const val CHAT_VIDEO_SHORT_SIDE = 720
internal const val CHAT_VIDEO_BITRATE_BPS = 2_500_000
private const val CHAT_VIDEO_AUDIO_BITRATE_BPS = 128_000
private const val CHAT_VIDEO_COMPRESS_FROM_BYTES = 16L * 1024L * 1024L

internal data class ChatVideoSource(val width: Int, val height: Int, val durationMs: Long, val sizeBytes: Long)

internal fun chatVideoNeedsCompression(source: ChatVideoSource): Boolean {
    if (source.sizeBytes < CHAT_VIDEO_COMPRESS_FROM_BYTES) return false
    val shortSide = minOf(source.width, source.height)
    if (shortSide <= 0) return false
    val bitrate = if (source.durationMs > 0L) source.sizeBytes * 8_000L / source.durationMs else Long.MAX_VALUE
    return shortSide > CHAT_VIDEO_SHORT_SIDE || bitrate > CHAT_VIDEO_BITRATE_BPS * 3L / 2L
}

internal fun readChatVideoSource(context: Context, uri: Uri): ChatVideoSource? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val sizeBytes = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst()) cursor.getLong(index) else null
        } ?: uri.path?.let { File(it) }?.takeIf { uri.scheme == "file" && it.isFile }?.length() ?: 0L
        ChatVideoSource(width, height, durationMs, sizeBytes)
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/**
 * Re-encodes a chat video to H.264 720p at [CHAT_VIDEO_BITRATE_BPS], optionally clipped to the
 * trimmed range, in a single pass. Transformer must be driven from the main thread. Incomplete
 * output is deleted on failure or cancellation.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal suspend fun compressChatVideo(
    context: Context,
    sourceUri: Uri,
    clipStartMs: Long? = null,
    clipEndMs: Long? = null,
): Uri = withContext(Dispatchers.Main) {
    suspendCancellableCoroutine { continuation ->
        val output = File(context.cacheDir, "message_video_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.mp4")
        val mediaItem = MediaItem.fromUri(sourceUri).buildUpon().apply {
            if (clipStartMs != null && clipEndMs != null) {
                setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clipStartMs.coerceAtLeast(0L))
                        .setEndPositionMs(clipEndMs.coerceAtLeast(clipStartMs + 500L))
                        .build(),
                )
            }
        }.build()
        val edited = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(emptyList(), listOf(Presentation.createForShortSide(CHAT_VIDEO_SHORT_SIDE))))
            .build()
        val encoders = DefaultEncoderFactory.Builder(context)
            .setEnableFallback(true)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(CHAT_VIDEO_BITRATE_BPS)
                    .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    .build(),
            )
            .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(CHAT_VIDEO_AUDIO_BITRATE_BPS).build())
            .build()
        val transformer = Transformer.Builder(context)
            .setEncoderFactory(encoders)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) {
                    if (!output.isFile || output.length() == 0L) {
                        output.delete()
                        if (continuation.isActive) continuation.resumeWithException(IOException("VIDEO_OUTPUT_EMPTY"))
                    } else if (continuation.isActive) continuation.resume(output.toUri())
                    else output.delete()
                }

                override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                    output.delete()
                    if (continuation.isActive) continuation.resumeWithException(exception)
                }
            })
            .build()
        continuation.invokeOnCancellation {
            val cancelExport = Runnable { try { transformer.cancel() } finally { output.delete() } }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) cancelExport.run()
            else android.os.Handler(android.os.Looper.getMainLooper()).post(cancelExport)
        }
        if (continuation.isActive) runCatching { transformer.start(edited, output.absolutePath) }
            .onFailure { error ->
                output.delete()
                if (continuation.isActive) continuation.resumeWithException(error)
            }
    }
}
