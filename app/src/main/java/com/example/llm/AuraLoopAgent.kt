package com.example.llm

import com.example.model.BanditMode
import com.example.model.BeliefState
import com.example.model.FourteenParameterSnapshot
import com.example.model.Hypothesis
import com.example.model.InterventionArm
import com.example.model.ParameterDeltaSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class AgentTurnMemory(
    val role: String,
    val content: String,
    val timestampMs: Long
)

data class PushbackDetection(
    val isPushback: Boolean,
    val excludeSameModality: Boolean,
    val matchedReason: String
)

data class AgentReply(
    val text: String,
    val proposedArm: InterventionArm?,
    val entropyRationale: String,
    val isOfflineFallback: Boolean,
    val responseId: String?,
    val memoryTurnCount: Int
)

/**
 * Two-way closed-loop conversational AI agent powered exclusively by the
 * OpenAI Responses API (`POST https://api.openai.com/v1/responses`, model `gpt-6-luna`),
 * with stateful `previous_response_id` chaining, a 20-turn local memory buffer,
 * and a fast deterministic on-device clinical fallback when offline or unconfigured.
 */
class AuraLoopAgent(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(24, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()
) {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val localMemory = ArrayDeque<AgentTurnMemory>(MAX_MEMORY_TURNS + 2)
    private var previousResponseId: String? = null

    fun memoryTurnCount(): Int = synchronized(lock) { localMemory.size }

    fun lastResponseId(): String? = synchronized(lock) { previousResponseId }

    fun resetConversation() = synchronized(lock) {
        localMemory.clear()
        previousResponseId = null
    }

    /**
     * Detects conversational pushback (e.g. "I can't do breathing right now",
     * "try something else", "skip this") so the Bandit excludes the arm cleanly.
     */
    fun detectPushbackIntent(
        userMessage: String,
        activeArm: InterventionArm
    ): PushbackDetection {
        val lower = userMessage.lowercase(Locale.US)
        val rejectionKeywords = listOf(
            "can't do", "cannot do", "dont want", "don't want", "not now",
            "skip", "different", "another", "alternative", "something else",
            "no breathing", "can't breathe", "cannot breathe", "uncomfortable",
            "hard to breathe", "dizzy", "won't work", "pass on"
        )
        val isPushback = rejectionKeywords.any { lower.contains(it) }
        val mentionsBreathing = listOf("breath", "breathing", "inhale", "exhale", "4-7-8", "box")
            .any { lower.contains(it) }
        val excludeModality = isPushback && (mentionsBreathing && activeArm.modalityTag == "BREATHING")
        val reason = when {
            excludeModality -> "User declined breathing protocols; shifting to non-respiratory Bandit arm."
            isPushback -> "User requested an alternative protocol; excluding ${activeArm.shortTitle}."
            else -> ""
        }
        return PushbackDetection(
            isPushback = isPushback,
            excludeSameModality = excludeModality,
            matchedReason = reason
        )
    }

    /**
     * Flow 1 & 2: Subjective intake interpretation + proactive Bandit micro-intervention prescription.
     */
    suspend fun respondToIntake(
        userMessage: String,
        snapshot: FourteenParameterSnapshot,
        beliefState: BeliefState,
        apiKey: String?
    ): AgentReply {
        val arm = beliefState.recommendedArm
        val prompt = buildString {
            appendLine("PHASE: LOOP 0 INTAKE & PROACTIVE PRESCRIPTION")
            appendLine("User message: ${userMessage.ifBlank { "Starting autonomic check-in." }}")
            appendLine(formatTelemetryContext(snapshot, beliefState, null))
            appendLine("Top Bandit Recommendation (${beliefState.banditMode.displayName}): ${arm.title} (${arm.cadenceSummary}).")
            appendLine("Task: Briefly acknowledge the user's state, explain the Loop 0 Bayesian prior split, and prescribe ${arm.title} for 60 seconds.")
        }

        val fallback = buildIntakeFallback(userMessage, snapshot, beliefState, arm)
        val entropyNote = buildEntropyNote(beliefState, arm)
        return executeResponsesTurn(
            userTurnSummary = userMessage.ifBlank { "Intake: Stress ${snapshot.subjectiveStressRating}/10, Relaxation ${snapshot.subjectiveRelaxationRating}/10" },
            modelInput = prompt,
            proposedArm = arm,
            entropyRationale = entropyNote,
            fallbackText = fallback,
            apiKey = apiKey
        )
    }

    /**
     * Flow 3: Pushback / clarification handling with Bandit arm exclusion and entropy rationale.
     */
    suspend fun respondToPushback(
        userMessage: String,
        rejectedArm: InterventionArm,
        replacementArm: InterventionArm,
        excludeSameModality: Boolean,
        snapshot: FourteenParameterSnapshot,
        beliefState: BeliefState,
        apiKey: String?
    ): AgentReply {
        val prompt = buildString {
            appendLine("PHASE: USER PUSHBACK & BANDIT RE-SELECTION (NO LOOP STATE LOST)")
            appendLine("User message: $userMessage")
            appendLine("Excluded arm: ${rejectedArm.title} (modalityExcluded=$excludeSameModality)")
            appendLine("Next-best Bandit arm (${beliefState.banditMode.displayName}): ${replacementArm.title} (${replacementArm.cadenceSummary})")
            appendLine(formatTelemetryContext(snapshot, beliefState, null))
            appendLine("Task: Validate the user's constraint warmly, confirm Loop ${beliefState.loopCount} beliefs are preserved, explain the expected information gain rationale, and propose ${replacementArm.title}.")
        }

        val fallback = buildPushbackFallback(
            rejectedArm = rejectedArm,
            replacementArm = replacementArm,
            excludeSameModality = excludeSameModality,
            belief = beliefState
        )
        val entropyNote = String.format(
            Locale.US,
            "Excluded %s · Retained H=%.2f bits · Next %s arm: %s",
            rejectedArm.shortTitle,
            beliefState.entropyBits,
            beliefState.banditMode.displayName,
            replacementArm.shortTitle
        )
        return executeResponsesTurn(
            userTurnSummary = userMessage,
            modelInput = prompt,
            proposedArm = replacementArm,
            entropyRationale = entropyNote,
            fallbackText = fallback,
            apiKey = apiKey
        )
    }

    /**
     * Flow 4: Post-session 14-parameter delta interpretation, Bayesian odds shift explanation,
     * and convergence verdict (or next-loop prescription if < 85%).
     */
    suspend fun respondToPostSessionUpdate(
        executedArm: InterventionArm,
        preSnapshot: FourteenParameterSnapshot,
        postSnapshot: FourteenParameterSnapshot,
        deltas: ParameterDeltaSnapshot,
        updatedBeliefState: BeliefState,
        apiKey: String?
    ): AgentReply {
        val nextArm = if (updatedBeliefState.isConverged) null else updatedBeliefState.recommendedArm
        val prompt = buildString {
            appendLine("PHASE: POST-SESSION BAYESIAN REVISION (LOOP ${updatedBeliefState.loopCount})")
            appendLine("Completed protocol: ${executedArm.title}")
            appendLine(formatTelemetryContext(postSnapshot, updatedBeliefState, deltas))
            appendLine(
                String.format(
                    Locale.US,
                    "Pre->Post HR: %.1f -> %.1f BPM | Deviation: %+.1f -> %+.1f BPM | Response Magnitude: %+.1f BPM | Response Latency: %s | Adherence: %.0f%% | Effectiveness: %d/10",
                    preSnapshot.currentHeartRateBpm,
                    postSnapshot.currentHeartRateBpm,
                    preSnapshot.hrDeviationBpm,
                    postSnapshot.hrDeviationBpm,
                    postSnapshot.responseMagnitudeBpm,
                    postSnapshot.responseLatencySec?.let { String.format(Locale.US, "%.1fs", it) } ?: "Not met",
                    postSnapshot.interventionAdherencePercent,
                    postSnapshot.perceivedEffectivenessRating
                )
            )
            if (updatedBeliefState.isConverged) {
                appendLine("STATUS: CONVERGED (>= 85% threshold met). Summarize the confirmed root-cause hypothesis and clear next-step maintenance advice.")
            } else {
                appendLine("STATUS: NOT YET CONVERGED (< 85%). Explain why hypothesis odds shifted and prescribe Loop ${updatedBeliefState.loopCount + 1}: ${nextArm?.title}.")
            }
        }

        val fallback = buildPostSessionFallback(
            executedArm = executedArm,
            pre = preSnapshot,
            post = postSnapshot,
            deltas = deltas,
            belief = updatedBeliefState,
            nextArm = nextArm
        )
        val entropyNote = String.format(
            Locale.US,
            "Loop %d · H: %.2f -> %.2f bits (ΔH %+.2f) · %s %.0f%%",
            updatedBeliefState.loopCount,
            updatedBeliefState.previousEntropyBits,
            updatedBeliefState.entropyBits,
            updatedBeliefState.expectedInfoGainBits,
            updatedBeliefState.dominantHypothesis.shortName,
            updatedBeliefState.dominantConfidence * 100.0
        )

        return executeResponsesTurn(
            userTurnSummary = "Completed ${executedArm.shortTitle} (Loop ${updatedBeliefState.loopCount})",
            modelInput = prompt,
            proposedArm = nextArm,
            entropyRationale = entropyNote,
            fallbackText = fallback,
            apiKey = apiKey
        )
    }

    /**
     * General conversational clarification turn preserving loop state and 14-parameter lock.
     */
    suspend fun respondToGeneralMessage(
        userMessage: String,
        snapshot: FourteenParameterSnapshot,
        beliefState: BeliefState,
        apiKey: String?
    ): AgentReply {
        val arm = if (beliefState.isConverged) null else beliefState.recommendedArm
        val prompt = buildString {
            appendLine("PHASE: TWO-WAY CLINICAL CLARIFICATION (LOOP ${beliefState.loopCount})")
            appendLine("User message: $userMessage")
            appendLine(formatTelemetryContext(snapshot, beliefState, null))
            appendLine("Task: Answer the user concisely using ONLY the 14 locked AuraLoop parameters and current Bayesian/Bandit state.")
        }

        val fallback = buildGeneralFallback(userMessage, snapshot, beliefState, arm)
        val entropyNote = buildEntropyNote(beliefState, arm ?: beliefState.recommendedArm)
        return executeResponsesTurn(
            userTurnSummary = userMessage,
            modelInput = prompt,
            proposedArm = arm,
            entropyRationale = entropyNote,
            fallbackText = fallback,
            apiKey = apiKey
        )
    }

    // -------------------------------------------------------------------------
    // OpenAI Responses API Transport (`POST https://api.openai.com/v1/responses`)
    // -------------------------------------------------------------------------

    private suspend fun executeResponsesTurn(
        userTurnSummary: String,
        modelInput: String,
        proposedArm: InterventionArm?,
        entropyRationale: String,
        fallbackText: String,
        apiKey: String?
    ): AgentReply = withContext(Dispatchers.IO) {
        recordLocalTurn("user", userTurnSummary)

        val sanitizedKey = apiKey?.trim().orEmpty()
        val hasUsableKey = sanitizedKey.isNotEmpty() &&
            !sanitizedKey.equals("MY_OPENAI_API_KEY", ignoreCase = true) &&
            !sanitizedKey.equals("YOUR_OPENAI_API_KEY", ignoreCase = true)

        if (!hasUsableKey) {
            recordLocalTurn("assistant", fallbackText)
            return@withContext AgentReply(
                text = fallbackText,
                proposedArm = proposedArm,
                entropyRationale = entropyRationale,
                isOfflineFallback = true,
                responseId = lastResponseId(),
                memoryTurnCount = memoryTurnCount()
            )
        }

        try {
            val prevId = synchronized(lock) { previousResponseId }
            val recentHistoryContext = buildLocalMemorySummary()
            val fullInput = if (prevId == null && recentHistoryContext.isNotEmpty()) {
                "$recentHistoryContext\n\n$modelInput"
            } else {
                modelInput
            }

            val payloadObj = buildJsonObject {
                put("model", OPENAI_MODEL)
                put("instructions", SYSTEM_INSTRUCTIONS)
                put("input", fullInput)
                if (!prevId.isNullOrBlank()) {
                    put("previous_response_id", prevId)
                }
                put("max_output_tokens", 280)
                put("temperature", 0.35)
            }

            val requestBody = payloadObj.toString().toRequestBody(JSON_MEDIA_TYPE)
            val request = Request.Builder()
                .url(OPENAI_RESPONSES_URL)
                .addHeader("Authorization", "Bearer $sanitizedKey")
                .addHeader("Content-Type", "application/json")
                .post(requestBody)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful || rawBody.isBlank()) {
                    recordLocalTurn("assistant", fallbackText)
                    return@withContext AgentReply(
                        text = fallbackText,
                        proposedArm = proposedArm,
                        entropyRationale = entropyRationale,
                        isOfflineFallback = true,
                        responseId = lastResponseId(),
                        memoryTurnCount = memoryTurnCount()
                    )
                }

                val parsed = parseResponsesApiOutput(rawBody)
                val finalText = parsed.first?.takeIf { it.isNotBlank() } ?: fallbackText
                val newResponseId = parsed.second
                val usedFallback = parsed.first.isNullOrBlank()

                if (!newResponseId.isNullOrBlank()) {
                    synchronized(lock) { previousResponseId = newResponseId }
                }
                recordLocalTurn("assistant", finalText)

                AgentReply(
                    text = finalText,
                    proposedArm = proposedArm,
                    entropyRationale = entropyRationale,
                    isOfflineFallback = usedFallback,
                    responseId = newResponseId ?: lastResponseId(),
                    memoryTurnCount = memoryTurnCount()
                )
            }
        } catch (_: IOException) {
            recordLocalTurn("assistant", fallbackText)
            AgentReply(
                text = fallbackText,
                proposedArm = proposedArm,
                entropyRationale = entropyRationale,
                isOfflineFallback = true,
                responseId = lastResponseId(),
                memoryTurnCount = memoryTurnCount()
            )
        } catch (_: Exception) {
            recordLocalTurn("assistant", fallbackText)
            AgentReply(
                text = fallbackText,
                proposedArm = proposedArm,
                entropyRationale = entropyRationale,
                isOfflineFallback = true,
                responseId = lastResponseId(),
                memoryTurnCount = memoryTurnCount()
            )
        }
    }

    /**
     * Parses OpenAI Responses API payload cleanly, extracting `output_text` (top-level or nested
     * inside `output[].content[].text`) and `id` for `previous_response_id` chaining.
     */
    internal fun parseResponsesApiOutput(rawJson: String): Pair<String?, String?> {
        val root: JsonObject = json.parseToJsonElement(rawJson).jsonObject
        val responseId = root["id"]?.jsonPrimitive?.contentOrNull

        // Direct top-level `output_text` field if present
        val directOutputText = root["output_text"]?.jsonPrimitive?.contentOrNull?.trim()
        if (!directOutputText.isNullOrEmpty()) {
            return directOutputText to responseId
        }

        // Standard Responses API `output` array -> `content` items of type `output_text`
        val outputArray: JsonArray = root["output"]?.jsonArray ?: return null to responseId
        val chunks = mutableListOf<String>()
        for (item in outputArray) {
            val itemObj = item.jsonObject
            val contentArray = itemObj["content"]?.jsonArray ?: continue
            for (part in contentArray) {
                val partObj = part.jsonObject
                val partType = partObj["type"]?.jsonPrimitive?.contentOrNull
                if (partType == "output_text" || partType == "text") {
                    partObj["text"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                        ?.let { chunks.add(it) }
                }
            }
        }
        val combined = chunks.joinToString("\n\n").trim().ifEmpty { null }
        return combined to responseId
    }

    private fun recordLocalTurn(role: String, content: String) = synchronized(lock) {
        if (localMemory.size >= MAX_MEMORY_TURNS) {
            localMemory.removeFirst()
        }
        localMemory.addLast(
            AgentTurnMemory(
                role = role,
                content = content.take(400),
                timestampMs = System.currentTimeMillis()
            )
        )
    }

    private fun buildLocalMemorySummary(): String = synchronized(lock) {
        if (localMemory.size <= 1) return ""
        val priorTurns = localMemory.toList().dropLast(1).takeLast(6)
        buildString {
            appendLine("RECENT LOCAL MEMORY (${localMemory.size}/$MAX_MEMORY_TURNS):")
            priorTurns.forEach { turn ->
                appendLine("- ${turn.role.uppercase(Locale.US)}: ${turn.content}")
            }
        }.trim()
    }

    // -------------------------------------------------------------------------
    // Telemetry Context Formatter & Deterministic On-Device Clinical Fallbacks
    // -------------------------------------------------------------------------

    private fun formatTelemetryContext(
        s: FourteenParameterSnapshot,
        belief: BeliefState,
        deltas: ParameterDeltaSnapshot?
    ): String {
        val h1 = belief.probabilityOf(Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS) * 100.0
        val h2 = belief.probabilityOf(Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION) * 100.0
        val h3 = belief.probabilityOf(Hypothesis.H3_REGULATED_BASELINE) * 100.0
        val deltaText = deltas?.let {
            String.format(
                Locale.US,
                " | Deltas: dHR=%+.1f, dStress=%+d, dRelax=%+d, RelWeight=%.2f",
                it.deltaCurrentHeartRateBpm,
                it.deltaSubjectiveStress,
                it.deltaSubjectiveRelaxation,
                it.reliabilityWeight
            )
        }.orEmpty()

        return String.format(
            Locale.US,
            "14-PARAM SNAPSHOT: HR=%.1f BPM, Baseline=%.1f BPM, Dev=%+.1f BPM (Z=%+.1f), Slope=%+.1f BPM/min, Stability=%.1f%%, Recovery=%+.1f BPM/min, SigQual=%.0f%%, BaseQual=%.0f%%, Stress=%d/10, Relax=%d/10, Adherence=%.0f%%, RespMag=%+.1f BPM, RespLat=%s, Eff=%d/10%s\nBELIEFS (Loop %d): H1_Stress=%.1f%%, H2_Fatigue=%.1f%%, H3_Baseline=%.1f%% | H=%.3f bits, dH=%+.3f bits | Bandit=%s",
            s.currentHeartRateBpm,
            s.baselineHeartRateBpm,
            s.hrDeviationBpm,
            s.hrDeviationZScore,
            s.hrTrendSlopeBpmPerMin,
            s.hrStabilityPercent,
            s.hrRecoveryTrendBpmPerMin,
            s.signalQualityConfidencePercent,
            s.baselineQualityPercent,
            s.subjectiveStressRating,
            s.subjectiveRelaxationRating,
            s.interventionAdherencePercent,
            s.responseMagnitudeBpm,
            s.responseLatencySec?.let { String.format(Locale.US, "%.1fs", it) } ?: "Not met",
            s.perceivedEffectivenessRating,
            deltaText,
            belief.loopCount,
            h1,
            h2,
            h3,
            belief.entropyBits,
            belief.expectedInfoGainBits,
            belief.banditMode.displayName
        )
    }

    private fun buildEntropyNote(belief: BeliefState, arm: InterventionArm): String {
        val modeLabel = when (belief.banditMode) {
            BanditMode.THOMPSON_SAMPLING -> "Thompson"
            BanditMode.UCB1 -> "UCB1"
        }
        return String.format(
            Locale.US,
            "H=%.2f bits · %s %.0f%% · %s selected %s",
            belief.entropyBits,
            belief.dominantHypothesis.shortName,
            belief.dominantConfidence * 100.0,
            modeLabel,
            arm.shortTitle
        )
    }

    private fun buildIntakeFallback(
        userMessage: String,
        s: FourteenParameterSnapshot,
        belief: BeliefState,
        arm: InterventionArm
    ): String {
        val h1 = belief.probabilityOf(Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS) * 100.0
        val h2 = belief.probabilityOf(Hypothesis.H2_AUTONOMIC_FATIGUE_DEPLETION) * 100.0
        val h3 = belief.probabilityOf(Hypothesis.H3_REGULATED_BASELINE) * 100.0
        val lead = if (userMessage.isNotBlank()) "Check-in logged. " else ""
        return String.format(
            Locale.US,
            "%sFrom Stress %d/10, Relaxation %d/10, and live HR %.1f BPM (%+.1f BPM vs %.1f BPM baseline, Signal Quality %.0f%%), Loop 0 priors are set to Acute Stress %.0f%%, Autonomic Fatigue %.0f%%, and Regulated Baseline %.0f%% (Entropy %.2f bits).\n\nTo separate phasic sympathetic arousal from fatigue depletion with maximum information gain, %s selects %s (%s). Accept to begin the 60s probe or push back for an alternative.",
            lead,
            s.subjectiveStressRating,
            s.subjectiveRelaxationRating,
            s.currentHeartRateBpm,
            s.hrDeviationBpm,
            s.baselineHeartRateBpm,
            s.signalQualityConfidencePercent,
            h1,
            h2,
            h3,
            belief.entropyBits,
            belief.banditMode.displayName,
            arm.title,
            arm.cadenceSummary
        )
    }

    private fun buildPushbackFallback(
        rejectedArm: InterventionArm,
        replacementArm: InterventionArm,
        excludeSameModality: Boolean,
        belief: BeliefState
    ): String {
        val exclusionScope = if (excludeSameModality) {
            "all breathing arms"
        } else {
            rejectedArm.shortTitle
        }
        return String.format(
            Locale.US,
            "Understood — excluding %s while preserving your Loop %d posterior beliefs (Entropy %.2f bits, %s at %.0f%%).\n\nUnder %s, the next highest-utility micro-intervention is %s (%s). It still tests autonomic recovery trend and response latency cleanly without requiring respiratory pacing.",
            exclusionScope,
            belief.loopCount,
            belief.entropyBits,
            belief.dominantHypothesis.displayName,
            belief.dominantConfidence * 100.0,
            belief.banditMode.displayName,
            replacementArm.title,
            replacementArm.cadenceSummary
        )
    }

    private fun buildPostSessionFallback(
        executedArm: InterventionArm,
        pre: FourteenParameterSnapshot,
        post: FourteenParameterSnapshot,
        deltas: ParameterDeltaSnapshot,
        belief: BeliefState,
        nextArm: InterventionArm?
    ): String {
        val latencyStr = post.responseLatencySec?.let { String.format(Locale.US, "%.1fs", it) } ?: "not reached"
        val header = String.format(
            Locale.US,
            "Loop %d update (%s · Adherence %.0f%%): Current HR shifted %.1f -> %.1f BPM (%+.1f BPM), Response Magnitude %+.1f BPM, Recovery Trend %+.1f BPM/min, and Response Latency %s. Subjective Stress moved %+d and Relaxation %+d (Effectiveness %d/10).",
            belief.loopCount,
            executedArm.shortTitle,
            post.interventionAdherencePercent,
            pre.currentHeartRateBpm,
            post.currentHeartRateBpm,
            deltas.deltaCurrentHeartRateBpm,
            post.responseMagnitudeBpm,
            post.hrRecoveryTrendBpmPerMin,
            latencyStr,
            deltas.deltaSubjectiveStress,
            deltas.deltaSubjectiveRelaxation,
            post.perceivedEffectivenessRating
        )

        val oddsShift = String.format(
            Locale.US,
            "Bayesian odds updated (reliability weight %.2f): %s now leads at %.1f%% as Shannon Entropy moved %.2f -> %.2f bits (ΔH %+.2f bits).",
            deltas.reliabilityWeight,
            belief.dominantHypothesis.displayName,
            belief.dominantConfidence * 100.0,
            belief.previousEntropyBits,
            belief.entropyBits,
            belief.expectedInfoGainBits
        )

        val closing = if (belief.isConverged) {
            "Convergence target (>= 85%) reached. Root-cause inference is locked at ${belief.dominantHypothesis.displayName}. You can export convergence_log.csv from the Engine tab or run a fresh check-in anytime."
        } else {
            val next = nextArm ?: belief.recommendedArm
            "Confidence is still below the 85% convergence target. For Loop ${belief.loopCount + 1}, ${belief.banditMode.displayName} recommends ${next.title} (${next.cadenceSummary}) to tighten posterior separation."
        }

        return "$header\n\n$oddsShift\n\n$closing"
    }

    private fun buildGeneralFallback(
        userMessage: String,
        s: FourteenParameterSnapshot,
        belief: BeliefState,
        arm: InterventionArm?
    ): String {
        val nextNote = if (belief.isConverged) {
            "Hypothesis has converged on ${belief.dominantHypothesis.displayName} (${String.format(Locale.US, "%.0f%%", belief.dominantConfidence * 100.0)})."
        } else {
            val target = arm ?: belief.recommendedArm
            "Next recommended 60s probe: ${target.title} (${target.cadenceSummary})."
        }
        return String.format(
            Locale.US,
            "Noted (\"%s\"). Current HR is %.1f BPM (Deviation %+.1f BPM, Slope %+.1f BPM/min, Stability %.0f%%, Signal Quality %.0f%%). %s leads at %.0f%% (H=%.2f bits). %s",
            userMessage.take(60),
            s.currentHeartRateBpm,
            s.hrDeviationBpm,
            s.hrTrendSlopeBpmPerMin,
            s.hrStabilityPercent,
            s.signalQualityConfidencePercent,
            belief.dominantHypothesis.shortName,
            belief.dominantConfidence * 100.0,
            belief.entropyBits,
            nextNote
        )
    }

    companion object {
        const val OPENAI_RESPONSES_URL = "https://api.openai.com/v1/responses"
        const val OPENAI_MODEL = "gpt-6-luna"
        const val MAX_MEMORY_TURNS = 20
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val SYSTEM_INSTRUCTIONS = """
            You are AuraLoop, a concise clinical-grade autonomic experimentation guide inside an Android closed-loop biometric system.
            STRICT RULES:
            1. Reference ONLY the 14 locked AuraLoop parameters: Current Heart Rate (BPM), Baseline Heart Rate, HR Deviation, HR Trend / Slope, HR Stability, HR Recovery Trend, Signal Quality / Confidence, Baseline Quality, Subjective Stress Rating, Subjective Relaxation / State Rating, Intervention Adherence, Response Magnitude, Response Latency, and Perceived Intervention Effectiveness.
            2. NEVER mention or fabricate SpO2, HRV, RMSSD, SDNN, pNN50, LF/HF, Baevsky SI, Poincare SD1/SD2, or RSA.
            3. Use zero emojis. Keep replies crisp (3-5 sentences), scientifically transparent about Bayesian odds shifts, Shannon entropy H, information gain ΔH, and Multi-Armed Bandit rationale.
            4. Respect user pushback smoothly without losing loop state, explaining why the next-best intervention arm was selected.
        """.trimIndent()
    }
}
