package com.example.voice

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

private const val SAMPLE_RATE_HZ = 16_000
private const val FRAME_LEN = 320 // 20ms @ 16kHz
private const val HOP_LEN = 160   // 10ms hop

// 16 log-spaced vocal frequencies covering fundamental harmonics + F1..F4 formants (160Hz - 3800Hz)
private val VOCAL_BAND_FREQS_HZ = floatArrayOf(
    160f, 210f, 270f, 340f,
    430f, 540f, 680f, 850f,
    1060f, 1320f, 1650f, 2050f,
    2480f, 2920f, 3360f, 3800f,
)

private val HAMMING_WINDOW = FloatArray(FRAME_LEN) { i ->
    (0.54f - 0.46f * cos(2.0 * PI * i / (FRAME_LEN - 1)).toFloat())
}

data class SpeakerProfile(
    val bands: FloatArray,
    val pitchHz: Float,
    val voicedFrames: Int,
) {
    fun serialize(): String {
        val bandsStr = bands.joinToString(",") { String.format(java.util.Locale.US, "%.5f", it) }
        return String.format(java.util.Locale.US, "%.2f|%d|%s", pitchHz, voicedFrames, bandsStr)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpeakerProfile) return false
        return bands.contentEquals(other.bands) && pitchHz == other.pitchHz && voicedFrames == other.voicedFrames
    }

    override fun hashCode(): Int {
        var result = bands.contentHashCode()
        result = 31 * result + pitchHz.hashCode()
        result = 31 * result + voicedFrames
        return result
    }

    companion object {
        fun deserialize(raw: String): SpeakerProfile? {
            val parts = raw.trim().split("|")
            if (parts.size != 3) return null
            val pitch = parts[0].toFloatOrNull() ?: return null
            val frames = parts[1].toIntOrNull() ?: return null
            val vals = parts[2].split(",").mapNotNull { it.toFloatOrNull() }
            if (vals.size != VOCAL_BAND_FREQS_HZ.size) return null
            return SpeakerProfile(vals.toFloatArray(), pitch, frames)
        }
    }
}

object SpeakerVerifier {

    fun stripWavHeader(wavBytes: ByteArray): ByteArray =
        if (wavBytes.size > 44 &&
            wavBytes[0] == 'R'.code.toByte() &&
            wavBytes[1] == 'I'.code.toByte() &&
            wavBytes[2] == 'F'.code.toByte() &&
            wavBytes[3] == 'F'.code.toByte()
        ) {
            wavBytes.copyOfRange(44, wavBytes.size)
        } else {
            wavBytes
        }

    fun pcmBytesToShorts(pcmBytes: ByteArray): ShortArray {
        val count = pcmBytes.size / 2
        val out = ShortArray(count)
        for (i in 0 until count) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }

    /**
     * Filters out mechanical clicks, flat fan/AC hum, quiet room noise, and clipped static on-device
     * before sending audio to Gemini.
     */
    fun isSpeechLike(pcmBytes: ByteArray): Boolean {
        val samples = pcmBytesToShorts(pcmBytes)
        if (samples.size < FRAME_LEN * 4) return false

        val rmsList = ArrayList<Float>(samples.size / HOP_LEN)
        val zcrList = ArrayList<Float>(samples.size / HOP_LEN)
        var peakRms = 0f
        var offset = 0
        while (offset + FRAME_LEN <= samples.size) {
            var sumSq = 0.0
            var zeroCrossings = 0
            var prev = samples[offset].toInt()
            for (i in offset until offset + FRAME_LEN) {
                val cur = samples[i].toInt()
                sumSq += (cur * cur).toDouble()
                if ((cur >= 0 && prev < 0) || (cur < 0 && prev >= 0)) {
                    zeroCrossings++
                }
                prev = cur
            }
            val rms = sqrt(sumSq / FRAME_LEN).toFloat()
            val zcr = zeroCrossings.toFloat() / FRAME_LEN.toFloat()
            if (rms > peakRms) peakRms = rms
            rmsList.add(rms)
            zcrList.add(zcr)
            offset += HOP_LEN
        }
        if (rmsList.size < 5 || peakRms < 280f) return false

        val activeGate = max(210f, peakRms * 0.24f)
        var vocalLikeFrames = 0
        for (idx in rmsList.indices) {
            if (rmsList[idx] >= activeGate && zcrList[idx] in 0.012f..0.30f) {
                vocalLikeFrames++
            }
        }
        if (vocalLikeFrames < 4) return false

        val sorted = rmsList.sorted()
        val medianRms = sorted[sorted.size / 2].coerceAtLeast(1f)
        val p90Rms = sorted[(sorted.size * 9) / 10]
        // Steady noise (fan/wind) has near-constant amplitude; clear human speech modulates dynamically
        return (p90Rms / medianRms >= 1.28f) || vocalLikeFrames >= 8
    }

    /**
     * Trims leading & trailing dead air so audio uploads are smaller and free of silence hallucinations.
     */
    fun trimSilencePcm(pcmBytes: ByteArray): ByteArray {
        val samples = pcmBytesToShorts(pcmBytes)
        if (samples.size < FRAME_LEN * 4) return pcmBytes

        val frameRms = FloatArray((samples.size - FRAME_LEN) / HOP_LEN + 1)
        var peakRms = 0f
        for (f in frameRms.indices) {
            val offset = f * HOP_LEN
            var sumSq = 0.0
            for (i in offset until offset + FRAME_LEN) {
                val s = samples[i].toDouble()
                sumSq += s * s
            }
            val rms = sqrt(sumSq / FRAME_LEN).toFloat()
            frameRms[f] = rms
            if (rms > peakRms) peakRms = rms
        }
        if (peakRms < 180f) return pcmBytes

        val gate = max(160f, peakRms * 0.16f)
        val firstActive = frameRms.indexOfFirst { it >= gate }
        val lastActive = frameRms.indexOfLast { it >= gate }
        if (firstActive < 0 || lastActive < firstActive) return pcmBytes

        // Keep 6 frames (~60-120ms) pre/post margin so initial consonants aren't clipped
        val startFrame = (firstActive - 8).coerceAtLeast(0)
        val endFrame = (lastActive + 8).coerceAtMost(frameRms.lastIndex)
        val startByte = (startFrame * HOP_LEN * 2).coerceIn(0, pcmBytes.size)
        val endByte = ((endFrame * HOP_LEN + FRAME_LEN) * 2).coerceIn(startByte, pcmBytes.size)
        return if (endByte - startByte >= FRAME_LEN * 4) {
            pcmBytes.copyOfRange(startByte, endByte)
        } else {
            pcmBytes
        }
    }

    fun trimSilenceWav(wavBytes: ByteArray): ByteArray {
        val pcm = stripWavHeader(wavBytes)
        val trimmed = trimSilencePcm(pcm)
        return wrapPcmAsWav(trimmed)
    }

    fun extractProfileFromWav(wavBytes: ByteArray): SpeakerProfile? =
        extractProfile(stripWavHeader(wavBytes))

    fun extractProfile(pcmBytes: ByteArray): SpeakerProfile? {
        val samples = pcmBytesToShorts(pcmBytes)
        if (samples.size < FRAME_LEN * 4) return null

        var peakRms = 0f
        var scanOffset = 0
        while (scanOffset + FRAME_LEN <= samples.size) {
            var sumSq = 0.0
            for (i in scanOffset until scanOffset + FRAME_LEN) {
                val s = samples[i].toDouble()
                sumSq += s * s
            }
            val rms = sqrt(sumSq / FRAME_LEN).toFloat()
            if (rms > peakRms) peakRms = rms
            scanOffset += HOP_LEN
        }
        if (peakRms < 160f) return null

        val activeThreshold = max(160f, peakRms * 0.22f)
        val bandSum = FloatArray(VOCAL_BAND_FREQS_HZ.size)
        val pitchSamples = mutableListOf<Float>()
        var voicedCount = 0

        val frameBuf = FloatArray(FRAME_LEN)
        var offset = 0
        while (offset + FRAME_LEN <= samples.size) {
            var sumSq = 0.0
            var zeroCrossings = 0
            var prev = samples[offset].toInt()
            for (i in 0 until FRAME_LEN) {
                val s = samples[offset + i].toInt()
                sumSq += (s * s).toDouble()
                if ((s >= 0 && prev < 0) || (s < 0 && prev >= 0)) zeroCrossings++
                prev = s
                frameBuf[i] = (s / 32768f) * HAMMING_WINDOW[i]
            }
            val rms = sqrt(sumSq / FRAME_LEN).toFloat()
            val zcr = zeroCrossings.toFloat() / FRAME_LEN.toFloat()

            if (rms >= activeThreshold && zcr in 0.012f..0.28f) {
                voicedCount++
                for (b in VOCAL_BAND_FREQS_HZ.indices) {
                    val power = goertzelPower(frameBuf, VOCAL_BAND_FREQS_HZ[b])
                    bandSum[b] += ln(1f + power * 1000f)
                }
                estimatePitchHz(samples, offset)?.let { pitchSamples.add(it) }
            }
            offset += HOP_LEN
        }

        if (voicedCount < 4) return null

        val avgBands = FloatArray(VOCAL_BAND_FREQS_HZ.size) { i -> bandSum[i] / voicedCount }
        val normalizedBands = zeroMeanL2Normalize(avgBands)
        val medianPitch = if (pitchSamples.isNotEmpty()) {
            pitchSamples.sorted()[pitchSamples.size / 2]
        } else {
            0f
        }
        return SpeakerProfile(normalizedBands, medianPitch, voicedCount)
    }

    fun averageProfiles(profiles: List<SpeakerProfile>): SpeakerProfile? {
        if (profiles.isEmpty()) return null
        val dim = VOCAL_BAND_FREQS_HZ.size
        val sum = FloatArray(dim)
        var totalFrames = 0
        val pitches = mutableListOf<Float>()
        for (p in profiles) {
            if (p.bands.size != dim) continue
            for (i in 0 until dim) {
                sum[i] += p.bands[i]
            }
            totalFrames += p.voicedFrames
            if (p.pitchHz > 0f) pitches.add(p.pitchHz)
        }
        if (totalFrames == 0) return null
        val normalized = zeroMeanL2Normalize(sum)
        val pitch = if (pitches.isNotEmpty()) pitches.sorted()[pitches.size / 2] else 0f
        return SpeakerProfile(normalized, pitch, totalFrames)
    }

    /**
     * Returns similarity score in [0f, 1f].
     */
    fun computeSimilarity(enrolled: SpeakerProfile, candidate: SpeakerProfile): Float {
        if (enrolled.bands.size != candidate.bands.size) return 0f
        var dot = 0f
        for (i in enrolled.bands.indices) {
            dot += enrolled.bands[i] * candidate.bands[i]
        }
        val spectralSim = ((dot + 1f) * 0.5f).coerceIn(0f, 1f)

        return if (enrolled.pitchHz > 0f && candidate.pitchHz > 0f) {
            val pitchRatio = abs(enrolled.pitchHz - candidate.pitchHz) / max(enrolled.pitchHz, candidate.pitchHz)
            val pitchSim = (1f - pitchRatio * 1.45f).coerceIn(0f, 1f)
            (0.70f * spectralSim + 0.30f * pitchSim).coerceIn(0f, 1f)
        } else {
            spectralSim
        }
    }

    fun combineWavClips(wavClips: List<ByteArray>): ByteArray {
        val pcmStream = ByteArrayOutputStream()
        for (clip in wavClips) {
            val pcm = stripWavHeader(clip)
            if (pcm.isNotEmpty()) {
                pcmStream.write(pcm)
            }
        }
        val combinedPcm = pcmStream.toByteArray()
        return wrapPcmAsWav(combinedPcm)
    }

    private fun wrapPcmAsWav(pcmData: ByteArray): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = SAMPLE_RATE_HZ * channels * bitsPerSample / 8
        val totalAudioLen = pcmData.size
        val totalDataLen = totalAudioLen + 36
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        writeIntLE(header, 4, totalDataLen)
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        writeIntLE(header, 16, 16)
        header[20] = 1; header[21] = 0
        header[22] = channels.toByte(); header[23] = 0
        writeIntLE(header, 24, SAMPLE_RATE_HZ)
        writeIntLE(header, 28, byteRate)
        header[32] = (channels * bitsPerSample / 8).toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        writeIntLE(header, 40, totalAudioLen)
        return header + pcmData
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun goertzelPower(frame: FloatArray, targetFreqHz: Float): Float {
        val k = (0.5f + (FRAME_LEN * targetFreqHz) / SAMPLE_RATE_HZ).toInt()
        val omega = (2.0 * PI * k / FRAME_LEN).toFloat()
        val coeff = 2f * cos(omega)
        var q1 = 0f
        var q2 = 0f
        for (sample in frame) {
            val q0 = coeff * q1 - q2 + sample
            q2 = q1
            q1 = q0
        }
        return (q1 * q1 + q2 * q2 - q1 * q2 * coeff).coerceAtLeast(0f) / (FRAME_LEN * FRAME_LEN)
    }

    private fun estimatePitchHz(samples: ShortArray, offset: Int): Float? {
        // Pitch range 75Hz .. 340Hz -> lag 47 .. 213 at 16kHz
        val minLag = 47
        val maxLag = 213
        if (offset + FRAME_LEN > samples.size) return null

        var energy0 = 0.0
        for (i in 0 until FRAME_LEN) {
            val v = samples[offset + i].toDouble()
            energy0 += v * v
        }
        if (energy0 < 1e6) return null

        var bestLag = -1
        var bestCorr = 0.0
        for (lag in minLag..maxLag) {
            var num = 0.0
            var denomA = 0.0
            var denomB = 0.0
            val limit = FRAME_LEN - lag
            for (i in 0 until limit) {
                val a = samples[offset + i].toDouble()
                val b = samples[offset + i + lag].toDouble()
                num += a * b
                denomA += a * a
                denomB += b * b
            }
            val denom = sqrt(denomA * denomB)
            if (denom > 0.0) {
                val corr = num / denom
                if (corr > bestCorr) {
                    bestCorr = corr
                    bestLag = lag
                }
            }
        }
        return if (bestLag > 0 && bestCorr >= 0.45) {
            SAMPLE_RATE_HZ.toFloat() / bestLag.toFloat()
        } else {
            null
        }
    }

    private fun zeroMeanL2Normalize(vec: FloatArray): FloatArray {
        val mean = vec.average().toFloat()
        var sumSq = 0f
        val shifted = FloatArray(vec.size) { i ->
            val d = vec[i] - mean
            sumSq += d * d
            d
        }
        val norm = sqrt(sumSq).coerceAtLeast(1e-6f)
        for (i in shifted.indices) {
            shifted[i] = shifted[i] / norm
        }
        return shifted
    }
}
