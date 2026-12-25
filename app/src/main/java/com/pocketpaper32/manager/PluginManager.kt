package com.pocketpaper32.manager

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.pocketpaper32.data.model.InstalledPlugin
import com.pocketpaper32.data.model.ModrinthHit
import com.pocketpaper32.data.model.ModrinthSearchResponse
import com.pocketpaper32.data.model.ModrinthVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class PluginManager(
    private val context: Context,
    baseClient: OkHttpClient = defaultClient()
) {

    private val client: OkHttpClient = baseClient.newBuilder()
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", MODRINTH_USER_AGENT)
                .build()
            chain.proceed(req)
        }
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun listInstalledPlugins(serverDir: File): List<InstalledPlugin> {
        val pluginsDir = File(serverDir, "plugins")
        if (!pluginsDir.exists() || !pluginsDir.isDirectory) return emptyList()

        return pluginsDir.listFiles().orEmpty()
            .filter { file ->
                file.isFile && (file.name.endsWith(".jar", ignoreCase = true) ||
                    file.name.endsWith(".jar.disabled", ignoreCase = true))
            }
            .sortedBy { it.name.lowercase() }
            .map { file ->
                val enabled = file.name.endsWith(".jar", ignoreCase = true)
                val displayName = file.name
                    .removeSuffix(".disabled")
                    .removeSuffix(".jar")
                InstalledPlugin(
                    name = displayName,
                    fileName = file.name,
                    filePath = file.absolutePath,
                    sizeBytes = file.length(),
                    isEnabled = enabled
                )
            }
    }

    suspend fun importLocalPlugins(serverDir: File, uris: List<Uri>): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val pluginsDir = File(serverDir, "plugins").apply { mkdirs() }
                var importedCount = 0

                for (uri in uris) {
                    val rawName = resolveDisplayName(uri) ?: "plugin-${System.currentTimeMillis()}.jar"
                    val safeName = sanitizeJarFilename(rawName)
                    val target = File(pluginsDir, safeName)
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to read selected file: $rawName")

                    input.use { src ->
                        FileOutputStream(target).use { dst ->
                            src.copyTo(dst, bufferSize = 32 * 1024)
                        }
                    }
                    importedCount++
                }
                importedCount
            }
        }

    fun togglePluginEnabled(plugin: InstalledPlugin): Boolean {
        val currentFile = File(plugin.filePath)
        if (!currentFile.exists()) return false

        val targetName = if (plugin.isEnabled) {
            "${currentFile.name}.disabled"
        } else {
            currentFile.name.removeSuffix(".disabled")
        }
        val targetFile = File(currentFile.parentFile, targetName)
        return currentFile.renameTo(targetFile)
    }

    fun deletePlugin(plugin: InstalledPlugin): Boolean {
        return File(plugin.filePath).delete()
    }

    suspend fun searchPaperPlugins(
        query: String,
        limit: Int = 20,
        offset: Int = 0
    ): Result<List<ModrinthHit>> = withContext(Dispatchers.IO) {
        runCatching {
            val urlBuilder = MODRINTH_SEARCH_URL.toHttpUrl().newBuilder()
                .addQueryParameter("facets", PAPER_FACETS_JSON)
                .addQueryParameter("limit", limit.toString())
                .addQueryParameter("offset", offset.toString())

            if (query.isNotBlank()) {
                urlBuilder.addQueryParameter("query", query.trim())
            }

            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Modrinth search failed (HTTP ${response.code})")
                }
                val body = response.body?.string()
                    ?: throw IOException("Empty response from Modrinth search API")
                json.decodeFromString<ModrinthSearchResponse>(body).hits
            }
        }
    }

    suspend fun installModrinthPlugin(
        serverDir: File,
        projectId: String,
        minecraftVersion: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val versionsUrl = "$MODRINTH_API_BASE/project/$projectId/version"
            val request = Request.Builder()
                .url(versionsUrl)
                .header("Accept", "application/json")
                .build()

            val versions: List<ModrinthVersion> = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Failed to fetch Modrinth plugin versions (HTTP ${response.code})")
                }
                val body = response.body?.string()
                    ?: throw IOException("Empty versions payload from Modrinth")
                json.decodeFromString(body)
            }

            val selectedVersion = selectBestPaperVersion(versions, minecraftVersion)
                ?: throw IOException("No compatible Paper/Spigot/Bukkit JAR found for $minecraftVersion")

            val fileMeta = selectedVersion.files.firstOrNull {
                it.primary && it.filename.endsWith(".jar", ignoreCase = true)
            } ?: selectedVersion.files.firstOrNull {
                it.filename.endsWith(".jar", ignoreCase = true)
            } ?: selectedVersion.files.firstOrNull()
                ?: throw IOException("No downloadable file attached to version ${selectedVersion.versionNumber}")

            val pluginsDir = File(serverDir, "plugins").apply { mkdirs() }
            val safeName = sanitizeJarFilename(fileMeta.filename)
            val tempFile = File(pluginsDir, "$safeName.part")
            val finalFile = File(pluginsDir, safeName)
            tempFile.delete()

            val downloadReq = Request.Builder().url(fileMeta.url).build()
            client.newCall(downloadReq).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Failed to download plugin JAR (HTTP ${response.code})")
                }
                val body = response.body ?: throw IOException("Empty plugin download body")
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            safeName
        }
    }

    private fun selectBestPaperVersion(
        versions: List<ModrinthVersion>,
        mcVersion: String
    ): ModrinthVersion? {
        val supportedLoaders = setOf("paper", "purpur", "spigot", "bukkit", "folia")
        val paperCompatible = versions.filter { v ->
            v.files.any { it.filename.endsWith(".jar", ignoreCase = true) } &&
                (v.loaders.isEmpty() || v.loaders.any { it.lowercase() in supportedLoaders })
        }

        // Exact Minecraft version match with Paper loader first
        paperCompatible.firstOrNull { v ->
            mcVersion in v.gameVersions && v.loaders.any { it.equals("paper", ignoreCase = true) }
        }?.let { return it }

        // Exact Minecraft version match with any Bukkit/Spigot/Paper loader
        paperCompatible.firstOrNull { v ->
            mcVersion in v.gameVersions
        }?.let { return it }

        // Fallback to major.minor prefix match (e.g., 1.20.4 -> 1.20)
        val majorMinor = mcVersion.split('.').take(2).joinToString(".")
        paperCompatible.firstOrNull { v ->
            v.gameVersions.any { it.startsWith(majorMinor) }
        }?.let { return it }

        return paperCompatible.firstOrNull()
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun sanitizeJarFilename(raw: String): String {
        val base = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (base.endsWith(".jar", ignoreCase = true)) base else "$base.jar"
    }

    companion object {
        private const val MODRINTH_API_BASE = "https://api.modrinth.com/v2"
        private const val MODRINTH_SEARCH_URL = "$MODRINTH_API_BASE/search"
        private const val PAPER_FACETS_JSON = """[["categories:paper"]]"""
        private const val MODRINTH_USER_AGENT = "PocketPaper32/1.0 (Android; armeabi-v7a)"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
