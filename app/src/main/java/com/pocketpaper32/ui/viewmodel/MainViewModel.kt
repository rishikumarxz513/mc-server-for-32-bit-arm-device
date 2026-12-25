package com.pocketpaper32.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pocketpaper32.data.model.ConsoleLine
import com.pocketpaper32.data.model.FileEntry
import com.pocketpaper32.data.model.InstalledPlugin
import com.pocketpaper32.data.model.JreType
import com.pocketpaper32.data.model.ModrinthHit
import com.pocketpaper32.data.model.PaperDownloadProgress
import com.pocketpaper32.data.model.PlayitTunnelState
import com.pocketpaper32.data.model.RuntimeInstallState
import com.pocketpaper32.data.model.RuntimeStatus
import com.pocketpaper32.data.model.ServerProfile
import com.pocketpaper32.data.model.ServerStatus
import com.pocketpaper32.data.repository.ServerRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(private val repository: ServerRepository) : ViewModel() {

    val profiles: StateFlow<List<ServerProfile>> = repository.profiles
    val selectedServerId: StateFlow<String?> = repository.selectedServerId

    val selectedProfile: StateFlow<ServerProfile?> = combine(
        repository.profiles,
        repository.selectedServerId
    ) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, repository.getSelectedProfile())

    val serverStatus: StateFlow<ServerStatus> = repository.serverStatus
    val runningServerId: StateFlow<String?> = repository.runningServerId
    val consoleLines: StateFlow<List<ConsoleLine>> = repository.consoleLines
    val liveRamMb: StateFlow<Int?> = repository.liveRamMb
    val liveVmSizeMb: StateFlow<Int?> = repository.liveVmSizeMb
    val localLanIp: StateFlow<String> = repository.localLanIp
    val localServerPort: StateFlow<Int> = repository.localServerPort
    val playitState: StateFlow<PlayitTunnelState> = repository.playitState

    val runtimeStatuses: StateFlow<Map<JreType, RuntimeStatus>> =
        repository.runtimeManager.runtimeStatuses
    val runtimeInstallState: StateFlow<RuntimeInstallState> =
        repository.runtimeManager.installState

    private val _paperVersions = MutableStateFlow<List<String>>(emptyList())
    val paperVersions: StateFlow<List<String>> = _paperVersions.asStateFlow()

    private val _isLoadingVersions = MutableStateFlow(false)
    val isLoadingVersions: StateFlow<Boolean> = _isLoadingVersions.asStateFlow()

    private val _createServerProgress = MutableStateFlow<PaperDownloadProgress?>(null)
    val createServerProgress: StateFlow<PaperDownloadProgress?> = _createServerProgress.asStateFlow()

    private val _isCreatingServer = MutableStateFlow(false)
    val isCreatingServer: StateFlow<Boolean> = _isCreatingServer.asStateFlow()

    // File Manager & Text Editor state
    private val _currentFolderPath = MutableStateFlow("")
    val currentFolderPath: StateFlow<String> = _currentFolderPath.asStateFlow()

    private val _fileEntries = MutableStateFlow<List<FileEntry>>(emptyList())
    val fileEntries: StateFlow<List<FileEntry>> = _fileEntries.asStateFlow()

    private val _editorFilePath = MutableStateFlow<String?>(null)
    val editorFilePath: StateFlow<String?> = _editorFilePath.asStateFlow()

    private val _editorContent = MutableStateFlow("")
    val editorContent: StateFlow<String> = _editorContent.asStateFlow()

    private val _isEditorDirty = MutableStateFlow(false)
    val isEditorDirty: StateFlow<Boolean> = _isEditorDirty.asStateFlow()

    private val _isSavingFile = MutableStateFlow(false)
    val isSavingFile: StateFlow<Boolean> = _isSavingFile.asStateFlow()

    // Plugins & Modrinth state
    private val _installedPlugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    val installedPlugins: StateFlow<List<InstalledPlugin>> = _installedPlugins.asStateFlow()

    private val _modrinthHits = MutableStateFlow<List<ModrinthHit>>(emptyList())
    val modrinthHits: StateFlow<List<ModrinthHit>> = _modrinthHits.asStateFlow()

    private val _isSearchingModrinth = MutableStateFlow(false)
    val isSearchingModrinth: StateFlow<Boolean> = _isSearchingModrinth.asStateFlow()

    private val _installingModrinthId = MutableStateFlow<String?>(null)
    val installingModrinthId: StateFlow<String?> = _installingModrinthId.asStateFlow()

    private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()

    init {
        viewModelScope.launch {
            repository.runtimeManager.refreshAllStatuses(runVerification = true)
        }
        viewModelScope.launch {
            selectedProfile.collect { profile ->
                if (profile != null) {
                    _currentFolderPath.value = ""
                    refreshFiles()
                    refreshPlugins()
                } else {
                    _fileEntries.value = emptyList()
                    _installedPlugins.value = emptyList()
                }
            }
        }
    }

    fun emitMessage(message: String) {
        _uiMessages.tryEmit(message)
    }

    fun requiredJreForSelected(): JreType? {
        val profile = selectedProfile.value ?: return null
        return repository.runtimeManager.requiredRuntimeForMinecraft(profile.minecraftVersion)
    }

    // --- Runtime Setup ---

    fun refreshRuntimes() {
        viewModelScope.launch {
            repository.runtimeManager.refreshAllStatuses(runVerification = true)
        }
    }

    fun verifyRuntime(jreType: JreType) {
        viewModelScope.launch {
            val result = repository.runtimeManager.verifyRuntime(jreType)
            if (result.isValid) {
                emitMessage("${jreType.displayName} verified successfully")
            } else {
                emitMessage(result.errorMessage ?: "Verification failed")
            }
        }
    }

    fun downloadRuntime(jreType: JreType, customUrl: String? = null) {
        viewModelScope.launch {
            val res = repository.runtimeManager.downloadAndInstallRuntime(jreType, customUrl)
            res.onSuccess {
                emitMessage("${jreType.displayName} installed and verified")
            }.onFailure { err ->
                emitMessage(err.message ?: "Runtime install failed")
            }
        }
    }

    fun importLocalRuntime(jreType: JreType, uri: Uri) {
        viewModelScope.launch {
            val res = repository.runtimeManager.importLocalArchive(jreType, uri)
            res.onSuccess {
                emitMessage("Imported & verified ${jreType.displayName}")
            }.onFailure { err ->
                emitMessage(err.message ?: "Local archive import failed")
            }
        }
    }

    fun deleteRuntime(jreType: JreType) {
        viewModelScope.launch {
            repository.runtimeManager.deleteRuntime(jreType)
            emitMessage("Removed ${jreType.displayName}")
        }
    }

    // --- Server Profiles & PaperMC Fill v3 ---

    fun loadPaperVersions(forceReload: Boolean = false) {
        if (!forceReload && _paperVersions.value.isNotEmpty()) return
        viewModelScope.launch {
            _isLoadingVersions.value = true
            try {
                _paperVersions.value = repository.paperApiClient.fetchSupportedVersions()
            } catch (t: Throwable) {
                emitMessage("Failed to load Paper versions: ${t.message}")
            } finally {
                _isLoadingVersions.value = false
            }
        }
    }

    fun createServer(
        name: String,
        minecraftVersion: String,
        ramMb: Int,
        playitEnabled: Boolean,
        lowRamGcMode: Boolean = false,
        onComplete: () -> Unit = {}
    ) {
        if (_isCreatingServer.value) return
        viewModelScope.launch {
            _isCreatingServer.value = true
            _createServerProgress.value = PaperDownloadProgress(stage = "Preparing server...")
            val result = repository.createAndInstallServer(
                name = name,
                minecraftVersion = minecraftVersion,
                ramMb = ramMb,
                playitEnabled = playitEnabled,
                lowRamGcMode = lowRamGcMode,
                onProgress = { progress ->
                    _createServerProgress.value = progress
                }
            )
            _isCreatingServer.value = false
            _createServerProgress.value = null
            result.onSuccess { profile ->
                emitMessage("Created '${profile.name}' (Paper ${profile.minecraftVersion} #${profile.paperBuildId})")
                onComplete()
            }.onFailure { err ->
                emitMessage("Install failed: ${err.message}")
            }
        }
    }

    fun selectServer(serverId: String) {
        repository.selectServer(serverId)
    }

    fun deleteSelectedServer() {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            repository.deleteServer(profile.id)
                .onSuccess { emitMessage("Deleted '${profile.name}'") }
                .onFailure { emitMessage(it.message ?: "Failed to delete server") }
        }
    }

    // --- Control Panel & Console ---

    fun startSelectedServer(onMissingRuntime: (JreType) -> Unit) {
        val profile = selectedProfile.value ?: run {
            emitMessage("Create a server profile first")
            return
        }
        viewModelScope.launch {
            val requiredJre = repository.runtimeManager.requiredRuntimeForMinecraft(profile.minecraftVersion)
            val currentStatus = runtimeStatuses.value[requiredJre]
            if (currentStatus == null || !currentStatus.isInstalled || !currentStatus.isVerified) {
                val verification = repository.runtimeManager.verifyRuntime(requiredJre)
                if (!verification.isValid) {
                    emitMessage("${requiredJre.displayName} must be installed and verified first")
                    onMissingRuntime(requiredJre)
                    return@launch
                }
            }

            repository.startServer(profile.id).onFailure { err ->
                emitMessage(err.message ?: "Failed to start server")
            }
        }
    }

    fun stopServerGracefully() {
        repository.stopServerGracefully()
    }

    fun forceKillServer() {
        repository.forceKillServer()
    }

    fun updateRamAllocation(ramMb: Int) {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            repository.updateServerRam(profile.id, ramMb)
        }
    }

    fun toggleLowRamGc(enabled: Boolean) {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            repository.toggleServerLowRamGc(profile.id, enabled)
            emitMessage(
                if (enabled) "Switched to Ultra-Low RAM GC (SerialGC) for next start"
                else "Switched to Tuned G1GC (faster chunk gen) for next start"
            )
        }
    }

    fun applyOptimizationPreset() {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            repository.applyOptimizationPreset(profile.id)
                .onSuccess {
                    refreshFiles()
                    emitMessage("Applied Low-RAM & Fast-Chunk preset to ${profile.name}")
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "Failed to apply optimizations")
                }
        }
    }

    fun togglePlayit(enabled: Boolean) {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            val res = repository.toggleServerPlayit(profile.id, enabled)
            res.onSuccess {
                refreshPlugins()
                emitMessage(
                    if (enabled) "Playit.gg plugin installed. Restart server if already running."
                    else "Playit.gg plugin removed."
                )
            }.onFailure { err ->
                emitMessage("Playit toggle failed: ${err.message}")
            }
        }
    }

    fun sendCommand(command: String) {
        repository.sendCommand(command)
    }

    fun clearConsole() {
        repository.clearConsole()
    }

    fun refreshLanIp() {
        repository.refreshLanNetworkInfo()
    }

    // --- File Manager & Text Editor ---

    fun refreshFiles() {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            _fileEntries.value = repository.listServerFiles(profile.id, _currentFolderPath.value)
        }
    }

    fun navigateToFolder(relativePath: String) {
        _currentFolderPath.value = relativePath
        refreshFiles()
    }

    fun navigateUpFolder() {
        val current = _currentFolderPath.value
        if (current.isBlank()) return
        val parent = current.substringBeforeLast('/', missingDelimiterValue = "")
        _currentFolderPath.value = parent
        refreshFiles()
    }

    fun openFileForEditing(relativePath: String, onOpened: () -> Unit) {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            repository.readServerTextFile(profile.id, relativePath)
                .onSuccess { text ->
                    _editorFilePath.value = relativePath
                    _editorContent.value = text
                    _isEditorDirty.value = false
                    onOpened()
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "Unable to open file")
                }
        }
    }

    fun updateEditorContent(newContent: String) {
        _editorContent.value = newContent
        _isEditorDirty.value = true
    }

    fun saveEditorFile(onSaved: () -> Unit = {}) {
        val profile = selectedProfile.value ?: return
        val path = _editorFilePath.value ?: return
        viewModelScope.launch {
            _isSavingFile.value = true
            val res = repository.writeServerTextFile(profile.id, path, _editorContent.value)
            _isSavingFile.value = false
            res.onSuccess {
                _isEditorDirty.value = false
                refreshFiles()
                emitMessage("Saved $path")
                onSaved()
            }.onFailure { err ->
                emitMessage("Save failed: ${err.message}")
            }
        }
    }

    fun closeEditor() {
        _editorFilePath.value = null
        _editorContent.value = ""
        _isEditorDirty.value = false
    }

    fun renameFile(entry: FileEntry, newName: String) {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            repository.renameServerFile(profile.id, entry.path, newName)
                .onSuccess {
                    refreshFiles()
                    refreshPlugins()
                }
                .onFailure { err -> emitMessage(err.message ?: "Rename failed") }
        }
    }

    fun deleteFile(entry: FileEntry) {
        val profile = selectedProfile.value ?: return
        viewModelScope.launch {
            repository.deleteServerFile(profile.id, entry.path)
                .onSuccess {
                    refreshFiles()
                    refreshPlugins()
                }
                .onFailure { err -> emitMessage(err.message ?: "Delete failed") }
        }
    }

    // --- Plugins & Modrinth ---

    fun refreshPlugins() {
        val profile = selectedProfile.value ?: return
        val serverDir = repository.getServerDir(profile.id)
        _installedPlugins.value = repository.pluginManager.listInstalledPlugins(serverDir)
    }

    fun importLocalPlugins(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val profile = selectedProfile.value ?: return
        val serverDir = repository.getServerDir(profile.id)
        viewModelScope.launch {
            repository.pluginManager.importLocalPlugins(serverDir, uris)
                .onSuccess { count ->
                    refreshPlugins()
                    refreshFiles()
                    emitMessage("Imported $count plugin(s)")
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "Import failed")
                }
        }
    }

    fun togglePlugin(plugin: InstalledPlugin) {
        if (repository.pluginManager.togglePluginEnabled(plugin)) {
            refreshPlugins()
            refreshFiles()
        } else {
            emitMessage("Failed to toggle ${plugin.fileName}")
        }
    }

    fun deletePlugin(plugin: InstalledPlugin) {
        if (repository.pluginManager.deletePlugin(plugin)) {
            refreshPlugins()
            refreshFiles()
        } else {
            emitMessage("Failed to delete ${plugin.fileName}")
        }
    }

    fun searchModrinth(query: String) {
        viewModelScope.launch {
            _isSearchingModrinth.value = true
            repository.pluginManager.searchPaperPlugins(query)
                .onSuccess { hits -> _modrinthHits.value = hits }
                .onFailure { err -> emitMessage(err.message ?: "Modrinth search failed") }
            _isSearchingModrinth.value = false
        }
    }

    fun installModrinthPlugin(hit: ModrinthHit) {
        val profile = selectedProfile.value ?: return
        if (_installingModrinthId.value != null) return
        val serverDir = repository.getServerDir(profile.id)
        viewModelScope.launch {
            _installingModrinthId.value = hit.projectId
            repository.pluginManager.installModrinthPlugin(
                serverDir = serverDir,
                projectId = hit.projectId,
                minecraftVersion = profile.minecraftVersion
            ).onSuccess { filename ->
                refreshPlugins()
                refreshFiles()
                emitMessage("Installed $filename into /plugins/")
            }.onFailure { err ->
                emitMessage(err.message ?: "Failed to install ${hit.title}")
            }
            _installingModrinthId.value = null
        }
    }

    class Factory(private val repository: ServerRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
                return MainViewModel(repository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
