package com.pocketpaper32.runtime

import android.content.Context
import android.net.Uri
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import com.pocketpaper32.data.model.GitHubAsset
import com.pocketpaper32.data.model.GitHubRelease
import com.pocketpaper32.data.model.JreType
import com.pocketpaper32.data.model.RuntimeInstallState
import com.pocketpaper32.data.model.RuntimeStatus
import com.pocketpaper32.data.model.RuntimeVerificationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

class RuntimeManager(
    private val context: Context,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val runtimesRootDir: File
        get() = File(context.filesDir, "runtimes").apply { mkdirs() }

    private val tempDownloadDir: File
        get() = File(context.cacheDir, "runtime_downloads").apply { mkdirs() }

    private val _installState = MutableStateFlow<RuntimeInstallState>(RuntimeInstallState.Idle)
    val installState: StateFlow<RuntimeInstallState> = _installState.asStateFlow()

    private val _runtimeStatuses = MutableStateFlow<Map<JreType, RuntimeStatus>>(emptyMap())
    val runtimeStatuses: StateFlow<Map<JreType, RuntimeStatus>> = _runtimeStatuses.asStateFlow()

    init {
        cleanupLegacyAndTempFiles()
        refreshStatusesSync(runVerification = false)
    }

    private fun cleanupLegacyAndTempFiles() {
        runCatching {
            File(runtimesRootDir, "jre8").takeIf { it.exists() }?.deleteRecursively()
            File(runtimesRootDir, "jre8.staging").takeIf { it.exists() }?.deleteRecursively()
            tempDownloadDir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    fun getRuntimeDir(jreType: JreType): File = File(runtimesRootDir, jreType.dirName)

    fun getJavaBinary(jreType: JreType): File = File(getRuntimeDir(jreType), "bin/java")

    fun requiredRuntimeForMinecraft(@Suppress("UNUSED_PARAMETER") mcVersion: String): JreType =
        JreType.JRE_17

    fun buildLdLibraryPath(runtimeDir: File): String {
        val candidates = listOf(
            File(runtimeDir, "lib"),
            File(runtimeDir, "lib/client"),
            File(runtimeDir, "lib/server"),
            File(runtimeDir, "lib/jli"),
            File(runtimeDir, "lib/arm"),
            File(runtimeDir, "lib/arm/client"),
            File(runtimeDir, "lib/arm/server"),
            File(runtimeDir, "lib/arm/jli"),
            File(runtimeDir, "jre/lib/arm"),
            File(runtimeDir, "jre/lib/arm/client"),
            File(runtimeDir, "jre/lib/arm/jli")
        )
        // Always include lib and lib/client explicitly, plus any existing ARM32 library subdirectories
        val ordered = linkedSetOf<String>()
        ordered.add(File(runtimeDir, "lib").absolutePath)
        ordered.add(File(runtimeDir, "lib/client").absolutePath)
        candidates.forEach { dir ->
            if (dir.exists() && dir.isDirectory) {
                ordered.add(dir.absolutePath)
            }
        }
        return ordered.joinToString(separator = File.pathSeparator)
    }

    fun buildJavaEnvironment(jreType: JreType): Map<String, String> {
        val runtimeDir = getRuntimeDir(jreType)
        val tmpDir = File(context.cacheDir, "jvm_tmp").apply { mkdirs() }
        return mapOf(
            "JAVA_HOME" to runtimeDir.absolutePath,
            "LD_LIBRARY_PATH" to buildLdLibraryPath(runtimeDir),
            "HOME" to context.filesDir.absolutePath,
            "TMPDIR" to tmpDir.absolutePath,
            "LANG" to "C.UTF-8"
        )
    }

    suspend fun refreshAllStatuses(runVerification: Boolean = true): Map<JreType, RuntimeStatus> =
        withContext(Dispatchers.IO) {
            refreshStatusesSync(runVerification)
        }

    private fun refreshStatusesSync(runVerification: Boolean): Map<JreType, RuntimeStatus> {
        val map = JreType.entries.associateWith { jreType ->
            val runtimeDir = getRuntimeDir(jreType)
            val javaExe = getJavaBinary(jreType)
            val installed = javaExe.exists() && javaExe.isFile
            if (!installed) {
                RuntimeStatus(
                    jreType = jreType,
                    isInstalled = false,
                    isVerified = false,
                    javaBinaryPath = null,
                    ldLibraryPath = null,
                    versionOutput = null,
                    errorMessage = null
                )
            } else if (runVerification) {
                val verification = verifyRuntimeSync(jreType)
                RuntimeStatus(
                    jreType = jreType,
                    isInstalled = true,
                    isVerified = verification.isValid,
                    javaBinaryPath = javaExe.absolutePath,
                    ldLibraryPath = buildLdLibraryPath(runtimeDir),
                    versionOutput = verification.versionOutput.ifBlank { null },
                    errorMessage = verification.errorMessage
                )
            } else {
                val prev = _runtimeStatuses.value[jreType]
                RuntimeStatus(
                    jreType = jreType,
                    isInstalled = true,
                    isVerified = prev?.isVerified == true,
                    javaBinaryPath = javaExe.absolutePath,
                    ldLibraryPath = buildLdLibraryPath(runtimeDir),
                    versionOutput = prev?.versionOutput,
                    errorMessage = prev?.errorMessage
                )
            }
        }
        _runtimeStatuses.value = map
        return map
    }

    suspend fun verifyRuntime(jreType: JreType): RuntimeVerificationResult =
        withContext(Dispatchers.IO) {
            val result = verifyRuntimeSync(jreType)
            refreshStatusesSync(runVerification = false)
            _runtimeStatuses.update { current ->
                val runtimeDir = getRuntimeDir(jreType)
                val javaExe = getJavaBinary(jreType)
                current + (jreType to RuntimeStatus(
                    jreType = jreType,
                    isInstalled = javaExe.exists() && javaExe.isFile,
                    isVerified = result.isValid,
                    javaBinaryPath = javaExe.takeIf { it.exists() }?.absolutePath,
                    ldLibraryPath = if (runtimeDir.exists()) buildLdLibraryPath(runtimeDir) else null,
                    versionOutput = result.versionOutput.ifBlank { null },
                    errorMessage = result.errorMessage
                ))
            }
            result
        }

    private fun verifyRuntimeSync(jreType: JreType): RuntimeVerificationResult {
        val runtimeDir = getRuntimeDir(jreType)
        val javaExe = getJavaBinary(jreType)
        if (!javaExe.exists() || !javaExe.isFile) {
            return RuntimeVerificationResult(
                isValid = false,
                versionOutput = "",
                exitCode = -1,
                errorMessage = "Java binary not found at ${javaExe.absolutePath}"
            )
        }

        ensureExecutablePermissions(runtimeDir)

        return try {
            val pb = ProcessBuilder(javaExe.absolutePath, "-version")
                .directory(runtimeDir)
                .redirectErrorStream(true)
            pb.environment().putAll(buildJavaEnvironment(jreType))

            val process = pb.start()
            val finished = process.waitFor(15, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return RuntimeVerificationResult(
                    isValid = false,
                    versionOutput = "",
                    exitCode = -1,
                    errorMessage = "Timed out waiting for java -version"
                )
            }

            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val exitCode = process.exitValue()
            val looksValid = exitCode == 0 && (
                output.contains("version", ignoreCase = true) ||
                    output.contains("openjdk", ignoreCase = true) ||
                    output.contains("java", ignoreCase = true)
                )

            if (looksValid) {
                RuntimeVerificationResult(
                    isValid = true,
                    versionOutput = output,
                    exitCode = exitCode
                )
            } else {
                RuntimeVerificationResult(
                    isValid = false,
                    versionOutput = output,
                    exitCode = exitCode,
                    errorMessage = buildAbiMismatchHint(exitCode, output)
                )
            }
        } catch (e: Throwable) {
            RuntimeVerificationResult(
                isValid = false,
                versionOutput = "",
                exitCode = -1,
                errorMessage = "Failed to execute java binary: ${e.message ?: e::class.java.simpleName}"
            )
        }
    }

    suspend fun downloadAndInstallRuntime(
        jreType: JreType,
        customArchiveUrl: String? = null
    ): Result<RuntimeVerificationResult> = withContext(Dispatchers.IO) {
        val stagingDir = File(runtimesRootDir, "${jreType.dirName}.staging")
        val downloadedFiles = mutableListOf<File>()
        try {
            stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            val downloadPlan = if (!customArchiveUrl.isNullOrBlank()) {
                val url = customArchiveUrl.trim()
                val fileName = url.substringAfterLast('/').substringBefore('?')
                    .ifBlank { "${jreType.dirName}-custom.tar.xz" }
                listOf(PlannedDownload(fileName = fileName, url = url))
            } else {
                _installState.value = RuntimeInstallState.FetchingMetadata(jreType)
                resolveArm32AssetsFromGitHub(jreType)
            }

            for (item in downloadPlan) {
                val tempFile = File(tempDownloadDir, item.fileName)
                downloadedFiles.add(tempFile)
                downloadFileWithProgress(
                    jreType = jreType,
                    url = item.url,
                    fileName = item.fileName,
                    destination = tempFile
                )
            }

            for (archiveFile in downloadedFiles) {
                extractArchiveIntoDirectory(
                    jreType = jreType,
                    archiveFile = archiveFile,
                    targetDir = stagingDir
                )
            }

            finalizeStagingToTarget(jreType, stagingDir)

            _installState.value = RuntimeInstallState.Verifying(jreType)
            val verification = verifyRuntimeSync(jreType)
            refreshStatusesSync(runVerification = false)
            updateStatusFromVerification(jreType, verification)

            if (verification.isValid) {
                _installState.value = RuntimeInstallState.Success(jreType, verification.versionOutput)
                Result.success(verification)
            } else {
                val msg = verification.errorMessage ?: "Verification failed (exit ${verification.exitCode})"
                _installState.value = RuntimeInstallState.Error(jreType, msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Throwable) {
            stagingDir.deleteRecursively()
            val msg = e.message ?: "Runtime installation failed"
            _installState.value = RuntimeInstallState.Error(jreType, msg)
            refreshStatusesSync(runVerification = false)
            Result.failure(e)
        } finally {
            downloadedFiles.forEach { it.delete() }
        }
    }

    suspend fun importLocalArchive(
        jreType: JreType,
        uri: Uri
    ): Result<RuntimeVerificationResult> = withContext(Dispatchers.IO) {
        val stagingDir = File(runtimesRootDir, "${jreType.dirName}.staging")
        val tempFile = File(tempDownloadDir, "import-${jreType.dirName}-${System.currentTimeMillis()}.tar.xz")
        try {
            stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            _installState.value = RuntimeInstallState.Downloading(
                jreType = jreType,
                fileName = "Local archive",
                bytesRead = 0L,
                totalBytes = -1L
            )

            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Unable to open selected archive URI")
            input.use { src ->
                FileOutputStream(tempFile).use { dst ->
                    val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
                    var totalCopied = 0L
                    while (true) {
                        val read = src.read(buffer)
                        if (read <= 0) break
                        dst.write(buffer, 0, read)
                        totalCopied += read
                        _installState.value = RuntimeInstallState.Downloading(
                            jreType = jreType,
                            fileName = "Importing archive",
                            bytesRead = totalCopied,
                            totalBytes = -1L
                        )
                    }
                }
            }

            extractArchiveIntoDirectory(
                jreType = jreType,
                archiveFile = tempFile,
                targetDir = stagingDir
            )

            finalizeStagingToTarget(jreType, stagingDir)

            _installState.value = RuntimeInstallState.Verifying(jreType)
            val verification = verifyRuntimeSync(jreType)
            refreshStatusesSync(runVerification = false)
            updateStatusFromVerification(jreType, verification)

            if (verification.isValid) {
                _installState.value = RuntimeInstallState.Success(jreType, verification.versionOutput)
                Result.success(verification)
            } else {
                val msg = verification.errorMessage ?: "Verification failed (exit ${verification.exitCode})"
                _installState.value = RuntimeInstallState.Error(jreType, msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Throwable) {
            stagingDir.deleteRecursively()
            val msg = e.message ?: "Failed to import local runtime archive"
            _installState.value = RuntimeInstallState.Error(jreType, msg)
            refreshStatusesSync(runVerification = false)
            Result.failure(e)
        } finally {
            tempFile.delete()
        }
    }

    suspend fun deleteRuntime(jreType: JreType) = withContext(Dispatchers.IO) {
        getRuntimeDir(jreType).deleteRecursively()
        refreshStatusesSync(runVerification = false)
        _installState.value = RuntimeInstallState.Idle
    }

    fun resetInstallState() {
        _installState.value = RuntimeInstallState.Idle
    }

    private fun updateStatusFromVerification(jreType: JreType, verification: RuntimeVerificationResult) {
        val runtimeDir = getRuntimeDir(jreType)
        val javaExe = getJavaBinary(jreType)
        _runtimeStatuses.update { current ->
            current + (jreType to RuntimeStatus(
                jreType = jreType,
                isInstalled = javaExe.exists() && javaExe.isFile,
                isVerified = verification.isValid,
                javaBinaryPath = javaExe.takeIf { it.exists() }?.absolutePath,
                ldLibraryPath = if (runtimeDir.exists()) buildLdLibraryPath(runtimeDir) else null,
                versionOutput = verification.versionOutput.ifBlank { null },
                errorMessage = verification.errorMessage
            ))
        }
    }

    private fun resolveArm32AssetsFromGitHub(jreType: JreType): List<PlannedDownload> {
        val request = Request.Builder()
            .url(GITHUB_RELEASES_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .build()

        val releases: List<GitHubRelease> = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("GitHub API error HTTP ${response.code}: ${response.message}")
            }
            val body = response.body?.string()
                ?: throw IOException("Empty response from GitHub releases API")
            json.decodeFromString(body)
        }

        val majorTagPrefix = "jre${jreType.majorVersion}"
        val candidateReleases = releases
            .filter { !it.draft && !it.prerelease }
            .filter { release ->
                release.tagName.contains(majorTagPrefix, ignoreCase = true) ||
                    (release.name?.contains(majorTagPrefix, ignoreCase = true) == true) ||
                    release.assets.any { it.name.startsWith("$majorTagPrefix-", ignoreCase = true) }
            }

        for (release in candidateReleases) {
            val unified = selectUnifiedArm32Asset(release.assets, jreType)
            if (unified != null) {
                return listOf(PlannedDownload(unified.name, unified.browserDownloadUrl))
            }

            // Support PojavLauncher split packaging: universal.tar.xz + bin-arm.tar.xz
            val universal = release.assets.firstOrNull { asset ->
                asset.name.equals("universal.tar.xz", ignoreCase = true) ||
                    asset.name.equals("universal.tar.gz", ignoreCase = true)
            }
            val binArm = release.assets.firstOrNull { asset ->
                val lower = asset.name.lowercase()
                (lower == "bin-arm.tar.xz" || lower == "bin-arm.tar.gz" ||
                    lower.contains("bin-armv7")) &&
                    !lower.contains("arm64") && !lower.contains("aarch64")
            }
            if (universal != null && binArm != null) {
                return listOf(
                    PlannedDownload(universal.name, universal.browserDownloadUrl),
                    PlannedDownload(binArm.name, binArm.browserDownloadUrl)
                )
            }
        }

        throw IOException(
            "No ARM32 (armeabi-v7a) ${jreType.displayName} archive found in GitHub releases. " +
                "Use 'Import Local .tar.xz' or a custom download URL."
        )
    }

    private fun selectUnifiedArm32Asset(assets: List<GitHubAsset>, jreType: JreType): GitHubAsset? {
        val prefix = "jre${jreType.majorVersion}-"
        return assets
            .filter { asset ->
                val lower = asset.name.lowercase()
                val isArchive = lower.endsWith(".tar.xz") || lower.endsWith(".tar.gz") || lower.endsWith(".tgz")
                val matchesMajor = lower.startsWith(prefix) || lower.contains("jdk${jreType.majorVersion}")
                val isArm32 = (lower.contains("-arm-") || lower.contains("-arm.") ||
                    lower.contains("armv7") || lower.contains("armeabi") || lower.contains("arm32")) &&
                    !lower.contains("arm64") && !lower.contains("aarch64") &&
                    !lower.contains("x86") && !lower.contains("debug")
                isArchive && matchesMajor && isArm32
            }
            .sortedByDescending { it.name.contains("release", ignoreCase = true) }
            .firstOrNull()
    }

    private fun downloadFileWithProgress(
        jreType: JreType,
        url: String,
        fileName: String,
        destination: File
    ) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Download failed (HTTP ${response.code}) for $fileName")
            }
            val body = response.body ?: throw IOException("Empty download body for $fileName")
            val totalBytes = body.contentLength()

            _installState.value = RuntimeInstallState.Downloading(
                jreType = jreType,
                fileName = fileName,
                bytesRead = 0L,
                totalBytes = totalBytes
            )

            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
                    var bytesRead = 0L
                    var lastEmitted = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        bytesRead += read
                        if (bytesRead - lastEmitted >= PROGRESS_EMIT_STEP_BYTES ||
                            (totalBytes > 0L && bytesRead == totalBytes)
                        ) {
                            lastEmitted = bytesRead
                            _installState.value = RuntimeInstallState.Downloading(
                                jreType = jreType,
                                fileName = fileName,
                                bytesRead = bytesRead,
                                totalBytes = totalBytes
                            )
                        }
                    }
                }
            }
        }
    }

    private fun extractArchiveIntoDirectory(
        jreType: JreType,
        archiveFile: File,
        targetDir: File
    ) {
        val pendingLinks = mutableListOf<PendingTarLink>()
        var extractedCount = 0

        openTarInputStream(archiveFile).use { tarIn ->
            var entry: TarArchiveEntry? = tarIn.nextEntry
            while (entry != null) {
                val cleanName = entry.name
                    .removePrefix("./")
                    .trimStart('/')

                if (cleanName.isNotEmpty() && cleanName != ".") {
                    val outFile = safeResolve(targetDir, cleanName)
                    when {
                        entry.isDirectory -> {
                            outFile.mkdirs()
                        }

                        entry.isSymbolicLink -> {
                            pendingLinks += PendingTarLink(
                                destination = outFile,
                                linkTarget = entry.linkName,
                                isSymlink = true
                            )
                        }

                        entry.isLink -> {
                            pendingLinks += PendingTarLink(
                                destination = outFile,
                                linkTarget = entry.linkName.removePrefix("./").trimStart('/'),
                                isSymlink = false
                            )
                        }

                        entry.isFile -> {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out ->
                                val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
                                while (true) {
                                    val read = tarIn.read(buffer)
                                    if (read <= 0) break
                                    out.write(buffer, 0, read)
                                }
                            }
                            applyEntryPermissions(outFile, entry.mode)
                        }
                    }

                    extractedCount++
                    if (extractedCount == 1 || extractedCount % 40 == 0) {
                        _installState.value = RuntimeInstallState.Extracting(
                            jreType = jreType,
                            entriesExtracted = extractedCount,
                            currentEntry = cleanName
                        )
                    }
                }
                entry = tarIn.nextEntry
            }
        }

        // Apply symlinks and hardlinks after all regular entries are extracted
        for (link in pendingLinks) {
            link.destination.parentFile?.mkdirs()
            try {
                Os.remove(link.destination.absolutePath)
            } catch (_: ErrnoException) {
                if (link.destination.exists()) {
                    link.destination.delete()
                }
            }
            if (link.isSymlink) {
                try {
                    Os.symlink(link.linkTarget, link.destination.absolutePath)
                } catch (_: ErrnoException) {
                    // Best-effort copy if symlink target resolves inside targetDir
                    val resolved = safeResolveNullable(link.destination.parentFile ?: targetDir, link.linkTarget)
                    if (resolved != null && resolved.exists() && resolved.isFile &&
                        resolved.canonicalPath.startsWith(targetDir.canonicalPath)
                    ) {
                        resolved.copyTo(link.destination, overwrite = true)
                    }
                }
            } else {
                val targetFile = safeResolveNullable(targetDir, link.linkTarget)
                if (targetFile != null && targetFile.exists()) {
                    try {
                        Os.link(targetFile.absolutePath, link.destination.absolutePath)
                    } catch (_: ErrnoException) {
                        targetFile.copyTo(link.destination, overwrite = true)
                    }
                }
            }
        }
    }

    private fun finalizeStagingToTarget(jreType: JreType, stagingDir: File) {
        normalizeNestedRuntimeRoot(stagingDir)

        val javaExe = File(stagingDir, "bin/java")
        if (!javaExe.exists() || !javaExe.isFile) {
            throw IOException(
                "Extracted archive does not contain bin/java. Ensure you selected a valid ARM32 JRE tar archive."
            )
        }

        val targetDir = getRuntimeDir(jreType)
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        if (!stagingDir.renameTo(targetDir)) {
            stagingDir.copyRecursively(targetDir, overwrite = true)
            stagingDir.deleteRecursively()
        }

        ensureExecutablePermissions(targetDir)
    }

    private fun normalizeNestedRuntimeRoot(rootDir: File) {
        if (File(rootDir, "bin/java").exists()) return

        // Handle archives wrapped inside a single root folder (e.g. jre8-arm/bin/java or jre17/bin/java)
        val nestedBinJava = rootDir.walkTopDown()
            .maxDepth(3)
            .filter { it.name == "java" && it.parentFile?.name == "bin" && it.isFile }
            .minByOrNull { it.relativeTo(rootDir).path.length }
            ?: return

        val nestedRoot = nestedBinJava.parentFile?.parentFile ?: return
        if (nestedRoot == rootDir) return

        val tempMoveDir = File(rootDir.parentFile, "${rootDir.name}.flatten")
        tempMoveDir.deleteRecursively()
        if (!nestedRoot.renameTo(tempMoveDir)) {
            nestedRoot.copyRecursively(tempMoveDir, overwrite = true)
            nestedRoot.deleteRecursively()
        }
        rootDir.deleteRecursively()
        if (!tempMoveDir.renameTo(rootDir)) {
            tempMoveDir.copyRecursively(rootDir, overwrite = true)
            tempMoveDir.deleteRecursively()
        }
    }

    private fun ensureExecutablePermissions(runtimeDir: File) {
        val binDirs = listOf(
            File(runtimeDir, "bin"),
            File(runtimeDir, "jre/bin"),
            File(runtimeDir, "lib")
        )
        binDirs.filter { it.exists() && it.isDirectory }.forEach { dir ->
            dir.walkTopDown().forEach { file ->
                if (file.isFile && (file.parentFile?.name == "bin" ||
                        file.name == "java" ||
                        file.name == "jexec" ||
                        file.name == "jspawnhelper" ||
                        file.name.endsWith(".so") ||
                        file.name.contains(".so."))
                ) {
                    chmod755(file)
                }
            }
        }
        val primaryJava = File(runtimeDir, "bin/java")
        if (primaryJava.exists()) {
            chmod755(primaryJava)
        }
    }

    private fun chmod755(file: File) {
        try {
            Os.chmod(file.absolutePath, 0b111_101_101) // 0755
        } catch (_: Throwable) {
            file.setExecutable(true, false)
            file.setReadable(true, false)
        }
    }

    private fun applyEntryPermissions(file: File, tarMode: Int) {
        val permBits = tarMode and 0x1FF
        if (permBits != 0) {
            try {
                Os.chmod(file.absolutePath, permBits)
                return
            } catch (_: Throwable) {
                // Fall back to File flags below
            }
        }
        if ((tarMode and 0b001_000_000) != 0) {
            file.setExecutable(true, false)
        }
    }

    private fun openTarInputStream(archiveFile: File): TarArchiveInputStream {
        val buffered = BufferedInputStream(FileInputStream(archiveFile), DEFAULT_COPY_BUFFER_SIZE)
        buffered.mark(16)
        val header = ByteArray(6)
        val read = buffered.read(header)
        buffered.reset()

        val lowerName = archiveFile.name.lowercase()
        val decompressed: InputStream = when {
            isXzMagic(header, read) || lowerName.endsWith(".xz") -> {
                XZCompressorInputStream(buffered)
            }

            isGzipMagic(header, read) || lowerName.endsWith(".gz") || lowerName.endsWith(".tgz") -> {
                GzipCompressorInputStream(buffered)
            }

            else -> buffered
        }
        return TarArchiveInputStream(decompressed)
    }

    private fun isXzMagic(bytes: ByteArray, length: Int): Boolean {
        return length >= 6 &&
            bytes[0] == 0xFD.toByte() &&
            bytes[1] == 0x37.toByte() &&
            bytes[2] == 0x7A.toByte() &&
            bytes[3] == 0x58.toByte() &&
            bytes[4] == 0x5A.toByte() &&
            bytes[5] == 0x00.toByte()
    }

    private fun isGzipMagic(bytes: ByteArray, length: Int): Boolean {
        return length >= 2 &&
            bytes[0] == 0x1F.toByte() &&
            bytes[1] == 0x8B.toByte()
    }

    private fun safeResolve(root: File, relativePath: String): File {
        val resolved = File(root, relativePath)
        val rootCanonical = root.canonicalPath
        val resolvedCanonical = resolved.canonicalPath
        if (resolvedCanonical != rootCanonical &&
            !resolvedCanonical.startsWith(rootCanonical + File.separator)
        ) {
            throw SecurityException("Blocked unsafe archive path entry: $relativePath")
        }
        return resolved
    }

    private fun safeResolveNullable(root: File, relativePath: String): File? {
        return try {
            safeResolve(root, relativePath)
        } catch (_: SecurityException) {
            null
        }
    }

    private fun buildAbiMismatchHint(exitCode: Int, output: String): String {
        val abis = Build.SUPPORTED_ABIS.joinToString(",")
        return buildString {
            append("java -version failed (exit=$exitCode).")
            if (output.isNotBlank()) {
                append(" Output: $output")
            }
            if (exitCode == 126 || exitCode == 127 || output.contains("not found", ignoreCase = true)) {
                append(" Ensure this is a Bionic-compiled armeabi-v7a JRE (device ABIs: $abis).")
            }
        }
    }

    private data class PlannedDownload(
        val fileName: String,
        val url: String
    )

    private data class PendingTarLink(
        val destination: File,
        val linkTarget: String,
        val isSymlink: Boolean
    )

    companion object {
        private const val GITHUB_RELEASES_API =
            "https://api.github.com/repos/PojavLauncherTeam/android-openjdk-build-multiarch/releases?per_page=30"
        private const val USER_AGENT = "PocketPaper32/1.0"
        private const val DEFAULT_COPY_BUFFER_SIZE = 32 * 1024
        private const val PROGRESS_EMIT_STEP_BYTES = 128 * 1024L

        fun parseVersionTuple(version: String): Triple<Int, Int, Int>? {
            val clean = version.trim().substringBefore('-')
            val parts = clean.split('.')
            if (parts.size !in 2..3) return null
            val major = parts[0].toIntOrNull() ?: return null
            val minor = parts[1].toIntOrNull() ?: return null
            val patch = if (parts.size == 3) (parts[2].toIntOrNull() ?: return null) else 0
            return Triple(major, minor, patch)
        }

        fun compareTuples(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>): Int {
            if (a.first != b.first) return a.first.compareTo(b.first)
            if (a.second != b.second) return a.second.compareTo(b.second)
            return a.third.compareTo(b.third)
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
