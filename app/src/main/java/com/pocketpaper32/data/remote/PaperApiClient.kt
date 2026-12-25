package com.pocketpaper32.data.remote

import com.pocketpaper32.data.model.PaperBuild
import com.pocketpaper32.data.model.PaperDownloadProgress
import com.pocketpaper32.data.model.PaperInstallResult
import com.pocketpaper32.data.model.PaperProjectResponse
import com.pocketpaper32.runtime.RuntimeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class PaperApiClient(
    baseClient: OkHttpClient = defaultClient()
) {

    private val client: OkHttpClient = baseClient.newBuilder()
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", PAPER_USER_AGENT)
                .header("Accept", "application/json")
                .build()
            chain.proceed(request)
        }
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun fetchSupportedVersions(): List<String> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(PAPER_PROJECT_URL)
            .build()

        val projectResponse: PaperProjectResponse = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("PaperMC Fill v3 API error HTTP ${response.code}: ${response.message}")
            }
            val body = response.body?.string()
                ?: throw IOException("Empty response from PaperMC Fill v3 API")
            json.decodeFromString(body)
        }

        projectResponse.versions.values
            .flatten()
            .asSequence()
            .filter { isSupportedMinecraftVersion(it) }
            .distinct()
            .sortedWith { a, b ->
                val tupleA = RuntimeManager.parseVersionTuple(a) ?: Triple(0, 0, 0)
                val tupleB = RuntimeManager.parseVersionTuple(b) ?: Triple(0, 0, 0)
                RuntimeManager.compareTuples(tupleB, tupleA) // Newest first
            }
            .toList()
    }

    suspend fun fetchBuilds(minecraftVersion: String): List<PaperBuild> = withContext(Dispatchers.IO) {
        require(isSupportedMinecraftVersion(minecraftVersion)) {
            "Minecraft version $minecraftVersion is outside supported OpenJDK 17 range 1.16.5 – 1.20.4"
        }
        val url = "$PAPER_PROJECT_URL/versions/$minecraftVersion/builds"
        val request = Request.Builder().url(url).build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(
                    "Failed to fetch Paper builds for $minecraftVersion (HTTP ${response.code})"
                )
            }
            val body = response.body?.string()
                ?: throw IOException("Empty builds response for $minecraftVersion")
            json.decodeFromString(body)
        }
    }

    suspend fun fetchLatestStableBuild(minecraftVersion: String): PaperBuild {
        val builds = fetchBuilds(minecraftVersion)
        return builds
            .filter {
                it.channel.equals("STABLE", ignoreCase = true) &&
                    it.downloads.containsKey(SERVER_DEFAULT_KEY)
            }
            .maxByOrNull { it.id }
            ?: builds
                .filter { it.downloads.containsKey(SERVER_DEFAULT_KEY) }
                .maxByOrNull { it.id }
            ?: throw IOException("No downloadable STABLE Paper build found for $minecraftVersion")
    }

    suspend fun installPaperServer(
        serverDir: File,
        serverName: String,
        minecraftVersion: String,
        overwriteConfigs: Boolean = false,
        onProgress: (PaperDownloadProgress) -> Unit = {}
    ): PaperInstallResult = withContext(Dispatchers.IO) {
        if (!serverDir.exists()) {
            serverDir.mkdirs()
        }

        onProgress(PaperDownloadProgress(stage = "Fetching latest STABLE build for $minecraftVersion"))
        val build = fetchLatestStableBuild(minecraftVersion)
        val downloadMeta = build.downloads[SERVER_DEFAULT_KEY]
            ?: throw IOException("Build #${build.id} does not expose '$SERVER_DEFAULT_KEY'")

        val jarTarget = File(serverDir, "server.jar")
        val tempJar = File(serverDir, "server.jar.part")
        tempJar.delete()

        val downloadRequest = Request.Builder()
            .url(downloadMeta.url)
            .build()

        client.newCall(downloadRequest).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Failed to download Paper JAR (HTTP ${response.code})")
            }
            val body = response.body ?: throw IOException("Empty response body for Paper JAR")
            val totalBytes = if (body.contentLength() > 0L) body.contentLength() else downloadMeta.size

            onProgress(
                PaperDownloadProgress(
                    stage = "Downloading Paper $minecraftVersion #${build.id}",
                    bytesRead = 0L,
                    totalBytes = totalBytes
                )
            )

            body.byteStream().use { input ->
                FileOutputStream(tempJar).use { output ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                    var bytesRead = 0L
                    var lastReport = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        bytesRead += read
                        if (bytesRead - lastReport >= PROGRESS_STEP_BYTES ||
                            (totalBytes > 0L && bytesRead == totalBytes)
                        ) {
                            lastReport = bytesRead
                            onProgress(
                                PaperDownloadProgress(
                                    stage = "Downloading Paper $minecraftVersion #${build.id}",
                                    bytesRead = bytesRead,
                                    totalBytes = totalBytes
                                )
                            )
                        }
                    }
                }
            }
        }

        val expectedSha256 = downloadMeta.checksums?.sha256?.trim()?.lowercase()
        var shaVerified = false
        if (!expectedSha256.isNullOrBlank()) {
            onProgress(PaperDownloadProgress(stage = "Verifying SHA-256 checksum"))
            val actualSha256 = computeSha256(tempJar)
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                tempJar.delete()
                throw IOException(
                    "SHA-256 mismatch for Paper JAR (expected $expectedSha256, got $actualSha256)"
                )
            }
            shaVerified = true
        }

        if (jarTarget.exists()) {
            jarTarget.delete()
        }
        if (!tempJar.renameTo(jarTarget)) {
            tempJar.copyTo(jarTarget, overwrite = true)
            tempJar.delete()
        }

        onProgress(PaperDownloadProgress(stage = "Generating EULA & low-RAM/fast-chunk configs"))
        ensureServerConfigs(
            serverDir = serverDir,
            serverName = serverName,
            overwrite = overwriteConfigs
        )

        PaperInstallResult(
            minecraftVersion = minecraftVersion,
            buildId = build.id,
            jarFilePath = jarTarget.absolutePath,
            sha256Verified = shaVerified
        )
    }

    fun ensureServerConfigs(
        serverDir: File,
        serverName: String,
        overwrite: Boolean = false
    ) {
        if (!serverDir.exists()) {
            serverDir.mkdirs()
        }
        File(serverDir, "plugins").mkdirs()

        val eulaFile = File(serverDir, "eula.txt")
        if (overwrite || !eulaFile.exists()) {
            eulaFile.writeText(
                buildString {
                    appendLine("# Generated by PocketPaper32")
                    appendLine("# By setting eula=true below you indicate agreement to the Minecraft EULA (https://aka.ms/MinecraftEULA).")
                    appendLine("eula=true")
                }
            )
        }

        val propsFile = File(serverDir, "server.properties")
        if (overwrite || !propsFile.exists()) {
            val sanitizedMotd = serverName
                .replace('\n', ' ')
                .replace('\r', ' ')
                .ifBlank { "PocketPaper32 Server" }
            propsFile.writeText(
                buildString {
                    appendLine("# PocketPaper32 - ARM32 Low-RAM & Fast-Chunk Server Properties")
                    appendLine("server-port=25565")
                    appendLine("view-distance=5")
                    appendLine("simulation-distance=4")
                    appendLine("max-players=6")
                    appendLine("network-compression-threshold=256")
                    appendLine("entity-broadcast-range-percentage=75")
                    appendLine("online-mode=true")
                    appendLine("motd=$sanitizedMotd")
                    appendLine("level-name=world")
                    appendLine("gamemode=survival")
                    appendLine("difficulty=normal")
                    appendLine("pvp=true")
                    appendLine("white-list=false")
                    appendLine("spawn-protection=16")
                    appendLine("enable-command-block=false")
                    appendLine("allow-flight=false")
                    appendLine("max-tick-time=60000")
                    // Async region writes prevent per-chunk fsync stalls on mobile eMMC flash
                    appendLine("sync-chunk-writes=false")
                    appendLine("enable-query=false")
                    appendLine("enable-rcon=false")
                }
            )
        }

        val bukkitFile = File(serverDir, "bukkit.yml")
        if (overwrite || !bukkitFile.exists()) {
            bukkitFile.writeText(
                """
                # PocketPaper32 - Low-RAM Entity Spawn Tuning
                settings:
                  allow-end: true
                  warn-on-overload: false
                  permissions-file: permissions.yml
                  update-folder: update
                  plugin-profiling: false
                  connection-throttle: 4000
                  query-plugins: false
                  deprecated-verbose: default
                  shutdown-message: Server closed
                spawn-limits:
                  monsters: 40
                  animals: 7
                  water-animals: 3
                  water-ambient: 4
                  axolotls: 2
                  ambient: 1
                ticks-per:
                  animal-spawns: 400
                  monster-spawns: 10
                  water-spawns: 400
                  water-ambient-spawns: 400
                  axolotl-spawns: 400
                  ambient-spawns: 400
                  autosave: 6000
                """.trimIndent() + "\n"
            )
        }

        val spigotFile = File(serverDir, "spigot.yml")
        if (overwrite || !spigotFile.exists()) {
            spigotFile.writeText(
                """
                # PocketPaper32 - Low-RAM & Fast Chunk I/O Spigot Tuning
                settings:
                  save-user-cache-on-stop-only: true
                world-settings:
                  default:
                    mob-spawn-range: 4
                    arrow-despawn-rate: 300
                    item-despawn-rate: 4000
                    merge-radius:
                      item: 3.5
                      exp: 4.0
                    entity-activation-range:
                      animals: 16
                      monsters: 24
                      raiders: 32
                      misc: 8
                    ticks-per:
                      hopper-transfer: 8
                      hopper-check: 4
                """.trimIndent() + "\n"
            )
        }

        optimizePaperConfigsIfPresent(serverDir)
    }

    /**
     * Applies low-RAM and fast-chunk optimizations to an existing server profile without
     * clobbering server-port, MOTD, online-mode, or Paper's internal `_version` schema markers.
     */
    fun applyOptimizationPreset(serverDir: File, serverName: String) {
        ensureServerConfigs(serverDir, serverName, overwrite = false)

        val propsFile = File(serverDir, "server.properties")
        if (propsFile.exists()) {
            val optimizedProps = mapOf(
                "view-distance" to "5",
                "simulation-distance" to "4",
                "network-compression-threshold" to "256",
                "entity-broadcast-range-percentage" to "75",
                "sync-chunk-writes" to "false"
            )
            val lines = propsFile.readLines().toMutableList()
            val seen = mutableSetOf<String>()
            for (i in lines.indices) {
                val trimmed = lines[i].trim()
                if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
                val key = trimmed.substringBefore('=', missingDelimiterValue = "").trim()
                val replacement = optimizedProps[key]
                if (replacement != null) {
                    lines[i] = "$key=$replacement"
                    seen.add(key)
                }
            }
            optimizedProps.forEach { (k, v) ->
                if (k !in seen) lines.add("$k=$v")
            }
            propsFile.writeText(lines.joinToString("\n") + "\n")
        }

        val bukkitFile = File(serverDir, "bukkit.yml")
        if (bukkitFile.exists()) {
            var text = bukkitFile.readText()
            text = replaceYamlKeyInSection(text, "spawn-limits", "monsters", "40")
            text = replaceYamlKeyInSection(text, "spawn-limits", "animals", "7")
            text = replaceYamlKeyInSection(text, "spawn-limits", "water-animals", "3")
            text = replaceYamlKeyInSection(text, "spawn-limits", "ambient", "1")
            text = replaceYamlKeyInSection(text, "ticks-per", "animal-spawns", "400")
            text = replaceYamlKeyInSection(text, "ticks-per", "monster-spawns", "10")
            bukkitFile.writeText(text)
        }

        val spigotFile = File(serverDir, "spigot.yml")
        if (spigotFile.exists()) {
            var text = spigotFile.readText()
            text = replaceYamlKeyInSection(text, "settings", "save-user-cache-on-stop-only", "true")
            text = replaceYamlKeyInSection(text, "default", "mob-spawn-range", "4")
            text = replaceYamlKeyInSection(text, "default", "arrow-despawn-rate", "300")
            text = replaceYamlKeyInSection(text, "entity-activation-range", "animals", "16")
            text = replaceYamlKeyInSection(text, "entity-activation-range", "monsters", "24")
            text = replaceYamlKeyInSection(text, "entity-activation-range", "misc", "8")
            text = replaceYamlKeyInSection(text, "merge-radius", "item", "3.5")
            text = replaceYamlKeyInSection(text, "merge-radius", "exp", "4.0")
            spigotFile.writeText(text)
        }

        optimizePaperConfigsIfPresent(serverDir)
    }

    /**
     * Safely tunes Paper 1.19–1.20.4 `config/paper-global.yml` and `config/paper-world-defaults.yml`
     * only after Paper has generated them with their exact `_version` header.
     */
    fun optimizePaperConfigsIfPresent(serverDir: File) {
        val paperGlobal = File(serverDir, "config/paper-global.yml")
        if (paperGlobal.exists() && paperGlobal.isFile) {
            var text = paperGlobal.readText()
            // 3 parallel chunk workers + 2 async disk I/O threads on 8-core Helio G36
            text = replaceYamlKeyInSection(text, "chunk-system", "gen-parallelism", "default")
            text = replaceYamlKeyInSection(text, "chunk-system", "io-threads", "2")
            text = replaceYamlKeyInSection(text, "chunk-system", "worker-threads", "3")
            paperGlobal.writeText(text)
        }

        val paperWorld = File(serverDir, "config/paper-world-defaults.yml")
        if (paperWorld.exists() && paperWorld.isFile) {
            var text = paperWorld.readText()
            text = replaceYamlKeyInSection(text, "chunks", "max-auto-save-chunks-per-tick", "6")
            text = replaceYamlKeyInSection(text, "chunks", "delay-chunk-unloads-by", "5s")
            text = replaceYamlKeyInSection(text, "chunks", "prevent-moving-into-unloaded-chunks", "true")
            text = replaceYamlKeyInSection(text, "environment", "optimize-explosions", "true")
            text = replaceYamlKeyInSection(text, "collisions", "max-entity-collisions", "2")
            text = replaceYamlKeyInSection(text, "tick-rates", "container-update", "3")
            text = replaceYamlKeyInSection(text, "tick-rates", "mob-spawner", "2")
            text = replaceYamlKeyInSection(text, "hopper", "disable-move-event", "true")
            text = replaceYamlKeyInSection(text, "misc", "redstone-implementation", "ALTERNATE_CURRENT")
            paperWorld.writeText(text)
        }
    }

    private fun replaceYamlKeyInSection(
        yamlText: String,
        sectionName: String,
        keyName: String,
        newValue: String
    ): String {
        val lines = yamlText.lines().toMutableList()
        var inSection = false
        var sectionIndent = -1

        for (i in lines.indices) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue

            val indent = line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            if (inSection && indent <= sectionIndent) {
                inSection = false
            }

            if (trimmed == "$sectionName:") {
                inSection = true
                sectionIndent = indent
                continue
            }

            if (inSection && trimmed.startsWith("$keyName:")) {
                val prefix = line.substring(0, indent)
                lines[i] = "$prefix$keyName: $newValue"
            }
        }
        return lines.joinToString("\n")
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val PAPER_PROJECT_URL = "https://fill.papermc.io/v3/projects/paper"
        const val PAPER_USER_AGENT = "PocketPaper32/1.0"
        private const val SERVER_DEFAULT_KEY = "server:default"
        private const val DOWNLOAD_BUFFER_SIZE = 32 * 1024
        private const val PROGRESS_STEP_BYTES = 128 * 1024L

        private val MIN_MC_VERSION = Triple(1, 16, 5)
        private val MAX_MC_VERSION = Triple(1, 20, 4)

        fun isSupportedMinecraftVersion(version: String): Boolean {
            if (version.contains('-')) return false
            val tuple = RuntimeManager.parseVersionTuple(version) ?: return false
            return RuntimeManager.compareTuples(tuple, MIN_MC_VERSION) >= 0 &&
                RuntimeManager.compareTuples(tuple, MAX_MC_VERSION) <= 0
        }

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
