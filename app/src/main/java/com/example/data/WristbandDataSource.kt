package com.example.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.example.model.Hypothesis
import com.example.model.InterventionArm
import com.example.model.RawHeartRatePacket
import com.example.model.SimulatorScenario
import com.example.model.TelemetrySourceMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

data class BleDeviceSummary(
    val name: String,
    val address: String,
    val rssi: Int,
    val isMcubeCompatible: Boolean = false,
    val hasHeartRateService: Boolean = false,
    val isPaired: Boolean = false,
    val isAlreadyConnectedToPhone: Boolean = false,
    val isSmartwatchCandidate: Boolean = false
)

data class WristbandConnectionState(
    val isConnected: Boolean = false,
    val mode: TelemetrySourceMode = TelemetrySourceMode.BLE_WRISTBAND,
    val statusLabel: String = "Connect Smartwatch",
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val mcubeSdkDetected: Boolean = false,
    val isScanning: Boolean = false,
    val hasBluetoothHardware: Boolean = true,
    val bluetoothEnabled: Boolean = true,
    val locationEnabledForLegacyBle: Boolean = true,
    val needsBluetoothPermission: Boolean = false,
    val hrsServiceFound: Boolean = false,
    val hrsSubscribed: Boolean = false,
    val sensorContactDetected: Boolean? = null,
    val livePacketCount: Long = 0L,
    val lastRealBpm: Double? = null,
    val lastGattStatusCode: Int? = null,
    val discoveredServiceShortUuids: List<String> = emptyList(),
    val pairedDevices: List<BleDeviceSummary> = emptyList(),
    val discoveredDevices: List<BleDeviceSummary> = emptyList()
)

/**
 * Clean hardware abstraction supporting:
 * 1. Real-time Smartwatch / Wristband BLE GATT Heart Rate Service (0x180D / 0x2A37 + 0x2A39 Control Point)
 *    + bonded/connected watch discovery + drop-in `app/libs/mcube-sdk.aar` adapter hook
 * 2. Built-in Realistic Physiological Simulator (Rest, Acute Stress, Active Recovery)
 */
interface WristbandDataSource {
    val connectionState: StateFlow<WristbandConnectionState>
    val packets: SharedFlow<RawHeartRatePacket>
    fun start(scope: CoroutineScope)
    fun stop()
}

/**
 * Built-in Realistic Physiological Simulator generating 1Hz cardiac waveforms across:
 * - REST_STATE (~66 BPM, tight stability)
 * - ACUTE_STRESS (~96-102 BPM, sympathetic elevation, strong vagal responsiveness during protocols)
 * - ACTIVE_RECOVERY (~73-82 BPM decelerating smoothly toward resting baseline)
 */
class RealisticPhysiologicalSimulator(
    private val rng: Random = Random.Default
) : WristbandDataSource {

    private val _connectionState = MutableStateFlow(
        WristbandConnectionState(
            isConnected = false,
            mode = TelemetrySourceMode.SIMULATOR,
            statusLabel = "Simulator Standby",
            deviceName = "AuraLoop PhysioSim v1"
        )
    )
    override val connectionState: StateFlow<WristbandConnectionState> = _connectionState.asStateFlow()

    private val _packets = MutableSharedFlow<RawHeartRatePacket>(extraBufferCapacity = 64)
    override val packets: SharedFlow<RawHeartRatePacket> = _packets.asSharedFlow()

    private val seq = AtomicLong(0L)
    private var emitJob: Job? = null

    @Volatile
    private var scenario: SimulatorScenario = SimulatorScenario.ACUTE_STRESS

    @Volatile
    private var currentHr: Double = 92.0

    @Volatile
    private var activeInterventionArm: InterventionArm? = null

    @Volatile
    private var interventionElapsedSec: Int = 0

    @Volatile
    private var demoProfile: Hypothesis = Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS

    @Volatile
    private var injectNextSpike: Boolean = false

    fun setScenario(newScenario: SimulatorScenario) {
        scenario = newScenario
        activeInterventionArm = null
        interventionElapsedSec = 0
        _connectionState.update {
            it.copy(
                mode = TelemetrySourceMode.SIMULATOR,
                statusLabel = "Simulator · ${newScenario.displayName}"
            )
        }
    }

    fun setTargetAutonomicProfile(profile: Hypothesis) {
        demoProfile = profile
    }

    fun startInterventionResponse(arm: InterventionArm) {
        activeInterventionArm = arm
        interventionElapsedSec = 0
        if (scenario == SimulatorScenario.ACUTE_STRESS) {
            scenario = SimulatorScenario.ACTIVE_RECOVERY
        }
        _connectionState.update {
            it.copy(statusLabel = "Simulator · Active Recovery (${arm.shortTitle})")
        }
    }

    fun endInterventionResponse() {
        activeInterventionArm = null
        interventionElapsedSec = 0
    }

    fun triggerArtifactSpike() {
        injectNextSpike = true
    }

    fun generateSample(timestampMs: Long = System.currentTimeMillis()): RawHeartRatePacket {
        val sampleIndex = seq.incrementAndGet()
        val nextBpm = stepPhysiology(sampleIndex)
        return RawHeartRatePacket(
            timestampMs = timestampMs,
            rawBpm = nextBpm,
            source = "SIM_${scenario.name}",
            sequenceNumber = sampleIndex
        )
    }

    override fun start(scope: CoroutineScope) {
        if (emitJob?.isActive == true) return
        _connectionState.update {
            it.copy(
                isConnected = true,
                mode = TelemetrySourceMode.SIMULATOR,
                statusLabel = "Simulator · ${scenario.displayName}"
            )
        }
        emitJob = scope.launch {
            while (isActive) {
                val packet = generateSample(System.currentTimeMillis())
                _packets.tryEmit(packet)
                delay(1000L)
            }
        }
    }

    override fun stop() {
        emitJob?.cancel()
        emitJob = null
        _connectionState.update {
            it.copy(isConnected = false, statusLabel = "Simulator Paused")
        }
    }

    private fun stepPhysiology(tick: Long): Double {
        if (injectNextSpike) {
            injectNextSpike = false
            return (currentHr + 38.0).coerceAtMost(198.0)
        }

        val arm = activeInterventionArm
        val targetHr: Double
        val reversionRate: Double
        val noiseScale: Double

        when {
            arm != null -> {
                interventionElapsedSec += 1
                val armEffectiveness = when (arm) {
                    InterventionArm.PACED_BREATHING_478 -> 1.0
                    InterventionArm.BOX_BREATHING_4444 -> 0.88
                    InterventionArm.VISUAL_DECOMPRESSION -> 0.76
                    InterventionArm.GUIDED_MUSCULAR_REST -> 0.72
                }
                val profileDrop = when (demoProfile) {
                    Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS -> 15.0 * armEffectiveness
                    Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION -> 2.8 * armEffectiveness
                    Hypothesis.H3_REGULATED_BASELINE -> 1.5 * armEffectiveness
                }
                val startAnchor = when (demoProfile) {
                    Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS -> 96.0
                    Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION -> 78.0
                    Hypothesis.H3_REGULATED_BASELINE -> 68.0
                }
                val progress = (interventionElapsedSec / 45.0).coerceIn(0.0, 1.0)
                targetHr = startAnchor - (profileDrop * progress)
                reversionRate = 0.24
                noiseScale = 0.65
            }

            scenario == SimulatorScenario.REST_STATE -> {
                targetHr = 66.0 + 1.4 * sin(tick * 2.0 * PI / 12.0)
                reversionRate = 0.22
                noiseScale = 0.55
            }

            scenario == SimulatorScenario.ACUTE_STRESS -> {
                targetHr = 96.5 + 3.2 * sin(tick * 2.0 * PI / 18.0)
                reversionRate = 0.20
                noiseScale = 1.45
            }

            else -> {
                targetHr = 73.0 + 1.8 * sin(tick * 2.0 * PI / 14.0)
                reversionRate = 0.16
                noiseScale = 0.85
            }
        }

        val gaussianNoise = (rng.nextDouble() - 0.5) * 2.0 * noiseScale
        currentHr = (currentHr + reversionRate * (targetHr - currentHr) + gaussianNoise)
            .coerceIn(48.0, 165.0)
        return currentHr
    }
}

/**
 * Real-Time Smartwatch & BLE Heart Rate Service (UUID 0x180D / 0x2A37 + 0x2A39 Control Point) Connector:
 * - Lists already-connected GATT smartwatches AND paired/bonded watches from Android Bluetooth settings
 * - Scans nearby broadcasting smartwatches & HR straps (Garmin, Galaxy Watch, Pixel Watch, Wear OS,
 *   Polar, Wahoo, Suunto, Amazfit, Mi Band, Huawei, Whoop, Fitbit, Noise, boAt, Fire-Boltt, mCube)
 * - Strictly serialized GATT state machine (connect -> 450ms settle -> discoverServices ->
 *   write CCCD descriptor -> onDescriptorWrite -> optional 0x2A39 continuous HR start + keep-alive ->
 *   connection priority) to prevent Android BLE queue collisions
 * - Full Bluetooth SIG 0x2A37 parser (UINT8/UINT16 BPM + on-wrist sensor contact detection)
 * - Preserves drop-in `app/libs/mcube-sdk.aar` adapter hook
 */
class BleMcubeWristbandDataSource(
    private val context: Context
) : WristbandDataSource {

    internal data class ParsedHrMeasurement(
        val bpm: Double,
        val sensorContactDetected: Boolean?
    )

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val _connectionState = MutableStateFlow(
        WristbandConnectionState(
            isConnected = false,
            mode = TelemetrySourceMode.BLE_WRISTBAND,
            statusLabel = if (bluetoothAdapter == null) {
                "No Bluetooth radio on this device · Use Health Connect or Simulator"
            } else {
                "Tap Connect Smartwatch or Sync via Health Connect"
            },
            mcubeSdkDetected = detectMcubeSdkOnClasspath(),
            hasBluetoothHardware = bluetoothAdapter != null,
            needsBluetoothPermission = !hasRequiredBlePermissions(),
            bluetoothEnabled = bluetoothAdapter?.isEnabled == true,
            locationEnabledForLegacyBle = isLocationEnabledIfNeeded()
        )
    )
    override val connectionState: StateFlow<WristbandConnectionState> = _connectionState.asStateFlow()

    private val _packets = MutableSharedFlow<RawHeartRatePacket>(extraBufferCapacity = 64)
    override val packets: SharedFlow<RawHeartRatePacket> = _packets.asSharedFlow()

    private val seq = AtomicLong(0L)
    private val discoveredMap = LinkedHashMap<String, BleDeviceSummary>()
    private var activeGatt: BluetoothGatt? = null
    private var activeScope: CoroutineScope? = null
    private var scanTimeoutJob: Job? = null
    private var reconnectJob: Job? = null
    private var hrKeepAliveJob: Job? = null

    @Volatile
    private var userRequestedDisconnect: Boolean = false

    @Volatile
    private var desiredWatchAddress: String? = null

    @Volatile
    private var reconnectAttempt: Int = 0

    @Volatile
    private var triedTransportAutoFallback: Boolean = false

    @Volatile
    private var everConnectedThisAttempt: Boolean = false

    @Volatile
    private var autoConnectFirstHrs: Boolean = false

    var onWatchConnectedCallback: ((address: String, name: String) -> Unit)? = null

    private fun isLocationEnabledIfNeeded(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return true
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return true
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lm.isLocationEnabled
            } else {
                @Suppress("DEPRECATION")
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        }.getOrDefault(true)
    }

    fun onExternalMcubeSdkHeartRate(bpm: Double, timestampMs: Long = System.currentTimeMillis()) {
        val count = seq.incrementAndGet()
        val packet = RawHeartRatePacket(
            timestampMs = timestampMs,
            rawBpm = bpm,
            source = "MCUBE_SDK",
            sequenceNumber = count
        )
        _packets.tryEmit(packet)
        _connectionState.update {
            it.copy(
                isConnected = true,
                hrsServiceFound = true,
                hrsSubscribed = true,
                livePacketCount = count,
                lastRealBpm = bpm,
                sensorContactDetected = true,
                statusLabel = "mCube SDK Live · ${bpm.toInt()} BPM"
            )
        }
    }

    fun hasRequiredBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun attachScope(scope: CoroutineScope) {
        activeScope = scope
    }

    override fun start(scope: CoroutineScope) {
        activeScope = scope
        refreshPairedAndConnectedWatches()
    }

    @SuppressLint("MissingPermission")
    fun refreshPairedAndConnectedWatches() {
        val hasPerm = hasRequiredBlePermissions()
        val adapter = bluetoothAdapter
        val hasHardware = adapter != null
        val btEnabled = adapter?.isEnabled == true
        val locOk = isLocationEnabledIfNeeded()

        if (!hasHardware) {
            _connectionState.update {
                it.copy(
                    hasBluetoothHardware = false,
                    bluetoothEnabled = false,
                    needsBluetoothPermission = false,
                    pairedDevices = emptyList(),
                    statusLabel = "No Bluetooth radio on this device · Install APK on phone or use Simulator"
                )
            }
            return
        }

        if (!hasPerm) {
            _connectionState.update {
                it.copy(
                    hasBluetoothHardware = true,
                    needsBluetoothPermission = true,
                    bluetoothEnabled = btEnabled,
                    locationEnabledForLegacyBle = locOk,
                    pairedDevices = emptyList(),
                    statusLabel = "Grant Bluetooth permission to detect your smartwatch"
                )
            }
            return
        }

        if (!btEnabled) {
            _connectionState.update {
                it.copy(
                    hasBluetoothHardware = true,
                    needsBluetoothPermission = false,
                    bluetoothEnabled = false,
                    locationEnabledForLegacyBle = locOk,
                    pairedDevices = emptyList(),
                    statusLabel = "Turn on Bluetooth on your phone to connect your smartwatch"
                )
            }
            return
        }

        val combined = LinkedHashMap<String, BleDeviceSummary>()

        // 1. Check both GATT client and GATT server active connections (already linked to phone)
        val activeProfiles = listOf(BluetoothProfile.GATT, BluetoothProfile.GATT_SERVER)
        for (profile in activeProfiles) {
            val connectedGatt = runCatching {
                bluetoothManager?.getConnectedDevices(profile).orEmpty()
            }.getOrDefault(emptyList())
            for (device in connectedGatt) {
                val address = device.address ?: continue
                if (combined.containsKey(address)) continue
                val name = runCatching { device.name }.getOrNull().orEmpty().ifBlank { "Connected Watch ($address)" }
                combined[address] = BleDeviceSummary(
                    name = name,
                    address = address,
                    rssi = -45,
                    isMcubeCompatible = isMcubeName(name),
                    hasHeartRateService = false,
                    isPaired = true,
                    isAlreadyConnectedToPhone = true,
                    isSmartwatchCandidate = isLikelySmartwatch(name)
                )
            }
        }

        // 2. Include ALL paired/bonded Bluetooth devices (never hide dual-mode or custom-named watches)
        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        for (device in bonded) {
            val address = device.address ?: continue
            if (combined.containsKey(address)) continue
            val name = runCatching { device.name }.getOrNull().orEmpty().ifBlank { "Paired Device $address" }
            val watchCandidate = isLikelySmartwatch(name)
            combined[address] = BleDeviceSummary(
                name = name,
                address = address,
                rssi = -60,
                isMcubeCompatible = isMcubeName(name),
                hasHeartRateService = false,
                isPaired = true,
                isAlreadyConnectedToPhone = false,
                isSmartwatchCandidate = watchCandidate
            )
        }

        val sortedPaired = combined.values.sortedWith(
            compareByDescending<BleDeviceSummary> { it.isAlreadyConnectedToPhone }
                .thenByDescending { it.isSmartwatchCandidate }
                .thenBy { it.name }
        )

        _connectionState.update { state ->
            state.copy(
                hasBluetoothHardware = true,
                needsBluetoothPermission = false,
                bluetoothEnabled = true,
                locationEnabledForLegacyBle = locOk,
                pairedDevices = sortedPaired,
                statusLabel = when {
                    state.isConnected -> state.statusLabel
                    !locOk -> "Turn on Location Services for Android BLE scanning"
                    sortedPaired.isNotEmpty() -> "${sortedPaired.size} paired Bluetooth device(s) ready"
                    else -> "Tap Scan Smartwatches or use Health Connect"
                }
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan(autoConnectHrs: Boolean = false) {
        autoConnectFirstHrs = autoConnectHrs
        refreshPairedAndConnectedWatches()
        if (!hasRequiredBlePermissions()) return

        val adapter = bluetoothAdapter
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            _connectionState.update {
                it.copy(
                    isScanning = false,
                    hasBluetoothHardware = adapter != null,
                    bluetoothEnabled = adapter?.isEnabled == true,
                    statusLabel = if (adapter == null) {
                        "No Bluetooth radio on this device · Install APK on phone or use Simulator"
                    } else {
                        "Turn on Bluetooth to scan for smartwatches"
                    }
                )
            }
            return
        }

        if (!isLocationEnabledIfNeeded()) {
            _connectionState.update {
                it.copy(
                    isScanning = false,
                    locationEnabledForLegacyBle = false,
                    statusLabel = "Turn on phone Location/GPS (required by Android 11 and below for BLE scan)"
                )
            }
            return
        }

        discoveredMap.clear()
        _connectionState.update {
            it.copy(
                isScanning = true,
                discoveredDevices = emptyList(),
                statusLabel = if (autoConnectHrs) {
                    "Auto-detecting broadcasting Heart Rate watches (0x180D)..."
                } else {
                    "Scanning nearby smartwatches & BLE Heart Rate sensors..."
                }
            )
        }

        val hrsFilters = listOf(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(HEART_RATE_SERVICE_UUID)).build()
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            scanner.startScan(emptyList(), settings, bleScanCallback)
            scanTimeoutJob?.cancel()
            scanTimeoutJob = activeScope?.launch {
                delay(15_000L)
                stopScan()
            }
        } catch (sec: SecurityException) {
            _connectionState.update {
                it.copy(isScanning = false, statusLabel = "BLE scan blocked: ${sec.message}")
            }
        } catch (_: Exception) {
            runCatching { scanner.startScan(hrsFilters, settings, bleScanCallback) }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        autoConnectFirstHrs = false
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        if (hasRequiredBlePermissions()) {
            runCatching { bluetoothAdapter?.bluetoothLeScanner?.stopScan(bleScanCallback) }
        }
        _connectionState.update { state ->
            state.copy(
                isScanning = false,
                statusLabel = if (state.isConnected) {
                    state.statusLabel
                } else if (state.discoveredDevices.isNotEmpty()) {
                    "Found ${state.discoveredDevices.size} nearby BLE device(s)"
                } else if (state.pairedDevices.isNotEmpty()) {
                    "Select your paired watch above, or use Health Connect Sync"
                } else {
                    "No BLE watch broadcast detected · Enable Broadcast HR or use Health Connect"
                }
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(
        address: String,
        preferredName: String? = null,
        useTransportAuto: Boolean = false
    ) {
        if (!hasRequiredBlePermissions()) {
            _connectionState.update {
                it.copy(
                    needsBluetoothPermission = true,
                    statusLabel = "Bluetooth Connect permission required"
                )
            }
            return
        }
        userRequestedDisconnect = false
        desiredWatchAddress = address
        if (!useTransportAuto) {
            reconnectAttempt = 0
            triedTransportAutoFallback = false
        }
        everConnectedThisAttempt = false
        reconnectJob?.cancel()
        hrKeepAliveJob?.cancel()
        stopScan()

        val device: BluetoothDevice = runCatching {
            bluetoothAdapter?.getRemoteDevice(address)
        }.getOrNull() ?: run {
            _connectionState.update { it.copy(statusLabel = "Invalid smartwatch Bluetooth address") }
            return
        }

        val label = preferredName?.takeIf { it.isNotBlank() }
            ?: runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: address

        runCatching { activeGatt?.close() }
        seq.set(0L)
        _connectionState.update {
            it.copy(
                isConnected = false,
                hrsServiceFound = false,
                hrsSubscribed = false,
                deviceName = label,
                deviceAddress = address,
                sensorContactDetected = null,
                livePacketCount = 0L,
                lastRealBpm = null,
                lastGattStatusCode = null,
                discoveredServiceShortUuids = emptyList(),
                statusLabel = if (useTransportAuto) {
                    "Retrying $label (AUTO transport)..."
                } else {
                    "Connecting to $label..."
                }
            )
        }
        val transport = if (useTransportAuto) {
            BluetoothDevice.TRANSPORT_AUTO
        } else {
            BluetoothDevice.TRANSPORT_LE
        }
        activeGatt = device.connectGatt(context, false, gattCallback, transport)
    }

    @SuppressLint("MissingPermission")
    fun triggerServiceRediscovery() {
        val gatt = activeGatt ?: return
        if (!hasRequiredBlePermissions()) return
        _connectionState.update {
            it.copy(statusLabel = "Clearing BLE cache & re-discovering Heart Rate sensor...")
        }
        val scope = activeScope
        if (scope != null) {
            scope.launch {
                refreshGattCache(gatt)
                delay(400L)
                if (activeGatt == gatt && hasRequiredBlePermissions()) {
                    runCatching { gatt.discoverServices() }
                }
            }
        } else {
            refreshGattCache(gatt)
            runCatching { gatt.discoverServices() }
        }
    }

    private fun refreshGattCache(gatt: BluetoothGatt) {
        // Clears stale Android Bluetooth GATT service cache so newly enabled 0x180D HR broadcasts appear immediately
        runCatching {
            val refreshMethod = gatt.javaClass.getMethod("refresh")
            refreshMethod.invoke(gatt)
        }
    }

    @SuppressLint("MissingPermission")
    override fun stop() {
        userRequestedDisconnect = true
        desiredWatchAddress = null
        reconnectJob?.cancel()
        reconnectJob = null
        hrKeepAliveJob?.cancel()
        hrKeepAliveJob = null
        stopScan()
        if (hasRequiredBlePermissions()) {
            runCatching { activeGatt?.disconnect() }
        }
        runCatching { activeGatt?.close() }
        activeGatt = null
        _connectionState.update {
            it.copy(
                isConnected = false,
                hrsServiceFound = false,
                hrsSubscribed = false,
                deviceName = null,
                deviceAddress = null,
                sensorContactDetected = null,
                livePacketCount = 0L,
                lastRealBpm = null,
                discoveredServiceShortUuids = emptyList(),
                statusLabel = "Smartwatch Disconnected"
            )
        }
    }

    private fun scheduleReconnectIfUnexpected() {
        val address = desiredWatchAddress ?: return
        if (userRequestedDisconnect || reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) return
        val scope = activeScope ?: return

        reconnectAttempt += 1
        val backoffMs = reconnectAttempt * 2500L
        _connectionState.update {
            it.copy(
                isConnected = false,
                hrsSubscribed = false,
                statusLabel = "Reconnecting watch (attempt $reconnectAttempt/$MAX_RECONNECT_ATTEMPTS)..."
            )
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (!userRequestedDisconnect && desiredWatchAddress == address) {
                connectToDevice(address, _connectionState.value.deviceName)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startContinuousHrControlPointKeepAlive(
        gatt: BluetoothGatt,
        controlPointChar: BluetoothGattCharacteristic
    ) {
        hrKeepAliveJob?.cancel()
        val scope = activeScope ?: return
        hrKeepAliveJob = scope.launch {
            // Send Mi Band / Amazfit / Huami continuous optical HR start command (0x15 0x01 0x01)
            writeCharacteristicCompat(gatt, controlPointChar, byteArrayOf(0x15, 0x01, 0x01))
            delay(12_000L)
            while (isActive && activeGatt == gatt && !userRequestedDisconnect) {
                // Keep-alive ping (0x16) so optical PPG LED remains active on watches with 15s auto-off
                writeCharacteristicCompat(gatt, controlPointChar, byteArrayOf(0x16))
                delay(12_000L)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        payload: ByteArray
    ) {
        if (!hasRequiredBlePermissions()) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(
                    characteristic,
                    payload,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                )
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = payload
                @Suppress("DEPRECATION")
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(characteristic)
            }
        }
    }

    private val bleScanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            val rawName = runCatching { device.name }.getOrNull().orEmpty()
            val recordName = result.scanRecord?.deviceName.orEmpty()
            val hasName = rawName.isNotBlank() || recordName.isNotBlank()
            val displayName = rawName.ifBlank { recordName }.ifBlank { "BLE Watch/Sensor $address" }

            val hasHrsUuid = result.scanRecord?.serviceUuids?.any { it.uuid == HEART_RATE_SERVICE_UUID } == true
            val watchCandidate = hasHrsUuid || isLikelySmartwatch(displayName)
            val isMcube = isMcubeName(displayName)

            // Include named devices, HRS broadcasters, AND nearby unnamed BLE bands (RSSI >= -82 dBm)
            if (hasHrsUuid || hasName || result.rssi >= -82) {
                discoveredMap[address] = BleDeviceSummary(
                    name = displayName,
                    address = address,
                    rssi = result.rssi,
                    isMcubeCompatible = isMcube,
                    hasHeartRateService = hasHrsUuid,
                    isPaired = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false),
                    isAlreadyConnectedToPhone = false,
                    isSmartwatchCandidate = watchCandidate
                )
                val sorted = discoveredMap.values.sortedWith(
                    compareByDescending<BleDeviceSummary> { it.hasHeartRateService }
                        .thenByDescending { it.isSmartwatchCandidate }
                        .thenByDescending { !it.name.startsWith("BLE Watch/Sensor ") }
                        .thenByDescending { it.rssi }
                )
                _connectionState.update { it.copy(discoveredDevices = sorted) }

                // If auto-detect mode is active, immediately connect to the first broadcasting 0x180D HR watch
                if (autoConnectFirstHrs && hasHrsUuid && activeGatt == null) {
                    autoConnectFirstHrs = false
                    connectToDevice(address, displayName)
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _connectionState.update {
                it.copy(isScanning = false, statusLabel = "BLE Scan Failed (code $errorCode)")
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device?.address
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    everConnectedThisAttempt = true
                    reconnectAttempt = 0
                    val name = runCatching { gatt.device?.name }.getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: _connectionState.value.deviceName
                        ?: address
                        ?: "Smartwatch"

                    _connectionState.update {
                        it.copy(
                            isConnected = true,
                            deviceName = name,
                            deviceAddress = address,
                            lastGattStatusCode = status,
                            statusLabel = "Connected to $name · Refreshing GATT & finding HR sensor..."
                        )
                    }
                    if (!address.isNullOrBlank()) {
                        onWatchConnectedCallback?.invoke(address, name)
                    }
                    // Clear stale GATT cache and wait 450ms for BLE link/encryption handshake to settle
                    val scope = activeScope
                    if (scope != null) {
                        scope.launch {
                            refreshGattCache(gatt)
                            delay(450L)
                            if (activeGatt == gatt && hasRequiredBlePermissions()) {
                                runCatching { gatt.discoverServices() }
                            }
                        }
                    } else {
                        refreshGattCache(gatt)
                        runCatching { gatt.discoverServices() }
                    }
                }

                BluetoothProfile.STATE_DISCONNECTED -> {
                    hrKeepAliveJob?.cancel()
                    runCatching { gatt.close() }
                    if (activeGatt == gatt) activeGatt = null

                    if (userRequestedDisconnect) {
                        _connectionState.update {
                            it.copy(
                                isConnected = false,
                                hrsServiceFound = false,
                                hrsSubscribed = false,
                                sensorContactDetected = null,
                                lastGattStatusCode = status,
                                statusLabel = "Smartwatch Disconnected"
                            )
                        }
                    } else if (!everConnectedThisAttempt && !triedTransportAutoFallback && !address.isNullOrBlank()) {
                        // Infamous Android GATT 133 / dual-mode watch failure on TRANSPORT_LE -> retry once with TRANSPORT_AUTO
                        triedTransportAutoFallback = true
                        val retryName = _connectionState.value.deviceName
                        _connectionState.update {
                            it.copy(
                                isConnected = false,
                                lastGattStatusCode = status,
                                statusLabel = "GATT $status on LE · Retrying with AUTO transport..."
                            )
                        }
                        val scope = activeScope
                        if (scope != null) {
                            scope.launch {
                                delay(600L)
                                if (!userRequestedDisconnect && desiredWatchAddress == address) {
                                    connectToDevice(address, retryName, useTransportAuto = true)
                                }
                            }
                        } else {
                            connectToDevice(address, retryName, useTransportAuto = true)
                        }
                    } else {
                        _connectionState.update { it.copy(lastGattStatusCode = status) }
                        scheduleReconnectIfUnexpected()
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.update {
                    it.copy(
                        lastGattStatusCode = status,
                        statusLabel = "Watch connected · GATT discovery failed (status $status)"
                    )
                }
                return
            }

            val shortServices = gatt.services.map { svc ->
                val full = svc.uuid.toString().uppercase(Locale.US)
                if (full.endsWith("-0000-1000-8000-00805F9B34FB")) {
                    full.substring(4, 8)
                } else {
                    full.take(8)
                }
            }.distinct()

            val hrService = gatt.getService(HEART_RATE_SERVICE_UUID)
            val hrChar = hrService?.getCharacteristic(HEART_RATE_MEASUREMENT_UUID)
            if (hrChar == null) {
                val proprietaryHint = when {
                    shortServices.any { it == "FEE0" || it == "FEE1" } ->
                        "Xiaomi/Amazfit proprietary BLE detected · Use Health Connect Sync or enable HR Broadcast in Zepp/Mi Fitness"
                    shortServices.any { it == "FEEA" || it == "0AF0" || it == "01FF" || it.startsWith("6E40") } ->
                        "Proprietary smartwatch BLE detected · Use Health Connect Sync (NoiseFit/boAt/DaFit) for real watch HR"
                    else ->
                        "Watch has no 0x180D BLE HR broadcast · Use Health Connect Sync or turn on Broadcast HR on watch"
                }
                _connectionState.update {
                    it.copy(
                        hrsServiceFound = false,
                        hrsSubscribed = false,
                        discoveredServiceShortUuids = shortServices,
                        statusLabel = proprietaryHint
                    )
                }
                return
            }

            _connectionState.update {
                it.copy(
                    hrsServiceFound = true,
                    discoveredServiceShortUuids = shortServices,
                    statusLabel = "Found 0x180D HR Service · Subscribing to live BPM..."
                )
            }

            gatt.setCharacteristicNotification(hrChar, true)
            val cccd = hrChar.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG_UUID)
            if (cccd != null) {
                val props = hrChar.properties
                val enableValue = if ((props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else {
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, enableValue)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = enableValue
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
            } else {
                onHrsSubscriptionConfirmed(gatt)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (descriptor.uuid == CLIENT_CHARACTERISTIC_CONFIG_UUID &&
                descriptor.characteristic?.uuid == HEART_RATE_MEASUREMENT_UUID
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    onHrsSubscriptionConfirmed(gatt)
                } else {
                    _connectionState.update {
                        it.copy(
                            hrsSubscribed = false,
                            lastGattStatusCode = status,
                            statusLabel = "Watch HR subscribe error (GATT $status) · Tap Re-Scan HR or check pairing"
                        )
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        private fun onHrsSubscriptionConfirmed(gatt: BluetoothGatt) {
            runCatching { gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED) }
            _connectionState.update {
                it.copy(
                    hrsSubscribed = true,
                    statusLabel = "Subscribed to 0x2A37 · Waiting for watch HR beat..."
                )
            }

            val hrService = gatt.getService(HEART_RATE_SERVICE_UUID)
            // Trigger one read if 0x2A37 also supports READ
            val hrChar = hrService?.getCharacteristic(HEART_RATE_MEASUREMENT_UUID)
            if (hrChar != null && (hrChar.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0) {
                runCatching { gatt.readCharacteristic(hrChar) }
            }

            // If watch exposes 0x2A39 Heart Rate Control Point (Mi Band / Amazfit / Huami), activate continuous PPG
            val controlPoint = hrService?.getCharacteristic(HEART_RATE_CONTROL_POINT_UUID)
            if (controlPoint != null) {
                startContinuousHrControlPointKeepAlive(gatt, controlPoint)
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == HEART_RATE_MEASUREMENT_UUID) {
                handleHeartRateBytes(value)
            }
        }

        @Deprecated("Deprecated in Android 13, retained for API 26-32 BLE compatibility")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                status == BluetoothGatt.GATT_SUCCESS &&
                characteristic.uuid == HEART_RATE_MEASUREMENT_UUID
            ) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value ?: return
                handleHeartRateBytes(bytes)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == HEART_RATE_MEASUREMENT_UUID) {
                handleHeartRateBytes(value)
            }
        }

        @Deprecated("Deprecated in Android 13, retained for API 26-32 BLE compatibility")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                characteristic.uuid == HEART_RATE_MEASUREMENT_UUID
            ) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value ?: return
                handleHeartRateBytes(bytes)
            }
        }
    }

    private fun handleHeartRateBytes(bytes: ByteArray) {
        val parsed = parseBleHeartRateMeasurement(bytes) ?: return
        val count = seq.incrementAndGet()

        _connectionState.update {
            it.copy(
                isConnected = true,
                hrsServiceFound = true,
                hrsSubscribed = true,
                sensorContactDetected = parsed.sensorContactDetected,
                livePacketCount = count,
                lastRealBpm = if (parsed.bpm > 0.0) parsed.bpm else it.lastRealBpm,
                statusLabel = when {
                    parsed.sensorContactDetected == false -> "Watch off wrist · tighten strap"
                    parsed.bpm > 0.0 -> "Watch Live · ${parsed.bpm.toInt()} BPM"
                    else -> "Watch measuring pulse..."
                }
            )
        }

        if (parsed.bpm > 0.0) {
            _packets.tryEmit(
                RawHeartRatePacket(
                    timestampMs = System.currentTimeMillis(),
                    rawBpm = parsed.bpm,
                    source = "WATCH_BLE_HRS",
                    sequenceNumber = count
                )
            )
        }
    }

    private fun isMcubeName(name: String): Boolean {
        return name.contains("mcube", ignoreCase = true) ||
            name.contains("aura", ignoreCase = true)
    }

    private fun isLikelySmartwatch(name: String): Boolean {
        val keywords = listOf(
            "watch", "garmin", "forerunner", "fenix", "venu", "epix", "instinct",
            "galaxy", "pixel", "polar", "wahoo", "tickr", "h10", "h9", "verity",
            "suunto", "coros", "amazfit", "zepp", "whoop", "fitbit", "mi band",
            "smart band", "huawei", "gt", "ticwatch", "oneplus", "oppo", "redmi",
            "noise", "boat", "fire-boltt", "cmf", "nothing", "mcube", "aura",
            "heart", "hrm", "hr", "band", "ring", "oura"
        )
        return keywords.any { name.contains(it, ignoreCase = true) }
    }

    private fun detectMcubeSdkOnClasspath(): Boolean {
        val candidateClasses = listOf(
            "com.mcube.sdk.MCubeSdk",
            "com.mcube.ble.McubeBleManager",
            "com.auraloop.mcube.McubeAdapter"
        )
        return candidateClasses.any { className ->
            runCatching { Class.forName(className) }.isSuccess
        }
    }

    companion object {
        private const val MAX_RECONNECT_ATTEMPTS = 3
        val HEART_RATE_SERVICE_UUID: UUID = UUID.fromString("0000180D-0000-1000-8000-00805f9b34fb")
        val HEART_RATE_MEASUREMENT_UUID: UUID = UUID.fromString("00002A37-0000-1000-8000-00805f9b34fb")
        val HEART_RATE_CONTROL_POINT_UUID: UUID = UUID.fromString("00002A39-0000-1000-8000-00805f9b34fb")
        val CLIENT_CHARACTERISTIC_CONFIG_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        internal fun parseBleHeartRateMeasurement(data: ByteArray): ParsedHrMeasurement? {
            if (data.size < 2) return null
            val flags = data[0].toInt() and 0xFF
            val isUint16 = (flags and 0x01) != 0
            val contactBits = (flags shr 1) and 0x03
            val sensorContact: Boolean? = when (contactBits) {
                0x02 -> false
                0x03 -> true
                else -> null
            }

            val bpm = if (isUint16 && data.size >= 3) {
                val lsb = data[1].toInt() and 0xFF
                val msb = data[2].toInt() and 0xFF
                ((msb shl 8) or lsb).toDouble()
            } else {
                (data[1].toInt() and 0xFF).toDouble()
            }
            return ParsedHrMeasurement(bpm = bpm, sensorContactDetected = sensorContact)
        }
    }
}
