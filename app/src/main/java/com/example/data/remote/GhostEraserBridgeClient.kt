package com.example.data.remote

import com.example.data.local.ActiveBackendEndpoint
import com.example.data.local.TextMaskRegionEntity
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Caching DNS resolver that shields active Colab jobs from transient Android screen-off
 * or Wi-Fi/cellular DNS stalls ("No address associated with hostname").
 */
internal class ResilientHostDns(
    private val delegate: Dns = Dns.SYSTEM
) : Dns {
    private val cache = ConcurrentHashMap<String, List<InetAddress>>()

    override fun lookup(hostname: String): List<InetAddress> {
        return try {
            val resolved = delegate.lookup(hostname)
            if (resolved.isNotEmpty()) {
                cache[hostname] = resolved
            }
            resolved
        } catch (ex: UnknownHostException) {
            cache[hostname]?.takeIf { it.isNotEmpty() } ?: throw ex
        }
    }
}

class GhostEraserBridgeClient {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val healthAdapter = moshi.adapter(HealthResponse::class.java)
    private val extractReqAdapter = moshi.adapter(ExtractRequestDto::class.java)
    private val extractRespAdapter = moshi.adapter(ExtractResponseDto::class.java)
    private val extractDlReqAdapter = moshi.adapter(ExtractDownloadRequestDto::class.java)
    private val extractDlRespAdapter = moshi.adapter(ExtractDownloadResponseDto::class.java)
    private val jobAdapter = moshi.adapter(JobResponse::class.java)
    private val masksListAdapter = moshi.adapter<List<MaskPayloadDto>>(
        Types.newParameterizedType(List::class.java, MaskPayloadDto::class.java)
    )

    private val resilientDns = ResilientHostDns()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .dns(resilientDns)
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(5, TimeUnit.MINUTES)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun checkHealth(
        endpoint: ActiveBackendEndpoint,
        retryAttempts: Int = 1
    ): BackendHealthState = withContext(Dispatchers.IO) {
        if (!endpoint.isConfigured) {
            return@withContext BackendHealthState(
                isOnline = false,
                hardwareLabel = "Disconnected",
                errorMessage = "No Colab tunnel linked yet"
            )
        }
        if (endpoint.isGradioSpace) {
            return@withContext checkGradioSpaceHealth(endpoint)
        }

        val maxTries = retryAttempts.coerceIn(1, 5)
        var lastFailure = BackendHealthState(
            isOnline = false,
            hardwareLabel = "Colab Offline",
            errorMessage = "Unable to reach Colab server"
        )

        for (attempt in 1..maxTries) {
            val startedAt = System.currentTimeMillis()
            var isTransientFailure = false
            try {
                // Prefer /api/verify when an API key is configured so we validate auth AND liveness together.
                val checkUrl = if (endpoint.hasApiKey) "${endpoint.baseUrl}/api/verify" else "${endpoint.baseUrl}/health"
                val req = buildAuthedRequest(endpoint, checkUrl).get().build()
                client.newCall(req).execute().use { resp ->
                    val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                    if (resp.code == 401 || resp.code == 403) {
                        return@withContext BackendHealthState(
                            isOnline = false,
                            hardwareLabel = "Invalid session key",
                            latencyMs = latency,
                            errorMessage = "Session key mismatch — copy the fresh key from Colab"
                        )
                    }
                    if (resp.code == 404 && endpoint.hasApiKey) {
                        val fallbackReq = buildAuthedRequest(endpoint, "${endpoint.baseUrl}/health").get().build()
                        client.newCall(fallbackReq).execute().use { fb ->
                            if (fb.isSuccessful) {
                                val parsed = runCatching { healthAdapter.fromJson(fb.body?.string().orEmpty()) }.getOrNull()
                                return@withContext BackendHealthState(
                                    isOnline = true,
                                    hardwareLabel = parsed?.gpu ?: "Colab T4 GPU",
                                    latencyMs = latency
                                )
                            }
                            lastFailure = BackendHealthState(
                                isOnline = false,
                                hardwareLabel = "Colab Offline",
                                latencyMs = latency,
                                errorMessage = "Colab tunnel returned HTTP ${fb.code}"
                            )
                            isTransientFailure = fb.code in setOf(502, 503, 504, 521, 522, 530)
                        }
                    } else if (!resp.isSuccessful) {
                        lastFailure = BackendHealthState(
                            isOnline = false,
                            hardwareLabel = "Colab Offline",
                            latencyMs = latency,
                            errorMessage = if (resp.code in setOf(502, 503, 530)) {
                                "Colab server is still warming up (HTTP ${resp.code}) — re-copy the updated Colab command"
                            } else {
                                "Colab tunnel unreachable (HTTP ${resp.code})"
                            }
                        )
                        isTransientFailure = resp.code in setOf(502, 503, 504, 521, 522, 530)
                    } else {
                        val parsed = runCatching { healthAdapter.fromJson(resp.body?.string().orEmpty()) }.getOrNull()
                        return@withContext BackendHealthState(
                            isOnline = true,
                            hardwareLabel = parsed?.gpu ?: if (endpoint.isColabSession) "Colab T4 GPU" else "Neural AI Cloud",
                            latencyMs = latency
                        )
                    }
                }
            } catch (_: UnknownHostException) {
                isTransientFailure = true
                lastFailure = BackendHealthState(
                    isOnline = false,
                    hardwareLabel = "Colab Offline",
                    errorMessage = "Tunnel DNS not ready or expired — wait 3s and tap Test"
                )
            } catch (_: SocketTimeoutException) {
                isTransientFailure = true
                lastFailure = BackendHealthState(
                    isOnline = false,
                    hardwareLabel = "Colab Offline",
                    errorMessage = "Connection timed out — check Colab runtime"
                )
            } catch (e: Exception) {
                isTransientFailure = true
                lastFailure = BackendHealthState(
                    isOnline = false,
                    hardwareLabel = "Colab Offline",
                    errorMessage = e.localizedMessage ?: "Unable to reach Colab server"
                )
            }

            if (!isTransientFailure || attempt == maxTries) break
            delay(1400L * attempt)
        }

        lastFailure
    }

    suspend fun extractStreamFromBackend(
        endpoint: ActiveBackendEndpoint,
        pageUrl: String
    ): Result<ExtractResponseDto> = withContext(Dispatchers.IO) {
        if (!endpoint.isConfigured) {
            return@withContext Result.failure(
                IllegalStateException("Connect Colab T4 first, or open a platform to capture directly.")
            )
        }
        if (endpoint.isGradioSpace) {
            return@withContext runCatching {
                val dataArr = JSONArray()
                    .put(pageUrl.trim())
                    .put(endpoint.apiKey)
                val resultArr = invokeGradioEndpoint(endpoint, "extract_media", dataArr)
                val rawJson = resultArr.optString(0)
                val parsed = extractRespAdapter.fromJson(rawJson)
                    ?: throw IllegalStateException("Empty extractor response")
                if (parsed.mediaUrl.isNullOrBlank()) {
                    throw IllegalStateException("No playable video URL returned")
                }
                parsed
            }
        }
        runCatching {
            val json = extractReqAdapter.toJson(ExtractRequestDto(pageUrl.trim()))
            val req = buildAuthedRequest(endpoint, "${endpoint.baseUrl}/api/extract")
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) {
                    throw IllegalStateException("Session key expired — reconnect Colab.")
                }
                if (!resp.isSuccessful) {
                    val detail = runCatching { JSONObject(resp.body?.string().orEmpty()).optString("detail") }.getOrDefault("")
                    throw IllegalStateException(detail.ifBlank { "Colab extract failed (HTTP ${resp.code})." })
                }
                val parsed = extractRespAdapter.fromJson(resp.body?.string().orEmpty())
                    ?: throw IllegalStateException("Empty extractor response")
                val hasFormats = !parsed.formats.isNullOrEmpty()
                if (parsed.mediaUrl.isNullOrBlank() && !hasFormats) {
                    throw IllegalStateException("No playable video formats returned")
                }
                parsed
            }
        }
    }

    suspend fun prepareColabExtractDownload(
        endpoint: ActiveBackendEndpoint,
        pageUrl: String,
        formatId: String
    ): Result<Pair<String, Long>> = withContext(Dispatchers.IO) {
        if (!endpoint.isConfigured || endpoint.isGradioSpace) {
            return@withContext Result.failure(IllegalStateException("Connect Google Colab to download HD streams."))
        }
        runCatching {
            val json = extractDlReqAdapter.toJson(ExtractDownloadRequestDto(url = pageUrl.trim(), formatId = formatId.trim()))
            val req = buildAuthedRequest(endpoint, "${endpoint.baseUrl}/api/extract/download")
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) {
                    throw IllegalStateException("Session key expired — reconnect Colab.")
                }
                if (resp.code == 404) {
                    throw IllegalStateException("UPDATE_COLAB_SCRIPT")
                }
                if (!resp.isSuccessful) {
                    val detail = runCatching { JSONObject(resp.body?.string().orEmpty()).optString("detail") }.getOrDefault("")
                    throw IllegalStateException(detail.ifBlank { "Colab download prepare failed (HTTP ${resp.code})" })
                }
                val parsed = extractDlRespAdapter.fromJson(resp.body?.string().orEmpty())
                    ?: throw IllegalStateException("Empty download prepare response")
                val rel = parsed.downloadUrl.orEmpty()
                if (rel.isBlank()) throw IllegalStateException("Missing prepared file URL")
                val fullUrl = if (rel.startsWith("http://") || rel.startsWith("https://")) rel else "${endpoint.baseUrl}$rel"
                fullUrl to parsed.filesize
            }
        }
    }

    suspend fun runRemoteDetectJob(
        endpoint: ActiveBackendEndpoint,
        projectId: Long,
        videoFile: File,
        onProgress: (Float, String) -> Unit
    ): Result<List<TextMaskRegionEntity>> = withContext(Dispatchers.IO) {
        if (!endpoint.isConfigured || endpoint.isGradioSpace) {
            return@withContext Result.failure(IllegalStateException("Colab T4 detection unavailable"))
        }
        runCatching {
            val videoSha = computeVideoSha256Prefix32(videoFile)
            val alreadyCached = checkRemoteMediaCached(endpoint, videoSha)
            if (alreadyCached) {
                onProgress(0.08f, "Resuming cached clip on Colab T4...")
            } else {
                onProgress(0.08f, "Uploading clip to Colab T4...")
            }

            val jobId = submitWithNetworkRetry(maxAttempts = 4, onRetry = { attempt ->
                onProgress(0.08f, "Reconnecting to Colab T4 (attempt $attempt)...")
            }) { useUploadFallback ->
                val useCached = alreadyCached && !useUploadFallback
                val mpBuilder = MultipartBody.Builder().setType(MultipartBody.FORM)
                if (useCached) {
                    mpBuilder.addFormDataPart("video_sha256", videoSha)
                } else {
                    mpBuilder.addFormDataPart("video", videoFile.name, videoFile.asRequestBody("video/mp4".toMediaType()))
                }
                val req = buildAuthedRequest(endpoint, "${endpoint.baseUrl}/api/detect")
                    .post(mpBuilder.build())
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (resp.code == 401) {
                        throw IllegalStateException("Colab session key mismatch — reconnect Colab.")
                    }
                    if (resp.code == 404) {
                        if (useCached) throw RetryWithFullUploadException()
                        throw IllegalStateException("UPDATE_COLAB_SCRIPT")
                    }
                    if (resp.code in TRANSIENT_HTTP_CODES) {
                        throw IOException("Transient HTTP ${resp.code}")
                    }
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Colab detection failed (HTTP ${resp.code})")
                    }
                    val created = jobAdapter.fromJson(resp.body?.string().orEmpty())
                    created?.jobId ?: throw IllegalStateException(created?.error ?: "Missing detection job ID")
                }
            }

            val masksDto = pollDetectJobUntilReady(endpoint, jobId, onProgress)
            masksDto.map { dto ->
                val l = dto.x.coerceIn(0f, 0.95f)
                val t = dto.y.coerceIn(0f, 0.95f)
                val r = (dto.x + dto.w).coerceIn(l + 0.04f, 1f)
                val b = (dto.y + dto.h).coerceIn(t + 0.03f, 1f)
                TextMaskRegionEntity(
                    projectId = projectId,
                    label = dto.label.ifBlank { "Text" }.take(28),
                    left = l,
                    top = t,
                    right = r,
                    bottom = b,
                    startMs = dto.startMs.coerceAtLeast(0L),
                    endMs = dto.endMs.coerceAtLeast(dto.startMs + 300L),
                    isEnabled = true,
                    isAutoDetected = true
                )
            }
        }
    }

    suspend fun runRemoteEraseJob(
        endpoint: ActiveBackendEndpoint,
        videoFile: File,
        masks: List<TextMaskRegionEntity>,
        outputFile: File,
        modelName: String = "lama",
        featherPx: Int = 9,
        dilatePx: Int = 6,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        onProgress: (Float, String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!endpoint.isConfigured) {
            return@withContext Result.failure(
                IllegalStateException("Connect Colab T4 first to clean video.")
            )
        }
        val activeMasks = masks.filter { it.isEnabled }
        if (activeMasks.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Detect or add at least one text mask first."))
        }

        val payload = activeMasks.map { m ->
            MaskPayloadDto(
                label = m.label,
                x = m.left.coerceIn(0f, 1f),
                y = m.top.coerceIn(0f, 1f),
                w = (m.right - m.left).coerceIn(0.01f, 1f),
                h = (m.bottom - m.top).coerceIn(0.01f, 1f),
                startMs = m.startMs,
                endMs = m.endMs
            )
        }
        val masksJson = masksListAdapter.toJson(payload)

        if (endpoint.isGradioSpace) {
            return@withContext runGradioZeroGpuEraseJob(endpoint, videoFile, masksJson, outputFile, onProgress)
        }

        runCatching {
            val videoSha = computeVideoSha256Prefix32(videoFile)
            val alreadyCached = checkRemoteMediaCached(endpoint, videoSha)
            if (alreadyCached) {
                onProgress(0.07f, "Resuming on Colab T4 (cached clip)...")
            } else {
                onProgress(0.07f, "Uploading clip to Colab T4...")
            }

            val jobId = submitWithNetworkRetry(maxAttempts = 4, onRetry = { attempt ->
                onProgress(0.07f, "Reconnecting upload (attempt $attempt)...")
            }) { useUploadFallback ->
                val useCached = alreadyCached && !useUploadFallback
                val mpBuilder = MultipartBody.Builder().setType(MultipartBody.FORM)
                if (useCached) {
                    mpBuilder.addFormDataPart("video_sha256", videoSha)
                } else {
                    mpBuilder.addFormDataPart("video", videoFile.name, videoFile.asRequestBody("video/mp4".toMediaType()))
                }
                mpBuilder
                    .addFormDataPart("masks_json", masksJson)
                    .addFormDataPart("model", modelName.lowercase())
                    .addFormDataPart("feather_px", featherPx.coerceIn(0, 30).toString())
                    .addFormDataPart("dilate_px", dilatePx.coerceIn(0, 24).toString())
                    .addFormDataPart("trim_start_ms", trimStartMs.coerceAtLeast(0L).toString())
                    .addFormDataPart("trim_end_ms", trimEndMs.coerceAtLeast(0L).toString())

                val req = buildAuthedRequest(endpoint, "${endpoint.baseUrl}/api/erase")
                    .post(mpBuilder.build())
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (resp.code == 401) {
                        throw IllegalStateException("Session key expired — reconnect Colab.")
                    }
                    if (resp.code == 404 && useCached) {
                        throw RetryWithFullUploadException()
                    }
                    if (resp.code in TRANSIENT_HTTP_CODES) {
                        throw IOException("Transient HTTP ${resp.code}")
                    }
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Colab server responded HTTP ${resp.code}. Verify your cell is running.")
                    }
                    val created = jobAdapter.fromJson(resp.body?.string().orEmpty())
                    created?.jobId ?: throw IllegalStateException(created?.error ?: "Missing job ID")
                }
            }

            val resultUrl = pollJobUntilReady(endpoint, jobId, onProgress)
            downloadResultFile(endpoint, resultUrl, outputFile, onProgress)
            outputFile
        }
    }

    private suspend fun pollDetectJobUntilReady(
        endpoint: ActiveBackendEndpoint,
        jobId: String,
        onProgress: (Float, String) -> Unit
    ): List<MaskPayloadDto> = withContext(Dispatchers.IO) {
        val statusUrl = "${endpoint.baseUrl}/api/jobs/$jobId"
        var consecutiveErrors = 0
        var lastProgress = 0.12f
        while (isActive) {
            try {
                val req = buildAuthedRequest(endpoint, statusUrl).get().build()
                val status = client.newCall(req).execute().use { resp ->
                    if (resp.code in TRANSIENT_HTTP_CODES) {
                        throw IOException("Transient Colab tunnel HTTP ${resp.code}")
                    }
                    if (resp.code == 401) {
                        throw IllegalStateException("Colab session key expired — reconnect Colab.")
                    }
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Detection poll failed (HTTP ${resp.code})")
                    }
                    jobAdapter.fromJson(resp.body?.string().orEmpty())
                        ?: throw IllegalStateException("Malformed detection status")
                }
                consecutiveErrors = 0
                when (status.status?.lowercase()) {
                    "done", "completed", "success" -> {
                        onProgress(1f, status.stage ?: "Text detected")
                        return@withContext status.masks.orEmpty()
                    }
                    "error", "failed" -> {
                        throw IllegalStateException(status.error ?: "Colab text detection failed")
                    }
                    else -> {
                        lastProgress = (status.progress ?: lastProgress).coerceIn(0.1f, 0.94f)
                        onProgress(lastProgress, status.stage ?: "Scanning text on T4...")
                    }
                }
                delay(850L)
            } catch (ex: IOException) {
                consecutiveErrors++
                if (consecutiveErrors > MAX_POLL_RETRIES) {
                    throw IllegalStateException("Lost connection to Colab after retries — tap Detect to resume from checkpoint.")
                }
                onProgress(lastProgress, "Reconnecting to Colab T4...")
                delay((1200L * consecutiveErrors.coerceAtMost(4)).coerceAtMost(4000L))
            }
        }
        throw IllegalStateException("Detection cancelled")
    }

    // =========================================================================
    // Hugging Face Free Gradio 5 + ZeroGPU Protocol
    // =========================================================================

    private fun checkGradioSpaceHealth(endpoint: ActiveBackendEndpoint): BackendHealthState {
        val started = System.currentTimeMillis()
        return runCatching {
            val req = buildGradioRequest(endpoint, "${endpoint.baseUrl}/config").get().build()
            client.newCall(req).execute().use { resp ->
                val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                if (resp.isSuccessful) {
                    BackendHealthState(isOnline = true, hardwareLabel = "HF ZeroGPU H200", latencyMs = latency)
                } else {
                    BackendHealthState(isOnline = false, hardwareLabel = "Disconnected", latencyMs = latency)
                }
            }
        }.getOrDefault(BackendHealthState(isOnline = false, hardwareLabel = "Disconnected"))
    }

    private suspend fun runGradioZeroGpuEraseJob(
        endpoint: ActiveBackendEndpoint,
        videoFile: File,
        masksJson: String,
        outputFile: File,
        onProgress: (Float, String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            onProgress(0.10f, "Uploading clip to ZeroGPU...")
            val uploadedPath = uploadFileToGradio(endpoint, videoFile)

            onProgress(0.24f, "Allocating ZeroGPU...")
            val fileObj = JSONObject().apply {
                put("path", uploadedPath)
                put("meta", JSONObject().put("_type", "gradio.FileData"))
            }
            val dataArr = JSONArray()
                .put(fileObj)
                .put(masksJson)
                .put(endpoint.apiKey)

            val resultArr = invokeGradioEndpoint(endpoint, "erase_video", dataArr) { msg ->
                onProgress(0.55f, msg)
            }

            val firstItem = resultArr.opt(0)
            val downloadUrl = when (firstItem) {
                is JSONObject -> {
                    val direct = firstItem.optString("url")
                    val path = firstItem.optString("path")
                    when {
                        direct.startsWith("http://") || direct.startsWith("https://") -> direct
                        path.isNotBlank() -> "${endpoint.baseUrl}/gradio_api/file=${URLEncoder.encode(path, "UTF-8")}"
                        else -> throw IllegalStateException("ZeroGPU returned no output file")
                    }
                }
                is String -> {
                    if (firstItem.startsWith("http://") || firstItem.startsWith("https://")) {
                        firstItem
                    } else {
                        "${endpoint.baseUrl}/gradio_api/file=${URLEncoder.encode(firstItem, "UTF-8")}"
                    }
                }
                else -> throw IllegalStateException("Unexpected ZeroGPU response")
            }

            onProgress(0.88f, "Downloading cleaned video...")
            downloadResultFile(endpoint, downloadUrl, outputFile, onProgress, useGradioAuth = true)
            outputFile
        }
    }

    private fun uploadFileToGradio(endpoint: ActiveBackendEndpoint, file: File): String {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("files", file.name, file.asRequestBody("video/mp4".toMediaType()))
            .build()
        val req = buildGradioRequest(endpoint, "${endpoint.baseUrl}/gradio_api/upload")
            .post(multipart)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gradio upload failed (HTTP ${resp.code})")
            }
            val arr = JSONArray(resp.body?.string().orEmpty())
            return arr.optString(0).ifBlank { throw IllegalStateException("Empty upload path") }
        }
    }

    private fun invokeGradioEndpoint(
        endpoint: ActiveBackendEndpoint,
        apiName: String,
        dataArr: JSONArray,
        onHeartbeat: (String) -> Unit = {}
    ): JSONArray {
        val bodyJson = JSONObject().put("data", dataArr).toString()
        val submitReq = buildGradioRequest(endpoint, "${endpoint.baseUrl}/gradio_api/call/$apiName")
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val eventId = client.newCall(submitReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("ZeroGPU request rejected (HTTP ${resp.code})")
            }
            JSONObject(resp.body?.string().orEmpty()).optString("event_id").ifBlank {
                throw IllegalStateException("Missing event_id")
            }
        }

        val streamReq = buildGradioRequest(endpoint, "${endpoint.baseUrl}/gradio_api/call/$apiName/$eventId")
            .get()
            .build()

        client.newCall(streamReq).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Stream failed (HTTP ${resp.code})")
            val reader = resp.body?.charStream()?.buffered()
                ?: throw IllegalStateException("Empty event stream")

            var currentEvent = ""
            var step = 0
            reader.useLines { lines ->
                for (rawLine in lines) {
                    val line = rawLine.trim()
                    when {
                        line.startsWith("event:") -> {
                            currentEvent = line.removePrefix("event:").trim()
                            if (currentEvent == "heartbeat") {
                                step++
                                onHeartbeat("LaMa GPU cleaning${".".repeat((step % 3) + 1)}")
                            }
                        }
                        line.startsWith("data:") -> {
                            val payload = line.removePrefix("data:").trim()
                            if (currentEvent == "complete") return JSONArray(payload)
                            if (currentEvent == "error") {
                                val errMsg = runCatching {
                                    JSONObject(payload).optString("message").ifBlank { payload }
                                }.getOrDefault(payload)
                                throw IllegalStateException(errMsg.ifBlank { "ZeroGPU execution failed" })
                            }
                        }
                    }
                }
            }
        }
        throw IllegalStateException("Event stream closed unexpectedly")
    }

    // =========================================================================
    // Colab T4 FastAPI Protocol (Resilient Screen-Off Polling + Range Resume)
    // =========================================================================

    private suspend fun pollJobUntilReady(
        endpoint: ActiveBackendEndpoint,
        jobId: String,
        onProgress: (Float, String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val statusUrl = "${endpoint.baseUrl}/api/jobs/$jobId"
        var consecutiveErrors = 0
        var lastProgress = 0.12f
        while (isActive) {
            try {
                val req = buildAuthedRequest(endpoint, statusUrl).get().build()
                val status = client.newCall(req).execute().use { resp ->
                    if (resp.code in TRANSIENT_HTTP_CODES) {
                        throw IOException("Transient Colab tunnel HTTP ${resp.code}")
                    }
                    if (resp.code == 401) {
                        throw IllegalStateException("Session key expired — reconnect Colab.")
                    }
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Job check failed (HTTP ${resp.code})")
                    }
                    jobAdapter.fromJson(resp.body?.string().orEmpty())
                        ?: throw IllegalStateException("Malformed job status")
                }
                consecutiveErrors = 0
                when (status.status?.lowercase()) {
                    "done", "completed", "success" -> {
                        onProgress(0.92f, "Downloading cleaned video...")
                        val dl = status.downloadUrl ?: "/api/jobs/$jobId/result"
                        return@withContext if (dl.startsWith("http")) dl else "${endpoint.baseUrl}$dl"
                    }
                    "error", "failed" -> {
                        throw IllegalStateException(status.error ?: "Colab cleaning failed")
                    }
                    else -> {
                        lastProgress = (status.progress ?: lastProgress).coerceIn(0.08f, 0.90f)
                        onProgress(lastProgress, status.stage ?: "Cleaning on T4 GPU...")
                    }
                }
                delay(900L)
            } catch (ex: IOException) {
                consecutiveErrors++
                if (consecutiveErrors > MAX_POLL_RETRIES) {
                    throw IllegalStateException("Network interrupted — tap Clean to resume right from Colab's checkpoint.")
                }
                onProgress(lastProgress, "Reconnecting to Colab T4...")
                delay((1200L * consecutiveErrors.coerceAtMost(4)).coerceAtMost(4000L))
            }
        }
        throw IllegalStateException("Cleaning cancelled")
    }

    private suspend fun downloadResultFile(
        endpoint: ActiveBackendEndpoint,
        url: String,
        outputFile: File,
        onProgress: (Float, String) -> Unit,
        useGradioAuth: Boolean = false
    ) {
        outputFile.parentFile?.mkdirs()
        val partFile = File(outputFile.parentFile, "${outputFile.name}.part")
        if (partFile.exists()) partFile.delete()

        var lastError: Exception? = null
        for (attempt in 1..10) {
            try {
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val reqBuilder = if (useGradioAuth) buildGradioRequest(endpoint, url) else buildAuthedRequest(endpoint, url)
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }
                client.newCall(reqBuilder.get().build()).execute().use { resp ->
                    if (resp.code in TRANSIENT_HTTP_CODES) {
                        throw IOException("Transient download HTTP ${resp.code}")
                    }
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IllegalStateException("Download failed (HTTP ${resp.code})")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty video output")
                    val appendMode = resp.code == 206 && existingBytes > 0L
                    val remaining = body.contentLength()
                    val total = if (remaining > 0L) (if (appendMode) existingBytes + remaining else remaining) else -1L
                    var readTotal = if (appendMode) existingBytes else 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, appendMode).use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n == -1) break
                                out.write(buf, 0, n)
                                readTotal += n
                                if (total > 0L) {
                                    onProgress(
                                        0.92f + 0.07f * (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                                        "Downloading cleaned clip..."
                                    )
                                }
                            }
                            out.flush()
                        }
                    }
                }
                if (outputFile.exists()) outputFile.delete()
                if (!partFile.renameTo(outputFile)) {
                    partFile.copyTo(outputFile, overwrite = true)
                    partFile.delete()
                }
                return
            } catch (ex: IOException) {
                lastError = ex
                if (attempt == 10) break
                onProgress(0.93f, "Resuming download ($attempt/10)...")
                delay(1500L * attempt.coerceAtMost(3))
            }
        }
        throw IllegalStateException(
            "Download interrupted — tap Clean to resume instantly without re-rendering (${lastError?.localizedMessage ?: "network error"})"
        )
    }

    private fun checkRemoteMediaCached(endpoint: ActiveBackendEndpoint, videoSha: String): Boolean {
        return runCatching {
            val bodyJson = JSONObject().put("video_sha256", videoSha).toString()
            val req = buildAuthedRequest(endpoint, "${endpoint.baseUrl}/api/media/check")
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching false
                JSONObject(resp.body?.string().orEmpty()).optBoolean("has_video", false)
            }
        }.getOrDefault(false)
    }

    private suspend fun <T> submitWithNetworkRetry(
        maxAttempts: Int,
        onRetry: (Int) -> Unit,
        block: (useUploadFallback: Boolean) -> T
    ): T {
        var useUploadFallback = false
        var lastErr: Exception? = null
        for (attempt in 1..maxAttempts) {
            try {
                return block(useUploadFallback)
            } catch (_: RetryWithFullUploadException) {
                useUploadFallback = true
            } catch (ex: IOException) {
                lastErr = ex
                if (attempt == maxAttempts) break
                onRetry(attempt)
                delay(1600L * attempt)
            }
        }
        throw IllegalStateException(
            "Could not reach Colab T4 — check your connection and tap again to resume (${lastErr?.localizedMessage ?: "network error"})"
        )
    }

    private fun computeVideoSha256Prefix32(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.take(32)
    }

    private class RetryWithFullUploadException : Exception()

    private fun buildAuthedRequest(endpoint: ActiveBackendEndpoint, url: String): Request.Builder {
        val builder = Request.Builder().url(url)
        if (endpoint.hasApiKey) {
            builder.header("X-API-Key", endpoint.apiKey)
        }
        return builder
    }

    private fun buildGradioRequest(endpoint: ActiveBackendEndpoint, url: String): Request.Builder {
        val builder = Request.Builder().url(url)
        if (endpoint.hasHfToken) {
            val bearer = "Bearer ${endpoint.hfToken}"
            builder.header("Authorization", bearer)
            builder.header("X-HF-Authorization", bearer)
        }
        return builder
    }

    companion object {
        private const val MAX_POLL_RETRIES = 60
        private val TRANSIENT_HTTP_CODES = setOf(502, 503, 504, 520, 521, 522, 524, 530)
    }
}
