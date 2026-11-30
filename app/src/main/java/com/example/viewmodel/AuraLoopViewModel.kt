package com.example.viewmodel

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.BleMcubeWristbandDataSource
import com.example.data.HardwareHeartRateSensorSource
import com.example.data.HardwareSensorStatus
import com.example.data.HealthConnectHeartRateSource
import com.example.data.HealthConnectStatus
import com.example.data.LanSyncStatus
import com.example.data.LanTelemetryClient
import com.example.data.RealisticPhysiologicalSimulator
import com.example.data.SecureSettingsStore
import com.example.data.WristbandConnectionState
import com.example.engine.BayesBanditEngine
import com.example.engine.SignalExtractor
import com.example.llm.AuraLoopAgent
import com.example.model.BanditMode
import com.example.model.BeliefState
import com.example.model.ChatMessage
import com.example.model.ChatRole
import com.example.model.FourteenParameterSnapshot
import com.example.model.Hypothesis
import com.example.model.InterventionArm
import com.example.model.LanIngestPayload
import com.example.model.ParameterDeltaSnapshot
import com.example.model.PrescriptionDecision
import com.example.model.RawHeartRatePacket
import com.example.model.SessionPhase
import com.example.model.SimulatorScenario
import com.example.model.TelemetrySourceMode
import com.example.model.WaveformPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

data class AuraLoopUiState(
    val snapshot: FourteenParameterSnapshot = FourteenParameterSnapshot(),
    val lastDeltas: ParameterDeltaSnapshot? = null,
    val waveform: List<WaveformPoint> = emptyList(),
    val beliefState: BeliefState,
    val sessionPhase: SessionPhase = SessionPhase.IDLE,
    val calibrationProgress: Float = 0f,
    val calibrationSecondsRemaining: Int = 0,
    val interventionRemainingSec: Int = 60,
    val interventionDurationSec: Int = 60,
    val activeInterventionArm: InterventionArm = InterventionArm.PACED_BREATHING_478,
    val telemetrySourceMode: TelemetrySourceMode = TelemetrySourceMode.BLE_WRISTBAND,
    val hasLiveTelemetrySamples: Boolean = false,
    val simulatorScenario: SimulatorScenario = SimulatorScenario.ACUTE_STRESS,
    val wristbandState: WristbandConnectionState = WristbandConnectionState(),
    val bleState: WristbandConnectionState = WristbandConnectionState(),
    val healthConnectStatus: HealthConnectStatus = HealthConnectStatus(),
    val hardwareSensorStatus: HardwareSensorStatus = HardwareSensorStatus(),
    val activeRealSourceLabel: String? = null,
    val lastSmartwatchAddress: String? = null,
    val lastSmartwatchName: String? = null,
    val lanStatus: LanSyncStatus = LanSyncStatus(),
    val chatMessages: List<ChatMessage> = emptyList(),
    val isAgentThinking: Boolean = false,
    val agentMemoryTurns: Int = 0,
    val lastOpenAiResponseId: String? = null,
    val stressSlider: Int = 7,
    val relaxationSlider: Int = 3,
    val effectivenessSlider: Int = 8,
    val apiKeyConfigured: Boolean = false,
    val apiKeySourceLabel: String = "Offline Clinical Fallback",
    val isGuidedDemoRunning: Boolean = false,
    val guidedDemoStatus: String? = null,
    val statusBanner: String? = null
)

/**
 * Principal MVVM Coordinator bridging:
 * - SignalExtractor (14 locked parameters, O(1) ring buffer)
 * - BayesBanditEngine (log-space Gaussian posteriors, Shannon entropy, Thompson Sampling & UCB1)
 * - AuraLoopAgent (OpenAI Responses API gpt-6-luna + deterministic clinical fallback)
 * - WristbandDataSource (Simulator + BLE/mcube-sdk.aar adapter)
 * - LanTelemetryClient (optional FastAPI POST /ingest bridge) + SecureSettingsStore
 */
class AuraLoopViewModel(application: Application) : AndroidViewModel(application) {

    private val signalExtractor = SignalExtractor()
    private val bayesBanditEngine = BayesBanditEngine()
    private val agent = AuraLoopAgent()
    private val simulator = RealisticPhysiologicalSimulator()
    private val bleSource = BleMcubeWristbandDataSource(application.applicationContext)
    private val healthConnectSource = HealthConnectHeartRateSource(application.applicationContext)
    private val hardwareHrSource = HardwareHeartRateSensorSource(application.applicationContext)
    private val lanClient = LanTelemetryClient()
    private val settingsStore = SecureSettingsStore(application.applicationContext)

    val healthConnectRequiredPermissions: Set<String>
        get() = healthConnectSource.requiredPermissions

    private var localDecryptedApiKey: String? = null
    private var telemetryCollectorJob: Job? = null
    private var connectionCollectorJob: Job? = null
    private var calibrationJob: Job? = null
    private var sessionTimerJob: Job? = null
    private var guidedDemoJob: Job? = null
    private var lanPacketCounter: Long = 0L

    private val _uiState = MutableStateFlow(
        AuraLoopUiState(
            snapshot = signalExtractor.currentSnapshot(),
            beliefState = bayesBanditEngine.currentBeliefState(),
            activeInterventionArm = bayesBanditEngine.currentBeliefState().recommendedArm
        )
    )
    val uiState: StateFlow<AuraLoopUiState> = _uiState.asStateFlow()

    init {
        bleSource.attachScope(viewModelScope)
        bleSource.onWatchConnectedCallback = { address, name ->
            viewModelScope.launch {
                settingsStore.saveLastSmartwatch(address, name)
                _uiState.update {
                    it.copy(
                        lastSmartwatchAddress = address,
                        lastSmartwatchName = name,
                        statusBanner = "Smartwatch connected: $name (streaming live HR)"
                    )
                }
            }
        }

        // Always observe BLE/smartwatch, Health Connect, and built-in hardware HR sensor states
        viewModelScope.launch {
            bleSource.connectionState.collect { bleConn ->
                _uiState.update { it.copy(bleState = bleConn) }
            }
        }
        viewModelScope.launch {
            healthConnectSource.status.collect { hc ->
                _uiState.update { it.copy(healthConnectStatus = hc) }
            }
        }
        viewModelScope.launch {
            hardwareHrSource.status.collect { hw ->
                _uiState.update { it.copy(hardwareSensorStatus = hw) }
            }
        }
        viewModelScope.launch {
            healthConnectSource.packets.collect { pkt ->
                if (_uiState.value.telemetrySourceMode == TelemetrySourceMode.BLE_WRISTBAND) {
                    _uiState.update {
                        it.copy(activeRealSourceLabel = it.healthConnectStatus.sourceAppLabel ?: "Health Connect")
                    }
                    onIncomingPacket(pkt)
                }
            }
        }
        viewModelScope.launch {
            hardwareHrSource.packets.collect { pkt ->
                if (_uiState.value.telemetrySourceMode == TelemetrySourceMode.BLE_WRISTBAND) {
                    _uiState.update { it.copy(activeRealSourceLabel = "Built-in HR Sensor") }
                    onIncomingPacket(pkt)
                }
            }
        }

        // Observe encrypted local settings + BuildConfig key status + remembered watch
        var autoReconnectAttempted = false
        viewModelScope.launch {
            settingsStore.settingsFlow.collectLatest { persisted ->
                localDecryptedApiKey = persisted.encryptedApiKey
                lanClient.configure(persisted.lanEndpointUrl, persisted.lanSyncEnabled)
                _uiState.update {
                    it.copy(
                        lastSmartwatchAddress = persisted.lastSmartwatchAddress,
                        lastSmartwatchName = persisted.lastSmartwatchName
                    )
                }
                refreshApiKeyStatus()

                // Auto-reconnect previously paired smartwatch on startup if Bluetooth permission is already granted
                if (!autoReconnectAttempted &&
                    !persisted.lastSmartwatchAddress.isNullOrBlank() &&
                    bleSource.hasRequiredBlePermissions() &&
                    _uiState.value.telemetrySourceMode == TelemetrySourceMode.BLE_WRISTBAND &&
                    !_uiState.value.bleState.isConnected
                ) {
                    autoReconnectAttempted = true
                    connectBleDevice(persisted.lastSmartwatchAddress, persisted.lastSmartwatchName)
                }
            }
        }

        // Observe LAN client status for Tab 1 pill & Tab 4 inspector
        viewModelScope.launch {
            lanClient.status.collect { status ->
                _uiState.update { it.copy(lanStatus = status) }
            }
        }

        // Start in real Smartwatch Sensor mode by default (no simulated HR until user opts into Simulator)
        attachDataSource(TelemetrySourceMode.BLE_WRISTBAND, autoStartBleScan = false)
        bleSource.refreshPairedAndConnectedWatches()
        viewModelScope.launch {
            val hc = healthConnectSource.refreshStatus()
            if (hc.sdkAvailable && hc.hasReadPermission) {
                healthConnectSource.startSyncing(viewModelScope)
            }
        }
        if (hardwareHrSource.status.value.isSensorPresentOnDevice && hardwareHrSource.hasBodySensorsPermission()) {
            hardwareHrSource.start()
        }
        refreshApiKeyStatus()

        // Welcome message in Chat tab explaining two-way closed-loop intake
        val initialBelief = bayesBanditEngine.currentBeliefState()
        _uiState.update { state ->
            state.copy(
                chatMessages = listOf(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = ChatRole.AGENT,
                        text = "AuraLoop closed-loop engine online. Adjust your Subjective Stress and Relaxation sliders above (or tell me how you feel) to calibrate Loop 0 Bayesian priors, or tap Run 2-Loop Guided Demo for an end-to-end convergence walkthrough.",
                        timestampMs = System.currentTimeMillis(),
                        loopIndex = 0,
                        proposedArm = initialBelief.recommendedArm,
                        prescriptionDecision = PrescriptionDecision.PENDING,
                        entropyRationale = String.format(
                            Locale.US,
                            "Prior H=%.2f bits · %s ready",
                            initialBelief.entropyBits,
                            initialBelief.banditMode.displayName
                        ),
                        isOfflineFallback = !state.apiKeyConfigured
                    )
                )
            )
        }
    }

    // -------------------------------------------------------------------------
    // Telemetry Source & Simulator Controls
    // -------------------------------------------------------------------------

    fun switchTelemetrySourceMode(mode: TelemetrySourceMode) {
        if (mode == TelemetrySourceMode.LAN_BRIDGE) {
            // LAN Bridge pushes live packets from whichever sensor (Simulator or BLE) is active
            val nextEnabled = !_uiState.value.lanStatus.enabled
            setLanSyncEnabled(nextEnabled)
            _uiState.update {
                it.copy(
                    statusBanner = if (nextEnabled) {
                        "LAN Bridge enabled -> ${it.lanStatus.endpointUrl}"
                    } else {
                        "LAN Bridge paused · running standalone on-device"
                    }
                )
            }
            return
        }
        if (mode == TelemetrySourceMode.SIMULATOR) {
            disconnectSmartwatchToSimulator()
            return
        }
        // Switching to Real Smartwatch Sensor mode clears simulated readings until real watch beats arrive
        signalExtractor.reset()
        attachDataSource(TelemetrySourceMode.BLE_WRISTBAND, autoStartBleScan = false)
        bleSource.refreshPairedAndConnectedWatches()
        _uiState.update {
            it.copy(
                hasLiveTelemetrySamples = bleSource.connectionState.value.livePacketCount > 0L,
                snapshot = signalExtractor.currentSnapshot(),
                waveform = emptyList(),
                statusBanner = "Real Smartwatch Sensor mode active"
            )
        }
    }

    fun setSimulatorScenario(scenario: SimulatorScenario) {
        simulator.setScenario(scenario)
        _uiState.update {
            it.copy(
                simulatorScenario = scenario,
                statusBanner = "Simulator switched to ${scenario.displayName}"
            )
        }
    }

    fun injectSimulatorSpike() {
        simulator.triggerArtifactSpike()
        _uiState.update {
            it.copy(statusBanner = "Injected >25 BPM/s motion artifact spike (filtered by SignalExtractor)")
        }
    }

    fun refreshPairedSmartwatches() {
        bleSource.attachScope(viewModelScope)
        bleSource.refreshPairedAndConnectedWatches()
    }

    fun startBleScan(autoConnectHrs: Boolean = false) {
        bleSource.attachScope(viewModelScope)
        bleSource.startScan(autoConnectHrs = autoConnectHrs)
    }

    fun stopBleScan() {
        bleSource.stopScan()
    }

    fun refreshHealthConnectStatus() {
        viewModelScope.launch {
            healthConnectSource.refreshStatus()
        }
    }

    fun onHealthConnectPermissionsResult(grantedPermissions: Set<String>) {
        viewModelScope.launch {
            val status = healthConnectSource.refreshStatus()
            if (grantedPermissions.containsAll(healthConnectSource.requiredPermissions) || status.hasReadPermission) {
                syncHealthConnectNow()
            } else {
                _uiState.update {
                    it.copy(statusBanner = "Health Connect Heart Rate permission was not granted")
                }
            }
        }
    }

    fun syncHealthConnectNow() {
        if (_uiState.value.telemetrySourceMode != TelemetrySourceMode.BLE_WRISTBAND) {
            signalExtractor.reset()
            attachDataSource(TelemetrySourceMode.BLE_WRISTBAND, autoStartBleScan = false)
            _uiState.update {
                it.copy(
                    hasLiveTelemetrySamples = false,
                    snapshot = signalExtractor.currentSnapshot(),
                    waveform = emptyList()
                )
            }
        }
        healthConnectSource.startSyncing(viewModelScope)
        viewModelScope.launch {
            val pulled = healthConnectSource.pullLatestSamples(initialBackfill = true)
            _uiState.update {
                it.copy(
                    statusBanner = if (pulled > 0) {
                        "Synced $pulled real smartwatch HR reading(s) via Health Connect"
                    } else {
                        it.healthConnectStatus.statusMessage
                    }
                )
            }
        }
    }

    fun startHardwareHrSensor() {
        if (_uiState.value.telemetrySourceMode != TelemetrySourceMode.BLE_WRISTBAND) {
            signalExtractor.reset()
            attachDataSource(TelemetrySourceMode.BLE_WRISTBAND, autoStartBleScan = false)
        }
        val started = hardwareHrSource.start()
        _uiState.update {
            it.copy(
                statusBanner = if (started) {
                    "Built-in optical HR sensor active — keep wrist/finger steady"
                } else {
                    hardwareHrSource.status.value.statusMessage
                }
            )
        }
    }

    fun connectBleDevice(address: String, preferredName: String? = null) {
        // Clear any prior samples so baseline & live waveform strictly contain real watch HR packets
        signalExtractor.reset()
        attachDataSource(TelemetrySourceMode.BLE_WRISTBAND, autoStartBleScan = false)
        bleSource.connectToDevice(address, preferredName)
        _uiState.update {
            it.copy(
                hasLiveTelemetrySamples = false,
                activeRealSourceLabel = preferredName ?: "BLE Watch",
                snapshot = signalExtractor.currentSnapshot(),
                waveform = emptyList(),
                statusBanner = "Connecting to smartwatch ${preferredName ?: address}..."
            )
        }
    }

    fun retryWatchServiceDiscovery() {
        bleSource.triggerServiceRediscovery()
    }

    fun reconnectLastSmartwatch() {
        val address = _uiState.value.lastSmartwatchAddress ?: return
        val name = _uiState.value.lastSmartwatchName
        connectBleDevice(address, name)
    }

    fun disconnectSmartwatchToSimulator() {
        bleSource.stop()
        healthConnectSource.stopSyncing()
        hardwareHrSource.stop()
        signalExtractor.reset()
        seedInitialWarmupBuffer()
        attachDataSource(TelemetrySourceMode.SIMULATOR)
        _uiState.update {
            it.copy(
                hasLiveTelemetrySamples = true,
                activeRealSourceLabel = null,
                statusBanner = "Switched to built-in Physiological Simulator"
            )
        }
    }

    /**
     * Direct entry point for vendor `mcube-sdk.aar` callbacks if wired from Activity/Service.
     */
    fun onExternalMcubeHeartRate(bpm: Double, timestampMs: Long = System.currentTimeMillis()) {
        bleSource.onExternalMcubeSdkHeartRate(bpm, timestampMs)
    }

    // -------------------------------------------------------------------------
    // Tab 1: Baseline Calibration & 60s Closed-Loop Intervention Execution
    // -------------------------------------------------------------------------

    fun calibrateBaseline(durationSeconds: Int = 10) {
        calibrationJob?.cancel()
        sessionTimerJob?.cancel()
        simulator.endInterventionResponse()

        // In simulator mode, gently hold Rest State during calibration for clean low-dispersion baseline
        val prevScenario = _uiState.value.simulatorScenario
        if (_uiState.value.telemetrySourceMode != TelemetrySourceMode.BLE_WRISTBAND) {
            simulator.setScenario(SimulatorScenario.REST_STATE)
        }

        signalExtractor.startBaselineCalibration()
        _uiState.update {
            it.copy(
                sessionPhase = SessionPhase.CALIBRATING_BASELINE,
                calibrationProgress = 0f,
                calibrationSecondsRemaining = durationSeconds,
                statusBanner = "Calibrating dynamic resting baseline (${durationSeconds}s window)..."
            )
        }

        calibrationJob = viewModelScope.launch {
            for (elapsed in 1..durationSeconds) {
                delay(1000L)
                _uiState.update {
                    it.copy(
                        calibrationProgress = elapsed.toFloat() / durationSeconds.toFloat(),
                        calibrationSecondsRemaining = durationSeconds - elapsed
                    )
                }
            }
            val calibrated = signalExtractor.completeBaselineCalibration()
            if (_uiState.value.telemetrySourceMode != TelemetrySourceMode.BLE_WRISTBAND) {
                simulator.setScenario(prevScenario)
            }
            _uiState.update {
                it.copy(
                    snapshot = calibrated,
                    sessionPhase = SessionPhase.IDLE,
                    calibrationProgress = 1f,
                    calibrationSecondsRemaining = 0,
                    statusBanner = String.format(
                        Locale.US,
                        "Baseline locked at %.1f BPM (Baseline Quality %.0f%%)",
                        calibrated.baselineHeartRateBpm,
                        calibrated.baselineQualityPercent
                    )
                )
            }
        }
    }

    fun startInterventionSession(armOverride: InterventionArm? = null) {
        calibrationJob?.cancel()
        sessionTimerJob?.cancel()

        val chosenArm = armOverride ?: _uiState.value.beliefState.recommendedArm
        val durationSec = chosenArm.durationSeconds

        // Ensure subjective ratings are synced into SignalExtractor before capturing Pre-Session snapshot
        signalExtractor.updateSubjectiveRatings(
            stressRating = _uiState.value.stressSlider,
            relaxationRating = _uiState.value.relaxationSlider,
            perceivedEffectiveness = _uiState.value.effectivenessSlider
        )
        val preSnapshot = signalExtractor.beginInterventionSession(prescribedDurationSec = durationSec)

        if (_uiState.value.telemetrySourceMode != TelemetrySourceMode.BLE_WRISTBAND) {
            simulator.startInterventionResponse(chosenArm)
        }

        _uiState.update {
            it.copy(
                snapshot = preSnapshot,
                sessionPhase = SessionPhase.INTERVENTION_ACTIVE,
                activeInterventionArm = chosenArm,
                interventionDurationSec = durationSec,
                interventionRemainingSec = durationSec,
                statusBanner = "Active 60s Session: ${chosenArm.title}"
            )
        }

        sessionTimerJob = viewModelScope.launch {
            var elapsed = 0
            while (isActive && elapsed < durationSec) {
                delay(1000L)
                elapsed += 1
                signalExtractor.updateInterventionElapsed(elapsed.toDouble())
                val currentSnap = signalExtractor.currentSnapshot()
                _uiState.update {
                    it.copy(
                        snapshot = currentSnap,
                        interventionRemainingSec = (durationSec - elapsed).coerceAtLeast(0)
                    )
                }
            }
            if (isActive) {
                _uiState.update {
                    it.copy(
                        sessionPhase = SessionPhase.AWAITING_POST_CHECKIN,
                        interventionRemainingSec = 0,
                        statusBanner = "60s Session complete — review sliders or tap Complete & Update Beliefs"
                    )
                }
            }
        }
    }

    fun completeSessionAndUpdateBeliefs() {
        sessionTimerJob?.cancel()
        val state = _uiState.value
        val activeArm = state.activeInterventionArm
        val completedSec = (state.interventionDurationSec - state.interventionRemainingSec)
            .coerceIn(1, state.interventionDurationSec)
            .toDouble()

        simulator.endInterventionResponse()

        val (preSnap, postSnap, deltas) = signalExtractor.finalizeInterventionSession(
            completedSecondsOverride = completedSec,
            postStressRating = state.stressSlider,
            postRelaxationRating = state.relaxationSlider,
            perceivedEffectiveness = state.effectivenessSlider
        )

        val updatedBeliefs = bayesBanditEngine.updateBeliefsAndBandit(
            executedArm = activeArm,
            preSnapshot = preSnap,
            postSnapshot = postSnap,
            deltas = deltas
        )

        val nextPhase = if (updatedBeliefs.isConverged) SessionPhase.CONVERGED else SessionPhase.IDLE
        _uiState.update {
            it.copy(
                snapshot = postSnap,
                lastDeltas = deltas,
                beliefState = updatedBeliefs,
                activeInterventionArm = updatedBeliefs.recommendedArm,
                sessionPhase = nextPhase,
                interventionRemainingSec = updatedBeliefs.recommendedArm.durationSeconds,
                statusBanner = if (updatedBeliefs.isConverged) {
                    String.format(
                        Locale.US,
                        "Converged on %s (%.1f%%) · H=%.2f bits",
                        updatedBeliefs.dominantHypothesis.shortName,
                        updatedBeliefs.dominantConfidence * 100.0,
                        updatedBeliefs.entropyBits
                    )
                } else {
                    String.format(
                        Locale.US,
                        "Loop %d updated · %s %.1f%% · ΔH %+.2f bits",
                        updatedBeliefs.loopCount,
                        updatedBeliefs.dominantHypothesis.shortName,
                        updatedBeliefs.dominantConfidence * 100.0,
                        updatedBeliefs.expectedInfoGainBits
                    )
                }
            )
        }

        // Push post-session update to LAN bridge if enabled + refresh JSON inspector
        viewModelScope.launch {
            emitLanPayload(postSnap, updatedBeliefs, nextPhase)
        }

        // Ask the two-way gpt-6-luna agent (or offline clinical fallback) to interpret the shift
        viewModelScope.launch {
            _uiState.update { it.copy(isAgentThinking = true) }
            val reply = agent.respondToPostSessionUpdate(
                executedArm = activeArm,
                preSnapshot = preSnap,
                postSnapshot = postSnap,
                deltas = deltas,
                updatedBeliefState = updatedBeliefs,
                apiKey = resolveEffectiveApiKey()
            )
            appendAgentReply(reply, updatedBeliefs.loopCount)
        }
    }

    // -------------------------------------------------------------------------
    // Tab 2: Bayesian & Multi-Armed Bandit Controls + CSV Export
    // -------------------------------------------------------------------------

    fun setBanditMode(mode: BanditMode) {
        val updated = bayesBanditEngine.setBanditMode(mode)
        _uiState.update {
            it.copy(
                beliefState = updated,
                activeInterventionArm = updated.recommendedArm,
                statusBanner = "Bandit switched to ${mode.displayName}"
            )
        }
    }

    fun selectInterventionArm(arm: InterventionArm) {
        val updated = bayesBanditEngine.selectArmManually(arm)
        _uiState.update {
            it.copy(
                beliefState = updated,
                activeInterventionArm = arm,
                interventionDurationSec = arm.durationSeconds,
                interventionRemainingSec = arm.durationSeconds,
                statusBanner = "Active protocol set to ${arm.shortTitle}"
            )
        }
    }

    fun clearExcludedArms() {
        val updated = bayesBanditEngine.clearExcludedArms()
        _uiState.update {
            it.copy(
                beliefState = updated,
                activeInterventionArm = updated.recommendedArm,
                statusBanner = "All 4 Bandit intervention arms re-enabled"
            )
        }
    }

    fun resetExperiment() {
        guidedDemoJob?.cancel()
        sessionTimerJob?.cancel()
        calibrationJob?.cancel()
        simulator.endInterventionResponse()
        agent.resetConversation()
        val freshBeliefs = bayesBanditEngine.reset()
        _uiState.update {
            it.copy(
                beliefState = freshBeliefs,
                lastDeltas = null,
                sessionPhase = SessionPhase.IDLE,
                activeInterventionArm = freshBeliefs.recommendedArm,
                interventionRemainingSec = freshBeliefs.recommendedArm.durationSeconds,
                isGuidedDemoRunning = false,
                guidedDemoStatus = null,
                agentMemoryTurns = 0,
                lastOpenAiResponseId = null,
                statusBanner = "Bayesian beliefs, Bandit stats, and loop log reset"
            )
        }
    }

    /**
     * Generates and writes the formula-sanitized `convergence_log.csv` and returns its
     * FileProvider content URI ready for Android ShareSheet intent sharing.
     */
    fun exportConvergenceLogCsvUri(): Uri? {
        return runCatching {
            val ctx = getApplication<Application>().applicationContext
            val file = bayesBanditEngine.writeConvergenceLogCsvFile(ctx)
            val authority = "${ctx.packageName}.fileprovider"
            _uiState.update {
                it.copy(statusBanner = "Sanitized convergence_log.csv ready (${file.length()} bytes)")
            }
            FileProvider.getUriForFile(ctx, authority, file)
        }.onFailure { err ->
            _uiState.update {
                it.copy(statusBanner = "CSV export failed: ${err.message}")
            }
        }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // Tab 3: Two-Way gpt-6-luna Agent & Guided 2-Loop Demo
    // -------------------------------------------------------------------------

    fun updateSubjectiveSliders(
        stress: Int = _uiState.value.stressSlider,
        relaxation: Int = _uiState.value.relaxationSlider,
        effectiveness: Int = _uiState.value.effectivenessSlider
    ) {
        val s = stress.coerceIn(1, 10)
        val r = relaxation.coerceIn(1, 10)
        val e = effectiveness.coerceIn(1, 10)
        val updatedSnapshot = signalExtractor.updateSubjectiveRatings(
            stressRating = s,
            relaxationRating = r,
            perceivedEffectiveness = e
        )
        _uiState.update {
            it.copy(
                stressSlider = s,
                relaxationSlider = r,
                effectivenessSlider = e,
                snapshot = updatedSnapshot
            )
        }
    }

    fun submitIntakeCheckIn(optionalMessage: String = "") {
        val state = _uiState.value
        val snap = signalExtractor.updateSubjectiveRatings(
            stressRating = state.stressSlider,
            relaxationRating = state.relaxationSlider,
            perceivedEffectiveness = state.effectivenessSlider
        )
        val userText = optionalMessage.ifBlank {
            "Intake check-in: Stress ${state.stressSlider}/10, Relaxation ${state.relaxationSlider}/10."
        }
        val priorBelief = bayesBanditEngine.initializePriorsFromIntake(
            stressRating = state.stressSlider,
            relaxationRating = state.relaxationSlider,
            intakeMessage = userText,
            currentSnapshot = snap
        )

        _uiState.update {
            it.copy(
                snapshot = snap,
                beliefState = priorBelief,
                activeInterventionArm = priorBelief.recommendedArm,
                isAgentThinking = true,
                chatMessages = it.chatMessages + ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = ChatRole.USER,
                    text = userText,
                    timestampMs = System.currentTimeMillis(),
                    loopIndex = priorBelief.loopCount
                )
            )
        }

        viewModelScope.launch {
            val reply = agent.respondToIntake(
                userMessage = userText,
                snapshot = snap,
                beliefState = priorBelief,
                apiKey = resolveEffectiveApiKey()
            )
            appendAgentReply(reply, priorBelief.loopCount)
        }
    }

    fun sendUserChatMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return

        val state = _uiState.value
        val loopIdx = state.beliefState.loopCount
        val activeArm = state.activeInterventionArm

        // If still at Loop 0 with empty history, treat first message as structured intake
        if (state.beliefState.history.isEmpty()) {
            submitIntakeCheckIn(text)
            return
        }

        val pushback = agent.detectPushbackIntent(text, activeArm)
        _uiState.update {
            it.copy(
                isAgentThinking = true,
                chatMessages = it.chatMessages + ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = ChatRole.USER,
                    text = text,
                    timestampMs = System.currentTimeMillis(),
                    loopIndex = loopIdx
                )
            )
        }

        viewModelScope.launch {
            val reply = if (pushback.isPushback) {
                val (replacement, updatedBeliefs) = bayesBanditEngine.excludeArmAndReselect(
                    rejectedArm = activeArm,
                    excludeSameModality = pushback.excludeSameModality
                )
                _uiState.update {
                    it.copy(
                        beliefState = updatedBeliefs,
                        activeInterventionArm = replacement,
                        statusBanner = "Excluded ${activeArm.shortTitle} -> switched to ${replacement.shortTitle}"
                    )
                }
                agent.respondToPushback(
                    userMessage = text,
                    rejectedArm = activeArm,
                    replacementArm = replacement,
                    excludeSameModality = pushback.excludeSameModality,
                    snapshot = _uiState.value.snapshot,
                    beliefState = updatedBeliefs,
                    apiKey = resolveEffectiveApiKey()
                )
            } else {
                agent.respondToGeneralMessage(
                    userMessage = text,
                    snapshot = _uiState.value.snapshot,
                    beliefState = _uiState.value.beliefState,
                    apiKey = resolveEffectiveApiKey()
                )
            }
            appendAgentReply(reply, _uiState.value.beliefState.loopCount)
        }
    }

    fun acceptPrescribedProtocol(messageId: String, arm: InterventionArm) {
        _uiState.update { state ->
            state.copy(
                chatMessages = state.chatMessages.map { msg ->
                    if (msg.id == messageId) {
                        msg.copy(prescriptionDecision = PrescriptionDecision.ACCEPTED)
                    } else msg
                }
            )
        }
        startInterventionSession(arm)
    }

    fun pushbackPrescribedProtocol(
        messageId: String,
        rejectedArm: InterventionArm,
        customReason: String = "I can't do ${rejectedArm.shortTitle} right now — please suggest another protocol."
    ) {
        val excludeModality = rejectedArm.modalityTag == "BREATHING"
        val (replacementArm, updatedBeliefs) = bayesBanditEngine.excludeArmAndReselect(
            rejectedArm = rejectedArm,
            excludeSameModality = excludeModality
        )

        _uiState.update { state ->
            state.copy(
                beliefState = updatedBeliefs,
                activeInterventionArm = replacementArm,
                isAgentThinking = true,
                chatMessages = state.chatMessages.map { msg ->
                    if (msg.id == messageId) {
                        msg.copy(prescriptionDecision = PrescriptionDecision.PUSHED_BACK)
                    } else msg
                } + ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = ChatRole.USER,
                    text = customReason,
                    timestampMs = System.currentTimeMillis(),
                    loopIndex = updatedBeliefs.loopCount
                ),
                statusBanner = "Pushback handled -> ${replacementArm.shortTitle} selected"
            )
        }

        viewModelScope.launch {
            val reply = agent.respondToPushback(
                userMessage = customReason,
                rejectedArm = rejectedArm,
                replacementArm = replacementArm,
                excludeSameModality = excludeModality,
                snapshot = _uiState.value.snapshot,
                beliefState = updatedBeliefs,
                apiKey = resolveEffectiveApiKey()
            )
            appendAgentReply(reply, updatedBeliefs.loopCount)
        }
    }

    /**
     * Runs a complete, non-mocked, real-math 2-Loop Closed-Loop Guided Demo:
     * Rest Baseline Calibration -> Loop 0 Intake Priors -> Loop 1 60s Simulated Intervention Sweep
     * -> Bayesian Posterior + Bandit Update -> Loop 2 60s Sweep -> >= 85% Convergence!
     * All 14 parameters, OLS slopes, MAD stability, Response Latency, Gaussian likelihoods,
     * Shannon entropy, and Bandit posteriors are computed strictly by SignalExtractor & BayesBanditEngine.
     */
    fun runTwoLoopGuidedDemo() {
        if (_uiState.value.isGuidedDemoRunning) return
        guidedDemoJob?.cancel()
        sessionTimerJob?.cancel()
        calibrationJob?.cancel()

        guidedDemoJob = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        isGuidedDemoRunning = true,
                        guidedDemoStatus = "Step 1/5 · Calibrating resting baseline..."
                    )
                }

                // Reset engine & agent for a clean Loop 0 -> Loop 1 -> Loop 2 trajectory
                bayesBanditEngine.reset()
                agent.resetConversation()
                signalExtractor.reset()

                val baseTime = System.currentTimeMillis() - 180_000L
                var virtualClockMs = baseTime

                // Step 1: Calibrate clean resting baseline (~66 BPM, 18 rest samples)
                simulator.setTargetAutonomicProfile(Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS)
                simulator.setScenario(SimulatorScenario.REST_STATE)
                signalExtractor.startBaselineCalibration()
                repeat(18) {
                    virtualClockMs += 1000L
                    signalExtractor.ingestPacket(simulator.generateSample(virtualClockMs))
                }
                val calibratedSnap = signalExtractor.completeBaselineCalibration()
                _uiState.update {
                    it.copy(
                        hasLiveTelemetrySamples = true,
                        snapshot = calibratedSnap,
                        waveform = signalExtractor.getWaveformWindow(),
                        guidedDemoStatus = "Step 2/5 · Inducing acute stress & Loop 0 Intake..."
                    )
                }
                delay(450L)

                // Step 2: Acute sympathetic arousal window + Loop 0 subjective intake
                simulator.setScenario(SimulatorScenario.ACUTE_STRESS)
                repeat(16) {
                    virtualClockMs += 1000L
                    signalExtractor.ingestPacket(simulator.generateSample(virtualClockMs))
                }
                val intakeSnap = signalExtractor.updateSubjectiveRatings(
                    stressRating = 8,
                    relaxationRating = 3,
                    perceivedEffectiveness = 7
                )
                val intakeMsg = "My heart feels racing ahead of our hackathon demo and stress is high."
                val loop0Belief = bayesBanditEngine.initializePriorsFromIntake(
                    stressRating = 8,
                    relaxationRating = 3,
                    intakeMessage = intakeMsg,
                    currentSnapshot = intakeSnap
                )

                _uiState.update {
                    it.copy(
                        snapshot = intakeSnap,
                        waveform = signalExtractor.getWaveformWindow(),
                        beliefState = loop0Belief,
                        activeInterventionArm = loop0Belief.recommendedArm,
                        stressSlider = 8,
                        relaxationSlider = 3,
                        chatMessages = listOf(
                            ChatMessage(
                                id = UUID.randomUUID().toString(),
                                role = ChatRole.USER,
                                text = intakeMsg,
                                timestampMs = System.currentTimeMillis(),
                                loopIndex = 0
                            )
                        )
                    )
                }
                val intakeReply = agent.respondToIntake(
                    userMessage = intakeMsg,
                    snapshot = intakeSnap,
                    beliefState = loop0Belief,
                    apiKey = resolveEffectiveApiKey()
                )
                appendAgentReply(intakeReply, 0)
                delay(550L)

                // Step 3: Loop 1 — Run 60s virtual physiological probe on top Bandit arm
                val arm1 = loop0Belief.recommendedArm
                _uiState.update {
                    it.copy(
                        sessionPhase = SessionPhase.INTERVENTION_ACTIVE,
                        activeInterventionArm = arm1,
                        guidedDemoStatus = "Step 3/5 · Loop 1 (${arm1.shortTitle}, 60s probe)..."
                    )
                }
                signalExtractor.beginInterventionSession(60, virtualClockMs)
                simulator.startInterventionResponse(arm1)
                for (sec in 1..60) {
                    virtualClockMs += 1000L
                    val snap = signalExtractor.ingestPacket(simulator.generateSample(virtualClockMs))
                    if (sec % 10 == 0) {
                        _uiState.update {
                            it.copy(
                                snapshot = snap,
                                waveform = signalExtractor.getWaveformWindow(),
                                interventionRemainingSec = 60 - sec
                            )
                        }
                        delay(110L)
                    }
                }
                simulator.endInterventionResponse()

                val (pre1, post1, delta1) = signalExtractor.finalizeInterventionSession(
                    completedSecondsOverride = 60.0,
                    postStressRating = 5,
                    postRelaxationRating = 6,
                    perceivedEffectiveness = 8
                )
                val loop1Belief = bayesBanditEngine.updateBeliefsAndBandit(
                    executedArm = arm1,
                    preSnapshot = pre1,
                    postSnapshot = post1,
                    deltas = delta1
                )
                _uiState.update {
                    it.copy(
                        snapshot = post1,
                        lastDeltas = delta1,
                        waveform = signalExtractor.getWaveformWindow(),
                        beliefState = loop1Belief,
                        activeInterventionArm = loop1Belief.recommendedArm,
                        stressSlider = 5,
                        relaxationSlider = 6,
                        effectivenessSlider = 8,
                        guidedDemoStatus = "Step 4/5 · Loop 1 complete (${String.format(Locale.US, "%.0f%%", loop1Belief.dominantConfidence * 100.0)}) -> Launching Loop 2..."
                    )
                }
                val loop1Reply = agent.respondToPostSessionUpdate(
                    executedArm = arm1,
                    preSnapshot = pre1,
                    postSnapshot = post1,
                    deltas = delta1,
                    updatedBeliefState = loop1Belief,
                    apiKey = resolveEffectiveApiKey()
                )
                appendAgentReply(loop1Reply, loop1Belief.loopCount)
                emitLanPayload(post1, loop1Belief, SessionPhase.IDLE)
                delay(650L)

                // Step 4: Loop 2 — Brief anticipatory spike then second 60s probe to achieve >= 85% convergence
                val arm2 = loop1Belief.recommendedArm
                simulator.setScenario(SimulatorScenario.ACUTE_STRESS)
                repeat(8) {
                    virtualClockMs += 1000L
                    signalExtractor.ingestPacket(simulator.generateSample(virtualClockMs))
                }
                signalExtractor.updateSubjectiveRatings(stressRating = 7, relaxationRating = 4)

                _uiState.update {
                    it.copy(
                        sessionPhase = SessionPhase.INTERVENTION_ACTIVE,
                        activeInterventionArm = arm2,
                        guidedDemoStatus = "Step 5/5 · Loop 2 (${arm2.shortTitle}, 60s convergence probe)..."
                    )
                }
                signalExtractor.beginInterventionSession(60, virtualClockMs)
                simulator.startInterventionResponse(arm2)
                for (sec in 1..60) {
                    virtualClockMs += 1000L
                    val snap = signalExtractor.ingestPacket(simulator.generateSample(virtualClockMs))
                    if (sec % 10 == 0) {
                        _uiState.update {
                            it.copy(
                                snapshot = snap,
                                waveform = signalExtractor.getWaveformWindow(),
                                interventionRemainingSec = 60 - sec
                            )
                        }
                        delay(110L)
                    }
                }
                simulator.endInterventionResponse()

                val (pre2, post2, delta2) = signalExtractor.finalizeInterventionSession(
                    completedSecondsOverride = 60.0,
                    postStressRating = 3,
                    postRelaxationRating = 8,
                    perceivedEffectiveness = 9
                )
                val loop2Belief = bayesBanditEngine.updateBeliefsAndBandit(
                    executedArm = arm2,
                    preSnapshot = pre2,
                    postSnapshot = post2,
                    deltas = delta2
                )
                val finalPhase = if (loop2Belief.isConverged) SessionPhase.CONVERGED else SessionPhase.IDLE
                _uiState.update {
                    it.copy(
                        snapshot = post2,
                        lastDeltas = delta2,
                        waveform = signalExtractor.getWaveformWindow(),
                        beliefState = loop2Belief,
                        activeInterventionArm = loop2Belief.recommendedArm,
                        sessionPhase = finalPhase,
                        interventionRemainingSec = 60,
                        stressSlider = 3,
                        relaxationSlider = 8,
                        effectivenessSlider = 9,
                        simulatorScenario = SimulatorScenario.ACTIVE_RECOVERY,
                        isGuidedDemoRunning = false,
                        guidedDemoStatus = null,
                        statusBanner = String.format(
                            Locale.US,
                            "2-Loop Demo Complete: %s at %.1f%% (H=%.2f bits)",
                            loop2Belief.dominantHypothesis.shortName,
                            loop2Belief.dominantConfidence * 100.0,
                            loop2Belief.entropyBits
                        )
                    )
                }
                val loop2Reply = agent.respondToPostSessionUpdate(
                    executedArm = arm2,
                    preSnapshot = pre2,
                    postSnapshot = post2,
                    deltas = delta2,
                    updatedBeliefState = loop2Belief,
                    apiKey = resolveEffectiveApiKey()
                )
                appendAgentReply(loop2Reply, loop2Belief.loopCount)
                emitLanPayload(post2, loop2Belief, finalPhase)
            } finally {
                simulator.endInterventionResponse()
                _uiState.update { it.copy(isGuidedDemoRunning = false, guidedDemoStatus = null) }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Tab 4: Encrypted API Key & LAN FastAPI Bridge Settings
    // -------------------------------------------------------------------------

    fun saveEncryptedApiKey(plainKey: String) {
        viewModelScope.launch {
            settingsStore.saveApiKey(plainKey)
            localDecryptedApiKey = plainKey.trim().ifEmpty { null }
            refreshApiKeyStatus()
            _uiState.update {
                it.copy(
                    statusBanner = if (plainKey.isBlank()) {
                        "Local API key cleared"
                    } else {
                        "API key encrypted with Android Keystore AES-256-GCM"
                    }
                )
            }
        }
    }

    fun clearLocalApiKey() {
        viewModelScope.launch {
            settingsStore.clearApiKey()
            localDecryptedApiKey = null
            refreshApiKeyStatus()
            _uiState.update { it.copy(statusBanner = "Local encrypted API key removed") }
        }
    }

    fun updateLanEndpoint(endpointUrl: String) {
        val enabled = _uiState.value.lanStatus.enabled
        val validation = lanClient.validateEndpointUrl(endpointUrl)
        lanClient.configure(endpointUrl, enabled)
        viewModelScope.launch {
            settingsStore.saveLanConfig(endpointUrl, enabled)
        }
        _uiState.update {
            it.copy(statusBanner = validation ?: "FastAPI endpoint saved: $endpointUrl")
        }
    }

    fun setLanSyncEnabled(enabled: Boolean) {
        val url = _uiState.value.lanStatus.endpointUrl
        lanClient.configure(url, enabled)
        viewModelScope.launch {
            settingsStore.saveLanConfig(url, enabled)
            if (enabled) {
                emitLanPayload(_uiState.value.snapshot, _uiState.value.beliefState, _uiState.value.sessionPhase)
            }
        }
    }

    fun sendManualLanPulse() {
        viewModelScope.launch {
            val state = _uiState.value
            val result = lanClient.pushTelemetryPacket(
                payload = buildLanPayload(state.snapshot, state.beliefState, state.sessionPhase),
                forceSend = true
            )
            _uiState.update {
                it.copy(
                    statusBanner = result.fold(
                        onSuccess = { code -> "LAN POST /ingest succeeded (HTTP $code)" },
                        onFailure = { err -> err.message ?: "LAN POST failed" }
                    )
                )
            }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    // -------------------------------------------------------------------------
    // Internal Data Pipeline Wiring
    // -------------------------------------------------------------------------

    private fun seedInitialWarmupBuffer() {
        val now = System.currentTimeMillis()
        simulator.setScenario(SimulatorScenario.REST_STATE)
        signalExtractor.startBaselineCalibration()
        for (i in 24 downTo 10) {
            signalExtractor.ingestPacket(simulator.generateSample(now - i * 1000L))
        }
        signalExtractor.completeBaselineCalibration()

        simulator.setScenario(SimulatorScenario.ACUTE_STRESS)
        for (i in 9 downTo 1) {
            signalExtractor.ingestPacket(simulator.generateSample(now - i * 1000L))
        }
        val initialSnap = signalExtractor.updateSubjectiveRatings(
            stressRating = 7,
            relaxationRating = 3,
            perceivedEffectiveness = 8
        )
        _uiState.update {
            it.copy(
                snapshot = initialSnap,
                waveform = signalExtractor.getWaveformWindow()
            )
        }
        lanClient.updatePreviewPayload(
            buildLanPayload(initialSnap, bayesBanditEngine.currentBeliefState(), SessionPhase.IDLE)
        )
    }

    private fun attachDataSource(
        mode: TelemetrySourceMode,
        autoStartBleScan: Boolean = true
    ) {
        telemetryCollectorJob?.cancel()
        connectionCollectorJob?.cancel()

        val activeSource = when (mode) {
            TelemetrySourceMode.BLE_WRISTBAND -> {
                simulator.stop()
                bleSource.attachScope(viewModelScope)
                if (autoStartBleScan) {
                    bleSource.start(viewModelScope)
                }
                bleSource
            }
            TelemetrySourceMode.SIMULATOR,
            TelemetrySourceMode.LAN_BRIDGE -> {
                bleSource.stop()
                simulator.start(viewModelScope)
                simulator
            }
        }

        connectionCollectorJob = viewModelScope.launch {
            activeSource.connectionState.collect { conn ->
                _uiState.update { it.copy(wristbandState = conn) }
            }
        }

        telemetryCollectorJob = viewModelScope.launch {
            activeSource.packets.collect { packet ->
                onIncomingPacket(packet)
            }
        }

        _uiState.update { it.copy(telemetrySourceMode = mode) }
    }

    private fun onIncomingPacket(packet: RawHeartRatePacket) {
        if (_uiState.value.isGuidedDemoRunning) return

        val snapshot = signalExtractor.ingestPacket(packet)
        val waveform = signalExtractor.getWaveformWindow()
        _uiState.update {
            it.copy(
                hasLiveTelemetrySamples = true,
                snapshot = snapshot,
                waveform = waveform
            )
        }

        lanPacketCounter += 1L
        // Update JSON inspector every second; push over LAN every 2 seconds when bridge enabled
        val state = _uiState.value
        val payload = buildLanPayload(snapshot, state.beliefState, state.sessionPhase)
        lanClient.updatePreviewPayload(payload)
        if (state.lanStatus.enabled && lanPacketCounter % 2L == 0L) {
            viewModelScope.launch {
                lanClient.pushTelemetryPacket(payload, forceSend = false)
            }
        }
    }

    private fun appendAgentReply(reply: com.example.llm.AgentReply, loopIndex: Int) {
        _uiState.update { state ->
            state.copy(
                isAgentThinking = false,
                agentMemoryTurns = reply.memoryTurnCount,
                lastOpenAiResponseId = reply.responseId,
                chatMessages = state.chatMessages + ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = ChatRole.AGENT,
                    text = reply.text,
                    timestampMs = System.currentTimeMillis(),
                    loopIndex = loopIndex,
                    proposedArm = reply.proposedArm,
                    prescriptionDecision = PrescriptionDecision.PENDING,
                    entropyRationale = reply.entropyRationale,
                    isOfflineFallback = reply.isOfflineFallback,
                    responseId = reply.responseId
                )
            )
        }
    }

    private suspend fun emitLanPayload(
        snapshot: FourteenParameterSnapshot,
        beliefs: BeliefState,
        phase: SessionPhase
    ) {
        val payload = buildLanPayload(snapshot, beliefs, phase)
        lanClient.pushTelemetryPacket(payload, forceSend = false)
    }

    private fun buildLanPayload(
        snapshot: FourteenParameterSnapshot,
        beliefs: BeliefState,
        phase: SessionPhase
    ): LanIngestPayload {
        val mode = _uiState.value.telemetrySourceMode
        return LanIngestPayload(
            deviceId = "android_${Build.MODEL.replace(" ", "_").take(18)}",
            protocol = mode.badgeLabel,
            timestampMs = snapshot.timestampMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
            loopIndex = beliefs.loopCount,
            sessionPhase = phase.name,
            parameters14 = snapshot,
            posteriorH1AcuteStress = beliefs.probabilityOf(Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS),
            posteriorH2AutonomicFatigue = beliefs.probabilityOf(Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION),
            posteriorH3RegulatedBaseline = beliefs.probabilityOf(Hypothesis.H3_REGULATED_BASELINE),
            entropyBits = beliefs.entropyBits,
            expectedInfoGainBits = beliefs.expectedInfoGainBits,
            recommendedArmId = beliefs.recommendedArm.id,
            banditMode = beliefs.banditMode.name
        )
    }

    private fun resolveEffectiveApiKey(): String? {
        val local = localDecryptedApiKey?.trim().orEmpty()
        if (local.isNotEmpty()) return local

        val fromBuildConfig = runCatching { BuildConfig.OPENAI_API_KEY }.getOrDefault("").trim()
        val isPlaceholder = fromBuildConfig.isEmpty() ||
            fromBuildConfig.equals("MY_OPENAI_API_KEY", ignoreCase = true) ||
            fromBuildConfig.equals("YOUR_OPENAI_API_KEY", ignoreCase = true)
        return if (isPlaceholder) null else fromBuildConfig
    }

    private fun refreshApiKeyStatus() {
        val local = localDecryptedApiKey?.trim().orEmpty()
        val fromBuildConfig = runCatching { BuildConfig.OPENAI_API_KEY }.getOrDefault("").trim()
        val hasBuildKey = fromBuildConfig.isNotEmpty() &&
            !fromBuildConfig.equals("MY_OPENAI_API_KEY", ignoreCase = true) &&
            !fromBuildConfig.equals("YOUR_OPENAI_API_KEY", ignoreCase = true)

        val (configured, label) = when {
            local.isNotEmpty() -> true to "Encrypted Local Key (gpt-6-luna)"
            hasBuildKey -> true to "BuildConfig Secret (gpt-6-luna)"
            else -> false to "Offline Clinical Fallback"
        }
        _uiState.update {
            it.copy(
                apiKeyConfigured = configured,
                apiKeySourceLabel = label
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        simulator.stop()
        bleSource.stop()
        healthConnectSource.stopSyncing()
        hardwareHrSource.stop()
    }
}
