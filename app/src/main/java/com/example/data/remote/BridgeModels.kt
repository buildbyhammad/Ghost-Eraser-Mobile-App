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
data class ExtractResponseDto(
    val title: String? = null,
    @Json(name = "media_url") val mediaUrl: String? = null,
    val headers: Map<String, String>? = null,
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
