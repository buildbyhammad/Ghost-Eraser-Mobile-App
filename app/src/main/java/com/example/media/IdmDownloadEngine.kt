package com.example.media

import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.GhostEraserDao
import com.example.data.local.VideoProjectEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Native multi-thread HTTP byte-range & HLS turbo downloader.
 * Saves downloaded videos both into the app's Clip Vault and directly into the device's
 * Gallery under Movies/Ghosteraser, and supports multi-quality variant probing.
 */
class IdmDownloadEngine(
    private val dao: GhostEraserDao,
    private val mediaManager: VideoMediaManager,
    private val colabAuthProvider: suspend () -> Pair<String, String> = { "" to "" }
) {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()

    private val okHttp: OkHttpClient = OkHttpClient.Builder()
        .dns(com.example.data.remote.ResilientHostDns())
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /**
     * Probes either an HLS master playlist (returning all resolution/bitrate variants)
     * or a direct HTTP stream (resolving exact file size and format).
     */
    suspend fun probeStreamVariants(candidate: SniffedMediaCandidate): List<SniffedMediaCandidate> =
        withContext(Dispatchers.IO) {
            val probeTask = DownloadTaskEntity(
                title = candidate.title,
                platform = candidate.platform,
                mediaUrl = candidate.url,
                refererUrl = candidate.referer,
                cookieHeader = candidate.cookieHeader,
                userAgent = candidate.userAgent,
                isHls = candidate.isHls
            )

            if (candidate.isHls || MediaSnifferParser.isHlsUrl(candidate.url)) {
                val parsed = runCatching {
                    val text = fetchText(candidate.url, probeTask)
                    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    val variants = mutableListOf<Pair<Long, SniffedMediaCandidate>>()
                    for (i in lines.indices) {
                        if (lines[i].startsWith("#EXT-X-STREAM-INF") && i + 1 < lines.size) {
                            val inf = lines[i]
                            val nextUrl = lines[i + 1]
                            if (nextUrl.startsWith("#")) continue
                            val bw = Regex("BANDWIDTH=(\\d+)").find(inf)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                            val resMatch = Regex("RESOLUTION=(\\d+)x(\\d+)").find(inf)
                            val w = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
                            val h = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull()
                            val shortEdge = if (w != null && h != null) minOf(w, h) else null
                            val quality = when {
                                shortEdge != null && shortEdge >= 2160 -> "4K UHD"
                                shortEdge != null && shortEdge >= 1080 -> "1080p HD"
                                shortEdge != null && shortEdge >= 720 -> "720p HD"
                                shortEdge != null && shortEdge >= 540 -> "540p"
                                shortEdge != null && shortEdge >= 480 -> "480p SD"
                                shortEdge != null -> "${shortEdge}p"
                                bw >= 3_000_000L -> "1080p HD"
                                bw >= 1_500_000L -> "720p HD"
                                bw > 0L -> "${bw / 1000} kbps"
                                else -> "HLS Stream"
                            }
                            val resolvedUrl = resolveRelativeUrl(candidate.url, nextUrl)
                            variants.add(
                                bw to candidate.copy(
                                    url = resolvedUrl,
                                    isHls = true,
                                    qualityLabel = quality,
                                    formatLabel = "HLS"
                                )
                            )
                        }
                    }
                    variants
                        .sortedByDescending { it.first }
                        .distinctBy { it.second.url }
                        .map { it.second }
                }.getOrDefault(emptyList())

                if (parsed.isNotEmpty()) return@withContext parsed
                return@withContext listOf(candidate)
            }

            val probe = probeRemoteStream(probeTask)
            val resolvedFormat = when {
                probe.contentType.contains("webm", ignoreCase = true) -> "WEBM"
                probe.contentType.contains("quicktime", ignoreCase = true) -> "MOV"
                probe.contentType.contains("mpegurl", ignoreCase = true) -> "HLS"
                else -> candidate.formatLabel
            }
            listOf(
                candidate.copy(
                    estimatedBytes = probe.contentLength,
                    formatLabel = resolvedFormat
                )
            )
        }

    fun enqueueAndStart(
        url: String,
        title: String,
        platform: String,
        referer: String = "",
        cookieHeader: String = "",
        userAgent: String = MediaSnifferParser.MOBILE_CHROME_UA,
        isHls: Boolean = MediaSnifferParser.isHlsUrl(url),
        qualityLabel: String = MediaSnifferParser.inferQualityLabel(url),
        formatLabel: String = MediaSnifferParser.inferFormatLabel(url)
    ) {
        engineScope.launch {
            val destFile = mediaManager.createWorkingVideoFile(if (isHls) "capture_hls" else "capture")
            val task = DownloadTaskEntity(
                title = title.ifBlank { "$platform Video" }.take(60),
                platform = platform,
                mediaUrl = url,
                refererUrl = referer,
                cookieHeader = cookieHeader,
                userAgent = userAgent.ifBlank { MediaSnifferParser.MOBILE_CHROME_UA },
                isHls = isHls,
                qualityLabel = qualityLabel,
                formatLabel = formatLabel,
                localFilePath = destFile.absolutePath,
                status = DownloadStatus.QUEUED
            )
            val id = dao.insertDownload(task)
            startTask(id)
        }
    }

    fun startTask(taskId: Long) {
        if (activeJobs[taskId]?.isActive == true) return
        val job = engineScope.launch {
            val task = dao.getDownloadById(taskId) ?: return@launch
            val outFile = File(task.localFilePath.ifBlank { mediaManager.createWorkingVideoFile("capture").absolutePath })
            outFile.parentFile?.mkdirs()

            try {
                dao.updateDownload(
                    task.copy(
                        localFilePath = outFile.absolutePath,
                        status = DownloadStatus.DOWNLOADING,
                        errorMessage = null
                    )
                )

                if (task.isHls || MediaSnifferParser.isHlsUrl(task.mediaUrl)) {
                    downloadHlsPlaylist(task.copy(localFilePath = outFile.absolutePath), outFile)
                } else {
                    downloadHttpWithMultiThread(task.copy(localFilePath = outFile.absolutePath), outFile)
                }

                if (!isActive) return@launch
                if (!outFile.exists() || outFile.length() < 4096L) {
                    throw IllegalStateException("Stream returned empty or protected response")
                }

                val meta = mediaManager.extractMetadata(outFile, task.title)
                val gallerySave = mediaManager.saveDownloadToGallery(outFile, meta.title)

                val projectId = dao.insertProject(
                    VideoProjectEntity(
                        title = meta.title,
                        localVideoPath = meta.localVideoPath,
                        thumbnailPath = meta.thumbnailPath,
                        durationMs = meta.durationMs,
                        width = meta.width,
                        height = meta.height,
                        sourceLabel = "Capture · ${task.platform}"
                    )
                )

                val latest = dao.getDownloadById(taskId) ?: task
                val finalSize = outFile.length()
                val detectedRes = if (meta.width > 0 && meta.height > 0) {
                    val shortEdge = minOf(meta.width, meta.height)
                    when {
                        shortEdge >= 2160 -> "4K"
                        shortEdge >= 1080 -> "1080p"
                        shortEdge >= 720 -> "720p"
                        shortEdge >= 480 -> "480p"
                        else -> "${shortEdge}p"
                    }
                } else {
                    latest.qualityLabel
                }

                dao.updateDownload(
                    latest.copy(
                        totalBytes = finalSize,
                        downloadedBytes = finalSize,
                        speedBytesPerSec = 0L,
                        qualityLabel = detectedRes,
                        thumbnailPath = meta.thumbnailPath,
                        savedToGallery = gallerySave.isSuccess,
                        status = DownloadStatus.COMPLETED,
                        projectId = projectId,
                        errorMessage = null
                    )
                )
            } catch (_: CancellationException) {
                val latest = dao.getDownloadById(taskId)
                if (latest != null && latest.status == DownloadStatus.DOWNLOADING) {
                    dao.updateDownload(latest.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
                }
            } catch (err: Exception) {
                val latest = dao.getDownloadById(taskId)
                if (latest != null) {
                    dao.updateDownload(
                        latest.copy(
                            status = DownloadStatus.FAILED,
                            speedBytesPerSec = 0L,
                            errorMessage = err.localizedMessage ?: "Download failed"
                        )
                    )
                }
            } finally {
                activeJobs.remove(taskId)
            }
        }
        activeJobs[taskId] = job
    }

    fun pauseTask(taskId: Long) {
        activeJobs.remove(taskId)?.cancel()
        engineScope.launch {
            val latest = dao.getDownloadById(taskId) ?: return@launch
            if (latest.status == DownloadStatus.DOWNLOADING || latest.status == DownloadStatus.QUEUED) {
                dao.updateDownload(latest.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
            }
        }
    }

    fun cancelAndDeleteTask(taskId: Long) {
        activeJobs.remove(taskId)?.cancel()
        engineScope.launch {
            val existing = dao.getDownloadById(taskId)
            dao.deleteDownloadById(taskId)
            if (existing != null && existing.projectId == null && existing.localFilePath.isNotBlank()) {
                runCatching { File(existing.localFilePath).delete() }
            }
        }
    }

    private suspend fun downloadHttpWithMultiThread(task: DownloadTaskEntity, outFile: File) {
        val probe = probeRemoteStream(task)
        val totalLength = probe.contentLength
        val supportsRange = probe.acceptsRanges && totalLength >= MULTI_THREAD_MIN_BYTES
        val threadCount = if (supportsRange) MAX_THREADS else 1

        dao.updateDownload(
            task.copy(
                totalBytes = totalLength.coerceAtLeast(0L),
                threadCount = threadCount,
                status = DownloadStatus.DOWNLOADING
            )
        )

        val downloadedAtomic = AtomicLong(0L)
        val lastReportTime = AtomicLong(System.currentTimeMillis())
        val lastReportBytes = AtomicLong(0L)

        suspend fun maybeReportProgress(force: Boolean = false) {
            val now = System.currentTimeMillis()
            val prevTime = lastReportTime.get()
            val dt = now - prevTime
            if (force || dt >= 350L) {
                if (lastReportTime.compareAndSet(prevTime, now)) {
                    val curBytes = downloadedAtomic.get()
                    val prevBytes = lastReportBytes.getAndSet(curBytes)
                    val speed = if (dt > 0L) ((curBytes - prevBytes) * 1000L / dt).coerceAtLeast(0L) else 0L
                    val latest = dao.getDownloadById(task.id) ?: return
                    if (latest.status == DownloadStatus.DOWNLOADING) {
                        dao.updateDownload(
                            latest.copy(
                                totalBytes = totalLength.coerceAtLeast(curBytes),
                                downloadedBytes = curBytes,
                                speedBytesPerSec = speed,
                                threadCount = threadCount
                            )
                        )
                    }
                }
            }
        }

        if (supportsRange) {
            RandomAccessFile(outFile, "rw").use { raf ->
                raf.setLength(totalLength)
            }
            val chunkSize = totalLength / threadCount
            coroutineScope {
                (0 until threadCount).map { idx ->
                    val startByte = idx * chunkSize
                    val endByte = if (idx == threadCount - 1) totalLength - 1 else (startByte + chunkSize - 1)
                    async(Dispatchers.IO) {
                        val req = buildHeaderRequest(task)
                            .header("Range", "bytes=$startByte-$endByte")
                            .get()
                            .build()
                        okHttp.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                throw IllegalStateException("Range chunk failed (HTTP ${resp.code})")
                            }
                            val body = resp.body ?: throw IllegalStateException("Empty range body")
                            RandomAccessFile(outFile, "rw").use { raf ->
                                raf.seek(startByte)
                                val buf = ByteArray(32 * 1024)
                                body.byteStream().use { input ->
                                    while (isActive) {
                                        val n = input.read(buf)
                                        if (n == -1) break
                                        raf.write(buf, 0, n)
                                        downloadedAtomic.addAndGet(n.toLong())
                                        maybeReportProgress()
                                    }
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
            maybeReportProgress(force = true)
        } else {
            val req = buildHeaderRequest(task).get().build()
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Server responded HTTP ${resp.code}")
                }
                val contentType = resp.header("Content-Type").orEmpty()
                if (contentType.contains("text/html", ignoreCase = true)) {
                    throw IllegalStateException("URL returned webpage instead of video stream. Open it in Phantom Capture to sniff the HD stream.")
                }
                val body = resp.body ?: throw IllegalStateException("Empty stream body")
                FileOutputStream(outFile).use { out ->
                    val buf = ByteArray(32 * 1024)
                    body.byteStream().use { input ->
                        while (kotlin.coroutines.coroutineContext.isActive) {
                            val n = input.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                            downloadedAtomic.addAndGet(n.toLong())
                            maybeReportProgress()
                        }
                    }
                    out.flush()
                }
            }
            maybeReportProgress(force = true)
        }
    }

    private suspend fun downloadHlsPlaylist(task: DownloadTaskEntity, outFile: File) {
        val playlistText = fetchText(task.mediaUrl, task)
        val lines = playlistText.lines().map { it.trim() }.filter { it.isNotEmpty() }

        val mediaPlaylistUrl = if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            var bestBw = -1L
            var bestUrl: String? = null
            for (i in lines.indices) {
                if (lines[i].startsWith("#EXT-X-STREAM-INF") && i + 1 < lines.size) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(lines[i])?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    val candidate = lines[i + 1]
                    if (!candidate.startsWith("#") && bw >= bestBw) {
                        bestBw = bw
                        bestUrl = resolveRelativeUrl(task.mediaUrl, candidate)
                    }
                }
            }
            bestUrl ?: task.mediaUrl
        } else {
            task.mediaUrl
        }

        val mediaText = if (mediaPlaylistUrl == task.mediaUrl) playlistText else fetchText(mediaPlaylistUrl, task)
        val segmentUrls = mediaText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { resolveRelativeUrl(mediaPlaylistUrl, it) }

        if (segmentUrls.isEmpty()) {
            throw IllegalStateException("HLS playlist contained no playable segments")
        }

        var writtenBytes = 0L
        var lastTick = System.currentTimeMillis()
        var lastBytes = 0L
        FileOutputStream(outFile).use { out ->
            segmentUrls.forEachIndexed { idx, segUrl ->
                val req = buildHeaderRequest(task.copy(mediaUrl = segUrl)).get().build()
                okHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HLS segment failed (HTTP ${resp.code})")
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    out.write(bytes)
                    writtenBytes += bytes.size
                }
                val now = System.currentTimeMillis()
                val dt = (now - lastTick).coerceAtLeast(1L)
                if (dt >= 300L || idx == segmentUrls.lastIndex) {
                    val speed = ((writtenBytes - lastBytes) * 1000L / dt).coerceAtLeast(0L)
                    lastTick = now
                    lastBytes = writtenBytes
                    val estTotal = ((writtenBytes.toDouble() / (idx + 1).coerceAtLeast(1)) * segmentUrls.size).toLong()
                    dao.updateDownload(
                        task.copy(
                            totalBytes = estTotal.coerceAtLeast(writtenBytes),
                            downloadedBytes = writtenBytes,
                            speedBytesPerSec = speed,
                            threadCount = 1,
                            status = DownloadStatus.DOWNLOADING
                        )
                    )
                }
            }
            out.flush()
        }
    }

    private suspend fun fetchText(url: String, task: DownloadTaskEntity): String {
        val req = buildHeaderRequest(task.copy(mediaUrl = url)).get().build()
        okHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Failed to fetch playlist (HTTP ${resp.code})")
            return resp.body?.string().orEmpty()
        }
    }

    private fun resolveRelativeUrl(baseUrl: String, relative: String): String {
        return if (relative.startsWith("http://") || relative.startsWith("https://")) {
            relative
        } else {
            runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
        }
    }

    private data class StreamProbe(
        val contentLength: Long,
        val acceptsRanges: Boolean,
        val contentType: String = ""
    )

    private suspend fun probeRemoteStream(task: DownloadTaskEntity): StreamProbe {
        return runCatching {
            val headReq = buildHeaderRequest(task).head().build()
            okHttp.newCall(headReq).execute().use { resp ->
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val acceptRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                val ct = resp.header("Content-Type").orEmpty()
                if (resp.isSuccessful && len > 0L) {
                    return StreamProbe(len, acceptRanges, ct)
                }
            }
            val rangeReq = buildHeaderRequest(task).header("Range", "bytes=0-0").get().build()
            okHttp.newCall(rangeReq).execute().use { resp ->
                val contentRange = resp.header("Content-Range").orEmpty()
                val total = contentRange.substringAfter("/", "").toLongOrNull()
                    ?: resp.header("Content-Length")?.toLongOrNull() ?: -1L
                StreamProbe(total, resp.code == 206, resp.header("Content-Type").orEmpty())
            }
        }.getOrDefault(StreamProbe(-1L, false, ""))
    }

    private suspend fun buildHeaderRequest(task: DownloadTaskEntity): Request.Builder {
        val builder = Request.Builder()
            .url(task.mediaUrl)
            .header("User-Agent", task.userAgent.ifBlank { MediaSnifferParser.MOBILE_CHROME_UA })
            .header("Accept", "*/*")
        if (task.refererUrl.isNotBlank()) {
            builder.header("Referer", task.refererUrl)
        }
        if (task.cookieHeader.isNotBlank()) {
            builder.header("Cookie", task.cookieHeader)
        }
        val (colabBase, colabKey) = runCatching { colabAuthProvider() }.getOrDefault("" to "")
        if (colabBase.isNotBlank() && colabKey.isNotBlank() && task.mediaUrl.startsWith(colabBase, ignoreCase = true)) {
            builder.header("X-API-Key", colabKey)
        }
        return builder
    }

    companion object {
        private const val MAX_THREADS = 4
        private const val MULTI_THREAD_MIN_BYTES = 1_048_576L // 1 MB
    }
}
