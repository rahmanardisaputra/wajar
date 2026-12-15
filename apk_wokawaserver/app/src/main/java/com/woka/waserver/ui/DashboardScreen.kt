package com.woka.waserver.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woka.waserver.BuildConfig
import com.woka.waserver.bridge.LocalBridgeClient
import com.woka.waserver.data.AppPreferences
import com.woka.waserver.data.ServerStateRepository
import com.woka.waserver.data.ServerUiState
import com.woka.waserver.data.TunnelMode
import com.woka.waserver.service.ServerForegroundService
import com.woka.waserver.ui.theme.AmberWarningBg
import com.woka.waserver.ui.theme.AmberWarningBgDark
import com.woka.waserver.ui.theme.AmberWarningText
import com.woka.waserver.ui.theme.AmberWarningTextDark
import com.woka.waserver.ui.theme.ConsoleBackground
import com.woka.waserver.ui.theme.ConsoleDimText
import com.woka.waserver.ui.theme.ConsoleText
import com.woka.waserver.ui.theme.StatusAmber
import com.woka.waserver.ui.theme.StatusGray
import com.woka.waserver.ui.theme.StatusGreen
import com.woka.waserver.ui.theme.StatusRed
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    onRequestNotificationPermission: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { AppPreferences(context) }
    val uiState by ServerStateRepository.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var pinInput by rememberSaveable { mutableStateOf(prefs.getPin()) }
    var showPin by rememberSaveable { mutableStateOf(false) }
    var phoneInput by rememberSaveable { mutableStateOf(prefs.getPhoneNumber()) }
    var selectedModePref by rememberSaveable { mutableStateOf(prefs.getTunnelMode().prefValue) }
    var tunnelTokenInput by rememberSaveable { mutableStateOf(prefs.getTunnelToken()) }
    var showToken by rememberSaveable { mutableStateOf(false) }

    val selectedTunnelMode = TunnelMode.fromPrefValue(selectedModePref)

    fun notify(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun copyToClipboard(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        notify("$label disalin ke clipboard")
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Woka WA Mini-Server",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "WhatsApp Bridge Nokia J2ME/Symbian • v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    StatusBadge(
                        label = when {
                            uiState.isStartingServer -> "Memulai"
                            uiState.isServerRunning -> "Aktif"
                            else -> "Mati"
                        },
                        color = when {
                            uiState.isStartingServer -> StatusAmber
                            uiState.isServerRunning -> StatusGreen
                            else -> StatusGray
                        }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Pintasan Optimasi Baterai
            BatteryOptimizationBanner(
                isIgnored = uiState.isBatteryOptimizationIgnored,
                onRequestIgnore = { openBatteryOptimizationSettings(context) }
            )

            // KARTU 1: Mesin Server & PIN Keamanan
            ServerEngineAndPinCard(
                uiState = uiState,
                pinInput = pinInput,
                showPin = showPin,
                onToggleShowPin = { showPin = !showPin },
                onPinChange = { value ->
                    pinInput = value.filter { it.isDigit() }.take(6)
                },
                onSavePin = { restartIfRunning ->
                    if (!AppPreferences.isValidPin(pinInput)) {
                        notify("PIN harus terdiri dari 4 hingga 6 digit angka")
                        return@ServerEngineAndPinCard
                    }
                    prefs.savePin(pinInput)
                    if (restartIfRunning && uiState.isServerRunning) {
                        ServerForegroundService.restartServer(context)
                        notify("PIN disimpan. Server dimulai ulang dengan PIN baru.")
                    } else {
                        ServerStateRepository.update {
                            if (!it.isServerRunning) it.copy(activePin = pinInput) else it
                        }
                        notify(
                            if (uiState.isServerRunning) "PIN disimpan. Restart server agar PIN baru berlaku."
                            else "PIN akses Nokia disimpan ($pinInput)"
                        )
                    }
                },
                onToggleServer = {
                    if (uiState.isServerRunning || uiState.isStartingServer) {
                        ServerForegroundService.stopServer(context)
                    } else {
                        if (AppPreferences.isValidPin(pinInput)) {
                            prefs.savePin(pinInput)
                        }
                        prefs.saveTunnelMode(selectedTunnelMode)
                        prefs.saveTunnelToken(tunnelTokenInput.trim())
                        onRequestNotificationPermission()
                        ServerForegroundService.startServer(context)
                    }
                }
            )

            // KARTU 2: Tautkan WhatsApp (Pairing Code)
            WhatsAppPairingCard(
                uiState = uiState,
                phoneInput = phoneInput,
                onPhoneChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == '+' }.take(16)
                    phoneInput = filtered
                    prefs.savePhoneNumber(filtered)
                },
                onRequestPairingCode = {
                    val clean = phoneInput.filter { it.isDigit() }
                    if (clean.length < 8) {
                        notify("Masukkan nomor WhatsApp valid (contoh: 6281234567890)")
                        return@WhatsAppPairingCard
                    }
                    if (!uiState.isServerRunning) {
                        notify("Nyalakan server terlebih dahulu sebelum meminta kode pairing")
                        return@WhatsAppPairingCard
                    }
                    scope.launch {
                        ServerStateRepository.update { it.copy(isRequestingPairing = true, waLastError = null) }
                        val result = LocalBridgeClient.requestPairingCode(uiState.activePin, clean)
                        result.onSuccess { res ->
                            ServerStateRepository.update {
                                it.copy(
                                    isRequestingPairing = false,
                                    pairingCode = res.pairingCode,
                                    waStatus = "connecting"
                                )
                            }
                            notify("Kode pairing siap: ${res.pairingCode}")
                        }.onFailure { err ->
                            ServerStateRepository.update {
                                it.copy(
                                    isRequestingPairing = false,
                                    waLastError = err.message
                                )
                            }
                            notify(err.message ?: "Gagal meminta kode pairing")
                        }
                    }
                },
                onCopyPairingCode = { code ->
                    copyToClipboard("Kode Pairing", code.replace("-", ""))
                },
                onDisconnectSession = {
                    if (!uiState.isServerRunning) {
                        notify("Server sedang mati")
                        return@WhatsAppPairingCard
                    }
                    scope.launch {
                        ServerStateRepository.update { it.copy(isLoggingOut = true) }
                        val result = LocalBridgeClient.logoutSession(uiState.activePin)
                        result.onSuccess { msg ->
                            ServerStateRepository.update {
                                it.copy(
                                    isLoggingOut = false,
                                    waStatus = "disconnected",
                                    waUserLabel = null,
                                    pairingCode = null,
                                    activeCallsCount = 0,
                                    waLastError = null
                                )
                            }
                            notify(msg)
                        }.onFailure { err ->
                            ServerStateRepository.update { it.copy(isLoggingOut = false) }
                            notify(err.message ?: "Gagal memutus sesi")
                        }
                    }
                }
            )

            // KARTU 3: Jalur Koneksi Nokia (2 Mode Cloudflare Tunnel)
            CloudflareConnectionModeCard(
                uiState = uiState,
                selectedMode = selectedTunnelMode,
                tokenInput = tunnelTokenInput,
                showToken = showToken,
                onSelectMode = { mode ->
                    selectedModePref = mode.prefValue
                    prefs.saveTunnelMode(mode)
                },
                onTokenChange = { value ->
                    tunnelTokenInput = value
                    prefs.saveTunnelToken(value)
                },
                onToggleShowToken = { showToken = !showToken },
                onCopyQuickUrl = { url -> copyToClipboard("URL Quick Tunnel", url) },
                onOpenRentalPortal = { openExternalUrl(context, BuildConfig.PORTAL_SUBDOMAIN_URL) { notify(it) } },
                onApplyTunnelMode = {
                    val trimmedToken = tunnelTokenInput.trim()
                    if (selectedTunnelMode == TunnelMode.PERMANENT && trimmedToken.isEmpty()) {
                        notify("Masukkan Cloudflare Tunnel Token terlebih dahulu")
                        return@CloudflareConnectionModeCard
                    }
                    prefs.saveTunnelMode(selectedTunnelMode)
                    prefs.saveTunnelToken(trimmedToken)
                    if (!uiState.isServerRunning) {
                        notify("Mode disimpan. Tekan 'Start Server' di Kartu 1 untuk memulai.")
                    } else {
                        onRequestNotificationPermission()
                        ServerForegroundService.startOrSwitchTunnel(context, selectedTunnelMode, trimmedToken)
                        val label = if (selectedTunnelMode == TunnelMode.QUICK) "Quick Tunnel (Gratis)" else "Subdomain Permanen"
                        notify("Mengaktifkan $label...")
                    }
                }
            )

            // KARTU 4: Log Konsol Ringkas (20 baris terakhir)
            ConsoleLogCard(
                logs = uiState.logs,
                onClearLogs = { ServerStateRepository.clearLogs() },
                onCopyLogs = {
                    if (uiState.logs.isEmpty()) {
                        notify("Belum ada log untuk disalin")
                    } else {
                        copyToClipboard("Log konsol", uiState.logs.joinToString("\n"))
                    }
                }
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun BatteryOptimizationBanner(
    isIgnored: Boolean,
    onRequestIgnore: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val containerColor = if (isIgnored) {
        MaterialTheme.colorScheme.primaryContainer
    } else if (isDark) {
        AmberWarningBgDark
    } else {
        AmberWarningBg
    }
    val contentColor = if (isIgnored) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else if (isDark) {
        AmberWarningTextDark
    } else {
        AmberWarningText
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isIgnored) "Optimasi Baterai: Nonaktif (Stabil)" else "Optimasi Baterai Masih Aktif",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                    color = contentColor
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (isIgnored) {
                        "Node.js & Cloudflare Tunnel aman berjalan di latar belakang saat layar mati."
                    } else {
                        "Ketuk Izinkan agar Android tidak menghentikan server saat layar terkunci."
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor.copy(alpha = 0.88f)
                )
            }
            if (!isIgnored) {
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onRequestIgnore,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Izinkan", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ServerEngineAndPinCard(
    uiState: ServerUiState,
    pinInput: String,
    showPin: Boolean,
    onToggleShowPin: () -> Unit,
    onPinChange: (String) -> Unit,
    onSavePin: (restartIfRunning: Boolean) -> Unit,
    onToggleServer: () -> Unit
) {
    val isPinValid = AppPreferences.isValidPin(pinInput)
    val pinNeedsRestart = uiState.isServerRunning && isPinValid && pinInput != uiState.activePin

    DashboardCard(
        title = "1. Mesin Server & PIN Keamanan",
        trailing = {
            StatusBadge(
                label = when {
                    uiState.isStartingServer -> "Memulai..."
                    uiState.isServerRunning -> "Node.js Aktif"
                    else -> "Node.js Mati"
                },
                color = when {
                    uiState.isStartingServer -> StatusAmber
                    uiState.isServerRunning -> StatusGreen
                    else -> StatusGray
                }
            )
        }
    ) {
        if (uiState.isExtractingAssets) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(
                    text = uiState.extractionProgressText.ifBlank { "Mengekstrak aset Node.js..." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Info ringkas port loopback & mode privasi
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Localhost: 127.0.0.1:3000 • Media: :3001",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "RAM-Only",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Button(
            onClick = onToggleServer,
            enabled = !uiState.isExtractingAssets,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (uiState.isServerRunning) StatusRed else MaterialTheme.colorScheme.primary
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text(
                text = when {
                    uiState.isStartingServer -> "Memulai Server..."
                    uiState.isServerRunning -> "Stop Server"
                    else -> "Start Server"
                },
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "PIN Akses Nokia (4–6 digit)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Aktif: ${if (showPin) uiState.activePin else "••••"}",
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.primary
            )
        }

        OutlinedTextField(
            value = pinInput,
            onValueChange = onPinChange,
            label = { Text("PIN Keamanan Endpoint /api/*") },
            singleLine = true,
            isError = pinInput.isNotEmpty() && !isPinValid,
            supportingText = {
                when {
                    pinInput.isNotEmpty() && !isPinValid -> Text("PIN harus 4 sampai 6 digit angka")
                    pinNeedsRestart -> Text("PIN diubah. Ketuk 'Simpan & Restart' agar langsung berlaku.")
                    else -> Text("Disimpan di SharedPreferences & dikirim ke server via NOKIA_PIN.")
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = onToggleShowPin) {
                    Text(if (showPin) "Sembunyi" else "Lihat", fontSize = 12.sp)
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = { onSavePin(false) },
                enabled = isPinValid,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text("Simpan PIN", fontWeight = FontWeight.SemiBold)
            }
            if (pinNeedsRestart) {
                Button(
                    onClick = { onSavePin(true) },
                    enabled = isPinValid,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Simpan & Restart", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun WhatsAppPairingCard(
    uiState: ServerUiState,
    phoneInput: String,
    onPhoneChange: (String) -> Unit,
    onRequestPairingCode: () -> Unit,
    onCopyPairingCode: (String) -> Unit,
    onDisconnectSession: () -> Unit
) {
    val waBadgeColor = when (uiState.waStatus) {
        "connected" -> StatusGreen
        "connecting" -> StatusAmber
        else -> StatusGray
    }
    val waBadgeText = when (uiState.waStatus) {
        "connected" -> "Connected"
        "connecting" -> "Connecting"
        else -> "Disconnected"
    }

    DashboardCard(
        title = "2. Tautkan WhatsApp (Pairing Code)",
        trailing = {
            StatusBadge(label = waBadgeText, color = waBadgeColor)
        }
    ) {
        if (uiState.waStatus == "connected" && uiState.waUserLabel != null) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Akun WhatsApp Tertaut",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = uiState.waUserLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (uiState.activeCallsCount > 0) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Panggilan masuk aktif: ${uiState.activeCallsCount}",
                            style = MaterialTheme.typography.labelMedium,
                            color = StatusAmber,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = phoneInput,
            onValueChange = onPhoneChange,
            label = { Text("Nomor WhatsApp (628xxx)") },
            placeholder = { Text("6281234567890") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth()
        )

        // Kotak tampilan besar 8 digit kode pairing
        val displayCode = uiState.pairingCode
        Surface(
            color = if (displayCode != null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (displayCode != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (displayCode != null) Modifier.clickable { onCopyPairingCode(displayCode) }
                    else Modifier
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp, horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (displayCode != null) "KODE PAIRING 8 DIGIT (KETUK UNTUK SALIN)" else "KODE PAIRING 8 DIGIT",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = displayCode ?: "---- ----",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 30.sp,
                        letterSpacing = 4.sp
                    ),
                    color = if (displayCode != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    textAlign = TextAlign.Center
                )
                if (displayCode != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Buka WhatsApp -> Perangkat Tertaut -> Tautkan dengan nomor telepon",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        if (!uiState.waLastError.isNullOrBlank()) {
            Text(
                text = uiState.waLastError,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onRequestPairingCode,
                enabled = uiState.isServerRunning && !uiState.isRequestingPairing && uiState.waStatus != "connected",
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
            ) {
                if (uiState.isRequestingPairing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Meminta...", fontSize = 13.sp)
                } else {
                    Text("Minta Kode Pairing", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            OutlinedButton(
                onClick = onDisconnectSession,
                enabled = uiState.isServerRunning && !uiState.isLoggingOut,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRed),
                border = BorderStroke(1.dp, StatusRed.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(46.dp)
            ) {
                Text(
                    text = if (uiState.isLoggingOut) "Memutus..." else "Putuskan Sesi",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun CloudflareConnectionModeCard(
    uiState: ServerUiState,
    selectedMode: TunnelMode,
    tokenInput: String,
    showToken: Boolean,
    onSelectMode: (TunnelMode) -> Unit,
    onTokenChange: (String) -> Unit,
    onToggleShowToken: () -> Unit,
    onCopyQuickUrl: (String) -> Unit,
    onOpenRentalPortal: () -> Unit,
    onApplyTunnelMode: () -> Unit
) {
    val tunnelColor = when {
        uiState.tunnelStatus.equals("Aktif", ignoreCase = true) -> StatusGreen
        uiState.isTunnelRunning -> StatusAmber
        uiState.tunnelStatus.contains("tidak valid", ignoreCase = true) ||
            uiState.tunnelStatus.startsWith("Error", ignoreCase = true) -> StatusRed
        uiState.tunnelStatus.contains("belum diisi", ignoreCase = true) -> StatusAmber
        else -> StatusGray
    }

    val modeChangedWhileRunning = uiState.isServerRunning &&
        (!uiState.isTunnelRunning || uiState.tunnelMode != selectedMode)

    DashboardCard(
        title = "3. Jalur Koneksi Nokia (Cloudflare)",
        trailing = {
            StatusBadge(label = uiState.tunnelStatus, color = tunnelColor)
        }
    ) {
        Text(
            text = "Pilih salah satu jalur tunnel agar HP Nokia bisa terhubung ke server dari jaringan mana saja:",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Radio Switch 2 Mode Cloudflare Tunnel
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TunnelModeOptionTile(
                selected = selectedMode == TunnelMode.QUICK,
                title = "Mode 1: Gratis (Quick Tunnel)",
                subtitle = "Tinggal jalankan, langsung dapat domain *.trycloudflare.com tanpa daftar.",
                onClick = { onSelectMode(TunnelMode.QUICK) }
            )
            TunnelModeOptionTile(
                selected = selectedMode == TunnelMode.PERMANENT,
                title = "Mode 2: Subdomain Permanen (Token)",
                subtitle = "Alamat tetap (anti reset) memakai token sewaan atau akun Cloudflare sendiri.",
                onClick = { onSelectMode(TunnelMode.PERMANENT) }
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))

        if (selectedMode == TunnelMode.QUICK) {
            // Konten Mode 1: Quick Tunnel Gratis
            val quickUrl = uiState.quickTunnelUrl
            Surface(
                color = if (quickUrl != null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (quickUrl != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "ALAMAT QUICK TUNNEL UNTUK NOKIA",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.6.sp
                    )
                    if (quickUrl != null) {
                        Text(
                            text = quickUrl,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp,
                                lineHeight = 23.sp
                            ),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Button(
                            onClick = { onCopyQuickUrl(quickUrl) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Copy URL", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.isTunnelRunning && uiState.tunnelMode == TunnelMode.QUICK) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            }
                            Text(
                                text = if (uiState.isTunnelRunning && uiState.tunnelMode == TunnelMode.QUICK) {
                                    "Menunggu URL https://*.trycloudflare.com dari Cloudflare..."
                                } else {
                                    "Nyalakan server untuk membuat alamat trycloudflare.com otomatis."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = "Catatan: URL berubah tiap server di-restart",
                        style = MaterialTheme.typography.labelMedium,
                        color = StatusAmber,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (modeChangedWhileRunning) {
                FilledTonalButton(
                    onClick = onApplyTunnelMode,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Aktifkan Mode 1 (Quick Tunnel)", fontWeight = FontWeight.SemiBold)
                }
            }
        } else {
            // Konten Mode 2: Subdomain Permanen (Token)
            OutlinedTextField(
                value = tokenInput,
                onValueChange = onTokenChange,
                label = { Text("Cloudflare Tunnel Token") },
                placeholder = { Text("Tempel token sewaan atau token Cloudflare kamu...") },
                singleLine = true,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = onToggleShowToken) {
                        Text(if (showToken) "Sembunyi" else "Lihat", fontSize = 12.sp)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedButton(
                onClick = onOpenRentalPortal,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Sewa Subdomain Permanen (Rp 5rb/bln)",
                    fontWeight = FontWeight.SemiBold
                )
            }

            val permanentUrl = uiState.permanentTunnelUrl
            if (permanentUrl != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "SUBDOMAIN PERMANEN AKTIF",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            letterSpacing = 0.6.sp
                        )
                        Text(
                            text = permanentUrl,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp
                            ),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Button(
                            onClick = { onCopyQuickUrl(permanentUrl) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Copy URL Subdomain", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Pengingat Koneksi Nokia",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Masukkan alamat subdomain permanen kamu (beserta PIN akses) pada pengaturan server di aplikasi WhatsApp Nokia. Alamat tidak berubah meski server di-restart.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (uiState.isServerRunning) {
                Button(
                    onClick = onApplyTunnelMode,
                    enabled = tokenInput.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (uiState.isTunnelRunning && uiState.tunnelMode == TunnelMode.PERMANENT) {
                            "Terapkan Ulang Token & Restart Tunnel"
                        } else {
                            "Aktifkan Mode 2 (Subdomain Permanen)"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (uiState.tunnelRestartCount > 0 && uiState.isTunnelRunning) {
            Text(
                text = "Auto-restart watcher aktif • pemulihan jaringan: ${uiState.tunnelRestartCount}x",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TunnelModeOptionTile(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = selected,
                onClick = onClick
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ConsoleLogCard(
    logs: List<String>,
    onClearLogs: () -> Unit,
    onCopyLogs: () -> Unit
) {
    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()

    LaunchedEffect(logs.size, logs.lastOrNull()) {
        verticalScroll.animateScrollTo(verticalScroll.maxValue)
    }

    DashboardCard(
        title = "4. Log Konsol Ringkas (${logs.size}/${ServerStateRepository.MAX_LOG_LINES})",
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(
                    onClick = onCopyLogs,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("Salin", fontSize = 12.sp)
                }
                TextButton(
                    onClick = onClearLogs,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("Bersihkan", fontSize = 12.sp)
                }
            }
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(ConsoleBackground)
                .border(1.dp, Color(0xFF23303E), RoundedCornerShape(12.dp))
                .padding(10.dp)
        ) {
            if (logs.isEmpty()) {
                Text(
                    text = "Belum ada log. Tekan 'Start Server' untuk melihat output Node.js & Cloudflared.",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = ConsoleDimText
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(verticalScroll)
                        .horizontalScroll(horizontalScroll)
                ) {
                    logs.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            ),
                            color = when {
                                line.contains("[ERR]") -> Color(0xFFFCA5A5)
                                line.contains("[CF]") -> Color(0xFF93C5FD)
                                line.contains("[NET]") -> Color(0xFFC4B5FD)
                                line.contains("[MEDIA]") -> Color(0xFFFDE68A)
                                else -> ConsoleText
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardCard(
    title: String,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                if (trailing != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    trailing()
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.10f))
            content()
        }
    }
}

@Composable
private fun StatusBadge(label: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

private fun openBatteryOptimizationSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        runCatching {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }
}

private fun openExternalUrl(context: Context, url: String, onError: (String) -> Unit) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        onError("Tidak dapat membuka browser: ${e.message}")
    }
}
