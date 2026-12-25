package com.pocketpaper32.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class ConsoleLine(
    val id: Long,
    val text: String
)

data class PlayitTunnelState(
    val claimUrl: String? = null,
    val publicAddress: String? = null
)

data class InstalledPlugin(
    val name: String,
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val isEnabled: Boolean
)

data class FileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long
)

@Serializable
data class ModrinthSearchResponse(
    val hits: List<ModrinthHit> = emptyList(),
    val offset: Int = 0,
    val limit: Int = 20,
    @SerialName("total_hits")
    val totalHits: Int = 0
)

@Serializable
data class ModrinthHit(
    @SerialName("project_id")
    val projectId: String,
    val slug: String = "",
    val title: String,
    val description: String = "",
    val author: String = "",
    val downloads: Long = 0L,
    @SerialName("icon_url")
    val iconUrl: String? = null,
    val categories: List<String> = emptyList(),
    val versions: List<String> = emptyList()
)

@Serializable
data class ModrinthVersion(
    val id: String,
    @SerialName("project_id")
    val projectId: String = "",
    val name: String = "",
    @SerialName("version_number")
    val versionNumber: String = "",
    @SerialName("game_versions")
    val gameVersions: List<String> = emptyList(),
    val loaders: List<String> = emptyList(),
    val files: List<ModrinthVersionFile> = emptyList()
)

@Serializable
data class ModrinthVersionFile(
    val url: String,
    val filename: String,
    val primary: Boolean = false,
    val size: Long = 0L
)
