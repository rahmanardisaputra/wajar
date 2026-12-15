package com.woka.waserver

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.woka.waserver.data.ServerStateRepository
import com.woka.waserver.runtime.AssetExtractor
import com.woka.waserver.ui.DashboardScreen
import com.woka.waserver.ui.theme.WokaWaServerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            ServerStateRepository.appendLog("SYS", "Izin notifikasi ditolak; notifikasi status latar belakang mungkin tidak tampil.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        ServerStateRepository.refreshDeviceInfo(this)
        requestNotificationPermissionIfNeeded()

        // Auto-extract assets/nodejs-server saat pertama kali aplikasi dibuka atau versi berubah
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                ServerStateRepository.update {
                    it.copy(isExtractingAssets = true, extractionProgressText = "Memeriksa aset Node.js...")
                }
                AssetExtractor.extractIfNeeded(
                    context = applicationContext,
                    onProgress = { done, total ->
                        val pct = if (total > 0) (done * 100 / total) else 0
                        val text = if (total > 0) {
                            "Mengekstrak aset ($done/$total • $pct%)"
                        } else {
                            "Mengekstrak aset ($done file)"
                        }
                        ServerStateRepository.update {
                            it.copy(isExtractingAssets = true, extractionProgressText = text)
                        }
                    },
                    onLog = { ServerStateRepository.appendLog("SYS", it) }
                )
            } catch (e: Exception) {
                ServerStateRepository.appendLog("ERR", "Gagal ekstraksi awal: ${e.message}")
            } finally {
                ServerStateRepository.update {
                    it.copy(isExtractingAssets = false, extractionProgressText = "")
                }
            }
        }

        setContent {
            WokaWaServerTheme {
                DashboardScreen(
                    onRequestNotificationPermission = { requestNotificationPermissionIfNeeded() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ServerStateRepository.refreshDeviceInfo(this)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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
