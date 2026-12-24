package com.example.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight on-device YouTube Shorts / Watch stream extractor using mobile InnerTube client profiles.
 * Runs from the user's own phone IP so YouTube Shorts still download cleanly even when Colab is offline
 * or when a datacenter IP hits a YouTube rate limit.
 */
object YouTubeDirectExtractor {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private data class ClientProfile(
        val clientName: String,
        val clientVersion: String,
        val userAgent: String,
        val extraClientJson: JSONObject.() -> Unit = {}
    )

    private val profiles = listOf(
        ClientProfile(
            clientName = "ANDROID_VR",
            clientVersion = "1.60.19",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            extraClientJson = {
                put("deviceMake", "Oculus")
                put("deviceModel", "Quest 3")
                put("osName", "Android")
                put("osVersion", "12L")
                put("androidSdkVersion", 32)
            }
        ),
        ClientProfile(
            clientName = "IOS",
            clientVersion = "19.45.4",
            userAgent = "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)",
            extraClientJson = {
                put("deviceMake", "Apple")
                put("deviceModel", "iPhone16,2")
                put("osName", "iPhone")
                put("osVersion", "18.1.0.22B83")
            }
        )
    )

    suspend fun extractStreams(pageUrl: String): Result<List<SniffedMediaCandidate>> = withContext(Dispatchers.IO) {
        val videoId = MediaSnifferParser.extractYouTubeVideoId(pageUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Not a YouTube video or Short link"))

        var lastError = "Could not extract YouTube stream on device"
        for (profile in profiles) {
            runCatching {
                val payload = JSONObject().apply {
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", profile.clientName)
                            put("clientVersion", profile.clientVersion)
                            put("hl", "en")
                            put("gl", "US")
                            profile.extraClientJson(this)
                        })
                    })
                }
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                    .header("User-Agent", profile.userAgent)
                    .header("Content-Type", "application/json")
                    .header("Origin", "https://www.youtube.com")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        lastError = "YouTube player HTTP ${resp.code}"
                        return@use emptyList<SniffedMediaCandidate>()
                    }
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val videoDetails = root.optJSONObject("videoDetails")
                    val title = videoDetails?.optString("title").orEmpty().ifBlank { "YouTube Video" }
                    val thumbs = videoDetails?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                    val thumbUrl = if (thumbs != null && thumbs.length() > 0) {
                        thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                    } else {
                        "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                    }

                    val streamingData = root.optJSONObject("streamingData")
                        ?: return@use emptyList<SniffedMediaCandidate>()

                    val out = mutableListOf<SniffedMediaCandidate>()

                    // 1. HLS manifest (iOS client returns full HD muxed HLS with audio!)
                    val hlsUrl = streamingData.optString("hlsManifestUrl").trim()
                    if (hlsUrl.startsWith("https://")) {
                        out.add(
                            SniffedMediaCandidate(
                                url = hlsUrl,
                                title = title,
                                platform = "YouTube",
                                mimeType = "application/x-mpegURL",
                                referer = "https://www.youtube.com/",
                                cookieHeader = "",
                                userAgent = profile.userAgent,
                                isHls = true,
                                qualityLabel = "HD Stream",
                                formatLabel = "HLS",
                                sourcePageUrl = pageUrl,
                                thumbnailUrl = thumbUrl
                            )
                        )
                    }

                    // 2. Direct progressive MP4 streams (video + audio combined)
                    val formats = streamingData.optJSONArray("formats")
                    if (formats != null) {
                        for (i in 0 until formats.length()) {
                            val f = formats.optJSONObject(i) ?: continue
                            val streamUrl = f.optString("url").trim()
                            if (!streamUrl.startsWith("https://")) continue
                            val mime = f.optString("mimeType").substringBefore(";").ifBlank { "video/mp4" }
                            val quality = f.optString("qualityLabel").ifBlank {
                                val h = f.optInt("height", 0)
                                if (h > 0) "${h}p" else "Standard"
                            }
                            val contentLen = f.optString("contentLength").toLongOrNull() ?: -1L
                            out.add(
                                SniffedMediaCandidate(
                                    url = streamUrl,
                                    title = title,
                                    platform = "YouTube",
                                    mimeType = mime,
                                    referer = "https://www.youtube.com/",
                                    cookieHeader = "",
                                    userAgent = profile.userAgent,
                                    isHls = false,
                                    qualityLabel = quality,
                                    formatLabel = if (mime.contains("webm", true)) "WEBM" else "MP4",
                                    estimatedBytes = contentLen,
                                    sourcePageUrl = pageUrl,
                                    thumbnailUrl = thumbUrl
                                )
                            )
                        }
                    }
                    out
                }
            }.onSuccess { candidates ->
                if (candidates.isNotEmpty()) {
                    return@withContext Result.success(candidates.distinctBy { it.url })
                }
            }.onFailure { err ->
                lastError = err.localizedMessage ?: lastError
            }
        }
        Result.failure(IllegalStateException(lastError))
    }
}
