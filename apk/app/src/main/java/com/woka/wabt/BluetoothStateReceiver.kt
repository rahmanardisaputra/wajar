package com.woka.wabt

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

class BluetoothStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
        val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
        when (state) {
            BluetoothAdapter.STATE_ON -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.BLUETOOTH_CONNECT
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) return
                }
                val startIntent = Intent(context, BridgeService::class.java).apply {
                    action = BridgeService.ACTION_START
                }
                try {
                    ContextCompat.startForegroundService(context, startIntent)
                } catch (_: Exception) {
                }
            }
            BluetoothAdapter.STATE_OFF -> {
                val stopIntent = Intent(context, BridgeService::class.java).apply {
                    action = BridgeService.ACTION_STOP
                }
                try {
                    context.startService(stopIntent)
                } catch (_: Exception) {
                }
            }
        }
    }
}
