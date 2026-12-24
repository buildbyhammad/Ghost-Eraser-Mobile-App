package com.example.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.nio.ByteBuffer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.example.data.local.TextMaskRegionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.sin

data class VideoMetadata(
    val title: String,
    val localVideoPath: String,
    val thumbnailPath: String?,
    val durationMs: Long,
    val width: Int,
    val height: Int
)

class VideoMediaManager(private val context: Context) {

    private val videosDir: File
        get() = File(context.filesDir, "videos").apply { mkdirs() }

    private val thumbnailsDir: File
        get() = File(context.filesDir, "thumbnails").apply { mkdirs() }

    private val exportsDir: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    fun createWorkingVideoFile(prefix: String = "clip"): File {
        return File(videosDir, "${prefix}_${System.currentTimeMillis()}.mp4")
    }

    fun createExportOutputFile(projectTitle: String): File {
        val safeName = projectTitle
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(28)
            .ifBlank { "ghost_clip" }
        return File(exportsDir, "${safeName}_clean_${System.currentTimeMillis()}.mp4")
    }

    suspend fun importFromUri(uri: Uri): Result<VideoMetadata> = withContext(Dispatchers.IO) {
        runCatching {
            val rawName = queryDisplayName(uri) ?: "Studio Clip"
            val title = rawName.substringBeforeLast('.').ifBlank { "Studio Clip" }
            val destFile = createWorkingVideoFile("import")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: throw IllegalStateException("Could not open selected video file")

            extractMetadata(destFile, title)
        }
    }

    suspend fun extractMetadata(videoFile: File, fallbackTitle: String): VideoMetadata =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            var durationMs = 5000L
            var width = 720
            var height = 1280
            var thumbPath: String? = null

            try {
                retriever.setDataSource(videoFile.absolutePath)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.coerceAtLeast(500L) ?: 5000L
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 720
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 1280
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
                if (rotation == 90 || rotation == 270) {
                    width = rawH
                    height = rawW
                } else {
                    width = rawW
                    height = rawH
                }

                val frameTimeUs = (durationMs * 1000L / 4L).coerceAtLeast(0L)
                val thumb = retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (thumb != null) {
                    val thumbFile = File(thumbnailsDir, "${videoFile.nameWithoutExtension}.jpg")
                    val scaled = scaleBitmapForThumbnail(thumb, 420)
                    FileOutputStream(thumbFile).use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 84, out)
                    }
                    if (scaled !== thumb) scaled.recycle()
                    thumb.recycle()
                    thumbPath = thumbFile.absolutePath
                }
            } finally {
                runCatching { retriever.release() }
            }

            VideoMetadata(
                title = fallbackTitle,
                localVideoPath = videoFile.absolutePath,
                thumbnailPath = thumbPath,
                durationMs = durationMs,
                width = width,
                height = height
            )
        }

    suspend fun extractFilmstrip(
        videoPath: String,
        durationMs: Long,
        frameCount: Int = 10
    ): List<Bitmap> = withContext(Dispatchers.Default) {
        val result = mutableListOf<Bitmap>()
        val retriever = MediaMetadataRetriever()
        val safeDuration = durationMs.coerceAtLeast(500L)
        try {
            retriever.setDataSource(videoPath)
            for (i in 0 until frameCount) {
                val timeUs = ((safeDuration.toDouble() * i / frameCount) * 1000.0).toLong()
                val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (raw != null) {
                    val scaled = scaleBitmapForThumbnail(raw, 140)
                    if (scaled !== raw) raw.recycle()
                    result.add(scaled)
                }
            }
        } catch (_: Exception) {
            // Keep partial filmstrip if decoding a single keyframe fails
        } finally {
            runCatching { retriever.release() }
        }
        result
    }

    @OptIn(UnstableApi::class)
    suspend fun exportOnDeviceWithMedia3(
        inputVideoPath: String,
        masks: List<TextMaskRegionEntity>,
        outputFile: File,
        featherPx: Int = 9,
        dilatePx: Int = 6,
        smoothMode: Int = 0,
        onProgress: (Float, String) -> Unit
    ): Result<File> = withContext(Dispatchers.Main) {
        runCatching {
            if (outputFile.exists()) outputFile.delete()
            outputFile.parentFile?.mkdirs()

            val holder = InpaintShaderStateHolder(
                InpaintShaderState(
                    masks = masks.filter { it.isEnabled },
                    isErasePreviewEnabled = true,
                    isCompareMode = false,
                    featherPx = featherPx,
                    dilatePx = dilatePx,
                    smoothMode = smoothMode
                )
            )
            val glEffect = InpaintGlEffect(holder)
            val mediaItem = MediaItem.fromUri(Uri.fromFile(File(inputVideoPath)))
            val editedMediaItem = EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(emptyList(), listOf(glEffect)))
                .build()

            onProgress(0.05f, "Starting GPU shader render...")

            suspendCancellableCoroutine<File> { cont ->
                val mainHandler = Handler(Looper.getMainLooper())
                val progressHolder = ProgressHolder()
                var finished = false

                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        finished = true
                        onProgress(1f, "Export complete")
                        if (cont.isActive) cont.resume(outputFile)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        finished = true
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                }

                val transformer = Transformer.Builder(context)
                    .addListener(listener)
                    .build()

                val progressPoller = object : Runnable {
                    override fun run() {
                        if (finished || !cont.isActive) return
                        val state = transformer.getProgress(progressHolder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            val fraction = (progressHolder.progress / 100f).coerceIn(0.05f, 0.98f)
                            onProgress(fraction, "Rendering GPU shader ${(fraction * 100).toInt()}%...")
                        }
                        mainHandler.postDelayed(this, 160L)
                    }
                }

                cont.invokeOnCancellation {
                    finished = true
                    mainHandler.removeCallbacks(progressPoller)
                    mainHandler.post { runCatching { transformer.cancel() } }
                }

                transformer.start(editedMediaItem, outputFile.absolutePath)
                mainHandler.postDelayed(progressPoller, 160L)
            }
        }
    }

    suspend fun saveExportToGallery(exportFile: File, title: String): Result<Uri> =
        saveVideoToGalleryFolder(exportFile, title, suffix = "cleaned", folderName = "Ghosteraser Cleaned")

    suspend fun saveDownloadToGallery(videoFile: File, title: String): Result<Uri> =
        saveVideoToGalleryFolder(videoFile, title, suffix = "saved", folderName = "Ghosteraser")

    private suspend fun saveVideoToGalleryFolder(
        sourceFile: File,
        title: String,
        suffix: String,
        folderName: String
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val safeTitle = title
                .replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
                .take(36)
                .ifBlank { "Ghosteraser_Clip" }
            val fileName = "${safeTitle}_${suffix}_${System.currentTimeMillis()}.mp4"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(
                        MediaStore.Video.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_MOVIES}/$folderName"
                    )
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Unable to create Gallery video entry")

                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, bufferSize = 32 * 1024)
                    }
                } ?: throw IllegalStateException("Unable to write video to Gallery")

                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    sourceFile
                )
            }
        }
    }

    fun getShareUri(file: File): Uri {
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    /**
     * Real offline audio extractor using Android MediaExtractor + MediaMuxer.
     * Extracts the audio track from any picked video clip into Music/Ghosteraser Audio (.m4a).
     */
    suspend fun extractAudioToGallery(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rawName = queryDisplayName(uri)?.substringBeforeLast('.') ?: "GhostClip"
            val safeName = rawName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "GhostClip" }
            val tempAudio = File(exportsDir, "${safeName}_audio_${System.currentTimeMillis()}.m4a")
            val extractor = MediaExtractor()
            var muxer: MediaMuxer? = null
            var muxerStarted = false

            try {
                extractor.setDataSource(context, uri, null)
                var audioTrackIndex = -1
                var audioFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        audioFormat = fmt
                        break
                    }
                }
                if (audioTrackIndex < 0 || audioFormat == null) {
                    throw IllegalStateException("This video does not contain an audio track")
                }

                extractor.selectTrack(audioTrackIndex)
                muxer = MediaMuxer(tempAudio.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val outTrack = muxer.addTrack(audioFormat)
                muxer.start()
                muxerStarted = true

                val buffer = ByteBuffer.allocate(256 * 1024)
                val bufferInfo = MediaCodec.BufferInfo()
                while (true) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = extractor.sampleTime
                    bufferInfo.flags = extractor.sampleFlags
                    muxer.writeSampleData(outTrack, buffer, bufferInfo)
                    extractor.advance()
                }
            } finally {
                runCatching { extractor.release() }
                if (muxerStarted) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
            }

            val fileName = "${safeName}_audio_${System.currentTimeMillis()}.m4a"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Ghosteraser Audio")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val destUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not save audio to Music")
                resolver.openOutputStream(destUri)?.use { out ->
                    FileInputStream(tempAudio).use { input -> input.copyTo(out, 32 * 1024) }
                } ?: throw IllegalStateException("Unable to write audio stream")
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
                runCatching { tempAudio.delete() }
            }
            "Saved $fileName to Music/Ghosteraser Audio"
        }
    }

    /**
     * Synthesizes a real 5.5-second 720x1280 H.264 MP4 clip with animated gradient scenes
     * and crisp burned-in captions so users can immediately test ML Kit OCR detection,
     * live OpenGL text erasure, timeline trimming, and Media3 export without needing gallery media.
     */
    suspend fun createSampleCaptionVideo(): Result<VideoMetadata> = withContext(Dispatchers.Default) {
        runCatching {
            val outFile = createWorkingVideoFile("sample_demo")
            val width = 720
            val height = 1280
            val fps = 24
            val totalFrames = fps * 5 + 12 // 5.5 seconds
            val bitRate = 2_800_000

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = codec.createInputSurface()
            codec.start()

            val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            var muxerStarted = false
            val bufferInfo = MediaCodec.BufferInfo()

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(190, 12, 14, 22)
            }
            val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 54f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                setShadowLayer(8f, 0f, 3f, Color.BLACK)
            }
            val watermarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(235, 224, 248, 255)
                textSize = 36f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.LEFT
            }

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) codec.signalEndOfInputStream()
                while (true) {
                    val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIndex >= 0 -> {
                            val encodedData = codec.getOutputBuffer(outIndex)
                            if (encodedData != null && bufferInfo.size > 0 && muxerStarted) {
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                    encodedData.position(bufferInfo.offset)
                                    encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                    muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                                }
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                break
                            }
                        }
                    }
                }
            }

            try {
                for (frameIdx in 0 until totalFrames) {
                    val tSec = frameIdx.toFloat() / fps.toFloat()
                    val canvas: Canvas = inputSurface.lockCanvas(null)
                    try {
                        val shift = (sin(tSec * 1.1) * 140.0).toFloat()
                        bgPaint.shader = LinearGradient(
                            0f, 0f, width.toFloat(), height.toFloat(),
                            intArrayOf(
                                Color.rgb(18, 28, 52),
                                Color.rgb(28, 22, 62),
                                Color.rgb(12, 48, 64)
                            ),
                            floatArrayOf(0f, 0.5f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

                        // Soft atmospheric motion circles
                        orbPaint.color = Color.argb(95, 0, 229, 255)
                        canvas.drawCircle(width * 0.25f + shift, height * 0.34f, 220f, orbPaint)
                        orbPaint.color = Color.argb(85, 168, 85, 247)
                        canvas.drawCircle(width * 0.78f - shift, height * 0.58f, 260f, orbPaint)

                        // Top-left watermark across whole video
                        canvas.drawText("@GHOST_DEMO", 48f, 128f, watermarkPaint)

                        // Timed Subtitle 1 (0.2s .. 2.7s)
                        if (tSec in 0.2f..2.7f) {
                            val box = RectF(78f, height * 0.72f, width - 78f, height * 0.80f)
                            canvas.drawRoundRect(box, 22f, 22f, pillPaint)
                            canvas.drawText("AUTO DETECT CAPTIONS", width * 0.5f, box.centerY() + 18f, captionPaint)
                        }

                        // Timed Subtitle 2 (2.9s .. 5.3s)
                        if (tSec in 2.9f..5.3f) {
                            val box = RectF(92f, height * 0.72f, width - 92f, height * 0.80f)
                            canvas.drawRoundRect(box, 22f, 22f, pillPaint)
                            canvas.drawText("ERASED IN REAL TIME", width * 0.5f, box.centerY() + 18f, captionPaint)
                        }
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                    drainEncoder(false)
                }
                drainEncoder(true)
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
                runCatching { inputSurface.release() }
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }

            extractMetadata(outFile, "GhostEraser Demo Clip")
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun scaleBitmapForThumbnail(source: Bitmap, maxEdge: Int): Bitmap {
        val ratio = maxEdge.toFloat() / maxOf(source.width, source.height).coerceAtLeast(1)
        if (ratio >= 1f) return source
        val targetW = (source.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }
}
