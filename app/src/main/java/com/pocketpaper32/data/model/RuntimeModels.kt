package com.pocketpaper32.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class JreType(
    val dirName: String,
    val displayName: String,
    val majorVersion: Int,
    val mcRangeLabel: String
) {
    JRE_17(
        dirName = "jre17",
        displayName = "OpenJDK 17 (armeabi-v7a)",
        majorVersion = 17,
        mcRangeLabel = "MC 1.16.5 – 1.20.4"
    )
}

data class RuntimeStatus(
    val jreType: JreType,
    val isInstalled: Boolean,
    val isVerified: Boolean,
    val javaBinaryPath: String?,
    val ldLibraryPath: String?,
    val versionOutput: String?,
    val errorMessage: String? = null
)

data class RuntimeVerificationResult(
    val isValid: Boolean,
    val versionOutput: String,
    val exitCode: Int,
    val errorMessage: String? = null
)

sealed interface RuntimeInstallState {
    data object Idle : RuntimeInstallState
    data class FetchingMetadata(val jreType: JreType) : RuntimeInstallState
    data class Downloading(
        val jreType: JreType,
        val fileName: String,
        val bytesRead: Long,
        val totalBytes: Long
    ) : RuntimeInstallState {
        val progress: Float
            get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes).coerceIn(0f, 1f) else -1f
    }

    data class Extracting(
        val jreType: JreType,
        val entriesExtracted: Int,
        val currentEntry: String
    ) : RuntimeInstallState

    data class Verifying(val jreType: JreType) : RuntimeInstallState
    data class Success(val jreType: JreType, val versionOutput: String) : RuntimeInstallState
    data class Error(val jreType: JreType, val message: String) : RuntimeInstallState
}

@Serializable
data class GitHubRelease(
    @SerialName("tag_name")
    val tagName: String = "",
    val name: String? = null,
    val prerelease: Boolean = false,
    val draft: Boolean = false,
    val assets: List<GitHubAsset> = emptyList()
)

@Serializable
data class GitHubAsset(
    val name: String,
    val size: Long = 0L,
    @SerialName("browser_download_url")
    val browserDownloadUrl: String
)
