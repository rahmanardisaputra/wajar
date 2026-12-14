package com.woka.wabt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.woka.wabt.ui.theme.WabtTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WabtTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    SmartwatchBridgeScreen(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}

private fun isNotificationAccessEnabled(context: Context): Boolean {
    val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
    if (flat.isNullOrEmpty()) return false
    val cn = ComponentName(context, WaNotificationListener::class.java)
    return flat.split(":").any { it.equals(cn.flattenToString(), ignoreCase = true) }
}

private fun isBatteryUnrestricted(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

@SuppressLint("BatteryLife")
@Composable
fun SmartwatchBridgeScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val isRunning by BridgeService.running.collectAsState()
    val statusText by BridgeService.statusText.collectAsState()
    val logs by BridgeService.logs.collectAsState()
    val chatCount by WaNotificationStore.chatCount.collectAsState()
    val listenerAlive by WaNotificationStore.listenerConnected.collectAsState()

    val neededPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    var btGranted by remember { mutableStateOf(false) }
    var notifGranted by remember { mutableStateOf(false) }
    var batteryOk by remember { mutableStateOf(false) }

    fun refreshChecks() {
        btGranted = neededPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        notifGranted = isNotificationAccessEnabled(context)
        batteryOk = isBatteryUnrestricted(context)
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshChecks() }

    DisposableEffect(lifecycleOwner) {
        WaNotificationStore.init(context)
        refreshChecks()
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshChecks()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = "NokiaWA Smartwatch",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "100% Lokal Bluetooth (Tanpa Server / Tanpa Internet)",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF25D366)
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Checklist 3 Langkah Persiapan
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Persiapan (Sekali Saja):", fontWeight = FontWeight.Bold, fontSize = 14.sp)

                CheckRow(
                    label = "1. Izin Bluetooth & Notif",
                    ok = btGranted,
                    btnText = "Izinkan",
                    onClick = { if (neededPermissions.isNotEmpty()) permLauncher.launch(neededPermissions) }
                )
                CheckRow(
                    label = "2. Akses Notifikasi WA",
                    ok = notifGranted || listenerAlive,
                    btnText = "Buka",
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
                CheckRow(
                    label = "3. Baterai Tanpa Batas",
                    ok = batteryOk,
                    btnText = "Atur",
                    onClick = {
                        try {
                            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(i)
                        } catch (_: Exception) {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = {
                    if (!btGranted && neededPermissions.isNotEmpty()) {
                        permLauncher.launch(neededPermissions)
                        return@Button
                    }
                    val i = Intent(context, BridgeService::class.java).apply {
                        action = BridgeService.ACTION_START
                    }
                    ContextCompat.startForegroundService(context, i)
                },
                enabled = !isRunning,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF075E54),
                    contentColor = Color.White
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text("Start Bridge")
            }

            Button(
                onClick = {
                    val i = Intent(context, BridgeService::class.java).apply {
                        action = BridgeService.ACTION_STOP
                    }
                    context.startService(i)
                },
                enabled = isRunning,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFB71C1C),
                    contentColor = Color.White
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text("Stop")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val discIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                        putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                    }
                    context.startActivity(discIntent)
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Terlihat BT (120d)", fontSize = 12.sp)
            }

            OutlinedButton(
                onClick = { WaNotificationStore.clearAll() },
                modifier = Modifier.weight(1f)
            ) {
                Text("Hapus Riwayat", fontSize = 12.sp)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = if (isRunning) "BRIDGE: AKTIF  |  WA Tertangkap: $chatCount chat" else "BRIDGE: MATI",
                    fontWeight = FontWeight.Bold,
                    color = if (isRunning) Color(0xFF25D366) else Color(0xFFEF5350),
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = statusText, style = MaterialTheme.typography.bodySmall)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text("Log Aktivitas:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(4.dp))

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(logs) { line ->
                Text(
                    text = line,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun CheckRow(
    label: String,
    ok: Boolean,
    btnText: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = (if (ok) "✓ " else "✗ ") + label,
            color = if (ok) Color(0xFF25D366) else Color(0xFFFFB74D),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
        if (!ok) {
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF128C7E),
                    contentColor = Color.White
                )
            ) {
                Text(btnText, fontSize = 12.sp)
            }
        } else {
            Text("Siap", color = Color(0xFF25D366), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}
