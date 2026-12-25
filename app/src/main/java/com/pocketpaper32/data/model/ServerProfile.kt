package com.pocketpaper32.data.model

import kotlinx.serialization.Serializable

const val MIN_RAM_MB = 512
const val MAX_RAM_MB = 2048
const val RECOMMENDED_MAX_RAM_MB = 1536
const val DEFAULT_RAM_MB = 1024

fun clampRamMb(ramMb: Int): Int = ramMb.coerceIn(MIN_RAM_MB, MAX_RAM_MB)

enum class ServerStatus(val label: String) {
    STOPPED("Stopped"),
    STARTING("Starting"),
    ONLINE("Online"),
    STOPPING("Stopping")
}

@Serializable
data class ServerProfile(
    val id: String,
    val name: String,
    val minecraftVersion: String,
    val paperBuildId: Int? = null,
    val ramMb: Int = DEFAULT_RAM_MB,
    val playitEnabled: Boolean = false,
    val lowRamGcMode: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val clampedRamMb: Int
        get() = clampRamMb(ramMb)
}
