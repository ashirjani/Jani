package com.example

import com.example.voice.SpeakerProfile
import com.example.voice.SpeakerVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpeakerVerifierTest {

    private fun synthesizePcm16(
        durationMs: Int,
        sampleRate: Int = 16_000,
        generator: (sampleIdx: Int, tSec: Double) -> Double,
    ): ByteArray {
        val count = (sampleRate * durationMs) / 1000
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate.toDouble()
            val sample = generator(i, t).coerceIn(-32767.0, 32767.0).toInt().toShort()
            out[i * 2] = (sample.toInt() and 0xFF).toByte()
            out[i * 2 + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun serializeDeserializeRoundTripPreservesProfile() {
        val bands = FloatArray(16) { i -> (i - 7.5f) * 0.05f }
        val original = SpeakerProfile(bands = bands, pitchHz = 142.35f, voicedFrames = 24)
        val restored = SpeakerProfile.deserialize(original.serialize())
        assertNotNull(restored)
        assertEquals(original.pitchHz, restored!!.pitchHz, 0.05f)
        assertEquals(original.voicedFrames, restored.voicedFrames)
        assertEquals(original.bands.size, restored.bands.size)
        for (i in bands.indices) {
            assertEquals(original.bands[i], restored.bands[i], 0.001f)
        }
    }

    @Test
    fun isSpeechLikeRejectsSilenceAndModulatedSpeechPasses() {
        val quietHum = synthesizePcm16(500) { _, t ->
            40.0 * sin(2.0 * PI * 60.0 * t)
        }
        assertFalse(SpeakerVerifier.isSpeechLike(quietHum))

        val speechBurst = synthesizePcm16(700) { _, t ->
            val syllabicEnv = if ((t * 4.0).toInt() % 2 == 0) 1.0 else 0.12
            syllabicEnv * (
                5000.0 * sin(2.0 * PI * 140.0 * t) +
                    3200.0 * sin(2.0 * PI * 430.0 * t) +
                    1800.0 * sin(2.0 * PI * 1320.0 * t)
                )
        }
        assertTrue(SpeakerVerifier.isSpeechLike(speechBurst))
    }

    @Test
    fun ownerMatchScoresHigherThanDistinctSpeaker() {
        val ownerSampleA = synthesizePcm16(1200) { _, t ->
            4500.0 * sin(2.0 * PI * 125.0 * t) +
                3800.0 * sin(2.0 * PI * 430.0 * t) +
                2400.0 * sin(2.0 * PI * 1060.0 * t)
        }
        val ownerSampleB = synthesizePcm16(1200) { _, t ->
            4300.0 * sin(2.0 * PI * 128.0 * t) +
                3600.0 * sin(2.0 * PI * 430.0 * t) +
                2200.0 * sin(2.0 * PI * 1060.0 * t)
        }
        val otherSpeaker = synthesizePcm16(1200) { _, t ->
            4500.0 * sin(2.0 * PI * 260.0 * t) +
                3800.0 * sin(2.0 * PI * 850.0 * t) +
                2600.0 * sin(2.0 * PI * 2480.0 * t)
        }

        val profA = SpeakerVerifier.extractProfile(ownerSampleA)
        val profB = SpeakerVerifier.extractProfile(ownerSampleB)
        val profOther = SpeakerVerifier.extractProfile(otherSpeaker)

        assertNotNull(profA)
        assertNotNull(profB)
        assertNotNull(profOther)

        val sameScore = SpeakerVerifier.computeSimilarity(profA!!, profB!!)
        val diffScore = SpeakerVerifier.computeSimilarity(profA, profOther!!)

        assertTrue("Expected same speaker >= 0.80, got $sameScore", sameScore >= 0.80f)
        assertTrue("Expected same speaker ($sameScore) > different speaker ($diffScore)", sameScore > diffScore + 0.15f)
    }

    @Test
    fun combineWavClipsCreatesValidWaveFile() {
        val pcm1 = synthesizePcm16(200) { _, t -> 2000.0 * sin(2.0 * PI * 200.0 * t) }
        val pcm2 = synthesizePcm16(200) { _, t -> 2000.0 * sin(2.0 * PI * 220.0 * t) }
        val wav1 = SpeakerVerifier.combineWavClips(listOf(pcm1))
        val combined = SpeakerVerifier.combineWavClips(listOf(wav1, pcm2))

        assertEquals('R'.code.toByte(), combined[0])
        assertEquals('I'.code.toByte(), combined[1])
        assertEquals('F'.code.toByte(), combined[2])
        assertEquals('F'.code.toByte(), combined[3])
        assertEquals(44 + pcm1.size + pcm2.size, combined.size)
    }

    @Test
    fun steadyConstantHumRejectedAndSilenceTrimmed() {
        val flatFanHum = synthesizePcm16(700) { _, t ->
            320.0 * sin(2.0 * PI * 120.0 * t)
        }
        assertFalse(SpeakerVerifier.isSpeechLike(flatFanHum))

        val paddedSpeech = synthesizePcm16(1500) { _, t ->
            if (t in 0.45..0.95) {
                val syllabic = if (((t - 0.45) * 6.0).toInt() % 2 == 0) 1.0 else 0.15
                syllabic * (
                    4200.0 * sin(2.0 * PI * 145.0 * t) +
                        2600.0 * sin(2.0 * PI * 430.0 * t)
                    )
            } else {
                0.0
            }
        }
        val trimmed = SpeakerVerifier.trimSilencePcm(paddedSpeech)
        assertTrue(trimmed.size < (paddedSpeech.size * 7) / 10)
        assertTrue(SpeakerVerifier.isSpeechLike(trimmed))
    }
}
