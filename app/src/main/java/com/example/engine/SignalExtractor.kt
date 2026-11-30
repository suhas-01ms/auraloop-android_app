package com.example.engine

import com.example.model.FourteenParameterSnapshot
import com.example.model.ParameterDeltaSnapshot
import com.example.model.RawHeartRatePacket
import com.example.model.WaveformPoint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Biomedical Signal Processing Engine strictly computing Parameters 1–8 and Pre/Post session
 * dynamics (Parameters 11–13) over an O(1) bounded ring buffer (max 300 samples).
 *
 * Strictly adheres to the 14-parameter lock: no HRV/SpO2/RMSSD/SDNN/LF-HF/Poincare metrics.
 */
class SignalExtractor(
    private val maxBufferSamples: Int = MAX_RING_BUFFER_SIZE
) {
    private data class HrSample(
        val timestampMs: Long,
        val rawBpm: Double,
        val smoothedBpm: Double,
        val validRange: Boolean,
        val spikeRejected: Boolean,
        val duringIntervention: Boolean
    )

    private val lock = Any()

    // O(1) bounded ring buffer (ArrayDeque) holding up to 300 samples
    private val ringBuffer = ArrayDeque<HrSample>(maxBufferSamples + 1)

    // Pre-session resting calibration accumulator
    private val baselineCalibrationSamples = ArrayList<Double>(64)
    private var isCalibratingBaseline: Boolean = false
    private var baselineHeartRateBpm: Double = DEFAULT_BASELINE_BPM
    private var baselineMadBpm: Double = 2.5
    private var baselineQualityPercent: Double = 72.0

    // Smoothed HR tracking
    private var emaHrBpm: Double? = null
    private var lastAcceptedHrBpm: Double? = null
    private var lastAcceptedTimestampMs: Long? = null

    // Active 60s intervention session tracking
    private var interventionActive: Boolean = false
    private var interventionStartMs: Long = 0L
    private var interventionPrescribedSec: Int = 60
    private var interventionCompletedSec: Double = 0.0
    private var preSessionHrBpm: Double = DEFAULT_BASELINE_BPM
    private var preSessionSnapshot: FourteenParameterSnapshot? = null
    private var interventionPeakHrBpm: Double = DEFAULT_BASELINE_BPM
    private var interventionPeakTimestampMs: Long = 0L

    // Sustained drop latency tracker (<= Pre_HR - 2.0 BPM sustained >= 5.0 seconds)
    private var sustainedDropStartMs: Long? = null
    private var responseLatencySec: Double? = null
    private var lastResponseMagnitudeBpm: Double = 0.0
    private var lastAdherencePercent: Double = 0.0

    // Subjective parameters mirrored into live snapshot (Parameters 9, 10, 14)
    private var subjectiveStressRating: Int = 6
    private var subjectiveRelaxationRating: Int = 4
    private var perceivedEffectivenessRating: Int = 5

    /**
     * Ingests a raw HR packet in O(1) amortized buffer time, applying physical range clamping
     * (35–210 BPM), >25 BPM/s spike-artifact rejection, EMA smoothing, and computing Parameters 1–8.
     */
    fun ingestPacket(packet: RawHeartRatePacket): FourteenParameterSnapshot = synchronized(lock) {
        val raw = packet.rawBpm
        val ts = packet.timestampMs

        val inPhysicalRange = raw.isFinite() && raw in MIN_VALID_HR_BPM..MAX_VALID_HR_BPM
        val clampedInstantaneous = if (raw.isFinite()) {
            raw.coerceIn(MIN_VALID_HR_BPM, MAX_VALID_HR_BPM)
        } else {
            lastAcceptedHrBpm ?: baselineHeartRateBpm
        }

        // Spike-artifact detector: reject jumps exceeding 25 BPM/s relative to last valid sample
        val prevHr = lastAcceptedHrBpm
        val prevTs = lastAcceptedTimestampMs
        val spikeRejected = if (!inPhysicalRange) {
            true
        } else if (prevHr != null && prevTs != null && ts > prevTs) {
            val dtSec = (ts - prevTs) / 1000.0
            val effectiveDt = max(dtSec, 0.25)
            val slewRateBpmPerSec = abs(clampedInstantaneous - prevHr) / effectiveDt
            slewRateBpmPerSec > MAX_ALLOWED_SLEW_BPM_PER_SEC
        } else {
            false
        }

        val smoothed: Double = if (!spikeRejected) {
            val currentEma = emaHrBpm
            val nextEma = if (currentEma == null) {
                clampedInstantaneous
            } else {
                EMA_ALPHA * clampedInstantaneous + (1.0 - EMA_ALPHA) * currentEma
            }.coerceIn(MIN_VALID_HR_BPM, MAX_VALID_HR_BPM)

            emaHrBpm = nextEma
            lastAcceptedHrBpm = clampedInstantaneous
            lastAcceptedTimestampMs = ts

            if (isCalibratingBaseline) {
                baselineCalibrationSamples.add(clampedInstantaneous)
                recomputeDynamicBaseline()
            }
            nextEma
        } else {
            // Hold previous valid smoothed HR when spike or out-of-range artifact occurs
            (emaHrBpm ?: baselineHeartRateBpm).coerceIn(MIN_VALID_HR_BPM, MAX_VALID_HR_BPM)
        }

        // O(1) push to bounded ring buffer
        if (ringBuffer.size >= maxBufferSamples) {
            ringBuffer.removeFirst()
        }
        ringBuffer.addLast(
            HrSample(
                timestampMs = ts,
                rawBpm = clampedInstantaneous,
                smoothedBpm = smoothed,
                validRange = inPhysicalRange,
                spikeRejected = spikeRejected,
                duringIntervention = interventionActive
            )
        )

        // Update active intervention tracking (adherence, peak, sustained drop response latency)
        if (interventionActive) {
            if (smoothed > interventionPeakHrBpm) {
                interventionPeakHrBpm = smoothed
                interventionPeakTimestampMs = ts
            }
            val elapsedSec = max(0.0, (ts - interventionStartMs) / 1000.0)
            interventionCompletedSec = min(elapsedSec, interventionPrescribedSec.toDouble())
            lastAdherencePercent = computeAdherencePercent(
                completedSeconds = interventionCompletedSec,
                prescribedSeconds = interventionPrescribedSec
            )
            updateResponseLatency(currentSmoothedHr = smoothed, currentTimestampMs = ts)
        }

        buildCurrentSnapshotLocked(ts)
    }

    /**
     * Begins dynamic resting baseline calibration over the pre-session rest window.
     */
    fun startBaselineCalibration() = synchronized(lock) {
        baselineCalibrationSamples.clear()
        isCalibratingBaseline = true
    }

    /**
     * Completes baseline calibration and returns the updated snapshot with Parameter 2 & Parameter 8.
     */
    fun completeBaselineCalibration(): FourteenParameterSnapshot = synchronized(lock) {
        isCalibratingBaseline = false
        if (baselineCalibrationSamples.isEmpty()) {
            // Fall back to recent accepted samples if calibration completed immediately
            val recent = ringBuffer.filter { !it.spikeRejected }.takeLast(15).map { it.smoothedBpm }
            if (recent.isNotEmpty()) {
                baselineCalibrationSamples.addAll(recent)
            }
        }
        recomputeDynamicBaseline()
        val ts = ringBuffer.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
        buildCurrentSnapshotLocked(ts)
    }

    /**
     * Updates subjective intake/post-session parameters (Parameters 9, 10, 14).
     */
    fun updateSubjectiveRatings(
        stressRating: Int? = null,
        relaxationRating: Int? = null,
        perceivedEffectiveness: Int? = null
    ): FourteenParameterSnapshot = synchronized(lock) {
        stressRating?.let { subjectiveStressRating = it.coerceIn(1, 10) }
        relaxationRating?.let { subjectiveRelaxationRating = it.coerceIn(1, 10) }
        perceivedEffectiveness?.let { perceivedEffectivenessRating = it.coerceIn(1, 10) }
        val ts = ringBuffer.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
        buildCurrentSnapshotLocked(ts)
    }

    /**
     * Captures the Pre-Session snapshot and starts active 60s intervention telemetry tracking.
     */
    fun beginInterventionSession(
        prescribedDurationSec: Int = 60,
        startTimestampMs: Long = ringBuffer.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
    ): FourteenParameterSnapshot = synchronized(lock) {
        val pre = buildCurrentSnapshotLocked(startTimestampMs)
        preSessionSnapshot = pre
        preSessionHrBpm = pre.currentHeartRateBpm
        interventionActive = true
        interventionStartMs = startTimestampMs
        interventionPrescribedSec = max(1, prescribedDurationSec)
        interventionCompletedSec = 0.0
        lastAdherencePercent = 0.0
        interventionPeakHrBpm = pre.currentHeartRateBpm
        interventionPeakTimestampMs = startTimestampMs
        sustainedDropStartMs = null
        responseLatencySec = null
        lastResponseMagnitudeBpm = 0.0
        pre
    }

    /**
     * Updates timer-driven elapsed adherence even if a BLE packet hasn't arrived in the current second.
     */
    fun updateInterventionElapsed(completedSeconds: Double) = synchronized(lock) {
        if (interventionActive) {
            interventionCompletedSec = completedSeconds.coerceIn(0.0, interventionPrescribedSec.toDouble())
            lastAdherencePercent = computeAdherencePercent(
                completedSeconds = interventionCompletedSec,
                prescribedSeconds = interventionPrescribedSec
            )
        }
    }

    /**
     * Finalizes the active intervention session, computes Parameter 11 (Adherence),
     * Parameter 12 (Response Magnitude), Parameter 13 (Response Latency), and returns
     * (PreSnapshot, PostSnapshot, ParameterDeltaSnapshot).
     */
    fun finalizeInterventionSession(
        completedSecondsOverride: Double? = null,
        postStressRating: Int? = null,
        postRelaxationRating: Int? = null,
        perceivedEffectiveness: Int? = null
    ): Triple<FourteenParameterSnapshot, FourteenParameterSnapshot, ParameterDeltaSnapshot> = synchronized(lock) {
        postStressRating?.let { subjectiveStressRating = it.coerceIn(1, 10) }
        postRelaxationRating?.let { subjectiveRelaxationRating = it.coerceIn(1, 10) }
        perceivedEffectiveness?.let { perceivedEffectivenessRating = it.coerceIn(1, 10) }

        if (completedSecondsOverride != null) {
            interventionCompletedSec = completedSecondsOverride.coerceIn(0.0, interventionPrescribedSec.toDouble())
        }
        lastAdherencePercent = computeAdherencePercent(
            completedSeconds = interventionCompletedSec,
            prescribedSeconds = interventionPrescribedSec
        )
        interventionActive = false

        val ts = ringBuffer.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
        val pre = preSessionSnapshot ?: buildCurrentSnapshotLocked(ts)
        val rawPost = buildCurrentSnapshotLocked(ts)

        // Parameter 12: Response Magnitude = net Pre vs Post HR shift adjusted by HR Deviation & Recovery Trend
        val netHrDrop = pre.currentHeartRateBpm - rawPost.currentHeartRateBpm
        val deviationRelief = pre.hrDeviationBpm - rawPost.hrDeviationBpm
        val recoveryAdjustment = rawPost.hrRecoveryTrendBpmPerMin.coerceIn(-8.0, 12.0) * 0.25
        lastResponseMagnitudeBpm = (0.60 * netHrDrop) + (0.25 * deviationRelief) + (0.15 * recoveryAdjustment)

        val post = rawPost.copy(
            interventionAdherencePercent = lastAdherencePercent,
            responseMagnitudeBpm = lastResponseMagnitudeBpm,
            responseLatencySec = responseLatencySec,
            subjectiveStressRating = subjectiveStressRating,
            subjectiveRelaxationRating = subjectiveRelaxationRating,
            perceivedEffectivenessRating = perceivedEffectivenessRating
        )

        val deltas = computePrePostDeltas(pre = pre, post = post)
        Triple(pre, post, deltas)
    }

    /**
     * Computes the full Pre-Session vs Post-Session 14-parameter delta snapshot + composite reliability weight.
     */
    fun computePrePostDeltas(
        pre: FourteenParameterSnapshot,
        post: FourteenParameterSnapshot
    ): ParameterDeltaSnapshot {
        val signalWeight = (post.signalQualityConfidencePercent / 100.0).coerceIn(0.0, 1.0)
        val baselineWeight = (post.baselineQualityPercent / 100.0).coerceIn(0.0, 1.0)
        val adherenceWeight = (post.interventionAdherencePercent / 100.0).coerceIn(0.0, 1.0)
        val reliability = (0.40 * signalWeight + 0.30 * baselineWeight + 0.30 * adherenceWeight)
            .coerceIn(0.15, 1.0)

        return ParameterDeltaSnapshot(
            deltaCurrentHeartRateBpm = post.currentHeartRateBpm - pre.currentHeartRateBpm,
            deltaBaselineHeartRateBpm = post.baselineHeartRateBpm - pre.baselineHeartRateBpm,
            deltaHrDeviationBpm = post.hrDeviationBpm - pre.hrDeviationBpm,
            deltaHrDeviationZScore = post.hrDeviationZScore - pre.hrDeviationZScore,
            deltaHrTrendSlopeBpmPerMin = post.hrTrendSlopeBpmPerMin - pre.hrTrendSlopeBpmPerMin,
            deltaHrStabilityPercent = post.hrStabilityPercent - pre.hrStabilityPercent,
            deltaHrRecoveryTrendBpmPerMin = post.hrRecoveryTrendBpmPerMin - pre.hrRecoveryTrendBpmPerMin,
            deltaSignalQualityPercent = post.signalQualityConfidencePercent - pre.signalQualityConfidencePercent,
            deltaBaselineQualityPercent = post.baselineQualityPercent - pre.baselineQualityPercent,
            deltaSubjectiveStress = post.subjectiveStressRating - pre.subjectiveStressRating,
            deltaSubjectiveRelaxation = post.subjectiveRelaxationRating - pre.subjectiveRelaxationRating,
            deltaInterventionAdherencePercent = post.interventionAdherencePercent - pre.interventionAdherencePercent,
            responseMagnitudeBpm = post.responseMagnitudeBpm,
            responseLatencySec = post.responseLatencySec,
            perceivedEffectivenessRating = post.perceivedEffectivenessRating,
            reliabilityWeight = reliability
        )
    }

    /**
     * Returns current snapshot without mutating the ring buffer.
     */
    fun currentSnapshot(): FourteenParameterSnapshot = synchronized(lock) {
        val ts = ringBuffer.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
        buildCurrentSnapshotLocked(ts)
    }

    /**
     * Returns rolling waveform samples (most recent [maxPoints]) for the Compose live chart canvas.
     */
    fun getWaveformWindow(maxPoints: Int = 90): List<WaveformPoint> = synchronized(lock) {
        val slice = if (ringBuffer.size <= maxPoints) {
            ringBuffer.toList()
        } else {
            ringBuffer.toList().takeLast(maxPoints)
        }
        slice.map { sample ->
            WaveformPoint(
                timestampMs = sample.timestampMs,
                smoothedBpm = sample.smoothedBpm,
                instantaneousBpm = sample.rawBpm,
                duringIntervention = sample.duringIntervention,
                spikeRejected = sample.spikeRejected
            )
        }
    }

    fun getBufferSize(): Int = synchronized(lock) { ringBuffer.size }

    fun getBaselineCalibrationSampleCount(): Int = synchronized(lock) { baselineCalibrationSamples.size }

    fun reset() = synchronized(lock) {
        ringBuffer.clear()
        baselineCalibrationSamples.clear()
        isCalibratingBaseline = false
        baselineHeartRateBpm = DEFAULT_BASELINE_BPM
        baselineMadBpm = 2.5
        baselineQualityPercent = 72.0
        emaHrBpm = null
        lastAcceptedHrBpm = null
        lastAcceptedTimestampMs = null
        interventionActive = false
        interventionCompletedSec = 0.0
        preSessionSnapshot = null
        sustainedDropStartMs = null
        responseLatencySec = null
        lastResponseMagnitudeBpm = 0.0
        lastAdherencePercent = 0.0
    }

    // -------------------------------------------------------------------------
    // Internal Biomedical Signal Math
    // -------------------------------------------------------------------------

    private fun buildCurrentSnapshotLocked(timestampMs: Long): FourteenParameterSnapshot {
        val validWindow = ringBuffer.filter { !it.spikeRejected }
        val latest = ringBuffer.lastOrNull()

        val currentHr = (latest?.smoothedBpm ?: baselineHeartRateBpm).coerceIn(MIN_VALID_HR_BPM, MAX_VALID_HR_BPM)
        val instantHr = (latest?.rawBpm ?: currentHr).coerceIn(MIN_VALID_HR_BPM, MAX_VALID_HR_BPM)

        // Parameter 3: HR Deviation (signed BPM + robust Z-deviation)
        val hrDeviation = currentHr - baselineHeartRateBpm
        val robustScale = max(1.5, MAD_TO_SIGMA_SCALE * baselineMadBpm)
        val robustZ = hrDeviation / robustScale

        // Active sliding window for Parameter 4 (OLS slope) & Parameter 5 (MAD stability)
        val activeWindow = validWindow.takeLast(ACTIVE_WINDOW_SAMPLES)

        // Parameter 4: Rolling OLS regression slope (dHR/dt in BPM/min)
        val slopeBpmPerMin = computeOlsSlopeBpmPerMin(activeWindow)

        // Parameter 5: Inverse MAD Stability: 100 * clip(1 - MAD / median, 0, 1)
        val stabilityPercent = computeMadStabilityPercent(activeWindow.map { it.smoothedBpm })

        // Parameter 6: Post-peak / active-intervention deceleration rate (BPM/min, positive = recovering/cooling)
        val recoveryTrendBpmPerMin = computeRecoveryTrendBpmPerMin(validWindow)

        // Parameter 7: Composite Signal Quality / Confidence (0–100%)
        val signalQuality = computeSignalQualityPercent(ringBuffer.takeLast(QUALITY_WINDOW_SAMPLES))

        // Live preview of Response Magnitude during an active session
        val liveResponseMag = if (interventionActive) {
            val pre = preSessionSnapshot
            if (pre != null) {
                val netDrop = pre.currentHeartRateBpm - currentHr
                val devRelief = pre.hrDeviationBpm - hrDeviation
                val recAdj = recoveryTrendBpmPerMin.coerceIn(-8.0, 12.0) * 0.25
                (0.60 * netDrop) + (0.25 * devRelief) + (0.15 * recAdj)
            } else {
                lastResponseMagnitudeBpm
            }
        } else {
            lastResponseMagnitudeBpm
        }

        return FourteenParameterSnapshot(
            timestampMs = timestampMs,
            currentHeartRateBpm = currentHr,
            instantaneousHeartRateBpm = instantHr,
            baselineHeartRateBpm = baselineHeartRateBpm,
            hrDeviationBpm = hrDeviation,
            hrDeviationZScore = robustZ,
            hrTrendSlopeBpmPerMin = slopeBpmPerMin,
            hrStabilityPercent = stabilityPercent,
            hrRecoveryTrendBpmPerMin = recoveryTrendBpmPerMin,
            signalQualityConfidencePercent = signalQuality,
            baselineQualityPercent = baselineQualityPercent,
            subjectiveStressRating = subjectiveStressRating,
            subjectiveRelaxationRating = subjectiveRelaxationRating,
            interventionAdherencePercent = lastAdherencePercent,
            responseMagnitudeBpm = liveResponseMag,
            responseLatencySec = responseLatencySec,
            perceivedEffectivenessRating = perceivedEffectivenessRating
        )
    }

    /**
     * Parameter 2 & Parameter 8:
     * Dynamic resting baseline mean + Baseline Quality from completeness and low dispersion.
     */
    private fun recomputeDynamicBaseline() {
        if (baselineCalibrationSamples.isEmpty()) return
        val sorted = baselineCalibrationSamples.sorted()
        val n = sorted.size

        // 10% trimmed mean when enough samples exist to resist isolated motion outliers
        val trim = if (n >= 10) (n * 0.1).toInt() else 0
        val core = sorted.subList(trim, n - trim)
        baselineHeartRateBpm = core.average().coerceIn(MIN_VALID_HR_BPM, MAX_VALID_HR_BPM)

        val med = computeMedian(sorted)
        val mad = computeMad(sorted, med)
        baselineMadBpm = max(0.8, mad)

        val completenessScore = (n.toDouble() / TARGET_BASELINE_SAMPLES).coerceIn(0.0, 1.0)
        val lowDispersionScore = (1.0 - (mad / 10.0)).coerceIn(0.0, 1.0)
        baselineQualityPercent = (100.0 * (0.55 * completenessScore + 0.45 * lowDispersionScore))
            .coerceIn(0.0, 100.0)
    }

    /**
     * Parameter 4: Exact Ordinary Least Squares (OLS) slope dHR/dt in BPM/min.
     */
    private fun computeOlsSlopeBpmPerMin(samples: List<HrSample>): Double {
        if (samples.size < 3) return 0.0
        val t0 = samples.first().timestampMs
        val n = samples.size.toDouble()
        var sumT = 0.0
        var sumY = 0.0
        for (s in samples) {
            val tSec = (s.timestampMs - t0) / 1000.0
            sumT += tSec
            sumY += s.smoothedBpm
        }
        val meanT = sumT / n
        val meanY = sumY / n
        var cov = 0.0
        var varT = 0.0
        for (s in samples) {
            val dt = ((s.timestampMs - t0) / 1000.0) - meanT
            val dy = s.smoothedBpm - meanY
            cov += dt * dy
            varT += dt * dt
        }
        if (varT < 1e-6) return 0.0
        val slopeBpmPerSec = cov / varT
        return (slopeBpmPerSec * 60.0).coerceIn(-60.0, 60.0)
    }

    /**
     * Parameter 5: Rolling stability index (0–100%) using inverse Median Absolute Deviation:
     * 100 * clip(1 - MAD / median, 0, 1).
     */
    private fun computeMadStabilityPercent(values: List<Double>): Double {
        if (values.size < 2) return 100.0
        val sorted = values.sorted()
        val median = computeMedian(sorted)
        if (median <= 1e-6) return 0.0
        val mad = computeMad(sorted, median)
        val stability = (1.0 - (mad / median)).coerceIn(0.0, 1.0)
        return stability * 100.0
    }

    /**
     * Parameter 6: Post-peak / active-intervention deceleration rate in BPM/min.
     * Positive values denote autonomic deceleration (HR recovering downward from peak);
     * negative values denote ongoing cardiac acceleration.
     */
    private fun computeRecoveryTrendBpmPerMin(validWindow: List<HrSample>): Double {
        if (validWindow.size < 4) return 0.0
        val relevant = if (interventionActive) {
            validWindow.filter { it.timestampMs >= interventionStartMs }
        } else {
            validWindow.takeLast(RECOVERY_WINDOW_SAMPLES)
        }
        if (relevant.size < 3) return 0.0

        // Locate peak sample in the relevant recovery window
        var peakIdx = 0
        var peakHr = Double.NEGATIVE_INFINITY
        for (i in relevant.indices) {
            if (relevant[i].smoothedBpm >= peakHr) {
                peakHr = relevant[i].smoothedBpm
                peakIdx = i
            }
        }

        val postPeak = relevant.subList(peakIdx, relevant.size)
        return if (postPeak.size >= 3) {
            // Negate post-peak OLS slope so downward HR trend produces positive deceleration rate
            (-computeOlsSlopeBpmPerMin(postPeak)).coerceIn(-45.0, 45.0)
        } else {
            // Peak is still at the tail -> report negated overall window slope
            (-computeOlsSlopeBpmPerMin(relevant)).coerceIn(-45.0, 45.0)
        }
    }

    /**
     * Parameter 7: Live stream Signal Quality / Confidence (0–100%) combining:
     * - Physical range validity (35–210 BPM)
     * - >25 BPM/s spike-artifact acceptance rate
     * - Packet arrival cadence consistency vs nominal 1Hz cadence
     */
    private fun computeSignalQualityPercent(recent: List<HrSample>): Double {
        if (recent.isEmpty()) return 0.0
        val validRangeRatio = recent.count { it.validRange }.toDouble() / recent.size
        val nonSpikeRatio = recent.count { !it.spikeRejected }.toDouble() / recent.size

        val cadenceScore = if (recent.size < 2) {
            1.0
        } else {
            var goodIntervals = 0
            val totalIntervals = recent.size - 1
            for (i in 1 until recent.size) {
                val dtMs = recent[i].timestampMs - recent[i - 1].timestampMs
                if (dtMs in 200L..2500L) {
                    goodIntervals++
                }
            }
            goodIntervals.toDouble() / totalIntervals
        }

        val composite = (0.40 * validRangeRatio) + (0.35 * nonSpikeRatio) + (0.25 * cadenceScore)
        return (composite * 100.0).coerceIn(0.0, 100.0)
    }

    /**
     * Parameter 13: Response Latency — elapsed seconds from intervention start until
     * sustained HR drop (<= Pre_HR - 2.0 BPM sustained for >= 5.0 seconds).
     */
    private fun updateResponseLatency(currentSmoothedHr: Double, currentTimestampMs: Long) {
        if (responseLatencySec != null) return // Already achieved & locked for this session
        val thresholdHr = preSessionHrBpm - RESPONSE_DROP_THRESHOLD_BPM

        if (currentSmoothedHr <= thresholdHr) {
            val dropStart = sustainedDropStartMs
            if (dropStart == null) {
                sustainedDropStartMs = currentTimestampMs
            } else {
                val sustainedSec = (currentTimestampMs - dropStart) / 1000.0
                if (sustainedSec >= RESPONSE_SUSTAINED_SECONDS) {
                    val onsetElapsedSec = max(0.0, (dropStart - interventionStartMs) / 1000.0)
                    responseLatencySec = onsetElapsedSec
                }
            }
        } else {
            // Reset sustained drop timer if HR rebounds above threshold before 5s confirmation
            sustainedDropStartMs = null
        }
    }

    private fun computeAdherencePercent(completedSeconds: Double, prescribedSeconds: Int): Double {
        if (prescribedSeconds <= 0) return 0.0
        return ((completedSeconds / prescribedSeconds.toDouble()).coerceIn(0.0, 1.0) * 100.0)
    }

    private fun computeMedian(sorted: List<Double>): Double {
        if (sorted.isEmpty()) return 0.0
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    private fun computeMad(sorted: List<Double>, median: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val absDevs = sorted.map { abs(it - median) }.sorted()
        return computeMedian(absDevs)
    }

    companion object {
        const val MAX_RING_BUFFER_SIZE = 300
        const val MIN_VALID_HR_BPM = 35.0
        const val MAX_VALID_HR_BPM = 210.0
        const val MAX_ALLOWED_SLEW_BPM_PER_SEC = 25.0
        const val DEFAULT_BASELINE_BPM = 68.0
        const val TARGET_BASELINE_SAMPLES = 15
        const val ACTIVE_WINDOW_SAMPLES = 30
        const val RECOVERY_WINDOW_SAMPLES = 60
        const val QUALITY_WINDOW_SAMPLES = 20
        const val RESPONSE_DROP_THRESHOLD_BPM = 2.0
        const val RESPONSE_SUSTAINED_SECONDS = 5.0
        private const val EMA_ALPHA = 0.35
        private const val MAD_TO_SIGMA_SCALE = 1.4826
    }
}
