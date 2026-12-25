package com.pocketpaper32.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketpaper32.data.model.DEFAULT_RAM_MB
import com.pocketpaper32.data.model.JreType
import com.pocketpaper32.data.model.MAX_RAM_MB
import com.pocketpaper32.data.model.MIN_RAM_MB
import com.pocketpaper32.data.model.RECOMMENDED_MAX_RAM_MB
import com.pocketpaper32.data.model.ServerProfile
import com.pocketpaper32.data.model.ServerStatus
import com.pocketpaper32.data.model.clampRamMb
import com.pocketpaper32.service.ServerService
import com.pocketpaper32.ui.theme.ErrorRed
import com.pocketpaper32.ui.theme.OnlineGreen
import com.pocketpaper32.ui.theme.WarningAmber
import com.pocketpaper32.ui.viewmodel.MainViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    viewModel: MainViewModel,
    onOpenRuntimeSetup: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val selectedProfile by viewModel.selectedProfile.collectAsStateWithLifecycle()
    val serverStatus by viewModel.serverStatus.collectAsStateWithLifecycle()
    val runningServerId by viewModel.runningServerId.collectAsStateWithLifecycle()
    val liveRamMb by viewModel.liveRamMb.collectAsStateWithLifecycle()
    val liveVmSizeMb by viewModel.liveVmSizeMb.collectAsStateWithLifecycle()
    val localLanIp by viewModel.localLanIp.collectAsStateWithLifecycle()
    val localPort by viewModel.localServerPort.collectAsStateWithLifecycle()
    val playitState by viewModel.playitState.collectAsStateWithLifecycle()
    val runtimeStatuses by viewModel.runtimeStatuses.collectAsStateWithLifecycle()

    var isBatteryExempt by remember {
        mutableStateOf(ServerService.isIgnoringBatteryOptimizations(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryExempt = ServerService.isIgnoringBatteryOptimizations(context)
                viewModel.refreshLanIp()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var showOpDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var opPlayerName by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("PocketPaper32", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "ARM32 PaperMC Host",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenRuntimeSetup) {
                        Icon(Icons.Filled.Settings, contentDescription = "Runtime Setup")
                    }
                    IconButton(
                        onClick = {
                            viewModel.loadPaperVersions()
                            showCreateDialog = true
                        }
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "New Server")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!isBatteryExempt) {
                BatteryOptimizationBanner(
                    onRequestExempt = {
                        runCatching {
                            context.startActivity(ServerService.createBatteryOptimizationIntent(context))
                        }.onFailure {
                            viewModel.emitMessage("Unable to open battery optimization settings")
                        }
                    }
                )
            }

            if (profiles.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    profiles.forEach { profile ->
                        FilterChip(
                            selected = profile.id == selectedProfile?.id,
                            onClick = { viewModel.selectServer(profile.id) },
                            label = { Text("${profile.name} (${profile.minecraftVersion})") }
                        )
                    }
                }
            }

            val activeProfile = selectedProfile
            if (activeProfile == null) {
                EmptyServerCard(
                    onCreateServer = {
                        viewModel.loadPaperVersions()
                        showCreateDialog = true
                    },
                    onOpenRuntimeSetup = onOpenRuntimeSetup
                )
            } else {
                val requiredJre = viewModel.requiredJreForSelected() ?: JreType.JRE_17
                val jreStatus = runtimeStatuses[requiredJre]
                val isJreReady = jreStatus?.isInstalled == true && jreStatus.isVerified

                if (!isJreReady) {
                    MissingRuntimeBanner(
                        jreType = requiredJre,
                        onOpenRuntimeSetup = onOpenRuntimeSetup
                    )
                }

                val isThisServerRunning =
                    serverStatus != ServerStatus.STOPPED && runningServerId == activeProfile.id
                val displayedStatus =
                    if (runningServerId == activeProfile.id || runningServerId == null) {
                        serverStatus
                    } else {
                        ServerStatus.STOPPED
                    }

                ServerControlCard(
                    profile = activeProfile,
                    status = displayedStatus,
                    anotherServerRunning = serverStatus != ServerStatus.STOPPED &&
                        runningServerId != activeProfile.id,
                    isJreReady = isJreReady,
                    liveRamMb = if (isThisServerRunning) liveRamMb else null,
                    liveVmSizeMb = if (isThisServerRunning) liveVmSizeMb else null,
                    onStart = {
                        viewModel.startSelectedServer { onOpenRuntimeSetup() }
                    },
                    onGracefulStop = { viewModel.stopServerGracefully() },
                    onForceKill = { viewModel.forceKillServer() },
                    onDeleteServer = { showDeleteConfirm = true }
                )

                NetworkAndTunnelCard(
                    profile = activeProfile,
                    localIp = localLanIp,
                    port = localPort,
                    playitClaimUrl = playitState.claimUrl,
                    playitPublicAddress = playitState.publicAddress,
                    onCopyLocalIp = {
                        val addr = "$localLanIp:$localPort"
                        clipboard.setText(AnnotatedString(addr))
                        viewModel.emitMessage("Copied $addr")
                    },
                    onRefreshIp = { viewModel.refreshLanIp() },
                    onTogglePlayit = { enabled -> viewModel.togglePlayit(enabled) },
                    onOpenClaimUrl = { url ->
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }.onFailure {
                            viewModel.emitMessage("No browser available to open $url")
                        }
                    },
                    onCopyPublicIp = { addr ->
                        clipboard.setText(AnnotatedString(addr))
                        viewModel.emitMessage("Copied $addr")
                    }
                )

                RamAllocationCard(
                    profile = activeProfile,
                    enabled = !isThisServerRunning,
                    onRamCommitted = { ram -> viewModel.updateRamAllocation(ram) },
                    onToggleLowRamGc = { enabled -> viewModel.toggleLowRamGc(enabled) },
                    onApplyOptimizationPreset = { viewModel.applyOptimizationPreset() }
                )

                QuickActionsCard(
                    enabled = isThisServerRunning &&
                        (serverStatus == ServerStatus.ONLINE || serverStatus == ServerStatus.STARTING),
                    onCommand = { cmd -> viewModel.sendCommand(cmd) },
                    onOpenOpDialog = {
                        opPlayerName = ""
                        showOpDialog = true
                    }
                )
            }
        }
    }

    if (showCreateDialog) {
        CreateServerDialog(
            viewModel = viewModel,
            onDismiss = { showCreateDialog = false }
        )
    }

    if (showOpDialog) {
        AlertDialog(
            onDismissRequest = { showOpDialog = false },
            title = { Text("Grant Operator (op)") },
            text = {
                OutlinedTextField(
                    value = opPlayerName,
                    onValueChange = { opPlayerName = it },
                    label = { Text("Player username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = opPlayerName.trim()
                        showOpDialog = false
                        if (target.isNotEmpty()) {
                            viewModel.sendCommand("op $target")
                        }
                    },
                    enabled = opPlayerName.isNotBlank()
                ) {
                    Text("Run op")
                }
            },
            dismissButton = {
                TextButton(onClick = { showOpDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteConfirm && selectedProfile != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Server?") },
            text = {
                Text(
                    "Delete '${selectedProfile?.name}' and all of its world data, configs, and plugins? This cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.deleteSelectedServer()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ErrorRed)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun BatteryOptimizationBanner(onRequestExempt: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.BatteryChargingFull,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Background Reliability", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Exempt PocketPaper32 from battery optimization so Android 13 Go doesn't throttle the server.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onRequestExempt) {
                Text("Exempt")
            }
        }
    }
}

@Composable
private fun MissingRuntimeBanner(jreType: JreType, onOpenRuntimeSetup: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = WarningAmber)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${jreType.displayName} Required",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "Install and verify java -version in Runtime Setup before starting this server.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onOpenRuntimeSetup) {
                Text("Setup")
            }
        }
    }
}

@Composable
private fun EmptyServerCard(
    onCreateServer: () -> Unit,
    onOpenRuntimeSetup: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("No PaperMC Server Installed", style = MaterialTheme.typography.titleLarge)
            Text(
                "Create a PaperMC server profile (1.16.5 – 1.20.4) and verify your 32-bit OpenJDK 17 runtime.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onCreateServer, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New Server")
                }
                OutlinedButton(onClick = onOpenRuntimeSetup, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Runtime Setup")
                }
            }
        }
    }
}

@Composable
private fun ServerControlCard(
    profile: ServerProfile,
    status: ServerStatus,
    anotherServerRunning: Boolean,
    isJreReady: Boolean,
    liveRamMb: Int?,
    liveVmSizeMb: Int?,
    onStart: () -> Unit,
    onGracefulStop: () -> Unit,
    onForceKill: () -> Unit,
    onDeleteServer: () -> Unit
) {
    val badgeColor = when (status) {
        ServerStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
        ServerStatus.STARTING -> WarningAmber
        ServerStatus.ONLINE -> OnlineGreen
        ServerStatus.STOPPING -> ErrorRed
    }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(profile.name, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Paper ${profile.minecraftVersion} • Build #${profile.paperBuildId ?: "-"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(50)
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(badgeColor)
                    )
                    Text(
                        status.label,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeColor
                    )
                }
            }

            // Live /proc/{pid}/status VmRSS Memory Meter
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val ramText = if (liveRamMb != null) {
                    buildString {
                        append("Live RAM (VmRSS): $liveRamMb MB / ${profile.clampedRamMb} MB")
                        if (liveVmSizeMb != null) {
                            append("  (VmSize: $liveVmSizeMb MB)")
                        }
                    }
                } else {
                    "Allocated Heap: ${profile.clampedRamMb} MB (Live VmRSS active when running)"
                }
                Text(
                    ramText,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                val fraction = if (liveRamMb != null) {
                    (liveRamMb.toFloat() / profile.clampedRamMb.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onStart,
                    enabled = status == ServerStatus.STOPPED && !anotherServerRunning && isJreReady,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Start")
                }

                OutlinedButton(
                    onClick = onGracefulStop,
                    enabled = status == ServerStatus.STARTING || status == ServerStatus.ONLINE,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }

                OutlinedButton(
                    onClick = onForceKill,
                    enabled = status != ServerStatus.STOPPED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ErrorRed)
                ) {
                    Icon(Icons.Filled.Dangerous, contentDescription = "Force Kill", modifier = Modifier.size(18.dp))
                }

                if (status == ServerStatus.STOPPED && !anotherServerRunning) {
                    IconButton(onClick = onDeleteServer) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Delete Server",
                            tint = ErrorRed
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkAndTunnelCard(
    profile: ServerProfile,
    localIp: String,
    port: Int,
    playitClaimUrl: String?,
    playitPublicAddress: String?,
    onCopyLocalIp: () -> Unit,
    onRefreshIp: () -> Unit,
    onTogglePlayit: (Boolean) -> Unit,
    onOpenClaimUrl: (String) -> Unit,
    onCopyPublicIp: (String) -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Connectivity & Public Tunnel", style = MaterialTheme.typography.titleMedium)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Local LAN IP (wlan0)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "$localIp:$port",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                IconButton(onClick = onRefreshIp) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh IP")
                }
                Button(onClick = onCopyLocalIp) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Public Tunnel (Playit.gg)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Auto-manages playit-minecraft-plugin.jar in /plugins/",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = profile.playitEnabled,
                    onCheckedChange = onTogglePlayit
                )
            }

            if (!playitClaimUrl.isNullOrBlank()) {
                Button(
                    onClick = { onOpenClaimUrl(playitClaimUrl) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary
                    )
                ) {
                    Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Claim Tunnel in Browser")
                }
            }

            if (!playitPublicAddress.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Public Playit.gg Address",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            playitPublicAddress,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Button(onClick = { onCopyPublicIp(playitPublicAddress) }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy Public IP")
                    }
                }
            }
        }
    }
}

@Composable
private fun RamAllocationCard(
    profile: ServerProfile,
    enabled: Boolean,
    onRamCommitted: (Int) -> Unit,
    onToggleLowRamGc: (Boolean) -> Unit,
    onApplyOptimizationPreset: () -> Unit
) {
    var sliderValue by remember(profile.id, profile.ramMb) {
        mutableFloatStateOf(profile.clampedRamMb.toFloat())
    }
    val roundedMb = clampRamMb((sliderValue / 64f).roundToInt() * 64)
    val isAboveRecommended = roundedMb > RECOMMENDED_MAX_RAM_MB

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("RAM & Performance (-Xmx)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "$roundedMb MB",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = if (isAboveRecommended) WarningAmber else MaterialTheme.colorScheme.primary
                )
            }

            Slider(
                value = sliderValue,
                onValueChange = { sliderValue = it },
                onValueChangeFinished = { onRamCommitted(roundedMb) },
                valueRange = MIN_RAM_MB.toFloat()..MAX_RAM_MB.toFloat(),
                steps = ((MAX_RAM_MB - MIN_RAM_MB) / 64) - 1,
                enabled = enabled
            )

            Text(
                text = if (isAboveRecommended) {
                    "Caution: Above 1536 MB may fail 32-bit ARM heap reservation or trigger low-memory kills on 4 GB devices."
                } else {
                    "Range: 512 MB – 2048 MB (1024–1536 MB recommended for 32-bit ARM stability)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (isAboveRecommended) WarningAmber else MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Ultra-Low RAM GC (SerialGC)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Off = Tuned G1GC (faster chunk gen) • On = SerialGC (lowest RAM)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = profile.lowRamGcMode,
                    onCheckedChange = onToggleLowRamGc,
                    enabled = enabled
                )
            }

            OutlinedButton(
                onClick = onApplyOptimizationPreset,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Optimize Configs (Low RAM + Fast Chunks)")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickActionsCard(
    enabled: Boolean,
    onCommand: (String) -> Unit,
    onOpenOpDialog: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Quick Server Commands", style = MaterialTheme.typography.titleMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("save-all", "tps", "list", "reload confirm").forEach { cmd ->
                    AssistChip(
                        onClick = { onCommand(cmd) },
                        enabled = enabled,
                        label = { Text(cmd, fontFamily = FontFamily.Monospace) }
                    )
                }
                AssistChip(
                    onClick = onOpenOpDialog,
                    enabled = enabled,
                    label = { Text("op <player>", fontFamily = FontFamily.Monospace) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateServerDialog(
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val versions by viewModel.paperVersions.collectAsStateWithLifecycle()
    val isLoadingVersions by viewModel.isLoadingVersions.collectAsStateWithLifecycle()
    val isCreating by viewModel.isCreatingServer.collectAsStateWithLifecycle()
    val progress by viewModel.createServerProgress.collectAsStateWithLifecycle()

    var serverName by remember { mutableStateOf("Survival 32") }
    var selectedVersion by remember(versions) {
        mutableStateOf(versions.firstOrNull { it == "1.20.4" } ?: versions.firstOrNull() ?: "1.20.4")
    }
    var versionExpanded by remember { mutableStateOf(false) }
    var ramSlider by remember { mutableFloatStateOf(DEFAULT_RAM_MB.toFloat()) }
    var playitEnabled by remember { mutableStateOf(false) }
    var lowRamGcMode by remember { mutableStateOf(false) }

    val ramMb = clampRamMb((ramSlider / 64f).roundToInt() * 64)

    AlertDialog(
        onDismissRequest = { if (!isCreating) onDismiss() },
        title = { Text("New PaperMC Server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = serverName,
                    onValueChange = { serverName = it },
                    label = { Text("Server Profile Name") },
                    singleLine = true,
                    enabled = !isCreating,
                    modifier = Modifier.fillMaxWidth()
                )

                ExposedDropdownMenuBox(
                    expanded = versionExpanded,
                    onExpandedChange = { if (!isCreating) versionExpanded = !versionExpanded }
                ) {
                    OutlinedTextField(
                        value = if (isLoadingVersions) "Loading versions..." else selectedVersion,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("PaperMC Version (1.16.5 – 1.20.4)") },
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = versionExpanded)
                        },
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = versionExpanded,
                        onDismissRequest = { versionExpanded = false }
                    ) {
                        versions.forEach { ver ->
                            DropdownMenuItem(
                                text = { Text(ver) },
                                onClick = {
                                    selectedVersion = ver
                                    versionExpanded = false
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "RAM: $ramMb MB",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ramMb > RECOMMENDED_MAX_RAM_MB) WarningAmber
                        else MaterialTheme.colorScheme.onSurface
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Uses ${JreType.JRE_17.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (versions.isEmpty() && !isLoadingVersions) {
                            IconButton(
                                onClick = { viewModel.loadPaperVersions(forceReload = true) },
                                enabled = !isCreating
                            ) {
                                Icon(
                                    Icons.Filled.Refresh,
                                    contentDescription = "Reload Paper versions",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Slider(
                    value = ramSlider,
                    onValueChange = { ramSlider = it },
                    valueRange = MIN_RAM_MB.toFloat()..MAX_RAM_MB.toFloat(),
                    steps = ((MAX_RAM_MB - MIN_RAM_MB) / 64) - 1,
                    enabled = !isCreating
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Ultra-Low RAM GC (SerialGC)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = lowRamGcMode,
                        onCheckedChange = { lowRamGcMode = it },
                        enabled = !isCreating
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Enable Playit.gg Tunnel", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = playitEnabled,
                        onCheckedChange = { playitEnabled = it },
                        enabled = !isCreating
                    )
                }

                progress?.let { p ->
                    Spacer(Modifier.height(4.dp))
                    Text(p.stage, style = MaterialTheme.typography.bodySmall)
                    if (p.progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { p.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    viewModel.createServer(
                        name = serverName,
                        minecraftVersion = selectedVersion,
                        ramMb = ramMb,
                        playitEnabled = playitEnabled,
                        lowRamGcMode = lowRamGcMode,
                        onComplete = onDismiss
                    )
                },
                enabled = !isCreating && selectedVersion.isNotBlank()
            ) {
                Text(if (isCreating) "Installing..." else "Install PaperMC")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isCreating
            ) {
                Text("Cancel")
            }
        }
    )
}
