package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.SessionPhase
import com.example.model.SimulatorScenario
import com.example.model.TelemetrySourceMode
import com.example.ui.components.BentoCard
import com.example.ui.components.CountdownSessionRing
import com.example.ui.components.LiveHrWaveformCanvas
import com.example.ui.components.PulsingLiveDot
import com.example.ui.components.RecessedPanel
import com.example.ui.components.StatusPill
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraLoopUiState
import java.util.Locale
import kotlin.math.abs

@Composable
fun LiveScreen(
    state: AuraLoopUiState,
    onCycleTelemetryMode: () -> Unit,
    onOpenWatchSheet: () -> Unit,
    onUseSimulator: () -> Unit,
    onRetryServiceDiscovery: () -> Unit,
    onSelectSimulatorScenario: (SimulatorScenario) -> Unit,
    onInjectSpike: () -> Unit,
    onCalibrateBaseline: () -> Unit,
    onStartSession: () -> Unit,
    onCompleteAndUpdateBeliefs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    val snap = state.snapshot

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
            // Top Status Strip: Pulsing 6dp Signal Red Dot (LIVE) + Protocol Pill + Signal Quality Badge
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val isRealSensorLive = state.hasLiveTelemetrySamples ||
                            state.wristbandState.isConnected ||
                            state.healthConnectStatus.sampleCount > 0L ||
                            state.hardwareSensorStatus.isListening
                        PulsingLiveDot(isLive = isRealSensorLive)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "LIVE",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        val protocolText = buildString {
                            append(state.telemetrySourceMode.badgeLabel)
                            if (state.lanStatus.enabled) append(" · LAN")
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(colors.inkPrimary)
                                .clickable(onClick = onCycleTelemetryMode)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                .testTag("live_protocol_pill")
                        ) {
                            Text(
                                text = protocolText,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSolid
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val watchConnected = state.telemetrySourceMode == TelemetrySourceMode.BLE_WRISTBAND &&
                            (state.bleState.isConnected ||
                                state.healthConnectStatus.sampleCount > 0L ||
                                state.hardwareSensorStatus.isListening)
                        val pillLabel = when {
                            state.bleState.isConnected -> (state.bleState.deviceName ?: "WATCH").take(11)
                            state.healthConnectStatus.sampleCount > 0L ->
                                (state.healthConnectStatus.sourceAppLabel ?: "HEALTH").take(11)
                            state.hardwareSensorStatus.isListening -> "SENSOR"
                            else -> "WATCH"
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (watchConnected) colors.clinicalSage else colors.card)
                                .clickable(onClick = onOpenWatchSheet)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                .testTag("connect_watch_pill"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Watch,
                                contentDescription = "Connect smartwatch",
                                tint = if (watchConnected) colors.onSolid else colors.inkPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = pillLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (watchConnected) colors.onSolid else colors.inkPrimary,
                                maxLines = 1
                            )
                        }

                        val qualColor = when {
                            snap.signalQualityConfidencePercent >= 85.0 -> colors.clinicalSage
                            snap.signalQualityConfidencePercent >= 65.0 -> colors.amberCaution
                            else -> colors.signalRed
                        }
                        val qualBg = when {
                            snap.signalQualityConfidencePercent >= 85.0 -> colors.clinicalSageSoft
                            snap.signalQualityConfidencePercent >= 65.0 -> colors.amberCautionSoft
                            else -> colors.signalRedSoft
                        }
                        StatusPill(
                            text = String.format(Locale.US, "SIG %.0f%%", snap.signalQualityConfidencePercent),
                            containerColor = qualBg,
                            contentColor = qualColor,
                            modifier = Modifier.testTag("signal_quality_badge")
                        )
                    }
                }
            }

            // Hero Card: Current Heart Rate (BPM) + Baseline Heart Rate + Signed HR Deviation
            item {
                BentoCard(modifier = Modifier.testTag("hero_hr_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CURRENT HEART RATE",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkSecondary
                        )
                        val phaseBg = when (state.sessionPhase) {
                            SessionPhase.CONVERGED -> colors.clinicalSage
                            SessionPhase.INTERVENTION_ACTIVE -> colors.signalRed
                            else -> colors.recessed
                        }
                        val phaseInk = when (state.sessionPhase) {
                            SessionPhase.CONVERGED, SessionPhase.INTERVENTION_ACTIVE -> colors.onSolid
                            else -> colors.inkPrimary
                        }
                        StatusPill(
                            text = state.sessionPhase.displayLabel.uppercase(Locale.US),
                            containerColor = phaseBg,
                            contentColor = phaseInk
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val isWatchMode = state.telemetrySourceMode == TelemetrySourceMode.BLE_WRISTBAND
                    val awaitingWatchData = isWatchMode && !state.hasLiveTelemetrySamples

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = if (awaitingWatchData) {
                                    "--.-"
                                } else {
                                    String.format(Locale.US, "%.1f", snap.currentHeartRateBpm)
                                },
                                style = MaterialTheme.typography.displayLarge,
                                color = if (awaitingWatchData) colors.inkMuted else colors.inkPrimary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "BPM",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                        }

                        // Signed HR Deviation + Z-deviation badge
                        val devElevated = !awaitingWatchData && snap.hrDeviationBpm >= 8.0
                        val devOptimal = !awaitingWatchData && abs(snap.hrDeviationBpm) < 4.5
                        val devBg = when {
                            awaitingWatchData -> colors.recessed
                            devElevated -> colors.signalRedSoft
                            devOptimal -> colors.clinicalSageSoft
                            else -> colors.recessed
                        }
                        val devColor = when {
                            awaitingWatchData -> colors.inkSecondary
                            devElevated -> colors.signalRed
                            devOptimal -> colors.clinicalSage
                            else -> colors.inkPrimary
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            StatusPill(
                                text = if (awaitingWatchData) {
                                    "AWAITING WATCH"
                                } else {
                                    String.format(Locale.US, "%+.1f BPM", snap.hrDeviationBpm)
                                },
                                containerColor = devBg,
                                contentColor = devColor
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (awaitingWatchData) {
                                    "Real HR sensor standby"
                                } else {
                                    String.format(
                                        Locale.US,
                                        "Base %.1f · Z %+.1f",
                                        snap.baselineHeartRateBpm,
                                        snap.hrDeviationZScore
                                    )
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkSecondary
                            )
                        }
                    }

                    // Simulator scenario selector pills (visible when running built-in simulator)
                    if (state.telemetrySourceMode != TelemetrySourceMode.BLE_WRISTBAND) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SimulatorScenario.entries.forEach { scenario ->
                                val selected = state.simulatorScenario == scenario
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) colors.inkPrimary else colors.recessed)
                                        .clickable { onSelectSimulatorScenario(scenario) }
                                        .padding(horizontal = 6.dp, vertical = 8.dp)
                                        .testTag("sim_scenario_${scenario.name.lowercase(Locale.US)}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = when (scenario) {
                                            SimulatorScenario.REST_STATE -> "Rest"
                                            SimulatorScenario.ACUTE_STRESS -> "Stress"
                                            SimulatorScenario.ACTIVE_RECOVERY -> "Recovery"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) colors.onSolid else colors.inkPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.signalRedSoft)
                                    .clickable(onClick = onInjectSpike)
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("inject_spike_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Bolt,
                                    contentDescription = "Test spike artifact filter",
                                    tint = colors.signalRed,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.height(14.dp))
                        val ble = state.bleState
                        val hc = state.healthConnectStatus
                        val hw = state.hardwareSensorStatus
                        val totalRealPackets = ble.livePacketCount + hc.sampleCount + hw.sampleCount
                        val activeSourceTitle = when {
                            ble.isConnected && ble.livePacketCount > 0L -> ble.deviceName ?: "BLE Watch"
                            hc.sampleCount > 0L -> "Health Connect (${hc.sourceAppLabel ?: "Watch"})"
                            hw.sampleCount > 0L -> "Built-in Optical HR Sensor"
                            ble.isConnected -> ble.deviceName ?: "Connected Watch"
                            else -> "Smartwatch Sensor Mode"
                        }
                        val activeStatusLine = when {
                            ble.isConnected && ble.livePacketCount > 0L ->
                                "${ble.statusLabel} · ${ble.livePacketCount} BLE pkts"
                            hc.sampleCount > 0L ->
                                "${hc.statusMessage} · ${hc.sampleCount} samples"
                            hw.isListening -> hw.statusMessage
                            else -> ble.statusLabel
                        }
                        val badgeLabel = when {
                            totalRealPackets > 0L -> "REAL HR"
                            ble.isConnected && ble.hrsSubscribed -> "SUBSCRIBED"
                            ble.isConnected -> "NO 0x180D"
                            hc.isSyncing -> "HC SYNC"
                            else -> "UNLINKED"
                        }

                        RecessedPanel(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("live_watch_status_bar"),
                            contentPadding = 12.dp
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeSourceTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.inkPrimary
                                    )
                                    Text(
                                        text = activeStatusLine,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkSecondary
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                StatusPill(
                                    text = badgeLabel,
                                    containerColor = if (totalRealPackets > 0L) colors.clinicalSage else colors.inkPrimary,
                                    contentColor = colors.onSolid
                                )
                            }

                            if (ble.isConnected && ble.discoveredServiceShortUuids.isNotEmpty() && ble.livePacketCount == 0L) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Services: ${ble.discoveredServiceShortUuids.take(8).joinToString(", ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkMuted
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onOpenWatchSheet,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.inkPrimary,
                                        contentColor = colors.onSolid
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 44.dp)
                                        .testTag("hero_connect_watch_button")
                                ) {
                                    Text(
                                        text = if (totalRealPackets > 0L || ble.isConnected) "Watch / Health" else "Connect Watch",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                }
                                if (ble.isConnected && ble.livePacketCount == 0L) {
                                    OutlinedButton(
                                        onClick = onRetryServiceDiscovery,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, colors.inkPrimary),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                                        modifier = Modifier
                                            .heightIn(min = 44.dp)
                                            .testTag("retry_hr_service_button")
                                    ) {
                                        Text("Re-Scan HR", style = MaterialTheme.typography.labelMedium)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = onUseSimulator,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, colors.border),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                                        modifier = Modifier
                                            .heightIn(min = 44.dp)
                                            .testTag("hero_use_simulator_button")
                                    ) {
                                        Text("Simulator", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Active Calibration or 60s Session Guidance Card (with Countdown Ring)
            item {
                AnimatedVisibility(
                    visible = state.sessionPhase == SessionPhase.CALIBRATING_BASELINE ||
                        state.sessionPhase == SessionPhase.INTERVENTION_ACTIVE ||
                        state.sessionPhase == SessionPhase.AWAITING_POST_CHECKIN
                ) {
                    BentoCard(
                        borderColor = if (state.sessionPhase == SessionPhase.INTERVENTION_ACTIVE) {
                            colors.clinicalSage
                        } else {
                            colors.inkPrimary
                        }
                    ) {
                        if (state.sessionPhase == SessionPhase.CALIBRATING_BASELINE) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "RESTING BASELINE CALIBRATION",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.inkPrimary
                                )
                                Text(
                                    text = "${state.calibrationSecondsRemaining}s",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.clinicalSage
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { state.calibrationProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(50)),
                                color = colors.clinicalSage,
                                trackColor = colors.recessed
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Sit quietly while AuraLoop computes your trimmed resting Baseline Heart Rate and dispersion-based Baseline Quality.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkSecondary
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CountdownSessionRing(
                                    remainingSeconds = state.interventionRemainingSec,
                                    totalSeconds = state.interventionDurationSec
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.activeInterventionArm.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.inkPrimary
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = state.activeInterventionArm.cadenceSummary,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.clinicalSage
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    val stepIndex = ((state.interventionDurationSec - state.interventionRemainingSec) / 15)
                                        .coerceIn(0, state.activeInterventionArm.protocolSteps.lastIndex)
                                    Text(
                                        text = state.activeInterventionArm.protocolSteps[stepIndex],
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.inkSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Custom Canvas Live Scrolling HR Waveform Card
            item {
                BentoCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "LIVE HR WAVEFORM",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        Text(
                            text = state.wristbandState.statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    LiveHrWaveformCanvas(
                        waveform = state.waveform,
                        baselineHrBpm = snap.baselineHeartRateBpm
                    )
                }
            }

            // Compact 2x3 Micro-Grid (Parameters 4, 5, 6, 8, 11, 13)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MicroMetricTile(
                            label = "HR TREND / SLOPE",
                            value = String.format(Locale.US, "%+.1f", snap.hrTrendSlopeBpmPerMin),
                            unit = "BPM/min",
                            accent = if (snap.hrTrendSlopeBpmPerMin > 3.0) colors.signalRed else colors.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        MicroMetricTile(
                            label = "HR STABILITY",
                            value = String.format(Locale.US, "%.1f", snap.hrStabilityPercent),
                            unit = "% MAD",
                            accent = if (snap.hrStabilityPercent >= 90.0) colors.clinicalSage else colors.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        MicroMetricTile(
                            label = "HR RECOVERY",
                            value = String.format(Locale.US, "%+.1f", snap.hrRecoveryTrendBpmPerMin),
                            unit = "BPM/min",
                            accent = if (snap.hrRecoveryTrendBpmPerMin >= 2.0) colors.clinicalSage else colors.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MicroMetricTile(
                            label = "BASELINE QUALITY",
                            value = String.format(Locale.US, "%.0f", snap.baselineQualityPercent),
                            unit = "%",
                            accent = if (snap.baselineQualityPercent >= 75.0) colors.clinicalSage else colors.amberCaution,
                            modifier = Modifier.weight(1f)
                        )
                        MicroMetricTile(
                            label = "ADHERENCE",
                            value = String.format(Locale.US, "%.0f", snap.interventionAdherencePercent),
                            unit = "% 60s",
                            accent = colors.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        MicroMetricTile(
                            label = "RESP. LATENCY",
                            value = snap.responseLatencySec?.let { String.format(Locale.US, "%.1f", it) } ?: "--",
                            unit = if (snap.responseLatencySec != null) "sec" else "pending",
                            accent = if (snap.responseLatencySec != null) colors.clinicalSage else colors.inkMuted,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Session Action Controls: Calibrate Baseline | Start 60s Session | Complete & Update Beliefs
            item {
                BentoCard {
                    Text(
                        text = "CLOSED-LOOP SESSION CONTROLS",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.inkPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Recommended arm (${state.beliefState.banditMode.displayName}): ${state.activeInterventionArm.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onCalibrateBaseline,
                            enabled = state.sessionPhase != SessionPhase.CALIBRATING_BASELINE && !state.isGuidedDemoRunning,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, colors.inkPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("calibrate_baseline_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_calibrate_baseline),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = onStartSession,
                            enabled = state.sessionPhase != SessionPhase.INTERVENTION_ACTIVE && !state.isGuidedDemoRunning,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.inkPrimary,
                                contentColor = colors.onSolid
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("start_session_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_start_session),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val canComplete = state.sessionPhase == SessionPhase.INTERVENTION_ACTIVE ||
                        state.sessionPhase == SessionPhase.AWAITING_POST_CHECKIN
                    Button(
                        onClick = onCompleteAndUpdateBeliefs,
                        enabled = canComplete && !state.isGuidedDemoRunning,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.signalRed,
                            contentColor = colors.onSolid,
                            disabledContainerColor = colors.recessed,
                            disabledContentColor = colors.inkMuted
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("complete_update_beliefs_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_complete_update),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MicroMetricTile(
    label: String,
    value: String,
    unit: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    val colors = AuraTheme.colors
    RecessedPanel(
        modifier = modifier,
        contentPadding = 10.dp
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkSecondary,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1
        )
        Text(
            text = unit,
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkMuted,
            maxLines = 1
        )
    }
}
