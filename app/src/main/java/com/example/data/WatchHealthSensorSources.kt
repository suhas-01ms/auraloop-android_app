package com.example.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.example.model.RawHeartRatePacket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.atomic.AtomicLong

data class HealthConnectStatus(
    val sdkAvailable: Boolean = false,
    val providerUpdateRequired: Boolean = false,
    val hasReadPermission: Boolean = false,
    val isSyncing: Boolean = false,
    val sampleCount: Long = 0L,
    val lastBpm: Double? = null,
    val lastSampleTimeMs: Long? = null,
    val sourceAppLabel: String? = null,
    val statusMessage: String = "Sync smartwatch HR from Samsung Health, Fitbit, Zepp, Mi Fitness, NoiseFit, boAt, or Google Fit"
)

data class HardwareSensorStatus(
    val isSensorPresentOnDevice: Boolean = false,
    val hasPermission: Boolean = false,
    val isListening: Boolean = false,
    val lastBpm: Double? = null,
    val sampleCount: Long = 0L,
    val statusMessage: String = "No built-in optical HR sensor on this phone"
)

/**
 * Real-time Android Health Connect Heart Rate bridge.
 *
 * Most consumer smartwatches (Samsung Galaxy Watch, Pixel Watch, Fitbit, Noise, boAt, Fire-Boltt,
 * Mi Band, Amazfit, OnePlus Watch, Garmin) do not expose standard BLE 0x180D while paired to their
 * companion app, and instead write optical heart rate samples to Android Health Connect.
 * This source reads those real HeartRateRecord samples and feeds them directly into SignalExtractor.
 */
class HealthConnectHeartRateSource(
    private val context: Context
) {
    private val _status = MutableStateFlow(HealthConnectStatus())
    val status: StateFlow<HealthConnectStatus> = _status.asStateFlow()

    private val _packets = MutableSharedFlow<RawHeartRatePacket>(extraBufferCapacity = 64)
    val packets: SharedFlow<RawHeartRatePacket> = _packets.asSharedFlow()

    private val seq = AtomicLong(0L)
    private var pollJob: Job? = null

    @Volatile
    private var lastEmittedSampleEpochMs: Long = 0L

    val requiredPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(HeartRateRecord::class)
    )

    suspend fun refreshStatus(): HealthConnectStatus {
        val sdkStatus = runCatching { HealthConnectClient.getSdkStatus(context) }
            .getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)

        if (sdkStatus == HealthConnectClient.SDK_UNAVAILABLE) {
            val next = _status.value.copy(
                sdkAvailable = false,
                providerUpdateRequired = false,
                hasReadPermission = false,
                isSyncing = false,
                statusMessage = "Health Connect is not available on this device"
            )
            _status.value = next
            return next
        }

        if (sdkStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
            val next = _status.value.copy(
                sdkAvailable = false,
                providerUpdateRequired = true,
                hasReadPermission = false,
                isSyncing = false,
                statusMessage = "Install or update Health Connect from Google Play to sync your watch"
            )
            _status.value = next
            return next
        }

        val granted = runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            client.permissionController.getGrantedPermissions()
        }.getOrDefault(emptySet())

        val hasPerm = granted.containsAll(requiredPermissions)
        val next = _status.value.copy(
            sdkAvailable = true,
            providerUpdateRequired = false,
            hasReadPermission = hasPerm,
            statusMessage = when {
                !hasPerm -> "Grant Health Connect Heart Rate permission to read your smartwatch"
                _status.value.isSyncing && _status.value.sampleCount > 0 ->
                    "Health Connect Live · ${_status.value.lastBpm?.toInt() ?: 0} BPM"
                else -> "Health Connect ready · Tap Sync Now to read smartwatch HR"
            }
        )
        _status.value = next
        return next
    }

    fun startSyncing(scope: CoroutineScope) {
        pollJob?.cancel()
        pollJob = scope.launch(Dispatchers.IO) {
            val current = refreshStatus()
            if (!current.sdkAvailable || !current.hasReadPermission) return@launch

            _status.update {
                it.copy(
                    isSyncing = true,
                    statusMessage = "Reading smartwatch Heart Rate from Health Connect..."
                )
            }

            // Initial pull checks last 24h so recent smartwatch beats populate immediately
            pullLatestSamples(initialBackfill = true)

            // Continuous 5-second live polling for fresh smartwatch heart rate updates
            while (isActive) {
                delay(5_000L)
                pullLatestSamples(initialBackfill = false)
            }
        }
    }

    fun stopSyncing() {
        pollJob?.cancel()
        pollJob = null
        _status.update { it.copy(isSyncing = false) }
    }

    suspend fun pullLatestSamples(initialBackfill: Boolean = false): Int {
        val current = refreshStatus()
        if (!current.sdkAvailable || !current.hasReadPermission) return 0

        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val now = Instant.now()
            val start = if (initialBackfill || lastEmittedSampleEpochMs == 0L) {
                now.minus(24, ChronoUnit.HOURS)
            } else {
                Instant.ofEpochMilli((lastEmittedSampleEpochMs - 60_000L).coerceAtLeast(0L))
            }

            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = HeartRateRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, now)
                )
            )

            data class FlattenedSample(
                val epochMs: Long,
                val bpm: Double,
                val originPackage: String
            )

            val flattened = response.records.flatMap { record ->
                val pkg = record.metadata.dataOrigin.packageName
                record.samples.map { s ->
                    FlattenedSample(
                        epochMs = s.time.toEpochMilli(),
                        bpm = s.beatsPerMinute.toDouble(),
                        originPackage = pkg
                    )
                }
            }.sortedBy { it.epochMs }

            if (flattened.isEmpty()) {
                _status.update {
                    it.copy(
                        statusMessage = "Connected to Health Connect · No watch HR records found in last 24h (open your watch companion app to sync)"
                    )
                }
                return@runCatching 0
            }

            // On initial backfill, feed up to the latest 30 real samples so waveform & baseline lock in immediately
            val freshSamples = if (lastEmittedSampleEpochMs == 0L) {
                flattened.takeLast(30)
            } else {
                flattened.filter { it.epochMs > lastEmittedSampleEpochMs }
            }

            var emittedCount = 0
            for (sample in freshSamples) {
                if (sample.bpm in 30.0..230.0) {
                    val count = seq.incrementAndGet()
                    lastEmittedSampleEpochMs = maxOf(lastEmittedSampleEpochMs, sample.epochMs)
                    _packets.tryEmit(
                        RawHeartRatePacket(
                            timestampMs = sample.epochMs,
                            rawBpm = sample.bpm,
                            source = "HEALTH_CONNECT_WATCH",
                            sequenceNumber = count
                        )
                    )
                    emittedCount++
                }
            }

            val latest = flattened.last()
            val friendlyOrigin = friendlySourceName(latest.originPackage)
            val ageMinutes = ((System.currentTimeMillis() - latest.epochMs) / 60_000L).coerceAtLeast(0L)
            val ageText = when {
                ageMinutes < 1L -> "just now"
                ageMinutes < 60L -> "${ageMinutes}m ago"
                else -> "${ageMinutes / 60L}h ago"
            }

            _status.update {
                it.copy(
                    isSyncing = true,
                    sampleCount = seq.get(),
                    lastBpm = latest.bpm,
                    lastSampleTimeMs = latest.epochMs,
                    sourceAppLabel = friendlyOrigin,
                    statusMessage = "Health Connect ($friendlyOrigin) · ${latest.bpm.toInt()} BPM ($ageText)"
                )
            }
            emittedCount
        }.onFailure { err ->
            _status.update {
                it.copy(statusMessage = "Health Connect read error: ${err.message ?: "check permissions"}")
            }
        }.getOrDefault(0)
    }

    private fun friendlySourceName(packageName: String): String {
        val lower = packageName.lowercase()
        return when {
            lower.contains("shealth") || lower.contains("samsung") -> "Samsung Health"
            lower.contains("fitbit") -> "Fitbit"
            lower.contains("huami") || lower.contains("zepp") -> "Zepp / Amazfit"
            lower.contains("xiaomi") || lower.contains("mi.health") -> "Mi Fitness"
            lower.contains("garmin") -> "Garmin Connect"
            lower.contains("noise") -> "NoiseFit"
            lower.contains("boat") -> "boAt Crest"
            lower.contains("heytap") || lower.contains("oneplus") || lower.contains("ohealth") -> "OHealth"
            lower.contains("huawei") -> "Huawei Health"
            lower.contains("google.android.apps.fitness") -> "Google Fit"
            lower.contains("whoop") -> "WHOOP"
            lower.contains("oura") -> "Oura"
            else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}

/**
 * Direct Android Hardware Optical Heart Rate Sensor (`Sensor.TYPE_HEART_RATE`).
 * Active on Wear OS smartwatches and phones equipped with a built-in optical PPG sensor.
 */
class HardwareHeartRateSensorSource(
    private val context: Context
) : SensorEventListener {

    private val sensorManager: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val heartRateSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)

    private val seq = AtomicLong(0L)

    private val _status = MutableStateFlow(
        HardwareSensorStatus(
            isSensorPresentOnDevice = heartRateSensor != null,
            hasPermission = hasBodySensorsPermission(),
            isListening = false,
            statusMessage = if (heartRateSensor != null) {
                "Built-in optical HR sensor detected (${heartRateSensor.name})"
            } else {
                "No built-in optical HR sensor on this phone"
            }
        )
    )
    val status: StateFlow<HardwareSensorStatus> = _status.asStateFlow()

    private val _packets = MutableSharedFlow<RawHeartRatePacket>(extraBufferCapacity = 64)
    val packets: SharedFlow<RawHeartRatePacket> = _packets.asSharedFlow()

    fun hasBodySensorsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.BODY_SENSORS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun start(): Boolean {
        val sensor = heartRateSensor ?: return false
        val mgr = sensorManager ?: return false
        if (!hasBodySensorsPermission()) {
            _status.update {
                it.copy(
                    hasPermission = false,
                    isListening = false,
                    statusMessage = "Grant Body Sensors permission to read device HR sensor"
                )
            }
            return false
        }
        val registered = runCatching {
            mgr.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }.getOrDefault(false)
        _status.update {
            it.copy(
                hasPermission = true,
                isListening = registered,
                statusMessage = if (registered) {
                    "Listening to built-in HR sensor (${sensor.name})..."
                } else {
                    "Unable to start built-in HR sensor"
                }
            )
        }
        return registered
    }

    fun stop() {
        runCatching { sensorManager?.unregisterListener(this) }
        _status.update { it.copy(isListening = false) }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val bpm = event?.values?.firstOrNull()?.toDouble() ?: return
        if (bpm in 30.0..230.0) {
            val count = seq.incrementAndGet()
            _packets.tryEmit(
                RawHeartRatePacket(
                    timestampMs = System.currentTimeMillis(),
                    rawBpm = bpm,
                    source = "DEVICE_HR_SENSOR",
                    sequenceNumber = count
                )
            )
            _status.update {
                it.copy(
                    isListening = true,
                    lastBpm = bpm,
                    sampleCount = count,
                    statusMessage = "Built-in HR Sensor Live · ${bpm.toInt()} BPM"
                )
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }
}
