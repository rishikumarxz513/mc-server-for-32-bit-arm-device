package com.pocketpaper32.data.repository

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.pocketpaper32.data.model.ConsoleLine
import com.pocketpaper32.data.model.FileEntry
import com.pocketpaper32.data.model.PaperDownloadProgress
import com.pocketpaper32.data.model.PlayitTunnelState
import com.pocketpaper32.data.model.ServerProfile
import com.pocketpaper32.data.model.ServerStatus
import com.pocketpaper32.data.model.clampRamMb
import com.pocketpaper32.data.remote.PaperApiClient
import com.pocketpaper32.manager.PlayitManager
import com.pocketpaper32.manager.PluginManager
import com.pocketpaper32.runtime.RuntimeManager
import com.pocketpaper32.service.NetworkUtils
import com.pocketpaper32.service.ServerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

class ServerRepository(private val context: Context) {

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // Single shared OkHttpClient (shared ConnectionPool, Dispatcher, and TLS cache) to minimize app RAM
    private val sharedHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val runtimeManager = RuntimeManager(context, sharedHttpClient)
    val paperApiClient = PaperApiClient(sharedHttpClient)
    val pluginManager = PluginManager(context, sharedHttpClient)
    val playitManager = PlayitManager(sharedHttpClient)

    private val serversRootDir: File
        get() = File(context.filesDir, "servers").apply { mkdirs() }

    private val profilesFile: File
        get() = File(serversRootDir, "profiles.json")

    private val _profiles = MutableStateFlow<List<ServerProfile>>(emptyList())
    val profiles: StateFlow<List<ServerProfile>> = _profiles.asStateFlow()

    private val _selectedServerId = MutableStateFlow<String?>(null)
    val selectedServerId: StateFlow<String?> = _selectedServerId.asStateFlow()

    private val _serverStatus = MutableStateFlow(ServerStatus.STOPPED)
    val serverStatus: StateFlow<ServerStatus> = _serverStatus.asStateFlow()

    private val _runningServerId = MutableStateFlow<String?>(null)
    val runningServerId: StateFlow<String?> = _runningServerId.asStateFlow()

    private val _consoleLines = MutableStateFlow<List<ConsoleLine>>(emptyList())
    val consoleLines: StateFlow<List<ConsoleLine>> = _consoleLines.asStateFlow()

    private val _liveRamMb = MutableStateFlow<Int?>(null)
    val liveRamMb: StateFlow<Int?> = _liveRamMb.asStateFlow()

    private val _liveVmSizeMb = MutableStateFlow<Int?>(null)
    val liveVmSizeMb: StateFlow<Int?> = _liveVmSizeMb.asStateFlow()

    private val _localLanIp = MutableStateFlow(NetworkUtils.getLocalWlanIpv4())
    val localLanIp: StateFlow<String> = _localLanIp.asStateFlow()

    private val _localServerPort = MutableStateFlow(25565)
    val localServerPort: StateFlow<Int> = _localServerPort.asStateFlow()

    val playitState: StateFlow<PlayitTunnelState> = playitManager.tunnelState

    private var boundService: ServerService? = null
    private var serviceObserversJob: Job? = null
    private var isBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val localBinder = service as? ServerService.LocalBinder ?: return
            val svc = localBinder.getService()
            boundService = svc
            observeBoundService(svc)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceObserversJob?.cancel()
            boundService = null
            _serverStatus.value = ServerStatus.STOPPED
            _runningServerId.value = null
            _liveRamMb.value = null
            _liveVmSizeMb.value = null
        }
    }

    init {
        loadProfiles()
        refreshLanNetworkInfo()
    }

    fun bindServerService() {
        if (isBound) return
        val intent = Intent(context, ServerService::class.java)
        isBound = context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    fun unbindServerService() {
        if (!isBound) return
        serviceObserversJob?.cancel()
        try {
            context.unbindService(serviceConnection)
        } catch (_: IllegalArgumentException) {
        }
        isBound = false
        boundService = null
    }

    private fun observeBoundService(service: ServerService) {
        serviceObserversJob?.cancel()
        serviceObserversJob = repoScope.launch {
            launch { service.serverStatus.collect { _serverStatus.value = it } }
            launch { service.runningServerId.collect { _runningServerId.value = it } }
            launch { service.consoleLines.collect { _consoleLines.value = it } }
            launch { service.liveRamMb.collect { _liveRamMb.value = it } }
            launch { service.liveVmSizeMb.collect { _liveVmSizeMb.value = it } }
        }
    }

    fun getServerDir(serverId: String): File = File(serversRootDir, serverId).apply { mkdirs() }

    fun getSelectedProfile(): ServerProfile? {
        val id = _selectedServerId.value ?: return _profiles.value.firstOrNull()
        return _profiles.value.firstOrNull { it.id == id } ?: _profiles.value.firstOrNull()
    }

    fun selectServer(serverId: String) {
        if (_profiles.value.any { it.id == serverId }) {
            _selectedServerId.value = serverId
            refreshLanNetworkInfo()
        }
    }

    fun refreshLanNetworkInfo() {
        _localLanIp.value = NetworkUtils.getLocalWlanIpv4()
        val selected = getSelectedProfile()
        _localServerPort.value = if (selected != null) {
            NetworkUtils.readServerPort(getServerDir(selected.id))
        } else {
            25565
        }
    }

    suspend fun createAndInstallServer(
        name: String,
        minecraftVersion: String,
        ramMb: Int,
        playitEnabled: Boolean,
        lowRamGcMode: Boolean = false,
        onProgress: (PaperDownloadProgress) -> Unit = {}
    ): Result<ServerProfile> = withContext(Dispatchers.IO) {
        val serverId = UUID.randomUUID().toString().take(8)
        val serverDir = getServerDir(serverId)
        try {
            val cleanName = name.trim().ifBlank { "Paper $minecraftVersion" }
            val installResult = paperApiClient.installPaperServer(
                serverDir = serverDir,
                serverName = cleanName,
                minecraftVersion = minecraftVersion,
                overwriteConfigs = true,
                onProgress = onProgress
            )

            if (playitEnabled) {
                onProgress(PaperDownloadProgress(stage = "Installing Playit.gg plugin"))
                playitManager.syncPlayitPlugin(serverDir, enabled = true).getOrThrow()
            }

            val profile = ServerProfile(
                id = serverId,
                name = cleanName,
                minecraftVersion = minecraftVersion,
                paperBuildId = installResult.buildId,
                ramMb = clampRamMb(ramMb),
                playitEnabled = playitEnabled,
                lowRamGcMode = lowRamGcMode
            )
            saveProfiles(_profiles.value + profile)
            _selectedServerId.value = profile.id
            refreshLanNetworkInfo()
            Result.success(profile)
        } catch (t: Throwable) {
            serverDir.deleteRecursively()
            Result.failure(t)
        }
    }

    suspend fun updateServerRam(serverId: String, ramMb: Int) = withContext(Dispatchers.IO) {
        val clamped = clampRamMb(ramMb)
        val updated = _profiles.value.map { profile ->
            if (profile.id == serverId) profile.copy(ramMb = clamped) else profile
        }
        saveProfiles(updated)
    }

    suspend fun toggleServerLowRamGc(serverId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        val updated = _profiles.value.map { profile ->
            if (profile.id == serverId) profile.copy(lowRamGcMode = enabled) else profile
        }
        saveProfiles(updated)
    }

    suspend fun applyOptimizationPreset(serverId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val profile = _profiles.value.firstOrNull { it.id == serverId }
                ?: throw IllegalArgumentException("Server profile not found")
            val serverDir = getServerDir(profile.id)
            paperApiClient.applyOptimizationPreset(serverDir, profile.name)
        }
    }

    suspend fun toggleServerPlayit(serverId: String, enabled: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            val serverDir = getServerDir(serverId)
            val syncResult = playitManager.syncPlayitPlugin(serverDir, enabled)
            if (syncResult.isSuccess) {
                val updated = _profiles.value.map { profile ->
                    if (profile.id == serverId) profile.copy(playitEnabled = enabled) else profile
                }
                saveProfiles(updated)
            }
            syncResult
        }

    suspend fun deleteServer(serverId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (_runningServerId.value == serverId && _serverStatus.value != ServerStatus.STOPPED) {
            return@withContext Result.failure(IllegalStateException("Stop the server before deleting it"))
        }
        getServerDir(serverId).deleteRecursively()
        val remaining = _profiles.value.filterNot { it.id == serverId }
        saveProfiles(remaining)
        if (_selectedServerId.value == serverId) {
            _selectedServerId.value = remaining.firstOrNull()?.id
        }
        refreshLanNetworkInfo()
        Result.success(Unit)
    }

    suspend fun startServer(serverId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val profile = _profiles.value.firstOrNull { it.id == serverId }
            ?: return@withContext Result.failure(IllegalArgumentException("Server profile not found"))

        if (!PaperApiClient.isSupportedMinecraftVersion(profile.minecraftVersion)) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Minecraft ${profile.minecraftVersion} requires legacy JRE 8 which was removed. " +
                        "Please create a 1.16.5 – 1.20.4 server."
                )
            )
        }

        if (_serverStatus.value != ServerStatus.STOPPED) {
            return@withContext Result.failure(IllegalStateException("Another server instance is active"))
        }

        val serverDir = getServerDir(profile.id)
        val serverJar = File(serverDir, "server.jar")
        if (!serverJar.exists()) {
            return@withContext Result.failure(
                IOException("server.jar is missing in ${serverDir.absolutePath}")
            )
        }

        val requiredJre = runtimeManager.requiredRuntimeForMinecraft(profile.minecraftVersion)
        val verification = runtimeManager.verifyRuntime(requiredJre)
        if (!verification.isValid) {
            return@withContext Result.failure(
                IllegalStateException(
                    "${requiredJre.displayName} is not ready. Open Runtime Setup to install & verify it."
                )
            )
        }

        paperApiClient.ensureServerConfigs(serverDir, profile.name, overwrite = false)
        if (profile.playitEnabled) {
            playitManager.syncPlayitPlugin(serverDir, enabled = true)
        }

        refreshLanNetworkInfo()

        val startIntent = Intent(context, ServerService::class.java).apply {
            action = ServerService.ACTION_START_SERVER
            putExtra(ServerService.EXTRA_SERVER_ID, profile.id)
            putExtra(ServerService.EXTRA_SERVER_NAME, profile.name)
            putExtra(ServerService.EXTRA_MC_VERSION, profile.minecraftVersion)
            putExtra(ServerService.EXTRA_RAM_MB, profile.clampedRamMb)
            putExtra(ServerService.EXTRA_LOW_RAM_GC, profile.lowRamGcMode)
            putExtra(ServerService.EXTRA_SERVER_DIR, serverDir.absolutePath)
        }
        ContextCompat.startForegroundService(context, startIntent)
        bindServerService()
        Result.success(Unit)
    }

    fun stopServerGracefully() {
        val svc = boundService
        if (svc != null) {
            svc.stopServerGracefully()
        } else {
            context.startService(
                Intent(context, ServerService::class.java).apply {
                    action = ServerService.ACTION_STOP_SERVER
                }
            )
        }
    }

    fun forceKillServer() {
        val svc = boundService
        if (svc != null) {
            svc.forceKillServer()
        } else {
            context.startService(
                Intent(context, ServerService::class.java).apply {
                    action = ServerService.ACTION_FORCE_KILL_SERVER
                }
            )
        }
    }

    fun sendCommand(command: String) {
        boundService?.sendCommand(command)
    }

    fun clearConsole() {
        boundService?.clearConsole()
    }

    // --- Scoped File Browser & Plain-Text Editor helpers ---

    suspend fun listServerFiles(serverId: String, relativePath: String): List<FileEntry> =
        withContext(Dispatchers.IO) {
            val root = getServerDir(serverId)
            val targetDir = resolveSafeServerPath(root, relativePath)
            if (!targetDir.exists() || !targetDir.isDirectory) return@withContext emptyList()

            targetDir.listFiles().orEmpty()
                .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                .map { file ->
                    FileEntry(
                        name = file.name,
                        path = file.relativeTo(root).path.replace(File.separatorChar, '/'),
                        isDirectory = file.isDirectory,
                        sizeBytes = if (file.isFile) file.length() else 0L,
                        lastModified = file.lastModified()
                    )
                }
        }

    suspend fun readServerTextFile(serverId: String, relativePath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = getServerDir(serverId)
                val target = resolveSafeServerPath(root, relativePath)
                if (!target.exists() || !target.isFile) {
                    throw IOException("File does not exist: $relativePath")
                }
                if (target.length() > MAX_EDITABLE_FILE_BYTES) {
                    throw IOException("File exceeds 1 MB text editor limit")
                }
                target.readText()
            }
        }

    suspend fun writeServerTextFile(
        serverId: String,
        relativePath: String,
        content: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val root = getServerDir(serverId)
            val target = resolveSafeServerPath(root, relativePath)
            target.parentFile?.mkdirs()
            target.writeText(content)
            if (relativePath == "server.properties") {
                refreshLanNetworkInfo()
            }
        }
    }

    suspend fun renameServerFile(
        serverId: String,
        relativePath: String,
        newName: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val sanitized = newName.trim()
            require(sanitized.isNotEmpty() && !sanitized.contains('/') && !sanitized.contains('\\')) {
                "Invalid file name"
            }
            val root = getServerDir(serverId)
            val source = resolveSafeServerPath(root, relativePath)
            val destination = resolveSafeServerPath(
                root,
                source.parentFile?.let { parent ->
                    val relParent = parent.relativeTo(root).path
                    if (relParent.isEmpty()) sanitized else "$relParent/$sanitized"
                } ?: sanitized
            )
            if (!source.renameTo(destination)) {
                throw IOException("Failed to rename ${source.name} to $sanitized")
            }
        }
    }

    suspend fun deleteServerFile(serverId: String, relativePath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = getServerDir(serverId)
                val target = resolveSafeServerPath(root, relativePath)
                if (target == root) throw SecurityException("Cannot delete server root directory")
                val deleted = if (target.isDirectory) target.deleteRecursively() else target.delete()
                if (!deleted) throw IOException("Failed to delete ${target.name}")
            }
        }

    private fun resolveSafeServerPath(root: File, relativePath: String): File {
        val clean = relativePath.trim().trimStart('/')
        val resolved = if (clean.isEmpty()) root else File(root, clean)
        val rootCanonical = root.canonicalPath
        val resolvedCanonical = resolved.canonicalPath
        if (resolvedCanonical != rootCanonical &&
            !resolvedCanonical.startsWith(rootCanonical + File.separator)
        ) {
            throw SecurityException("Path escapes server directory: $relativePath")
        }
        return resolved
    }

    private fun loadProfiles() {
        try {
            if (profilesFile.exists()) {
                val loaded = json.decodeFromString<List<ServerProfile>>(profilesFile.readText())
                    .filter { PaperApiClient.isSupportedMinecraftVersion(it.minecraftVersion) }
                    .map { it.copy(ramMb = clampRamMb(it.ramMb)) }
                _profiles.value = loaded
                _selectedServerId.value = loaded.firstOrNull()?.id
            }
        } catch (_: Throwable) {
            _profiles.value = emptyList()
        }
    }

    private fun saveProfiles(list: List<ServerProfile>) {
        val clampedList = list.map { it.copy(ramMb = clampRamMb(it.ramMb)) }
        _profiles.value = clampedList
        profilesFile.parentFile?.mkdirs()
        profilesFile.writeText(json.encodeToString(clampedList))
    }

    companion object {
        private const val MAX_EDITABLE_FILE_BYTES = 1024L * 1024L // 1 MB safety cap for mobile editor
    }
}
