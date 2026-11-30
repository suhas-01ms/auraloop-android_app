package com.example

import com.example.engine.BayesBanditEngine
import com.example.engine.SignalExtractor
import com.example.llm.AuraLoopAgent
import com.example.model.BanditMode
import com.example.model.Hypothesis
import com.example.model.InterventionArm
import com.example.model.ParameterId
import com.example.model.RawHeartRatePacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AuraLoopEngineTest {

    @Test
    fun strict14ParameterLockHasExactCount() {
        assertEquals(14, ParameterId.entries.size)
        val extractor = SignalExtractor()
        val snap = extractor.currentSnapshot()
        assertEquals(14, snap.toLockedParameterRows().size)
    }

    @Test
    fun signalExtractorFiltersSpikesAndComputesResponseLatency() {
        val extractor = SignalExtractor()
        var t = 1_000_000L

        // Calibrate baseline around 68 BPM
        extractor.startBaselineCalibration()
        repeat(15) {
            t += 1000L
            extractor.ingestPacket(RawHeartRatePacket(t, 68.0, "TEST", it.toLong()))
        }
        val baseSnap = extractor.completeBaselineCalibration()
        assertEquals(68.0, baseSnap.baselineHeartRateBpm, 0.5)
        assertTrue(baseSnap.baselineQualityPercent >= 90.0)

        // Elevated pre-session HR at 96 BPM
        repeat(8) {
            t += 1000L
            extractor.ingestPacket(RawHeartRatePacket(t, 96.0, "TEST", 100L + it))
        }
        // Inject massive +45 BPM/s motion spike -> must be rejected
        t += 1000L
        val afterSpike = extractor.ingestPacket(RawHeartRatePacket(t, 141.0, "TEST", 199L))
        assertTrue(afterSpike.currentHeartRateBpm < 105.0)

        // Begin 60s intervention and drop HR below Pre_HR - 2.0 BPM sustained >= 5s
        extractor.beginInterventionSession(60, t)
        for (sec in 1..20) {
            t += 1000L
            val bpm = if (sec < 6) 95.5 else 88.0 - (sec * 0.2)
            extractor.ingestPacket(RawHeartRatePacket(t, bpm, "TEST", 200L + sec))
        }
        val (pre, post, deltas) = extractor.finalizeInterventionSession(
            completedSecondsOverride = 60.0,
            postStressRating = 4,
            postRelaxationRating = 7,
            perceivedEffectiveness = 9
        )
        assertNotNull(post.responseLatencySec)
        assertTrue(post.responseMagnitudeBpm > 3.0)
        assertTrue(deltas.deltaCurrentHeartRateBpm < -3.0)
        assertEquals(100.0, post.interventionAdherencePercent, 0.1)
        assertTrue(pre.currentHeartRateBpm > post.currentHeartRateBpm)
    }

    @Test
    fun bayesBanditEngineConvergesAndSanitizesCsvFormulaInjection() {
        val engine = BayesBanditEngine(Random(42))
        val extractor = SignalExtractor()
        var t = 2_000_000L

        extractor.startBaselineCalibration()
        repeat(15) {
            t += 1000L
            extractor.ingestPacket(RawHeartRatePacket(t, 66.0, "TEST", it.toLong()))
        }
        extractor.completeBaselineCalibration()

        // Acute sympathetic stress intake
        repeat(10) {
            t += 1000L
            extractor.ingestPacket(RawHeartRatePacket(t, 96.0, "TEST", 50L + it))
        }
        val intakeSnap = extractor.updateSubjectiveRatings(stressRating = 8, relaxationRating = 3)
        val loop0 = engine.initializePriorsFromIntake(8, 3, "anxious and racing", intakeSnap)
        assertEquals(0, loop0.loopCount)
        assertTrue(loop0.entropyBits > 0.5)

        // Loop 1 & Loop 2 strong vagal responses -> should converge >= 85% on H1 Acute Stress
        var latestBelief = loop0
        repeat(2) { loopIdx ->
            val arm = latestBelief.recommendedArm
            extractor.beginInterventionSession(60, t)
            for (sec in 1..60) {
                t += 1000L
                val bpm = (94.0 - sec * 0.25).coerceAtLeast(74.0)
                extractor.ingestPacket(RawHeartRatePacket(t, bpm, "TEST", 1000L * (loopIdx + 1) + sec))
            }
            val (pre, post, deltas) = extractor.finalizeInterventionSession(
                completedSecondsOverride = 60.0,
                postStressRating = 4 - loopIdx,
                postRelaxationRating = 7 + loopIdx,
                perceivedEffectiveness = 9
            )
            latestBelief = engine.updateBeliefsAndBandit(
                executedArm = arm,
                preSnapshot = pre,
                postSnapshot = post,
                deltas = deltas,
                rationaleSummary = "=CMD|' /C calc'!A0" // Adversarial formula injection payload
            )
        }

        assertEquals(Hypothesis.H1_ACUTE_SYMPATHETIC_STRESS, latestBelief.dominantHypothesis)
        assertTrue("Expected convergence >= 85%, got ${latestBelief.dominantConfidence}", latestBelief.isConverged)

        // Verify UCB1 & pushback exclusion preserve loop state
        val ucbBelief = engine.setBanditMode(BanditMode.UCB1)
        assertEquals(BanditMode.UCB1, ucbBelief.banditMode)
        val (replacement, afterPushback) = engine.excludeArmAndReselect(
            InterventionArm.PACED_BREATHING_478,
            excludeSameModality = true
        )
        assertTrue(replacement.modalityTag != "BREATHING")
        assertEquals(2, afterPushback.loopCount)

        // Verify CSV formula injection sanitization
        val csv = engine.generateConvergenceLogCsv()
        assertTrue(csv.contains("\"'=CMD|' /C calc'!A0\""))
        assertEquals("\"'=SUM(A1:A2)\"", BayesBanditEngine.sanitizeCsvField("=SUM(A1:A2)"))
        assertEquals("\"'+1+1\"", BayesBanditEngine.sanitizeCsvField("+1+1"))
        assertEquals("\"'-2+3\"", BayesBanditEngine.sanitizeCsvField("-2+3"))
        assertEquals("\"'@SUM(1,2)\"", BayesBanditEngine.sanitizeCsvField("@SUM(1,2)"))
        assertEquals("\"'\tcmd\"", BayesBanditEngine.sanitizeCsvField("\tcmd"))
    }

    @Test
    fun responsesApiParserExtractsOutputTextAndResponseId() {
        val agent = AuraLoopAgent()
        val sampleResponse = """
            {
              "id": "resp_abc123",
              "output": [
                {
                  "type": "message",
                  "role": "assistant",
                  "content": [
                    {
                      "type": "output_text",
                      "text": "Posteriors updated cleanly."
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val (text, id) = agent.parseResponsesApiOutput(sampleResponse)
        assertEquals("Posteriors updated cleanly.", text)
        assertEquals("resp_abc123", id)
    }

    @Test
    fun bleHeartRateParserDecodesUint8Uint16AndContactFlags() {
        // UINT8 format (bit0=0), sensor contact supported & detected (bits 1..2 = 0b11 -> 0x06), HR = 76 BPM
        val uint8Packet = byteArrayOf(0x06.toByte(), 76.toByte())
        val parsed8 = com.example.data.BleMcubeWristbandDataSource.parseBleHeartRateMeasurement(uint8Packet)
        assertNotNull(parsed8)
        assertEquals(76.0, parsed8!!.bpm, 0.01)
        assertEquals(true, parsed8.sensorContactDetected)

        // UINT16 format (bit0=1), sensor contact supported & NOT detected (bits 1..2 = 0b10 -> 0x04), HR = 132 BPM (0x0084 LE)
        val uint16Packet = byteArrayOf(0x05.toByte(), 0x84.toByte(), 0x00.toByte())
        val parsed16 = com.example.data.BleMcubeWristbandDataSource.parseBleHeartRateMeasurement(uint16Packet)
        assertNotNull(parsed16)
        assertEquals(132.0, parsed16!!.bpm, 0.01)
        assertEquals(false, parsed16.sensorContactDetected)
    }
}
