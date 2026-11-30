package com.example.model

import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Strictly locked catalog of the 14 AuraLoop parameters.
 * No additional biometric or autonomic metrics may be added outside this enum.
 */
@Serializable
enum class ParameterGroup(val displayName: String) {
    LIVE_TELEMETRY("Group A · Live Heart Rate & Signal Telemetry"),
    SUBJECTIVE_AND_INTERVENTION("Group B · Subjective State & Closed-Loop Intervention")
}

@Serializable
enum class ParameterId(
    val index: Int,
    val label: String,
    val unit: String,
    val group: ParameterGroup
) {
    CURRENT_HEART_RATE(
        index = 1,
        label = "Current Heart Rate",
        unit = "BPM",
        group = ParameterGroup.LIVE_TELEMETRY
    ),
    BASELINE_HEART_RATE(
        index = 2,
        label = "Baseline Heart Rate",
        unit = "BPM",
        group = ParameterGroup.LIVE_TELEMETRY
    ),
    HR_DEVIATION(
        index = 3,
        label = "HR Deviation",
        unit = "BPM / Z",
        group = ParameterGroup.LIVE_TELEMETRY
    ),
    HR_TREND_SLOPE(
        index = 4,
        label = "HR Trend / Slope",
        unit = "BPM/min",
        group = ParameterGroup.LIVE_TELEMETRY
    ),
    HR_STABILITY(
        index = 5,
        label = "HR Stability",
        unit = "%",
        group = ParameterGroup.LIVE_TELEMETRY
    ),
    HR_RECOVERY_TREND(
        index = 6,
        label = "HR Recovery Trend",
        unit = "BPM/min",
        group = ParameterGroup.LIVE_TELEMETRY
    ),
    SIGNAL_QUALITY_CONFIDENCE(
        index = 7,
        label = "Signal Quality / Confidence",
        unit = "%",
        group = ParameterGroup.LIVE_TELEMETRY
    ),
    BASELINE_QUALITY(
        index = 8,
        label = "Baseline Quality",
        unit = "%",
        group = ParameterGroup.LIVE_TELEMETRY
    ),
    SUBJECTIVE_STRESS_RATING(
        index = 9,
        label = "Subjective Stress Rating",
        unit = "/10",
        group = ParameterGroup.SUBJECTIVE_AND_INTERVENTION
    ),
    SUBJECTIVE_RELAXATION_RATING(
        index = 10,
        label = "Subjective Relaxation / State Rating",
        unit = "/10",
        group = ParameterGroup.SUBJECTIVE_AND_INTERVENTION
    ),
    INTERVENTION_ADHERENCE(
        index = 11,
        label = "Intervention Adherence",
        unit = "%",
        group = ParameterGroup.SUBJECTIVE_AND_INTERVENTION
    ),
    RESPONSE_MAGNITUDE(
        index = 12,
        label = "Response Magnitude",
        unit = "BPM",
        group = ParameterGroup.SUBJECTIVE_AND_INTERVENTION
    ),
    RESPONSE_LATENCY(
        index = 13,
        label = "Response Latency",
        unit = "s",
        group = ParameterGroup.SUBJECTIVE_AND_INTERVENTION
    ),
    PERCEIVED_INTERVENTION_EFFECTIVENESS(
        index = 14,
        label = "Perceived Intervention Effectiveness",
        unit = "/10",
        group = ParameterGroup.SUBJECTIVE_AND_INTERVENTION
    )
}

/**
 * Discrete root-cause hypotheses tracked by the on-device Bayesian inference engine.
 */
@Serializable
enum class Hypothesis(
    val code: String,
    val displayName: String,
    val shortName: String,
    val clinicalDescription: String
) {
    H1_ACUTE_SYMPATHETIC_STRESS(
        code = "H1_ACUTE_SYMPATHETIC_STRESS",
        displayName = "Acute Sympathetic Stress",
        shortName = "Acute Stress",
        clinicalDescription = "Phasic sympathetic arousal with elevated HR deviation and rapid responsiveness to vagal down-regulation."
    ),
    H2_AUTONOMIC_FATIGUE_DEPLETION(
        code = "H2_AUTONOMIC_FATIGUE_DEPLETION",
        displayName = "Autonomic Fatigue / Depletion",
        shortName = "Fatigue / Depletion",
        clinicalDescription = "Blunted autonomic reactivity with sluggish HR recovery trend and slow or attenuated response latency."
    ),
    H3_REGULATED_BASELINE(
        code = "H3_REGULATED_BASELINE",
        displayName = "Regulated Baseline",
        shortName = "Regulated Baseline",
        clinicalDescription = "Homeostatic resting tone characterized by minimal HR deviation, high stability, and low subjective strain."
    )
}

/**
 * Four micro-intervention arms evaluated by the Multi-Armed Bandit.
 */
@Serializable
enum class InterventionArm(
    val id: String,
    val title: String,
    val shortTitle: String,
    val durationSeconds: Int,
    val modalityTag: String,
    val cadenceSummary: String,
    val protocolSteps: List<String>
) {
    PACED_BREATHING_478(
        id = "paced_breathing_478",
        title = "4-7-8 Paced Breathing (60s)",
        shortTitle = "4-7-8 Breathing",
        durationSeconds = 60,
        modalityTag = "BREATHING",
        cadenceSummary = "Inhale 4s · Hold 7s · Exhale 8s",
        protocolSteps = listOf(
            "Inhale quietly through your nose for 4 seconds.",
            "Hold your breath gently for 7 seconds without tension.",
            "Exhale steadily through pursed lips for 8 seconds.",
            "Repeat 3 complete cycles while keeping shoulders relaxed."
        )
    ),
    BOX_BREATHING_4444(
        id = "box_breathing_4444",
        title = "Box Breathing 4-4-4-4 (60s)",
        shortTitle = "Box Breathing",
        durationSeconds = 60,
        modalityTag = "BREATHING",
        cadenceSummary = "Inhale 4s · Hold 4s · Exhale 4s · Hold 4s",
        protocolSteps = listOf(
            "Inhale smoothly through the nose for 4 seconds.",
            "Pause comfortably at the top for 4 seconds.",
            "Exhale evenly for 4 seconds.",
            "Rest empty for 4 seconds and repeat for 60 seconds."
        )
    ),
    VISUAL_DECOMPRESSION(
        id = "visual_decompression",
        title = "Visual Decompression (60s)",
        shortTitle = "Visual Decompression",
        durationSeconds = 60,
        modalityTag = "SENSORY",
        cadenceSummary = "Panoramic Gaze · Soft Horizon Focus",
        protocolSteps = listOf(
            "Shift gaze away from near focus toward a distant point.",
            "Widen your peripheral awareness to the left and right edges.",
            "Soften brow and jaw while letting blinks occur naturally.",
            "Maintain panoramic visual field steadily for 60 seconds."
        )
    ),
    GUIDED_MUSCULAR_REST(
        id = "guided_muscular_rest",
        title = "Guided Muscular Rest (60s)",
        shortTitle = "Muscular Rest",
        durationSeconds = 60,
        modalityTag = "SOMATIC",
        cadenceSummary = "Jaw · Shoulders · Forearms · Hands Release",
        protocolSteps = listOf(
            "Unclench your jaw and let the tongue rest off the palate.",
            "Drop both shoulders down by two centimeters on exhale.",
            "Release tension through forearms, wrists, and open palms.",
            "Hold stillness and scan for residual micro-tension for 60s."
        )
    );

    companion object {
        fun fromId(id: String): InterventionArm? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

@Serializable
enum class BanditMode(val displayName: String) {
    THOMPSON_SAMPLING("Thompson Sampling"),
    UCB1("UCB1")
}

@Serializable
enum class TelemetrySourceMode(val badgeLabel: String) {
    SIMULATOR("SIM"),
    BLE_WRISTBAND("BLE"),
    LAN_BRIDGE("LAN")
}

@Serializable
enum class SimulatorScenario(val displayName: String, val targetBpm: Double) {
    REST_STATE("Rest State", 64.0),
    ACUTE_STRESS("Acute Stress", 98.0),
    ACTIVE_RECOVERY("Active Recovery", 74.0)
}

@Serializable
enum class SessionPhase(val displayLabel: String) {
    IDLE("Monitoring"),
    CALIBRATING_BASELINE("Calibrating Baseline"),
    INTERVENTION_ACTIVE("60s Session Active"),
    AWAITING_POST_CHECKIN("Awaiting Post-Session Update"),
    CONVERGED("Hypothesis Converged")
}

/**
 * Single incoming HR packet from BLE/mcube-sdk, physiological simulator, or LAN replay.
 */
@Serializable
data class RawHeartRatePacket(
    val timestampMs: Long,
    val rawBpm: Double,
    val source: String,
    val sequenceNumber: Long
)

/**
 * Point rendered on the Tab 1 live waveform canvas.
 */
@Serializable
data class WaveformPoint(
    val timestampMs: Long,
    val smoothedBpm: Double,
    val instantaneousBpm: Double,
    val duringIntervention: Boolean,
    val spikeRejected: Boolean
)

/**
 * Row model strictly corresponding to one of the 14 locked parameters for UI & CSV inspection.
 */
@Serializable
data class ParameterDisplayRow(
    val id: ParameterId,
    val formattedValue: String,
    val numericValue: Double?,
    val formattedShift: String?
)

/**
 * Snapshot of strictly the 14 AuraLoop parameters at a point in time.
 */
@Serializable
data class FourteenParameterSnapshot(
    val timestampMs: Long = 0L,
    // Group A — Live Heart Rate & Signal Telemetry (Parameters 1–8)
    val currentHeartRateBpm: Double = 72.0,
    val instantaneousHeartRateBpm: Double = 72.0,
    val baselineHeartRateBpm: Double = 68.0,
    val hrDeviationBpm: Double = 4.0,
    val hrDeviationZScore: Double = 0.0,
    val hrTrendSlopeBpmPerMin: Double = 0.0,
    val hrStabilityPercent: Double = 94.0,
    val hrRecoveryTrendBpmPerMin: Double = 0.0,
    val signalQualityConfidencePercent: Double = 98.0,
    val baselineQualityPercent: Double = 85.0,
    // Group B — Subjective State & Closed-Loop Intervention (Parameters 9–14)
    val subjectiveStressRating: Int = 5,
    val subjectiveRelaxationRating: Int = 5,
    val interventionAdherencePercent: Double = 0.0,
    val responseMagnitudeBpm: Double = 0.0,
    val responseLatencySec: Double? = null,
    val perceivedEffectivenessRating: Int = 5
) {
    fun toLockedParameterRows(deltas: ParameterDeltaSnapshot? = null): List<ParameterDisplayRow> {
        fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
        fun fmtSigned1(v: Double): String = String.format(Locale.US, "%+.1f", v)

        return listOf(
            ParameterDisplayRow(
                id = ParameterId.CURRENT_HEART_RATE,
                formattedValue = "${fmt1(currentHeartRateBpm)} BPM",
                numericValue = currentHeartRateBpm,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaCurrentHeartRateBpm)} BPM" }
            ),
            ParameterDisplayRow(
                id = ParameterId.BASELINE_HEART_RATE,
                formattedValue = "${fmt1(baselineHeartRateBpm)} BPM",
                numericValue = baselineHeartRateBpm,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaBaselineHeartRateBpm)} BPM" }
            ),
            ParameterDisplayRow(
                id = ParameterId.HR_DEVIATION,
                formattedValue = "${fmtSigned1(hrDeviationBpm)} BPM (Z ${fmtSigned1(hrDeviationZScore)})",
                numericValue = hrDeviationBpm,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaHrDeviationBpm)} BPM" }
            ),
            ParameterDisplayRow(
                id = ParameterId.HR_TREND_SLOPE,
                formattedValue = "${fmtSigned1(hrTrendSlopeBpmPerMin)} BPM/min",
                numericValue = hrTrendSlopeBpmPerMin,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaHrTrendSlopeBpmPerMin)} BPM/min" }
            ),
            ParameterDisplayRow(
                id = ParameterId.HR_STABILITY,
                formattedValue = "${fmt1(hrStabilityPercent)}%",
                numericValue = hrStabilityPercent,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaHrStabilityPercent)}%" }
            ),
            ParameterDisplayRow(
                id = ParameterId.HR_RECOVERY_TREND,
                formattedValue = "${fmtSigned1(hrRecoveryTrendBpmPerMin)} BPM/min",
                numericValue = hrRecoveryTrendBpmPerMin,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaHrRecoveryTrendBpmPerMin)} BPM/min" }
            ),
            ParameterDisplayRow(
                id = ParameterId.SIGNAL_QUALITY_CONFIDENCE,
                formattedValue = "${fmt1(signalQualityConfidencePercent)}%",
                numericValue = signalQualityConfidencePercent,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaSignalQualityPercent)}%" }
            ),
            ParameterDisplayRow(
                id = ParameterId.BASELINE_QUALITY,
                formattedValue = "${fmt1(baselineQualityPercent)}%",
                numericValue = baselineQualityPercent,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaBaselineQualityPercent)}%" }
            ),
            ParameterDisplayRow(
                id = ParameterId.SUBJECTIVE_STRESS_RATING,
                formattedValue = "$subjectiveStressRating / 10",
                numericValue = subjectiveStressRating.toDouble(),
                formattedShift = deltas?.let { String.format(Locale.US, "%+d", it.deltaSubjectiveStress) }
            ),
            ParameterDisplayRow(
                id = ParameterId.SUBJECTIVE_RELAXATION_RATING,
                formattedValue = "$subjectiveRelaxationRating / 10",
                numericValue = subjectiveRelaxationRating.toDouble(),
                formattedShift = deltas?.let { String.format(Locale.US, "%+d", it.deltaSubjectiveRelaxation) }
            ),
            ParameterDisplayRow(
                id = ParameterId.INTERVENTION_ADHERENCE,
                formattedValue = "${fmt1(interventionAdherencePercent)}%",
                numericValue = interventionAdherencePercent,
                formattedShift = deltas?.let { "${fmtSigned1(it.deltaInterventionAdherencePercent)}%" }
            ),
            ParameterDisplayRow(
                id = ParameterId.RESPONSE_MAGNITUDE,
                formattedValue = "${fmtSigned1(responseMagnitudeBpm)} BPM",
                numericValue = responseMagnitudeBpm,
                formattedShift = deltas?.let { "${fmtSigned1(it.responseMagnitudeBpm)} BPM" }
            ),
            ParameterDisplayRow(
                id = ParameterId.RESPONSE_LATENCY,
                formattedValue = responseLatencySec?.let { "${fmt1(it)} s" } ?: "Not met",
                numericValue = responseLatencySec,
                formattedShift = deltas?.responseLatencySec?.let { "${fmt1(it)} s onset" }
            ),
            ParameterDisplayRow(
                id = ParameterId.PERCEIVED_INTERVENTION_EFFECTIVENESS,
                formattedValue = "$perceivedEffectivenessRating / 10",
                numericValue = perceivedEffectivenessRating.toDouble(),
                formattedShift = deltas?.let { "Reward input ${it.perceivedEffectivenessRating}/10" }
            )
        )
    }
}

/**
 * Pre-Session vs Post-Session delta vector across the 14 locked parameters.
 */
@Serializable
data class ParameterDeltaSnapshot(
    val deltaCurrentHeartRateBpm: Double,
    val deltaBaselineHeartRateBpm: Double,
    val deltaHrDeviationBpm: Double,
    val deltaHrDeviationZScore: Double,
    val deltaHrTrendSlopeBpmPerMin: Double,
    val deltaHrStabilityPercent: Double,
    val deltaHrRecoveryTrendBpmPerMin: Double,
    val deltaSignalQualityPercent: Double,
    val deltaBaselineQualityPercent: Double,
    val deltaSubjectiveStress: Int,
    val deltaSubjectiveRelaxation: Int,
    val deltaInterventionAdherencePercent: Double,
    val responseMagnitudeBpm: Double,
    val responseLatencySec: Double?,
    val perceivedEffectivenessRating: Int,
    val reliabilityWeight: Double
)

@Serializable
data class HypothesisBelief(
    val hypothesis: Hypothesis,
    val probability: Double,
    val logLikelihood: Double = 0.0
)

@Serializable
data class BanditArmStats(
    val arm: InterventionArm,
    val alpha: Double = 1.5,
    val beta: Double = 1.5,
    val pulls: Int = 0,
    val totalReward: Double = 0.0,
    val lastSampledScore: Double = 0.5,
    val ucbScore: Double = 1.0,
    val isExcluded: Boolean = false
) {
    val meanReward: Double
        get() = if (pulls > 0) totalReward / pulls else alpha / (alpha + beta)

    val betaMean: Double
        get() = alpha / (alpha + beta)
}

@Serializable
data class LoopLogEntry(
    val loopIndex: Int,
    val timestampIso: String,
    val phaseLabel: String,
    val selectedArmId: String,
    val selectedArmTitle: String,
    val banditMode: BanditMode,
    val banditReward: Double?,
    val pH1AcuteStress: Double,
    val pH2AutonomicFatigue: Double,
    val pH3RegulatedBaseline: Double,
    val entropyBits: Double,
    val expectedInfoGainBits: Double,
    val dominantHypothesis: Hypothesis,
    val dominantConfidence: Double,
    val isConverged: Boolean,
    val preSnapshot: FourteenParameterSnapshot,
    val postSnapshot: FourteenParameterSnapshot,
    val deltaSnapshot: ParameterDeltaSnapshot?,
    val rationaleSummary: String
)

@Serializable
data class BeliefState(
    val beliefs: List<HypothesisBelief>,
    val entropyBits: Double,
    val previousEntropyBits: Double,
    val expectedInfoGainBits: Double,
    val dominantHypothesis: Hypothesis,
    val dominantConfidence: Double,
    val isConverged: Boolean,
    val convergenceThreshold: Double = 0.85,
    val loopCount: Int,
    val banditMode: BanditMode,
    val armStats: List<BanditArmStats>,
    val recommendedArm: InterventionArm,
    val history: List<LoopLogEntry>
) {
    fun probabilityOf(hypothesis: Hypothesis): Double =
        beliefs.firstOrNull { it.hypothesis == hypothesis }?.probability ?: 0.0
}

@Serializable
enum class ChatRole {
    USER,
    AGENT,
    SYSTEM
}

@Serializable
enum class PrescriptionDecision {
    PENDING,
    ACCEPTED,
    PUSHED_BACK
}

@Serializable
data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val text: String,
    val timestampMs: Long,
    val loopIndex: Int,
    val proposedArm: InterventionArm? = null,
    val prescriptionDecision: PrescriptionDecision = PrescriptionDecision.PENDING,
    val entropyRationale: String? = null,
    val isOfflineFallback: Boolean = false,
    val responseId: String? = null
)

/**
 * Exact telemetry JSON packet transmitted to optional LAN FastAPI backend (POST /ingest)
 * and displayed in the Metrics Raw JSON Packet Inspector.
 */
@Serializable
data class LanIngestPayload(
    val deviceId: String,
    val protocol: String,
    val timestampMs: Long,
    val loopIndex: Int,
    val sessionPhase: String,
    val parameters14: FourteenParameterSnapshot,
    val posteriorH1AcuteStress: Double,
    val posteriorH2AutonomicFatigue: Double,
    val posteriorH3RegulatedBaseline: Double,
    val entropyBits: Double,
    val expectedInfoGainBits: Double,
    val recommendedArmId: String,
    val banditMode: String
)
