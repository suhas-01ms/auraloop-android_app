package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.BluetoothSearching
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import com.example.data.BleDeviceSummary
import com.example.model.TelemetrySourceMode
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraLoopUiState

/**
 * Triple-Path Real Smartwatch Heart Rate Connection Sheet:
 * 1. Android Health Connect Sync (works with Galaxy Watch, Pixel Watch, Fitbit, Noise, boAt,
 *    Fire-Boltt, Mi Band, Amazfit, OnePlus, Garmin via Samsung Health / Fitbit / Zepp / NoiseFit / Google Fit)
 * 2. Direct Bluetooth LE GATT Heart Rate Service (UUID 0x180D / 0x2A37 + 0x2A39 + GATT cache refresh +
 *    TRANSPORT_AUTO fallback + all bonded & nearby BLE devices)
 * 3. Built-in Optical Hardware HR Sensor (Sensor.TYPE_HEART_RATE on Wear OS / supported devices)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartwatchConnectSheet(
    state: AuraLoopUiState,
    healthConnectPermissions: Set<String>,
    onDismiss: () -> Unit,
    onRefreshPaired: () -> Unit,
    onRefreshHealthConnect: () -> Unit,
    onHealthConnectPermissionsResult: (Set<String>) -> Unit,
    onSyncHealthConnectNow: () -> Unit,
    onStartHardwareSensor: () -> Unit,
    onStartScan: (autoConnectHrs: Boolean) -> Unit,
    onStopScan: () -> Unit,
    onConnectDevice: (address: String, name: String?) -> Unit,
    onRetryServiceDiscovery: () -> Unit,
    onReconnectLastWatch: () -> Unit,
    onDisconnectToSimulator: () -> Unit
) {
    val colors = AuraTheme.colors
    val context = LocalContext.current
    val ble = state.bleState
    val hc = state.healthConnectStatus
    val hw = state.hardwareSensorStatus
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val blePermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
        )
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) {
            onStartScan(true)
        } else {
            onRefreshPaired()
        }
    }

    val healthConnectLauncher = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract()
    ) { granted ->
        onHealthConnectPermissionsResult(granted)
    }

    val bodySensorsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartHardwareSensor()
        }
    }

    LaunchedEffect(Unit) {
        onRefreshPaired()
        onRefreshHealthConnect()
        if (ble.hasBluetoothHardware && ble.bluetoothEnabled && !ble.needsBluetoothPermission && !ble.isConnected && !ble.isScanning) {
            onStartScan(false)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.canvas,
        contentColor = colors.inkPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Watch,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "SMARTWATCH HEART RATE",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.inkPrimary
                        )
                        Text(
                            text = ble.statusLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_watch_sheet_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close smartwatch sheet",
                        tint = colors.inkPrimary
                    )
                }
            }

            // PATH 1: Android Health Connect (Works with Galaxy Watch, Pixel Watch, Noise, boAt, Fire-Boltt, Mi Band, Amazfit, OnePlus, Garmin)
            BentoCard(
                borderColor = if (hc.isSyncing && hc.sampleCount > 0) colors.clinicalSage else colors.border
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            tint = if (hc.sampleCount > 0) colors.clinicalSage else colors.signalRed,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "HEALTH CONNECT WATCH SYNC",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "Galaxy Watch · Pixel · Noise · boAt · Mi · Amazfit · Garmin",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkSecondary
                            )
                        }
                    }
                    StatusPill(
                        text = when {
                            hc.sampleCount > 0 -> "${hc.lastBpm?.toInt() ?: 0} BPM"
                            hc.hasReadPermission -> "READY"
                            hc.providerUpdateRequired -> "INSTALL"
                            else -> "SYNC"
                        },
                        containerColor = if (hc.sampleCount > 0) colors.clinicalSage else colors.recessed,
                        contentColor = if (hc.sampleCount > 0) colors.onSolid else colors.inkPrimary
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = hc.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))

                Button(
                    onClick = {
                        when {
                            hc.providerUpdateRequired -> {
                                val playIntent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("market://details?id=com.google.android.apps.healthdata")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(playIntent) }
                            }
                            !hc.sdkAvailable -> onRefreshHealthConnect()
                            !hc.hasReadPermission -> healthConnectLauncher.launch(healthConnectPermissions)
                            else -> onSyncHealthConnectNow()
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (hc.hasReadPermission) colors.clinicalSage else colors.inkPrimary,
                        contentColor = colors.onSolid
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("health_connect_sync_button")
                ) {
                    Text(
                        text = when {
                            hc.providerUpdateRequired -> "Install Health Connect from Play Store"
                            !hc.sdkAvailable -> "Check Health Connect Availability"
                            !hc.hasReadPermission -> "Grant Health Connect Heart Rate Access"
                            else -> "Sync Real Watch HR Now"
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            // Optional PATH 3: Built-in Optical Hardware HR Sensor (only if device has Sensor.TYPE_HEART_RATE)
            if (hw.isSensorPresentOnDevice) {
                BentoCard(borderColor = if (hw.isListening) colors.clinicalSage else colors.border) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Sensors,
                                contentDescription = null,
                                tint = colors.inkPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "BUILT-IN OPTICAL HR SENSOR",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.inkPrimary
                                )
                                Text(
                                    text = hw.statusMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkSecondary
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            if (hw.hasPermission) {
                                onStartHardwareSensor()
                            } else {
                                bodySensorsLauncher.launch(Manifest.permission.BODY_SENSORS)
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.inkPrimary),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("start_hardware_hr_sensor_button")
                    ) {
                        Text(
                            text = if (hw.isListening) "Built-in Sensor Active" else "Use Built-in Device HR Sensor",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            // PATH 2: Direct Bluetooth LE Heart Rate Service (0x180D / 0x2A37)
            if (state.telemetrySourceMode == TelemetrySourceMode.BLE_WRISTBAND && ble.isConnected) {
                BentoCard(borderColor = colors.clinicalSage) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BluetoothConnected,
                                contentDescription = null,
                                tint = colors.clinicalSage,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = ble.deviceName ?: "Smartwatch",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.inkPrimary
                                )
                                Text(
                                    text = "${ble.deviceAddress.orEmpty()} · ${ble.livePacketCount} HR packets",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkSecondary
                                )
                            }
                        }
                        val contactLabel = when (ble.sensorContactDetected) {
                            true -> "ON WRIST"
                            false -> "OFF WRIST"
                            null -> if (ble.livePacketCount > 0) "LIVE HRS" else "LINKED"
                        }
                        StatusPill(
                            text = contactLabel,
                            containerColor = if (ble.sensorContactDetected == false) colors.signalRedSoft else colors.clinicalSage,
                            contentColor = if (ble.sensorContactDetected == false) colors.signalRed else colors.onSolid
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    RecessedPanel(modifier = Modifier.fillMaxWidth(), contentPadding = 10.dp) {
                        val hrsStatus = when {
                            ble.livePacketCount > 0 -> "0x180D HRS: LIVE (${ble.lastRealBpm?.toInt() ?: 0} BPM)"
                            ble.hrsSubscribed -> "0x180D HRS: Subscribed · Waiting for watch beat"
                            ble.hrsServiceFound -> "0x180D HRS: Found · Subscribing..."
                            else -> "0x180D HRS: Not exposed by watch (use Health Connect above or turn on Broadcast HR on watch)"
                        }
                        Text(
                            text = hrsStatus,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (ble.livePacketCount > 0) colors.clinicalSage else colors.inkPrimary
                        )
                        if (ble.discoveredServiceShortUuids.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "GATT Services: ${ble.discoveredServiceShortUuids.joinToString(", ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRetryServiceDiscovery,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.inkPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("sheet_rediscover_hr_button")
                        ) {
                            Text("Re-Scan HR", style = MaterialTheme.typography.labelLarge)
                        }
                        OutlinedButton(
                            onClick = onDisconnectToSimulator,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.signalRed),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.signalRed),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("disconnect_watch_button")
                        ) {
                            Text("Disconnect", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            // Runtime Bluetooth Permission Prompt if missing
            if (ble.hasBluetoothHardware && ble.needsBluetoothPermission) {
                BentoCard(borderColor = colors.signalRed) {
                    Text(
                        text = "BLUETOOTH PERMISSION REQUIRED",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.signalRed
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Allow Nearby Devices / Bluetooth access so AuraLoop can discover and connect directly to your smartwatch BLE Heart Rate sensor.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { blePermissionLauncher.launch(blePermissions) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.inkPrimary,
                            contentColor = colors.onSolid
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("grant_ble_permission_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Bluetooth,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Grant Bluetooth Permission", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // No Bluetooth hardware warning (e.g. Streaming Emulator)
            if (!ble.hasBluetoothHardware) {
                BentoCard(borderColor = colors.amberCaution) {
                    Text(
                        text = "NO BLUETOOTH HARDWARE ON THIS DEVICE",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.amberCaution
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "This device or emulator does not have a Bluetooth radio. Install the APK on your Android phone to connect a real smartwatch via BLE or Health Connect, or tap Simulator to test the closed-loop engine here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary
                    )
                }
            }

            // One-Tap Reconnect Last Smartwatch
            val lastAddr = state.lastSmartwatchAddress
            val lastName = state.lastSmartwatchName
            if (ble.hasBluetoothHardware && !lastAddr.isNullOrBlank() && (!ble.isConnected || ble.deviceAddress != lastAddr)) {
                BentoCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "LAST CONNECTED SMARTWATCH",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted
                            )
                            Text(
                                text = lastName ?: lastAddr,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                        }
                        Button(
                            onClick = {
                                if (ble.needsBluetoothPermission) {
                                    blePermissionLauncher.launch(blePermissions)
                                } else {
                                    onReconnectLastWatch()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.clinicalSage,
                                contentColor = colors.onSolid
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("reconnect_last_watch_button")
                        ) {
                            Text("Reconnect", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            // Direct BLE Scan Controls
            if (ble.hasBluetoothHardware) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (ble.needsBluetoothPermission) {
                                blePermissionLauncher.launch(blePermissions)
                            } else if (ble.isScanning) {
                                onStopScan()
                            } else {
                                onStartScan(true)
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (ble.isScanning) colors.signalRed else colors.inkPrimary,
                            contentColor = colors.onSolid
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("sheet_scan_watches_button")
                    ) {
                        if (ble.isScanning) {
                            CircularProgressIndicator(
                                color = colors.onSolid,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Stop Scanning", style = MaterialTheme.typography.labelLarge)
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.BluetoothSearching,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Auto-Detect BLE Watch", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            if (ble.needsBluetoothPermission) {
                                blePermissionLauncher.launch(blePermissions)
                            } else {
                                onRefreshPaired()
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.border),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                        modifier = Modifier
                            .heightIn(min = 50.dp)
                            .testTag("sheet_refresh_paired_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh paired watches",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Section 1: All Paired & Connected Bluetooth Devices
            if (ble.pairedDevices.isNotEmpty()) {
                BentoCard {
                    Text(
                        text = "PAIRED & CONNECTED DEVICES (${ble.pairedDevices.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.inkPrimary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ble.pairedDevices.forEach { device ->
                            WatchDeviceRow(
                                device = device,
                                isActive = ble.isConnected && ble.deviceAddress == device.address,
                                onConnect = { onConnectDevice(device.address, device.name) }
                            )
                        }
                    }
                }
            }

            // Section 2: Nearby Broadcasting BLE Devices (including unnamed bands)
            if (ble.hasBluetoothHardware) {
                BentoCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "NEARBY BLE BROADCASTS (${ble.discoveredDevices.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        StatusPill(
                            text = "HRS 0x180D",
                            containerColor = colors.recessed,
                            contentColor = colors.inkSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    if (ble.discoveredDevices.isEmpty()) {
                        RecessedPanel(modifier = Modifier.fillMaxWidth(), contentPadding = 12.dp) {
                            Text(
                                text = if (ble.isScanning) {
                                    "Listening for nearby smartwatches and Bluetooth Heart Rate monitors..."
                                } else {
                                    "Tap Auto-Detect BLE Watch above to discover watches broadcasting 0x180D Heart Rate, or use Health Connect Watch Sync at the top."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkSecondary
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ble.discoveredDevices.take(20).forEach { device ->
                                WatchDeviceRow(
                                    device = device,
                                    isActive = ble.isConnected && ble.deviceAddress == device.address,
                                    onConnect = { onConnectDevice(device.address, device.name) }
                                )
                            }
                        }
                    }
                }
            }

            // Concise Smartwatch Compatibility Hint
            RecessedPanel(modifier = Modifier.fillMaxWidth(), contentPadding = 12.dp) {
                Text(
                    text = "WHICH MODE TO USE FOR YOUR WATCH",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "1. Direct BLE (1Hz live): Works instantly with Polar, Wahoo, Garmin, Suunto, Coros, Whoop, and watches with 'Broadcast Heart Rate' enabled.\n2. Health Connect Sync: Works with Samsung Galaxy Watch, Pixel Watch, Fitbit, Noise, boAt, Fire-Boltt, Mi Band, Amazfit, and OnePlus Watch via their companion app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary
                )
            }
        }
    }
}

@Composable
private fun WatchDeviceRow(
    device: BleDeviceSummary,
    isActive: Boolean,
    onConnect: () -> Unit
) {
    val colors = AuraTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isActive) colors.clinicalSageSoft else colors.recessed)
            .border(
                width = 1.dp,
                color = if (isActive) colors.clinicalSage else colors.border,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onConnect)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.inkPrimary
                )
                if (device.hasHeartRateService) {
                    Spacer(modifier = Modifier.width(6.dp))
                    StatusPill(
                        text = "HRS",
                        containerColor = colors.clinicalSageSoft,
                        contentColor = colors.clinicalSage
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            val meta = buildString {
                append(device.address)
                if (device.isAlreadyConnectedToPhone) {
                    append(" · Linked to phone")
                } else if (device.isPaired) {
                    append(" · Paired")
                } else {
                    append(" · ${device.rssi} dBm")
                }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        StatusPill(
            text = if (isActive) "LIVE" else "CONNECT",
            containerColor = if (isActive) colors.clinicalSage else colors.inkPrimary,
            contentColor = colors.onSolid
        )
    }
}
