package com.example

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.TelemetrySourceMode
import com.example.ui.components.SmartwatchConnectSheet
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.EngineScreen
import com.example.ui.screens.LiveScreen
import com.example.ui.screens.MetricsScreen
import com.example.ui.theme.AuraLoopTheme
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraLoopViewModel

private enum class AuraTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    LIVE("live", "Live", Icons.Rounded.MonitorHeart, Icons.Outlined.MonitorHeart),
    ENGINE("engine", "Engine", Icons.Rounded.Hub, Icons.Outlined.Hub),
    CHAT("chat", "Chat", Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline),
    METRICS("metrics", "Metrics", Icons.Rounded.Tune, Icons.Outlined.Tune)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                scrim = AndroidColor.TRANSPARENT,
                darkScrim = AndroidColor.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                scrim = AndroidColor.TRANSPARENT,
                darkScrim = AndroidColor.TRANSPARENT
            )
        )
        setContent {
            AuraLoopTheme {
                AuraLoopRootApp()
            }
        }
    }
}

@Composable
private fun AuraLoopRootApp(
    viewModel: AuraLoopViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = AuraTheme.colors
    var currentTab by rememberSaveable { mutableStateOf(AuraTab.LIVE) }
    var showWatchSheet by rememberSaveable { mutableStateOf(false) }

    // Support system Back navigation returning to Live tab from secondary tabs
    BackHandler(enabled = currentTab != AuraTab.LIVE) {
        currentTab = AuraTab.LIVE
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
        containerColor = colors.canvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Subtle Dismissible Status Banner
                AnimatedVisibility(
                    visible = state.statusBanner != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    state.statusBanner?.let { banner ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 680.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.inkPrimary)
                                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = banner,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSolid,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = viewModel::dismissBanner,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Dismiss status banner",
                                        tint = colors.onSolid,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Active Tab Screen
                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        AuraTab.LIVE -> LiveScreen(
                            state = state,
                            onCycleTelemetryMode = {
                                val next = when (state.telemetrySourceMode) {
                                    TelemetrySourceMode.SIMULATOR -> TelemetrySourceMode.LAN_BRIDGE
                                    TelemetrySourceMode.LAN_BRIDGE -> TelemetrySourceMode.BLE_WRISTBAND
                                    TelemetrySourceMode.BLE_WRISTBAND -> TelemetrySourceMode.SIMULATOR
                                }
                                if (next == TelemetrySourceMode.BLE_WRISTBAND) {
                                    showWatchSheet = true
                                } else {
                                    viewModel.switchTelemetrySourceMode(next)
                                }
                            },
                            onOpenWatchSheet = { showWatchSheet = true },
                            onUseSimulator = viewModel::disconnectSmartwatchToSimulator,
                            onRetryServiceDiscovery = viewModel::retryWatchServiceDiscovery,
                            onSelectSimulatorScenario = viewModel::setSimulatorScenario,
                            onInjectSpike = viewModel::injectSimulatorSpike,
                            onCalibrateBaseline = { viewModel.calibrateBaseline(10) },
                            onStartSession = { viewModel.startInterventionSession() },
                            onCompleteAndUpdateBeliefs = viewModel::completeSessionAndUpdateBeliefs
                        )

                        AuraTab.ENGINE -> EngineScreen(
                            state = state,
                            onSetBanditMode = viewModel::setBanditMode,
                            onSelectArm = viewModel::selectInterventionArm,
                            onClearExcludedArms = viewModel::clearExcludedArms,
                            onExportCsv = {
                                val uri = viewModel.exportConvergenceLogCsvUri()
                                if (uri != null) {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/csv"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_SUBJECT, "AuraLoop convergence_log.csv")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(shareIntent, "Export convergence_log.csv")
                                    )
                                }
                            },
                            onResetExperiment = viewModel::resetExperiment
                        )

                        AuraTab.CHAT -> ChatScreen(
                            state = state,
                            onUpdateSliders = viewModel::updateSubjectiveSliders,
                            onApplyIntakePriors = { viewModel.submitIntakeCheckIn() },
                            onSendMessage = viewModel::sendUserChatMessage,
                            onAcceptProtocol = { msgId, arm ->
                                viewModel.acceptPrescribedProtocol(msgId, arm)
                                currentTab = AuraTab.LIVE
                            },
                            onPushbackProtocol = { msgId, arm ->
                                viewModel.pushbackPrescribedProtocol(msgId, arm)
                            },
                            onRunTwoLoopDemo = viewModel::runTwoLoopGuidedDemo
                        )

                        AuraTab.METRICS -> MetricsScreen(
                            state = state,
                            onSaveApiKey = viewModel::saveEncryptedApiKey,
                            onClearApiKey = viewModel::clearLocalApiKey,
                            onSaveLanEndpoint = viewModel::updateLanEndpoint,
                            onToggleLanSync = viewModel::setLanSyncEnabled,
                            onSendManualLanPulse = viewModel::sendManualLanPulse,
                            onSwitchSourceMode = viewModel::switchTelemetrySourceMode,
                            onOpenWatchSheet = { showWatchSheet = true },
                            onStartBleScan = { viewModel.startBleScan(false) },
                            onStopBleScan = viewModel::stopBleScan,
                            onConnectBleDevice = viewModel::connectBleDevice
                        )
                    }
                }
            }

            // Floating Nothing-Inspired 4-Tab Bottom Pill Bar with Navigation Bar Insets
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 520.dp),
                    shape = RoundedCornerShape(30.dp),
                    color = colors.card,
                    shadowElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier
                            .border(1.dp, colors.border, RoundedCornerShape(30.dp))
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AuraTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(if (selected) colors.inkPrimary else colors.card)
                                    .clickable { currentTab = tab }
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                                    .testTag("nav_tab_${tab.route}"),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label,
                                    tint = if (selected) colors.onSolid else colors.inkSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) colors.onSolid else colors.inkSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (showWatchSheet) {
                SmartwatchConnectSheet(
                    state = state,
                    healthConnectPermissions = viewModel.healthConnectRequiredPermissions,
                    onDismiss = { showWatchSheet = false },
                    onRefreshPaired = viewModel::refreshPairedSmartwatches,
                    onRefreshHealthConnect = viewModel::refreshHealthConnectStatus,
                    onHealthConnectPermissionsResult = viewModel::onHealthConnectPermissionsResult,
                    onSyncHealthConnectNow = {
                        viewModel.syncHealthConnectNow()
                        showWatchSheet = false
                    },
                    onStartHardwareSensor = {
                        viewModel.startHardwareHrSensor()
                        showWatchSheet = false
                    },
                    onStartScan = viewModel::startBleScan,
                    onStopScan = viewModel::stopBleScan,
                    onConnectDevice = { address, name ->
                        viewModel.connectBleDevice(address, name)
                        showWatchSheet = false
                    },
                    onRetryServiceDiscovery = viewModel::retryWatchServiceDiscovery,
                    onReconnectLastWatch = {
                        viewModel.reconnectLastSmartwatch()
                        showWatchSheet = false
                    },
                    onDisconnectToSimulator = {
                        viewModel.disconnectSmartwatchToSimulator()
                        showWatchSheet = false
                    }
                )
            }
        }
    }
}
