package com.pocketpaper32.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketpaper32.data.model.JreType
import com.pocketpaper32.data.model.RuntimeInstallState
import com.pocketpaper32.data.model.RuntimeStatus
import com.pocketpaper32.ui.theme.ErrorRed
import com.pocketpaper32.ui.theme.OnlineGreen
import com.pocketpaper32.ui.theme.WarningAmber
import com.pocketpaper32.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RuntimeSetupScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit
) {
    val statuses by viewModel.runtimeStatuses.collectAsStateWithLifecycle()
    val installState by viewModel.runtimeInstallState.collectAsStateWithLifecycle()

    var pendingImportJre by remember { mutableStateOf<JreType?>(null) }
    var customUrlDialogJre by remember { mutableStateOf<JreType?>(null) }
    var customUrlInput by remember { mutableStateOf("") }

    val archivePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pendingImportJre
        pendingImportJre = null
        if (uri != null && target != null) {
            viewModel.importLocalRuntime(target, uri)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("32-Bit Java Runtime Setup") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.refreshRuntimes() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Re-verify Runtimes")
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "armeabi-v7a Bionic OpenJDK 17 Runtime",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Device ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}. " +
                                "Supports PaperMC 1.16.5 – 1.20.4. Verify java -version before launching.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            JreType.entries.forEach { jreType ->
                val status = statuses[jreType]
                val isBusyWithThis = when (val s = installState) {
                    is RuntimeInstallState.FetchingMetadata -> s.jreType == jreType
                    is RuntimeInstallState.Downloading -> s.jreType == jreType
                    is RuntimeInstallState.Extracting -> s.jreType == jreType
                    is RuntimeInstallState.Verifying -> s.jreType == jreType
                    else -> false
                }
                val isAnyBusy = installState is RuntimeInstallState.FetchingMetadata ||
                    installState is RuntimeInstallState.Downloading ||
                    installState is RuntimeInstallState.Extracting ||
                    installState is RuntimeInstallState.Verifying

                RuntimeCard(
                    jreType = jreType,
                    status = status,
                    installState = if (isBusyWithThis) installState else RuntimeInstallState.Idle,
                    actionsEnabled = !isAnyBusy,
                    onDownload = { viewModel.downloadRuntime(jreType) },
                    onVerify = { viewModel.verifyRuntime(jreType) },
                    onImportLocal = {
                        pendingImportJre = jreType
                        archivePicker.launch(arrayOf("*/*"))
                    },
                    onCustomUrl = {
                        customUrlInput = ""
                        customUrlDialogJre = jreType
                    },
                    onDelete = { viewModel.deleteRuntime(jreType) }
                )
            }
        }
    }

    customUrlDialogJre?.let { jreType ->
        AlertDialog(
            onDismissRequest = { customUrlDialogJre = null },
            title = { Text("Custom ${jreType.displayName} URL") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter a direct HTTPS URL to a Bionic armeabi-v7a .tar.xz or .tar.gz JRE archive.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = customUrlInput,
                        onValueChange = { customUrlInput = it },
                        label = { Text("Archive URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val url = customUrlInput.trim()
                        customUrlDialogJre = null
                        if (url.isNotEmpty()) {
                            viewModel.downloadRuntime(jreType, customUrl = url)
                        }
                    },
                    enabled = customUrlInput.isNotBlank()
                ) {
                    Text("Download")
                }
            },
            dismissButton = {
                TextButton(onClick = { customUrlDialogJre = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun RuntimeCard(
    jreType: JreType,
    status: RuntimeStatus?,
    installState: RuntimeInstallState,
    actionsEnabled: Boolean,
    onDownload: () -> Unit,
    onVerify: () -> Unit,
    onImportLocal: () -> Unit,
    onCustomUrl: () -> Unit,
    onDelete: () -> Unit
) {
    val isInstalled = status?.isInstalled == true
    val isVerified = status?.isVerified == true

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = jreType.displayName,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "${jreType.mcRangeLabel} • runtimes/${jreType.dirName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                RuntimeStatusBadge(isInstalled = isInstalled, isVerified = isVerified)
            }

            when (installState) {
                is RuntimeInstallState.FetchingMetadata -> {
                    Text("Fetching ARM32 release metadata...", style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                is RuntimeInstallState.Downloading -> {
                    val mbRead = installState.bytesRead / (1024f * 1024f)
                    val label = if (installState.totalBytes > 0L) {
                        val mbTotal = installState.totalBytes / (1024f * 1024f)
                        "Downloading ${installState.fileName}: %.1f / %.1f MB".format(mbRead, mbTotal)
                    } else {
                        "Downloading ${installState.fileName}: %.1f MB".format(mbRead)
                    }
                    Text(label, style = MaterialTheme.typography.bodySmall)
                    if (installState.progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { installState.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                is RuntimeInstallState.Extracting -> {
                    Text(
                        "Extracting (${installState.entriesExtracted} files): ${installState.currentEntry}",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                is RuntimeInstallState.Verifying -> {
                    Text("Running chmod 755 & java -version...", style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                else -> Unit
            }

            if (!status?.versionOutput.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            MaterialTheme.colorScheme.background,
                            RoundedCornerShape(8.dp)
                        )
                        .padding(10.dp)
                ) {
                    Text(
                        text = status?.versionOutput.orEmpty(),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = if (isVerified) OnlineGreen else MaterialTheme.colorScheme.onSurface
                    )
                    if (!status?.ldLibraryPath.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "LD_LIBRARY_PATH=${status?.ldLibraryPath}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2
                        )
                    }
                }
            }

            if (!status?.errorMessage.isNullOrBlank()) {
                Text(
                    text = status?.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = ErrorRed
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onDownload,
                    enabled = actionsEnabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isInstalled) "Reinstall" else "Download")
                }

                OutlinedButton(
                    onClick = onImportLocal,
                    enabled = actionsEnabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import .tar.xz")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onVerify,
                    enabled = actionsEnabled && isInstalled,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Verify java -version")
                }

                OutlinedButton(
                    onClick = onCustomUrl,
                    enabled = actionsEnabled
                ) {
                    Icon(Icons.Filled.Link, contentDescription = "Custom URL", modifier = Modifier.size(18.dp))
                }

                if (isInstalled) {
                    OutlinedButton(
                        onClick = onDelete,
                        enabled = actionsEnabled,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ErrorRed)
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "Remove", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RuntimeStatusBadge(isInstalled: Boolean, isVerified: Boolean) {
    val (label, color) = when {
        isInstalled && isVerified -> "Verified" to OnlineGreen
        isInstalled -> "Unverified" to WarningAmber
        else -> "Missing" to ErrorRed
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = if (isVerified) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = color
        )
    }
}
