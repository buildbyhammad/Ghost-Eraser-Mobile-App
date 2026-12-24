package com.example.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class HealthResponse(
    val status: String = "ok",
    val gpu: String? = null,
    val engine: String? = null,
    val capabilities: List<String>? = null
)

@JsonClass(generateAdapter = true)
data class ExtractRequestDto(
    val url: String
)

@JsonClass(generateAdapter = true)
data class ExtractFormatDto(
    @Json(name = "format_id") val formatId: String = "",
    @Json(name = "quality_label") val qualityLabel: String = "Best HD",
    @Json(name = "format_label") val formatLabel: String = "MP4",
    @Json(name = "estimated_bytes") val estimatedBytes: Long = 0L,
    @Json(name = "media_url") val mediaUrl: String? = null,
    @Json(name = "needs_colab_download") val needsColabDownload: Boolean = false
)

@JsonClass(generateAdapter = true)
data class ExtractResponseDto(
    val title: String? = null,
    @Json(name = "media_url") val mediaUrl: String? = null,
    @Json(name = "webpage_url") val webpageUrl: String? = null,
    @Json(name = "thumbnail_url") val thumbnailUrl: String? = null,
    val headers: Map<String, String>? = null,
    val ext: String? = null,
    @Json(name = "needs_colab_download") val needsColabDownload: Boolean = false,
    val formats: List<ExtractFormatDto>? = null
)

@JsonClass(generateAdapter = true)
data class ExtractDownloadRequestDto(
    val url: String,
    @Json(name = "format_id") val formatId: String = ""
)

@JsonClass(generateAdapter = true)
data class ExtractDownloadResponseDto(
    @Json(name = "download_url") val downloadUrl: String? = null,
    val title: String? = null,
    val filesize: Long = 0L,
    val ext: String? = null
)

@JsonClass(generateAdapter = true)
data class MaskPayloadDto(
    val label: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    @Json(name = "start_ms") val startMs: Long,
    @Json(name = "end_ms") val endMs: Long
)

@JsonClass(generateAdapter = true)
data class JobResponse(
    @Json(name = "job_id") val jobId: String? = null,
    val status: String? = null,
    val progress: Float? = null,
    val stage: String? = null,
    @Json(name = "download_url") val downloadUrl: String? = null,
    val masks: List<MaskPayloadDto>? = null,
    val error: String? = null
)

data class BackendHealthState(
    val isOnline: Boolean,
    val hardwareLabel: String,
    val latencyMs: Long = 0L,
    val errorMessage: String? = null
)
