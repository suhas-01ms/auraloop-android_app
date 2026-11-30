package com.example.engine

import android.content.Context
import com.example.model.BanditArmStats
import com.example.model.BanditMode
import com.example.model.BeliefState
import com.example.model.FourteenParameterSnapshot
import com.example.model.Hypothesis
import com.example.model.HypothesisBelief
import com.example.model.InterventionArm
import com.example.model.LoopLogEntry
import com.example.model.ParameterDeltaSnapshot
import java.io.File
import java.time.Instant
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * On-Device Bayesian Root-Cause Inference Engine + Multi-Armed Bandit (Thompson Sampling & UCB1).
 *
 * Implements:
 * - Non-linear log-space multivariate Gaussian likelihood updates over pre/post 14-parameter deltas,
 *   tempered by composite telemetry reliability (Signal Quality, Baseline Quality, Adherence),
 *   normalized via numerically stable log-sum-exp.
 * - Shannon Entropy H(P) = -sum(p_i * log2(p_i)), Expected Information Gain ΔH = H_pre - H_post,
 *   and >= 85% convergence criterion.
 * - Exact Beta posterior Thompson Sampling (Marsaglia-Tsang Gamma sampler) AND UCB1 across 4 arms.
 * - Arm exclusion for graceful user pushback without resetting loop state.
 * - Formula-injection-sanitized CSV export (convergence_log.csv).
 */
class BayesBanditEngine(
    private val rng: Random = Random.Default
) {
    private data class GaussianProfile(
        val means: DoubleArray,
        val stds: DoubleArray
    )

    private val lock = Any()

    // Current hypothesis posterior probabilities (always sum to 1.0)
    private val posteriors: MutableMap<Hypothesis, Double> = linkedMapOf(
        Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS to (1.0 / 3.0),
        Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION to (1.0 / 3.0),
        Hypothesis.H3_REGULATED_BASELINE to (1.0 / 3.0)
    )
    private val lastLogLikelihoods: MutableMap<Hypothesis, Double> = linkedMapOf(
        Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS to 0.0,
        Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION to 0.0,
        Hypothesis.H3_REGULATED_BASELINE to 0.0
    )

    private var previousEntropyBits: Double = computeShannonEntropy(posteriors.values)
    private var lastExpectedInfoGainBits: Double = 0.0
    private var loopCounter: Int = 0
    private var banditMode: BanditMode = BanditMode.THOMPSON_SAMPLING
    private var totalBanditPulls: Int = 0

    // Beta(alpha, beta) + UCB1 statistics per micro-intervention arm
    private val armStatsMap: MutableMap<InterventionArm, BanditArmStats> = linkedMapOf(
        InterventionArm.PACED_BREATHING_478 to BanditArmStats(
            arm = InterventionArm.PACED_BREATHING_478,
            alpha = 2.0,
            beta = 1.4
        ),
        InterventionArm.BOX_BREATHING_4444 to BanditArmStats(
            arm = InterventionArm.BOX_BREATHING_4444,
            alpha = 1.8,
            beta = 1.5
        ),
        InterventionArm.VISUAL_DECOMPRESSION to BanditArmStats(
            arm = InterventionArm.VISUAL_DECOMPRESSION,
            alpha = 1.6,
            beta = 1.5
        ),
        InterventionArm.GUIDED_MUSCULAR_REST to BanditArmStats(
            arm = InterventionArm.GUIDED_MUSCULAR_REST,
            alpha = 1.5,
            beta = 1.5
        )
    )

    private var recommendedArm: InterventionArm = InterventionArm.PACED_BREATHING_478
    private val loopHistory: MutableList<LoopLogEntry> = mutableListOf()

    /**
     * Diagonal-covariance multivariate Gaussian likelihood parameters per hypothesis over the
     * 8-dimensional evidence vector extracted strictly from the 14 locked parameters:
     *
     * Feature vector x = [
     *   0: preHrDeviationBpm         (Parameter 3 pre)
     *   1: postHrDeviationBpm        (Parameter 3 post)
     *   2: postHrStabilityPercent    (Parameter 5 post)
     *   3: postHrRecoveryTrend       (Parameter 6 post, BPM/min deceleration)
     *   4: responseMagnitudeBpm      (Parameter 12, net adjusted HR shift)
     *   5: effectiveLatencySec       (Parameter 13, 65s penalty when not met)
     *   6: deltaSubjectiveStress     (Parameter 9 post - pre)
     *   7: deltaSubjectiveRelaxation (Parameter 10 post - pre)
     * ]
     */
    private val hypothesisProfiles: Map<Hypothesis, GaussianProfile> = mapOf(
        // H1: Elevated pre-HR deviation, strong rapid vagal response to intervention, sharp stress relief
        Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS to GaussianProfile(
            means = doubleArrayOf(18.0, 6.0, 88.0, 7.5, 7.8, 22.0, -3.0, 3.0),
            stds = doubleArrayOf(7.5, 6.0, 6.0, 4.0, 3.5, 13.0, 1.8, 1.8)
        ),
        // H2: Moderate-elevated HR deviation, blunted/sluggish recovery, modest magnitude, slow latency
        Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION to GaussianProfile(
            means = doubleArrayOf(9.0, 7.5, 84.0, 1.0, 1.6, 52.0, -0.8, 0.7),
            stds = doubleArrayOf(6.5, 5.5, 6.5, 3.2, 2.6, 12.0, 1.6, 1.6)
        ),
        // H3: Near-zero deviation, very high stability, minimal floor-effect shift, already low strain
        Hypothesis.H3_REGULATED_BASELINE to GaussianProfile(
            means = doubleArrayOf(0.5, 0.0, 96.0, 2.0, 0.8, 45.0, 0.0, 0.5),
            stds = doubleArrayOf(4.2, 3.8, 3.5, 3.0, 2.2, 18.0, 1.3, 1.3)
        )
    )

    init {
        recommendedArm = selectNextInterventionLocked()
    }

    /**
     * Loop 0 Intake: Maps user's subjective stress (1–10), subjective relaxation (1–10),
     * live HR baseline snapshot, and optional text cues into non-uniform Bayesian priors.
     */
    fun initializePriorsFromIntake(
        stressRating: Int,
        relaxationRating: Int,
        intakeMessage: String = "",
        currentSnapshot: FourteenParameterSnapshot
    ): BeliefState = synchronized(lock) {
        val stress = stressRating.coerceIn(1, 10).toDouble()
        val relax = relaxationRating.coerceIn(1, 10).toDouble()
        val lower = intakeMessage.lowercase(Locale.US)

        // Semantic intake evidence shifts (bounded so physiology still dominates over loops)
        val acuteCue = if (
            listOf("anxious", "panic", "wired", "racing", "deadline", "stressed", "overwhelmed", "tense")
                .any { lower.contains(it) }
        ) 0.55 else 0.0
        val fatigueCue = if (
            listOf("tired", "exhausted", "drained", "burnt", "burnout", "fatigued", "sleep", "foggy")
                .any { lower.contains(it) }
        ) 0.65 else 0.0
        val calmCue = if (
            listOf("calm", "good", "fine", "relaxed", "steady", "rested", "grounded")
                .any { lower.contains(it) }
        ) 0.55 else 0.0

        // Non-linear logit mapping from Parameters 9 & 10 + current HR deviation (Parameter 3)
        val devNorm = (currentSnapshot.hrDeviationBpm / 12.0).coerceIn(-1.5, 2.5)
        val logitH1 = 0.36 * (stress - 5.0) - 0.22 * (relax - 5.0) + 0.30 * devNorm + acuteCue
        val logitH2 = 0.14 * (stress - 5.0) - 0.34 * (relax - 5.0) + 0.15 * abs(devNorm) + fatigueCue
        val logitH3 = -0.38 * (stress - 5.0) + 0.36 * (relax - 5.0) - 0.35 * max(0.0, devNorm) + calmCue

        val rawProbs = softmax(doubleArrayOf(logitH1, logitH2, logitH3))
        // Keep priors strictly inside [0.08, 0.80] so Loop 0 never claims premature convergence
        val clamped = rawProbs.map { it.coerceIn(0.08, 0.80) }
        val normSum = clamped.sum()

        posteriors[Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS] = clamped[0] / normSum
        posteriors[Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION] = clamped[1] / normSum
        posteriors[Hypothesis.H3_REGULATED_BASELINE] = clamped[2] / normSum

        lastLogLikelihoods[Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS] = 0.0
        lastLogLikelihoods[Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION] = 0.0
        lastLogLikelihoods[Hypothesis.H3_REGULATED_BASELINE] = 0.0

        val entropy = computeShannonEntropy(posteriors.values)
        previousEntropyBits = MAX_ENTROPY_BITS
        lastExpectedInfoGainBits = max(0.0, MAX_ENTROPY_BITS - entropy)
        loopCounter = 0

        // Reset arm exclusions at fresh intake while preserving learned bandit experience if desired
        armStatsMap.keys.forEach { arm ->
            armStatsMap[arm] = armStatsMap.getValue(arm).copy(isExcluded = false)
        }
        recommendedArm = selectNextInterventionLocked()

        val dominant = dominantHypothesisLocked()
        val entry = LoopLogEntry(
            loopIndex = 0,
            timestampIso = Instant.now().toString(),
            phaseLabel = "Loop 0 Prior",
            selectedArmId = recommendedArm.id,
            selectedArmTitle = recommendedArm.title,
            banditMode = banditMode,
            banditReward = null,
            pH1AcuteStress = posteriors.getValue(Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS),
            pH2AutonomicFatigue = posteriors.getValue(Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION),
            pH3RegulatedBaseline = posteriors.getValue(Hypothesis.H3_REGULATED_BASELINE),
            entropyBits = entropy,
            expectedInfoGainBits = lastExpectedInfoGainBits,
            dominantHypothesis = dominant.first,
            dominantConfidence = dominant.second,
            isConverged = dominant.second >= CONVERGENCE_THRESHOLD,
            preSnapshot = currentSnapshot,
            postSnapshot = currentSnapshot,
            deltaSnapshot = null,
            rationaleSummary = "Intake priors calibrated from Stress=$stressRating/10, Relaxation=$relaxationRating/10."
        )
        loopHistory.clear()
        loopHistory.add(entry)

        buildBeliefStateLocked()
    }

    /**
     * Executes a full closed-loop Bayesian posterior update AND Multi-Armed Bandit reward update
     * after completing a 60s micro-intervention session.
     */
    fun updateBeliefsAndBandit(
        executedArm: InterventionArm,
        preSnapshot: FourteenParameterSnapshot,
        postSnapshot: FourteenParameterSnapshot,
        deltas: ParameterDeltaSnapshot,
        rationaleSummary: String = ""
    ): BeliefState = synchronized(lock) {
        // Ensure Loop 0 prior exists in history before appending Loop 1
        if (loopHistory.isEmpty()) {
            val h0 = computeShannonEntropy(posteriors.values)
            val dom0 = dominantHypothesisLocked()
            loopHistory.add(
                LoopLogEntry(
                    loopIndex = 0,
                    timestampIso = Instant.now().toString(),
                    phaseLabel = "Loop 0 Prior",
                    selectedArmId = executedArm.id,
                    selectedArmTitle = executedArm.title,
                    banditMode = banditMode,
                    banditReward = null,
                    pH1AcuteStress = posteriors.getValue(Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS),
                    pH2AutonomicFatigue = posteriors.getValue(Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION),
                    pH3RegulatedBaseline = posteriors.getValue(Hypothesis.H3_REGULATED_BASELINE),
                    entropyBits = h0,
                    expectedInfoGainBits = 0.0,
                    dominantHypothesis = dom0.first,
                    dominantConfidence = dom0.second,
                    isConverged = dom0.second >= CONVERGENCE_THRESHOLD,
                    preSnapshot = preSnapshot,
                    postSnapshot = preSnapshot,
                    deltaSnapshot = null,
                    rationaleSummary = "Baseline prior captured prior to Loop 1 intervention."
                )
            )
        }

        val hPre = computeShannonEntropy(posteriors.values)
        previousEntropyBits = hPre

        // Assemble 8D physiological + subjective observation vector strictly from the 14 parameters
        val effectiveLatencySec = postSnapshot.responseLatencySec ?: 65.0
        val observation = doubleArrayOf(
            preSnapshot.hrDeviationBpm,
            postSnapshot.hrDeviationBpm,
            postSnapshot.hrStabilityPercent,
            postSnapshot.hrRecoveryTrendBpmPerMin,
            postSnapshot.responseMagnitudeBpm,
            effectiveLatencySec,
            deltas.deltaSubjectiveStress.toDouble(),
            deltas.deltaSubjectiveRelaxation.toDouble()
        )

        // Temper likelihood by composite reliability (Signal Quality, Baseline Quality, Adherence)
        val reliabilityWeight = deltas.reliabilityWeight.coerceIn(0.15, 1.0)
        val hypotheses = Hypothesis.entries
        val logUnnormalized = DoubleArray(hypotheses.size)

        for (i in hypotheses.indices) {
            val h = hypotheses[i]
            val priorP = posteriors.getValue(h).coerceAtLeast(1e-6)
            val profile = hypothesisProfiles.getValue(h)
            val rawLogLik = multivariateGaussianLogLikelihood(observation, profile)
            // Temper per-dimension average log-likelihood to maintain calibrated multi-loop convergence
            val scaledLogLik = (rawLogLik / observation.size) * LIKELIHOOD_GAIN * reliabilityWeight
            lastLogLikelihoods[h] = scaledLogLik
            logUnnormalized[i] = ln(priorP) + scaledLogLik
        }

        // Log-sum-exp normalization
        val logZ = logSumExp(logUnnormalized)
        for (i in hypotheses.indices) {
            val h = hypotheses[i]
            posteriors[h] = exp(logUnnormalized[i] - logZ).coerceIn(1e-4, 0.999)
        }
        // Renormalize to guarantee exact unit sum after safety floor
        val totalP = posteriors.values.sum()
        for (h in hypotheses) {
            posteriors[h] = posteriors.getValue(h) / totalP
        }

        val hPost = computeShannonEntropy(posteriors.values)
        val deltaH = hPre - hPost
        lastExpectedInfoGainBits = deltaH
        loopCounter += 1

        // Multi-Armed Bandit reward update combining Parameter 14 (Effectiveness), Parameter 12/13, and ΔH
        val reward = computeBanditReward(
            postSnapshot = postSnapshot,
            deltaEntropyBits = deltaH
        )
        updateBanditArmLocked(executedArm, reward)

        // Select next optimal arm for upcoming loop (keeping user exclusions respected)
        recommendedArm = selectNextInterventionLocked()

        val dominant = dominantHypothesisLocked()
        val converged = dominant.second >= CONVERGENCE_THRESHOLD
        val summaryText = rationaleSummary.ifBlank {
            String.format(
                Locale.US,
                "Loop %d (%s): ΔHR=%+.1f BPM, Mag=%+.1f BPM, H=%.3f->%.3f bits (ΔH=%+.3f). Dominant: %s (%.1f%%).",
                loopCounter,
                executedArm.shortTitle,
                deltas.deltaCurrentHeartRateBpm,
                postSnapshot.responseMagnitudeBpm,
                hPre,
                hPost,
                deltaH,
                dominant.first.shortName,
                dominant.second * 100.0
            )
        }

        loopHistory.add(
            LoopLogEntry(
                loopIndex = loopCounter,
                timestampIso = Instant.now().toString(),
                phaseLabel = if (converged) "Loop $loopCounter Converged" else "Loop $loopCounter Update",
                selectedArmId = executedArm.id,
                selectedArmTitle = executedArm.title,
                banditMode = banditMode,
                banditReward = reward,
                pH1AcuteStress = posteriors.getValue(Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS),
                pH2AutonomicFatigue = posteriors.getValue(Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION),
                pH3RegulatedBaseline = posteriors.getValue(Hypothesis.H3_REGULATED_BASELINE),
                entropyBits = hPost,
                expectedInfoGainBits = deltaH,
                dominantHypothesis = dominant.first,
                dominantConfidence = dominant.second,
                isConverged = converged,
                preSnapshot = preSnapshot,
                postSnapshot = postSnapshot,
                deltaSnapshot = deltas,
                rationaleSummary = summaryText
            )
        )

        buildBeliefStateLocked()
    }

    /**
     * Switches between Thompson Sampling and UCB1 and immediately recomputes arm rankings.
     */
    fun setBanditMode(mode: BanditMode): BeliefState = synchronized(lock) {
        banditMode = mode
        recommendedArm = selectNextInterventionLocked()
        buildBeliefStateLocked()
    }

    /**
     * Handles user pushback (e.g. "I can't do breathing right now"): excludes the rejected arm
     * (or entire breathing modality if requested) without losing loop state or posterior beliefs,
     * and returns the next-best Bandit arm plus updated BeliefState.
     */
    fun excludeArmAndReselect(
        rejectedArm: InterventionArm,
        excludeSameModality: Boolean = false
    ): Pair<InterventionArm, BeliefState> = synchronized(lock) {
        val toExclude = if (excludeSameModality) {
            InterventionArm.entries.filter { it.modalityTag == rejectedArm.modalityTag }
        } else {
            listOf(rejectedArm)
        }

        toExclude.forEach { arm ->
            val current = armStatsMap.getValue(arm)
            armStatsMap[arm] = current.copy(isExcluded = true)
        }

        // Guard: if all 4 arms were somehow excluded, re-enable all except the most recently rejected
        val activeArms = armStatsMap.values.filter { !it.isExcluded }
        if (activeArms.isEmpty()) {
            InterventionArm.entries.forEach { arm ->
                val stats = armStatsMap.getValue(arm)
                armStatsMap[arm] = stats.copy(isExcluded = (arm == rejectedArm))
            }
        }

        recommendedArm = selectNextInterventionLocked()
        recommendedArm to buildBeliefStateLocked()
    }

    /**
     * Clears arm exclusions so all 4 micro-interventions can compete again.
     */
    fun clearExcludedArms(): BeliefState = synchronized(lock) {
        InterventionArm.entries.forEach { arm ->
            armStatsMap[arm] = armStatsMap.getValue(arm).copy(isExcluded = false)
        }
        recommendedArm = selectNextInterventionLocked()
        buildBeliefStateLocked()
    }

    /**
     * Manually selects a specific intervention arm (for clinician/user override).
     */
    fun selectArmManually(arm: InterventionArm): BeliefState = synchronized(lock) {
        val current = armStatsMap.getValue(arm)
        armStatsMap[arm] = current.copy(isExcluded = false)
        recommendedArm = arm
        buildBeliefStateLocked()
    }

    /**
     * Resets beliefs, entropy, bandit posteriors, and loop log for a fresh experimentation run.
     */
    fun reset(): BeliefState = synchronized(lock) {
        posteriors[Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS] = 1.0 / 3.0
        posteriors[Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION] = 1.0 / 3.0
        posteriors[Hypothesis.H3_REGULATED_BASELINE] = 1.0 / 3.0
        lastLogLikelihoods.keys.forEach { lastLogLikelihoods[it] = 0.0 }
        previousEntropyBits = MAX_ENTROPY_BITS
        lastExpectedInfoGainBits = 0.0
        loopCounter = 0
        totalBanditPulls = 0
        loopHistory.clear()

        armStatsMap[InterventionArm.PACED_BREATHING_478] = BanditArmStats(InterventionArm.PACED_BREATHING_478, alpha = 2.0, beta = 1.4)
        armStatsMap[InterventionArm.BOX_BREATHING_4444] = BanditArmStats(InterventionArm.BOX_BREATHING_4444, alpha = 1.8, beta = 1.5)
        armStatsMap[InterventionArm.VISUAL_DECOMPRESSION] = BanditArmStats(InterventionArm.VISUAL_DECOMPRESSION, alpha = 1.6, beta = 1.5)
        armStatsMap[InterventionArm.GUIDED_MUSCULAR_REST] = BanditArmStats(InterventionArm.GUIDED_MUSCULAR_REST, alpha = 1.5, beta = 1.5)
        recommendedArm = selectNextInterventionLocked()
        buildBeliefStateLocked()
    }

    fun currentBeliefState(): BeliefState = synchronized(lock) {
        buildBeliefStateLocked()
    }

    /**
     * Generates a formula-injection-sanitized `convergence_log.csv` containing all loop records
     * and strictly the 14 AuraLoop parameters.
     */
    fun generateConvergenceLogCsv(): String = synchronized(lock) {
        val sb = StringBuilder(4096)
        val headers = listOf(
            "loop_index",
            "timestamp_iso",
            "phase_label",
            "bandit_mode",
            "selected_arm_id",
            "selected_arm_title",
            "bandit_reward",
            "p_h1_acute_sympathetic_stress",
            "p_h2_autonomic_fatigue_depletion",
            "p_h3_regulated_baseline",
            "entropy_bits",
            "expected_info_gain_bits",
            "dominant_hypothesis",
            "dominant_confidence",
            "converged_ge_85pct",
            "p1_current_hr_bpm",
            "p2_baseline_hr_bpm",
            "p3_hr_deviation_bpm",
            "p3_hr_deviation_z",
            "p4_hr_trend_slope_bpm_per_min",
            "p5_hr_stability_pct",
            "p6_hr_recovery_trend_bpm_per_min",
            "p7_signal_quality_confidence_pct",
            "p8_baseline_quality_pct",
            "p9_subjective_stress_1_10",
            "p10_subjective_relaxation_1_10",
            "p11_intervention_adherence_pct",
            "p12_response_magnitude_bpm",
            "p13_response_latency_sec",
            "p14_perceived_effectiveness_1_10",
            "rationale_summary"
        )
        sb.append(headers.joinToString(",") { sanitizeCsvField(it) }).append('\n')

        for (entry in loopHistory) {
            val s = entry.postSnapshot
            val row = listOf(
                entry.loopIndex.toString(),
                entry.timestampIso,
                entry.phaseLabel,
                entry.banditMode.name,
                entry.selectedArmId,
                entry.selectedArmTitle,
                entry.banditReward?.let { formatCsvNumber(it, 4) } ?: "",
                formatCsvNumber(entry.pH1AcuteStress, 4),
                formatCsvNumber(entry.pH2AutonomicFatigue, 4),
                formatCsvNumber(entry.pH3RegulatedBaseline, 4),
                formatCsvNumber(entry.entropyBits, 4),
                formatCsvNumber(entry.expectedInfoGainBits, 4),
                entry.dominantHypothesis.code,
                formatCsvNumber(entry.dominantConfidence, 4),
                entry.isConverged.toString(),
                formatCsvNumber(s.currentHeartRateBpm, 2),
                formatCsvNumber(s.baselineHeartRateBpm, 2),
                formatCsvNumber(s.hrDeviationBpm, 2),
                formatCsvNumber(s.hrDeviationZScore, 3),
                formatCsvNumber(s.hrTrendSlopeBpmPerMin, 2),
                formatCsvNumber(s.hrStabilityPercent, 2),
                formatCsvNumber(s.hrRecoveryTrendBpmPerMin, 2),
                formatCsvNumber(s.signalQualityConfidencePercent, 2),
                formatCsvNumber(s.baselineQualityPercent, 2),
                s.subjectiveStressRating.toString(),
                s.subjectiveRelaxationRating.toString(),
                formatCsvNumber(s.interventionAdherencePercent, 2),
                formatCsvNumber(s.responseMagnitudeBpm, 2),
                s.responseLatencySec?.let { formatCsvNumber(it, 2) } ?: "",
                s.perceivedEffectivenessRating.toString(),
                entry.rationaleSummary
            )
            sb.append(row.joinToString(",") { sanitizeCsvField(it) }).append('\n')
        }
        sb.toString()
    }

    /**
     * Writes the sanitized `convergence_log.csv` into app cache exports directory for FileProvider sharing.
     */
    fun writeConvergenceLogCsvFile(context: Context): File {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "convergence_log.csv")
        file.writeText(generateConvergenceLogCsv(), Charsets.UTF_8)
        return file
    }

    // -------------------------------------------------------------------------
    // Core Mathematical Routines
    // -------------------------------------------------------------------------

    private fun multivariateGaussianLogLikelihood(x: DoubleArray, profile: GaussianProfile): Double {
        var totalLogLik = 0.0
        for (i in x.indices) {
            val sigma = max(1e-3, profile.stds[i])
            val z = (x[i] - profile.means[i]) / sigma
            // -0.5 * ln(2*pi*sigma^2) - 0.5 * z^2
            totalLogLik += -0.5 * ln(2.0 * PI * sigma * sigma) - 0.5 * z * z
        }
        return totalLogLik
    }

    private fun computeBanditReward(
        postSnapshot: FourteenParameterSnapshot,
        deltaEntropyBits: Double
    ): Double {
        // 50%: Perceived Intervention Effectiveness (Parameter 14, normalized 1..10 -> 0..1)
        val perceivedNorm = ((postSnapshot.perceivedEffectivenessRating - 1.0) / 9.0).coerceIn(0.0, 1.0)

        // 30%: Physiological response combining Response Magnitude (Param 12) & Response Latency (Param 13)
        val magnitudeNorm = ((postSnapshot.responseMagnitudeBpm + 2.0) / 12.0).coerceIn(0.0, 1.0)
        val latencyNorm = postSnapshot.responseLatencySec?.let { latency ->
            (1.0 - (latency / 60.0)).coerceIn(0.0, 1.0)
        } ?: 0.15
        val physioScore = 0.65 * magnitudeNorm + 0.35 * latencyNorm

        // 20%: Information gain bonus (normalized against max 1.585 bits)
        val infoGainNorm = (deltaEntropyBits / 0.65).coerceIn(0.0, 1.0)

        val adherenceFactor = (0.50 + 0.50 * (postSnapshot.interventionAdherencePercent / 100.0))
            .coerceIn(0.50, 1.0)

        return ((0.50 * perceivedNorm + 0.30 * physioScore + 0.20 * infoGainNorm) * adherenceFactor)
            .coerceIn(0.05, 0.99)
    }

    private fun updateBanditArmLocked(arm: InterventionArm, reward: Double) {
        totalBanditPulls += 1
        val current = armStatsMap.getValue(arm)
        val updated = current.copy(
            alpha = current.alpha + reward,
            beta = current.beta + (1.0 - reward),
            pulls = current.pulls + 1,
            totalReward = current.totalReward + reward
        )
        armStatsMap[arm] = updated
    }

    private fun selectNextInterventionLocked(): InterventionArm {
        val effectiveTotalPulls = max(1, totalBanditPulls)
        var bestArm: InterventionArm = InterventionArm.PACED_BREATHING_478
        var bestScore = Double.NEGATIVE_INFINITY

        for (arm in InterventionArm.entries) {
            val stats = armStatsMap.getValue(arm)

            // Exact Thompson Sampling draw from Beta(alpha, beta)
            val thompsonSample = sampleBeta(stats.alpha, stats.beta)

            // Exact UCB1 score: mean + sqrt(2 * ln(N + 1) / n_a)
            val ucbScore = if (stats.pulls == 0) {
                stats.betaMean + sqrt(2.0 * ln(effectiveTotalPulls + 2.0))
            } else {
                stats.meanReward + sqrt((2.0 * ln(effectiveTotalPulls + 1.0)) / stats.pulls.toDouble())
            }

            val updatedStats = stats.copy(
                lastSampledScore = thompsonSample,
                ucbScore = ucbScore
            )
            armStatsMap[arm] = updatedStats

            if (!updatedStats.isExcluded) {
                val decisionScore = when (banditMode) {
                    BanditMode.THOMPSON_SAMPLING -> thompsonSample
                    BanditMode.UCB1 -> ucbScore
                }
                if (decisionScore > bestScore) {
                    bestScore = decisionScore
                    bestArm = arm
                }
            }
        }
        return bestArm
    }

    /**
     * Exact Beta(alpha, beta) sampler using independent Gamma draws:
     * X ~ Gamma(alpha, 1), Y ~ Gamma(beta, 1) => X / (X + Y) ~ Beta(alpha, beta).
     */
    private fun sampleBeta(alpha: Double, beta: Double): Double {
        val x = sampleGamma(max(0.05, alpha))
        val y = sampleGamma(max(0.05, beta))
        val denom = x + y
        return if (denom > 1e-12) (x / denom).coerceIn(0.0, 1.0) else 0.5
    }

    /**
     * Exact Marsaglia & Tsang (2000) Gamma(shape, scale = 1.0) sampler.
     */
    private fun sampleGamma(shape: Double): Double {
        if (shape < 1.0) {
            val u = rng.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
            return sampleGamma(shape + 1.0) * u.pow(1.0 / shape)
        }
        val d = shape - (1.0 / 3.0)
        val c = 1.0 / sqrt(9.0 * d)
        while (true) {
            var x: Double
            var v: Double
            do {
                x = nextStandardNormal()
                v = 1.0 + c * x
            } while (v <= 0.0)
            v = v * v * v
            val u = rng.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
            val x2 = x * x
            if (u < 1.0 - 0.0331 * x2 * x2) {
                return d * v
            }
            if (ln(u) < 0.5 * x2 + d * (1.0 - v + ln(v))) {
                return d * v
            }
        }
    }

    /**
     * Box-Muller standard normal draw N(0, 1).
     */
    private fun nextStandardNormal(): Double {
        val u1 = rng.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
        val u2 = rng.nextDouble()
        return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
    }

    private fun dominantHypothesisLocked(): Pair<Hypothesis, Double> {
        val entry = posteriors.entries.maxByOrNull { it.value }
            ?: return Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS to (1.0 / 3.0)
        return entry.key to entry.value
    }

    private fun buildBeliefStateLocked(): BeliefState {
        val entropy = computeShannonEntropy(posteriors.values)
        val dominant = dominantHypothesisLocked()
        val beliefsList = Hypothesis.entries.map { h ->
            HypothesisBelief(
                hypothesis = h,
                probability = posteriors.getValue(h),
                logLikelihood = lastLogLikelihoods.getValue(h)
            )
        }
        val rankedArms = armStatsMap.values.sortedWith(
            compareBy<BanditArmStats> { it.isExcluded }
                .thenByDescending {
                    when (banditMode) {
                        BanditMode.THOMPSON_SAMPLING -> it.lastSampledScore
                        BanditMode.UCB1 -> it.ucbScore
                    }
                }
        )
        return BeliefState(
            beliefs = beliefsList,
            entropyBits = entropy,
            previousEntropyBits = previousEntropyBits,
            expectedInfoGainBits = lastExpectedInfoGainBits,
            dominantHypothesis = dominant.first,
            dominantConfidence = dominant.second,
            isConverged = dominant.second >= CONVERGENCE_THRESHOLD,
            convergenceThreshold = CONVERGENCE_THRESHOLD,
            loopCount = loopCounter,
            banditMode = banditMode,
            armStats = rankedArms,
            recommendedArm = recommendedArm,
            history = loopHistory.toList()
        )
    }

    companion object {
        const val CONVERGENCE_THRESHOLD = 0.85
        const val MAX_ENTROPY_BITS = 1.584962500721156 // log2(3)
        private const val LIKELIHOOD_GAIN = 2.6

        /**
         * Exact Shannon Entropy H(P) = -sum(p_i * log2(p_i)).
         */
        fun computeShannonEntropy(probabilities: Collection<Double>): Double {
            var entropy = 0.0
            for (p in probabilities) {
                if (p > 1e-12) {
                    entropy -= p * (ln(p) / ln(2.0))
                }
            }
            return max(0.0, entropy)
        }

        /**
         * Numerically stable log-sum-exp normalization constant.
         */
        fun logSumExp(values: DoubleArray): Double {
            var maxVal = Double.NEGATIVE_INFINITY
            for (v in values) {
                if (v > maxVal) maxVal = v
            }
            if (!maxVal.isFinite()) return 0.0
            var sumExp = 0.0
            for (v in values) {
                sumExp += exp(v - maxVal)
            }
            return maxVal + ln(sumExp)
        }

        private fun softmax(logits: DoubleArray): DoubleArray {
            val lse = logSumExp(logits)
            return DoubleArray(logits.size) { i -> exp(logits[i] - lse) }
        }

        private fun formatCsvNumber(value: Double, decimals: Int): String {
            if (!value.isFinite()) return "0"
            return String.format(Locale.US, "%.${decimals}f", value)
        }

        /**
         * Sanitizes all exported CSV fields against spreadsheet formula injection
         * (`=`, `+`, `-`, `@`, `\t`, `\r`) and applies RFC-4180 quoting.
         */
        fun sanitizeCsvField(raw: String): String {
            val normalized = raw.replace("\r\n", " ").replace('\n', ' ')
            val trimmedStart = normalized.trimStart()
            val isDangerousLeading = normalized.isNotEmpty() && (
                normalized[0] in charArrayOf('=', '+', '-', '@', '\t', '\r') ||
                    (trimmedStart.isNotEmpty() && trimmedStart[0] in charArrayOf('=', '+', '-', '@', '\t', '\r'))
                )
            val neutralized = if (isDangerousLeading) "'$normalized" else normalized
            val escaped = neutralized.replace("\"", "\"\"")
            return if (escaped.any { it == ',' || it == '"' || it == '\n' || it == '\r' || it == '\t' } || isDangerousLeading) {
                "\"$escaped\""
            } else {
                escaped
            }
        }
    }
}
