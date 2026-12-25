package com.pocketpaper32.data.model

import kotlinx.serialization.Serializable

@Serializable
data class PaperProjectResponse(
    val project: PaperProjectInfo? = null,
    val versions: Map<String, List<String>> = emptyMap()
)

@Serializable
data class PaperProjectInfo(
    val id: String = "paper",
    val name: String = "Paper"
)

@Serializable
data class PaperBuild(
    val id: Int,
    val time: String? = null,
    val channel: String = "",
    val downloads: Map<String, PaperDownload> = emptyMap()
)

@Serializable
data class PaperDownload(
    val name: String? = null,
    val checksums: PaperChecksums? = null,
    val size: Long = -1L,
    val url: String
)

@Serializable
data class PaperChecksums(
    val sha256: String? = null
)

data class PaperDownloadProgress(
    val stage: String,
    val bytesRead: Long = 0L,
    val totalBytes: Long = -1L
) {
    val progress: Float
        get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes).coerceIn(0f, 1f) else -1f
}

data class PaperInstallResult(
    val minecraftVersion: String,
    val buildId: Int,
    val jarFilePath: String,
    val sha256Verified: Boolean
)
