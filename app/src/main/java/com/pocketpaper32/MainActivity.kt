package com.pocketpaper32

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.pocketpaper32.ui.navigation.PocketPaperNav
import com.pocketpaper32.ui.theme.PocketPaper32Theme
import com.pocketpaper32.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val repository by lazy { (application as PocketPaperApp).repository }

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory(repository)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Foreground service continues running even if user declines notification visibility
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()

        setContent {
            PocketPaper32Theme {
                PocketPaperNav(viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        repository.bindServerService()
        repository.refreshLanNetworkInfo()
    }

    override fun onStop() {
        super.onStop()
        repository.unbindServerService()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
