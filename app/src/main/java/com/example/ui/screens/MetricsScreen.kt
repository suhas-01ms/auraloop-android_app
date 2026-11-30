package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BluetoothSearching
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ParameterDisplayRow
import com.example.model.ParameterGroup
import com.example.model.TelemetrySourceMode
import com.example.ui.components.BentoCard
import com.example.ui.components.RecessedPanel
import com.example.ui.components.StatusPill
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraLoopUiState

@Composable
fun MetricsScreen(
    state: AuraLoopUiState,
    onSaveApiKey: (String) -> Unit,
    onClearApiKey: () -> Unit,
    onSaveLanEndpoint: (String) -> Unit,
    onToggleLanSync: (Boolean) -> Unit,
    onSendManualLanPulse: () -> Unit,
    onSwitchSourceMode: (TelemetrySourceMode) -> Unit,
    onOpenWatchSheet: () -> Unit,
    onStartBleScan: () -> Unit,
    onStopBleScan: () -> Unit,
    onConnectBleDevice: (String, String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    val rows = state.snapshot.toLockedParameterRows(state.lastDeltas)
    val groupARows = rows.filter { it.id.group == ParameterGroup.LIVE_TELEMETRY }
    val groupBRows = rows.filter { it.id.group == ParameterGroup.SUBJECTIVE_AND_INTERVENTION }

    var apiKeyInput by rememberSaveable { mutableStateOf("") }
    var showApiKey by rememberSaveable { mutableStateOf(false) }
    var lanUrlInput by rememberSaveable(state.lanStatus.endpointUrl) {
        mutableStateOf(state.lanStatus.endpointUrl)
    }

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
        val allGranted = grants.values.all { it }
        if (allGranted) {
            onStartBleScan()
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Strict 14-Parameter Matrix — Group A (1–8)
            item {
                BentoCard(modifier = Modifier.testTag("matrix_group_a_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "14-PARAMETER LOCK · GROUP A (1–8)",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        StatusPill(
                            text = "STRICT 14",
                            containerColor = colors.inkPrimary,
                            contentColor = colors.onSolid
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Live Heart Rate & Signal Telemetry with Pre/Post loop deltas.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    groupARows.forEachIndexed { idx, row ->
                        ParameterMatrixRow(row = row)
                        if (idx < groupARows.lastIndex) {
                            HorizontalDivider(
                                color = colors.border,
                                thickness = 1.dp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            // Strict 14-Parameter Matrix — Group B (9–14)
            item {
                BentoCard(modifier = Modifier.testTag("matrix_group_b_card")) {
                    Text(
                        text = "14-PARAMETER LOCK · GROUP B (9–14)",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.inkPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Subjective State & Closed-Loop Intervention Dynamics.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    groupBRows.forEachIndexed { idx, row ->
                        ParameterMatrixRow(row = row)
                        if (idx < groupBRows.lastIndex) {
                            HorizontalDivider(
                                color = colors.border,
                                thickness = 1.dp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            // Encrypted OPENAI_API_KEY Settings Card
            item {
                BentoCard(modifier = Modifier.testTag("openai_settings_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = colors.inkPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "OPENAI RESPONSES API (GPT-6-LUNA)",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary
                            )
                        }
                        StatusPill(
                            text = if (state.apiKeyConfigured) "ACTIVE" else "FALLBACK",
                            containerColor = if (state.apiKeyConfigured) colors.clinicalSageSoft else colors.recessed,
                            contentColor = if (state.apiKeyConfigured) colors.clinicalSage else colors.inkSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Source: ${state.apiKeySourceLabel}. Local override is encrypted via Android Keystore AES-256-GCM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        placeholder = {
                            Text(
                                text = "Optional local OPENAI_API_KEY override...",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle API key visibility",
                                    tint = colors.inkSecondary
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.recessed,
                            unfocusedContainerColor = colors.recessed,
                            focusedBorderColor = colors.inkPrimary,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.inkPrimary,
                            unfocusedTextColor = colors.inkPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("openai_api_key_input")
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (apiKeyInput.isNotBlank()) {
                                    onSaveApiKey(apiKeyInput)
                                    apiKeyInput = ""
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.inkPrimary,
                                contentColor = colors.onSolid
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("save_api_key_button")
                        ) {
                            Text("Save Encrypted", style = MaterialTheme.typography.labelLarge)
                        }
                        OutlinedButton(
                            onClick = onClearApiKey,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.border),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("clear_api_key_button")
                        ) {
                            Text("Clear", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            // Wristband Hardware Bridge (BLE / mcube-sdk.aar vs Simulator)
            item {
                BentoCard(modifier = Modifier.testTag("ble_bridge_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.BluetoothSearching,
                                contentDescription = null,
                                tint = colors.inkPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "WRISTBAND SOURCE · BLE / SIM",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary
                            )
                        }
                        StatusPill(
                            text = if (state.bleState.mcubeSdkDetected) "MCUBE AAR OK" else "WATCH HRS 0x180D",
                            containerColor = colors.recessed,
                            contentColor = colors.inkSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Status: ${state.bleState.statusLabel}. Supports paired & broadcasting smartwatches (Garmin, Galaxy, Pixel, Polar, Amazfit, Mi Band, mCube).",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isSim = state.telemetrySourceMode != TelemetrySourceMode.BLE_WRISTBAND
                        Button(
                            onClick = { onSwitchSourceMode(TelemetrySourceMode.SIMULATOR) },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isSim) colors.inkPrimary else colors.recessed,
                                contentColor = if (isSim) colors.onSolid else colors.inkPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("source_simulator_button")
                        ) {
                            Text("Simulator", style = MaterialTheme.typography.labelLarge)
                        }
                        Button(
                            onClick = onOpenWatchSheet,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (!isSim) colors.clinicalSage else colors.recessed,
                                contentColor = if (!isSim) colors.onSolid else colors.inkPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("source_ble_scan_button")
                        ) {
                            Text(
                                text = if (state.bleState.isConnected) "Manage Watch" else "Connect Watch",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }

                    val allWatches = (state.bleState.pairedDevices + state.bleState.discoveredDevices)
                        .distinctBy { it.address }
                    if (allWatches.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        RecessedPanel(modifier = Modifier.fillMaxWidth(), contentPadding = 10.dp) {
                            allWatches.take(5).forEach { device ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onConnectBleDevice(device.address, device.name) }
                                        .padding(vertical = 8.dp, horizontal = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = device.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.inkPrimary
                                        )
                                        Text(
                                            text = "${device.address} · ${if (device.isPaired) "Paired" else "${device.rssi} dBm"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkSecondary
                                        )
                                    }
                                    StatusPill(
                                        text = if (state.bleState.isConnected && state.bleState.deviceAddress == device.address) "LIVE" else "CONNECT",
                                        containerColor = if (state.bleState.isConnected && state.bleState.deviceAddress == device.address) colors.clinicalSage else colors.inkPrimary,
                                        contentColor = colors.onSolid
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Laptop FastAPI LAN Sync Card
            item {
                BentoCard(modifier = Modifier.testTag("lan_bridge_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Lan,
                                contentDescription = null,
                                tint = colors.inkPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "FASTAPI LAN SYNC (/ingest)",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary
                            )
                        }
                        Switch(
                            checked = state.lanStatus.enabled,
                            onCheckedChange = onToggleLanSync,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.onSolid,
                                checkedTrackColor = colors.clinicalSage,
                                uncheckedThumbColor = colors.inkSecondary,
                                uncheckedTrackColor = colors.recessed
                            ),
                            modifier = Modifier.testTag("lan_sync_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = lanUrlInput,
                        onValueChange = { lanUrlInput = it },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.recessed,
                            unfocusedContainerColor = colors.recessed,
                            focusedBorderColor = colors.inkPrimary,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.inkPrimary,
                            unfocusedTextColor = colors.inkPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lan_endpoint_input")
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSaveLanEndpoint(lanUrlInput) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.inkPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("save_lan_url_button")
                        ) {
                            Text("Save Endpoint", style = MaterialTheme.typography.labelLarge)
                        }
                        Button(
                            onClick = onSendManualLanPulse,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.inkPrimary,
                                contentColor = colors.onSolid
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("test_lan_post_button")
                        ) {
                            Text("Test POST /ingest", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val lanSummary = buildString {
                        append("Packets sent: ${state.lanStatus.packetsSent}")
                        state.lanStatus.lastHttpCode?.let { append(" · Last HTTP $it") }
                        state.lanStatus.lastError?.let { append(" · $it") }
                    }
                    Text(
                        text = lanSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.lanStatus.lastError != null) colors.signalRed else colors.inkSecondary
                    )
                }
            }

            // Light-Themed Raw JSON Packet Inspector
            item {
                BentoCard(modifier = Modifier.testTag("raw_json_inspector_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "RAW JSON PACKET INSPECTOR",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        StatusPill(
                            text = "14-PARAM SCHEMA",
                            containerColor = colors.recessed,
                            contentColor = colors.inkSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    RecessedPanel(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = 12.dp
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = state.lanStatus.lastJsonPayload,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = colors.inkPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ParameterMatrixRow(row: ParameterDisplayRow) {
    val colors = AuraTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = String.format("%02d · %s", row.id.index, row.id.label),
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary
            )
            row.formattedShift?.let { shift ->
                Text(
                    text = "Pre -> Post: $shift",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.clinicalSage
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = row.formattedValue,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = colors.inkPrimary
        )
    }
}
