package com.pocketpaper32.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.pocketpaper32.MainActivity
import com.pocketpaper32.PocketPaperApp
import com.pocketpaper32.data.model.ConsoleLine
import com.pocketpaper32.data.model.ServerStatus
import com.pocketpaper32.data.model.clampRamMb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

class ServerService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): ServerService = this@ServerService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val consoleLock = Any()
    private val consoleRingBuffer = ArrayDeque<ConsoleLine>(MAX_CONSOLE_LINES)
    private val lineIdGenerator = AtomicLong(1L)
    @Volatile
    private var consoleDirty = false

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

    private var activeProcess: Process? = null
    private var processWriter: BufferedWriter? = null
    private var processJob: Job? = null
    private var ramMonitorJob: Job? = null
    private var consoleFlushJob: Job? = null
    private var stopTimeoutJob: Job? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private var activeServerName: String = "PaperMC"
    private var activeAllocatedRamMb: Int = 1024
    private var lastNotifiedRamMb: Int = -1
    private var lastNotifiedStatus: ServerStatus? = null

    private val appRepository
        get() = (application as PocketPaperApp).repository

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SERVER -> {
                val serverId = intent.getStringExtra(EXTRA_SERVER_ID)
                val serverName = intent.getStringExtra(EXTRA_SERVER_NAME) ?: "PaperMC"
                val mcVersion = intent.getStringExtra(EXTRA_MC_VERSION) ?: "1.20.4"
                val ramMb = clampRamMb(intent.getIntExtra(EXTRA_RAM_MB, 1024))
                val lowRamGcMode = intent.getBooleanExtra(EXTRA_LOW_RAM_GC, false)
                val serverDirPath = intent.getStringExtra(EXTRA_SERVER_DIR)

                if (!serverId.isNullOrBlank() && !serverDirPath.isNullOrBlank()) {
                    startServerProcess(
                        serverId = serverId,
                        serverName = serverName,
                        mcVersion = mcVersion,
                        ramMb = ramMb,
                        lowRamGcMode = lowRamGcMode,
                        serverDir = File(serverDirPath)
                    )
                }
            }

            ACTION_STOP_SERVER -> stopServerGracefully()
            ACTION_FORCE_KILL_SERVER -> forceKillServer()
        }
        return START_NOT_STICKY
    }

    fun startServerProcess(
        serverId: String,
        serverName: String,
        mcVersion: String,
        ramMb: Int,
        lowRamGcMode: Boolean,
        serverDir: File
    ) {
        if (_serverStatus.value != ServerStatus.STOPPED) {
            appendConsoleLine("[PocketPaper32] Server is already ${_serverStatus.value.label}.")
            return
        }

        val clampedRam = clampRamMb(ramMb)
        val runtimeManager = appRepository.runtimeManager
        val jreType = runtimeManager.requiredRuntimeForMinecraft(mcVersion)
        val javaBinary = runtimeManager.getJavaBinary(jreType)
        val serverJar = File(serverDir, "server.jar")

        if (!javaBinary.exists()) {
            appendConsoleLine("[PocketPaper32] ERROR: Missing ${jreType.displayName} at ${javaBinary.absolutePath}")
            _serverStatus.value = ServerStatus.STOPPED
            return
        }
        if (!serverJar.exists()) {
            appendConsoleLine("[PocketPaper32] ERROR: Missing server.jar in ${serverDir.absolutePath}")
            _serverStatus.value = ServerStatus.STOPPED
            return
        }

        // Safely tune Paper config/paper-global.yml & paper-world-defaults.yml if already generated
        appRepository.paperApiClient.optimizePaperConfigsIfPresent(serverDir)

        activeServerName = serverName
        activeAllocatedRamMb = clampedRam
        lastNotifiedRamMb = -1
        lastNotifiedStatus = null
        _runningServerId.value = serverId
        _serverStatus.value = ServerStatus.STARTING
        _liveRamMb.value = null
        _liveVmSizeMb.value = null
        appRepository.playitManager.resetTunnelState()

        clearConsoleBuffer()
        val jvmArgs = buildJvmArguments(javaBinary.absolutePath, clampedRam, lowRamGcMode)
        appendConsoleLine("[PocketPaper32] Starting $serverName (MC $mcVersion, ${jreType.displayName})")
        appendConsoleLine(
            "[PocketPaper32] Mode: ${if (lowRamGcMode) "Ultra-Low RAM (SerialGC)" else "Low-RAM + Fast Chunks (Tuned G1GC)"} | -Xmx${clampedRam}M"
        )

        promoteToForeground()
        acquireLocks()
        startConsoleFlusher()

        processJob = serviceScope.launch {
            var process: Process? = null
            var sawHeapReserveError = false
            try {
                val pb = ProcessBuilder(jvmArgs)
                    .directory(serverDir)
                    .redirectErrorStream(true)

                pb.environment().putAll(runtimeManager.buildJavaEnvironment(jreType))

                process = pb.start()
                activeProcess = process
                processWriter = BufferedWriter(
                    OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8)
                )

                val pid = ProcMemoryMonitor.extractPid(process)
                if (pid != null) {
                    appendConsoleLine("[PocketPaper32] Process started (PID: $pid)")
                    startRamMonitor(pid)
                } else {
                    appendConsoleLine("[PocketPaper32] Process started (PID unavailable for /proc polling)")
                }

                BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    while (isActive) {
                        val rawLine = reader.readLine() ?: break
                        val cleanLine = stripAnsi(rawLine)
                        if (cleanLine.contains("Could not reserve enough space", ignoreCase = true) ||
                            cleanLine.contains("Error occurred during initialization of VM", ignoreCase = true)
                        ) {
                            sawHeapReserveError = true
                        }
                        appendConsoleLine(cleanLine)
                        appRepository.playitManager.parseLogLine(cleanLine)

                        if (_serverStatus.value == ServerStatus.STARTING && isServerReadyLine(cleanLine)) {
                            appRepository.paperApiClient.optimizePaperConfigsIfPresent(serverDir)
                            _serverStatus.value = ServerStatus.ONLINE
                            updateNotification(force = true)
                        }
                    }
                }

                val exitCode = process.waitFor()
                if (sawHeapReserveError && clampedRam > 1536) {
                    appendConsoleLine(
                        "[PocketPaper32] TIP: 32-bit ARM address space could not reserve -Xmx${clampedRam}M. " +
                            "Lower RAM to 1280–1536 MB or enable Ultra-Low RAM GC."
                    )
                }
                appendConsoleLine("[PocketPaper32] Server exited with code $exitCode")
            } catch (t: Throwable) {
                appendConsoleLine("[PocketPaper32] Process error: ${t.message ?: t::class.java.simpleName}")
            } finally {
                stopTimeoutJob?.cancel()
                stopTimeoutJob = null
                ramMonitorJob?.cancel()
                ramMonitorJob = null
                flushConsoleSnapshot()
                consoleFlushJob?.cancel()
                consoleFlushJob = null
                try {
                    processWriter?.close()
                } catch (_: Throwable) {
                }
                processWriter = null
                activeProcess = null
                _liveRamMb.value = null
                _liveVmSizeMb.value = null
                _runningServerId.value = null
                _serverStatus.value = ServerStatus.STOPPED
                releaseLocks()
                ServiceCompat.stopForeground(this@ServerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun buildJvmArguments(
        javaPath: String,
        clampedRamMb: Int,
        lowRamGcMode: Boolean
    ): List<String> {
        val gcFlags = if (lowRamGcMode) {
            listOf(
                "-Xms128M",
                "-Xmx${clampedRamMb}M",
                "-XX:ReservedCodeCacheSize=48M",
                "-XX:InitialCodeCacheSize=12M",
                "-XX:MaxMetaspaceSize=144M",
                "-XX:MaxDirectMemorySize=96M",
                "-XX:+UseSerialGC"
            )
        } else {
            listOf(
                "-Xms256M",
                "-Xmx${clampedRamMb}M",
                "-XX:ReservedCodeCacheSize=64M",
                "-XX:InitialCodeCacheSize=16M",
                "-XX:MaxMetaspaceSize=160M",
                "-XX:MaxDirectMemorySize=128M",
                "-XX:+UseG1GC",
                "-XX:+UnlockExperimentalVMOptions",
                "-XX:G1NewSizePercent=20",
                "-XX:G1MaxNewSizePercent=40",
                "-XX:G1ReservePercent=10",
                "-XX:G1HeapRegionSize=4M",
                "-XX:MaxGCPauseMillis=80",
                "-XX:ParallelGCThreads=4",
                "-XX:ConcGCThreads=2"
            )
        }
        return buildList {
            add(javaPath)
            addAll(gcFlags)
            add("-Xss256k")
            add("-XX:+DisableExplicitGC")
            add("-XX:+PerfDisableSharedMem")
            add("-Djava.awt.headless=true")
            // Required for PojavLauncher Bionic ARM32 OpenJDK 17 (`17-internal` version string)
            add("-DPaper.IgnoreJavaVersion=true")
            add("-jar")
            add("server.jar")
            add("nogui")
        }
    }

    fun sendCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return

        serviceScope.launch {
            val writer = processWriter
            val process = activeProcess
            if (writer == null || process == null || !process.isAlive) {
                appendConsoleLine("[PocketPaper32] Cannot send command '$trimmed': server is not running.")
                return@launch
            }
            try {
                appendConsoleLine("> $trimmed")
                flushConsoleSnapshot()
                writer.write(trimmed)
                writer.newLine()
                writer.flush()
            } catch (t: Throwable) {
                appendConsoleLine("[PocketPaper32] Failed to write command: ${t.message}")
            }
        }
    }

    fun stopServerGracefully() {
        val process = activeProcess
        if (process == null || !process.isAlive) {
            _serverStatus.value = ServerStatus.STOPPED
            releaseLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        if (_serverStatus.value == ServerStatus.STOPPING) return
        _serverStatus.value = ServerStatus.STOPPING
        updateNotification(force = true)
        appendConsoleLine("[PocketPaper32] Sending graceful 'stop' command...")
        sendCommand("stop")

        stopTimeoutJob?.cancel()
        stopTimeoutJob = serviceScope.launch {
            delay(GRACEFUL_STOP_TIMEOUT_MS)
            val proc = activeProcess
            if (proc != null && proc.isAlive) {
                appendConsoleLine("[PocketPaper32] Graceful stop timed out after 20s; forcing kill.")
                withContext(Dispatchers.Main) {
                    forceKillServer()
                }
            }
        }
    }

    fun forceKillServer() {
        stopTimeoutJob?.cancel()
        stopTimeoutJob = null
        val process = activeProcess
        if (process != null) {
            appendConsoleLine("[PocketPaper32] Force killing server process...")
            flushConsoleSnapshot()
            try {
                process.destroyForcibly()
                process.waitFor(2, TimeUnit.SECONDS)
            } catch (_: Throwable) {
            }
        } else {
            _serverStatus.value = ServerStatus.STOPPED
            _runningServerId.value = null
            releaseLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    fun clearConsole() {
        clearConsoleBuffer()
    }

    private fun startRamMonitor(pid: Int) {
        ramMonitorJob?.cancel()
        ramMonitorJob = serviceScope.launch {
            while (isActive && activeProcess?.isAlive == true) {
                val stats = ProcMemoryMonitor.readProcessMemory(pid)
                if (stats != null) {
                    _liveRamMb.value = stats.vmRssMb
                    _liveVmSizeMb.value = stats.vmSizeMb
                    updateNotification(force = false)
                }
                delay(RAM_POLL_INTERVAL_MS)
            }
        }
    }

    private fun startConsoleFlusher() {
        consoleFlushJob?.cancel()
        consoleFlushJob = serviceScope.launch {
            while (isActive) {
                if (consoleDirty) {
                    flushConsoleSnapshot()
                }
                delay(CONSOLE_FLUSH_INTERVAL_MS)
            }
        }
    }

    private fun appendConsoleLine(line: String) {
        synchronized(consoleLock) {
            if (consoleRingBuffer.size >= MAX_CONSOLE_LINES) {
                consoleRingBuffer.removeFirst()
            }
            consoleRingBuffer.addLast(
                ConsoleLine(
                    id = lineIdGenerator.getAndIncrement(),
                    text = line
                )
            )
            consoleDirty = true
        }
    }

    private fun flushConsoleSnapshot() {
        val snapshot = synchronized(consoleLock) {
            if (!consoleDirty) return
            consoleDirty = false
            consoleRingBuffer.toList()
        }
        _consoleLines.value = snapshot
    }

    private fun clearConsoleBuffer() {
        synchronized(consoleLock) {
            consoleRingBuffer.clear()
            consoleDirty = false
            _consoleLines.value = emptyList()
        }
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun updateNotification(force: Boolean) {
        val currentStatus = _serverStatus.value
        if (currentStatus == ServerStatus.STOPPED) return
        val currentRam = _liveRamMb.value ?: -1
        if (!force &&
            currentStatus == lastNotifiedStatus &&
            abs(currentRam - lastNotifiedRamMb) < NOTIFICATION_RAM_DELTA_MB
        ) {
            return
        }
        lastNotifiedStatus = currentStatus
        lastNotifiedRamMb = currentRam
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ServerService::class.java).apply {
            action = ACTION_STOP_SERVER
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val ramText = _liveRamMb.value?.let { "${it} MB" } ?: "-- MB"
        val statusText = _serverStatus.value.label

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("PocketPaper32 • $activeServerName")
            .setContentText("$statusText • RAM: $ramText / ${activeAllocatedRamMb} MB")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPendingIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "PocketPaper32::ServerWakeLock"
            )?.apply {
                setReferenceCounted(false)
                acquire(MAX_WAKELOCK_DURATION_MS)
            }
        }

        if (wifiLock == null) {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wifiManager?.createWifiLock(lockMode, "PocketPaper32::ServerWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        } finally {
            wakeLock = null
        }

        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        } finally {
            wifiLock = null
        }
    }

    override fun onDestroy() {
        stopTimeoutJob?.cancel()
        ramMonitorJob?.cancel()
        consoleFlushJob?.cancel()
        try {
            activeProcess?.destroyForcibly()
        } catch (_: Throwable) {
        }
        releaseLocks()
        processJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "pocketpaper32_server_channel"
        const val NOTIFICATION_ID = 3201

        const val ACTION_START_SERVER = "com.pocketpaper32.action.START_SERVER"
        const val ACTION_STOP_SERVER = "com.pocketpaper32.action.STOP_SERVER"
        const val ACTION_FORCE_KILL_SERVER = "com.pocketpaper32.action.FORCE_KILL_SERVER"

        const val EXTRA_SERVER_ID = "extra_server_id"
        const val EXTRA_SERVER_NAME = "extra_server_name"
        const val EXTRA_MC_VERSION = "extra_mc_version"
        const val EXTRA_RAM_MB = "extra_ram_mb"
        const val EXTRA_LOW_RAM_GC = "extra_low_ram_gc"
        const val EXTRA_SERVER_DIR = "extra_server_dir"

        const val MAX_CONSOLE_LINES = 300
        private const val CONSOLE_FLUSH_INTERVAL_MS = 100L
        private const val RAM_POLL_INTERVAL_MS = 3000L
        private const val NOTIFICATION_RAM_DELTA_MB = 4
        private const val GRACEFUL_STOP_TIMEOUT_MS = 20_000L
        private const val MAX_WAKELOCK_DURATION_MS = 12 * 60 * 60 * 1000L // 12h safety cap

        private val ANSI_REGEX = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]|\u001B\][^\u0007]*\u0007|\r""")

        fun stripAnsi(input: String): String = ANSI_REGEX.replace(input, "")

        private fun isServerReadyLine(cleanLine: String): Boolean {
            return cleanLine.contains("Done (", ignoreCase = false) &&
                cleanLine.contains("For help, type", ignoreCase = true)
        }

        fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            return pm.isIgnoringBatteryOptimizations(context.packageName)
        }

        fun createBatteryOptimizationIntent(context: Context): Intent {
            return Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
    }
}
