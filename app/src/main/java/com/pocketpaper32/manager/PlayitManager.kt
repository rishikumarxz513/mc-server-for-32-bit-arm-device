package com.pocketpaper32.manager

import com.pocketpaper32.data.model.GitHubRelease
import com.pocketpaper32.data.model.PlayitTunnelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class PlayitManager(
    private val httpClient: OkHttpClient = defaultClient()
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val _tunnelState = MutableStateFlow(PlayitTunnelState())
    val tunnelState: StateFlow<PlayitTunnelState> = _tunnelState.asStateFlow()

    fun resetTunnelState() {
        _tunnelState.value = PlayitTunnelState()
    }

    /**
     * Parses a stripped console line in real time for Playit.gg claim URLs
     * and assigned public addresses (`*.joinmc.link` / `*.ply.gg`).
     */
    fun parseLogLine(line: String) {
        val claimMatch = CLAIM_URL_REGEX.find(line)
        val addressMatch = PUBLIC_ADDR_REGEX.find(line)

        if (claimMatch != null || addressMatch != null) {
            _tunnelState.update { current ->
                current.copy(
                    claimUrl = claimMatch?.value?.trimEnd('.', ',', ';', ')', ']') ?: current.claimUrl,
                    publicAddress = addressMatch?.value?.lowercase() ?: current.publicAddress
                )
            }
        }
    }

    /**
     * Ensures the Playit.gg plugin state in `{serverDir}/plugins/` matches [enabled].
     * When enabled: re-enables a disabled jar or downloads `playit-minecraft-plugin.jar`.
     * When disabled: disables/removes any Playit plugin jar from `/plugins/`.
     */
    suspend fun syncPlayitPlugin(serverDir: File, enabled: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val pluginsDir = File(serverDir, "plugins").apply { mkdirs() }
                val activeJar = File(pluginsDir, PLAYIT_JAR_NAME)
                val disabledJar = File(pluginsDir, "$PLAYIT_JAR_NAME.disabled")

                if (!enabled) {
                    pluginsDir.listFiles().orEmpty()
                        .filter { file ->
                            val lower = file.name.lowercase()
                            lower.contains("playit") &&
                                (lower.endsWith(".jar") || lower.endsWith(".jar.disabled"))
                        }
                        .forEach { it.delete() }
                    resetTunnelState()
                    return@runCatching
                }

                if (activeJar.exists() && activeJar.length() > 0L) {
                    return@runCatching
                }

                if (disabledJar.exists() && disabledJar.length() > 0L) {
                    if (!disabledJar.renameTo(activeJar)) {
                        disabledJar.copyTo(activeJar, overwrite = true)
                        disabledJar.delete()
                    }
                    return@runCatching
                }

                val downloadUrl = resolvePlayitDownloadUrl()
                val tempPart = File(pluginsDir, "$PLAYIT_JAR_NAME.part")
                tempPart.delete()

                val request = Request.Builder()
                    .url(downloadUrl)
                    .header("User-Agent", USER_AGENT)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException(
                            "Failed to download Playit plugin (HTTP ${response.code}: ${response.message})"
                        )
                    }
                    val body = response.body ?: throw IOException("Empty body downloading Playit plugin")
                    body.byteStream().use { input ->
                        FileOutputStream(tempPart).use { output ->
                            input.copyTo(output, bufferSize = 32 * 1024)
                        }
                    }
                }

                if (tempPart.length() < 1024L) {
                    tempPart.delete()
                    throw IOException("Downloaded Playit JAR appears invalid or truncated")
                }

                if (!tempPart.renameTo(activeJar)) {
                    tempPart.copyTo(activeJar, overwrite = true)
                    tempPart.delete()
                }
            }
        }

    private fun resolvePlayitDownloadUrl(): String {
        val directCheck = Request.Builder()
            .url(PLAYIT_LATEST_DIRECT_URL)
            .head()
            .header("User-Agent", USER_AGENT)
            .build()

        try {
            httpClient.newCall(directCheck).execute().use { resp ->
                if (resp.isSuccessful) return PLAYIT_LATEST_DIRECT_URL
            }
        } catch (_: Throwable) {
            // Fall through to GitHub Releases API lookup
        }

        val apiRequest = Request.Builder()
            .url(PLAYIT_GITHUB_LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .build()

        httpClient.newCall(apiRequest).execute().use { response ->
            if (!response.isSuccessful) {
                return PLAYIT_LATEST_DIRECT_URL
            }
            val body = response.body?.string() ?: return PLAYIT_LATEST_DIRECT_URL
            val release = json.decodeFromString<GitHubRelease>(body)
            val jarAsset = release.assets.firstOrNull {
                it.name.endsWith(".jar", ignoreCase = true)
            }
            return jarAsset?.browserDownloadUrl ?: PLAYIT_LATEST_DIRECT_URL
        }
    }

    companion object {
        const val PLAYIT_JAR_NAME = "playit-minecraft-plugin.jar"
        private const val PLAYIT_LATEST_DIRECT_URL =
            "https://github.com/playit-cloud/playit-minecraft-plugin/releases/latest/download/playit-minecraft-plugin.jar"
        private const val PLAYIT_GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/playit-cloud/playit-minecraft-plugin/releases/latest"
        private const val USER_AGENT = "PocketPaper32/1.0"

        private val CLAIM_URL_REGEX = Regex("""https?://playit\.gg/claim/[A-Za-z0-9_-]+""")
        private val PUBLIC_ADDR_REGEX = Regex(
            """[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9-]+)*\.(?:joinmc\.link|ply\.gg)(?::\d{1,5})?""",
            RegexOption.IGNORE_CASE
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
