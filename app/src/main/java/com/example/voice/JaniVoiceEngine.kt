package com.example.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val TAG = "JaniVoiceEngine"
private const val SAMPLE_RATE = 16_000
private const val FRAME_SAMPLES = 640 // 40ms @ 16kHz
private const val FRAME_BYTES = FRAME_SAMPLES * 2
private const val PRE_ROLL_FRAMES = 6 // 240ms pre-roll
private const val MIN_SPEECH_FRAMES = 6 // 240ms min active speech (stops tiny coughs/clicks)
private const val SILENCE_END_FRAMES = 10 // 400ms silence ends utterance snappily
private const val MAX_SPEECH_FRAMES = 240 // 9.6s max single utterance

class JaniVoiceEngine(context: Context) : TextToSpeech.OnInitListener {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var tts: TextToSpeech? = TextToSpeech(appContext, this)
    private var ttsReady = false

    private var recordJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null

    private val _continuousMode = MutableStateFlow(false)
    val continuousMode: StateFlow<Boolean> = _continuousMode.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    @Volatile
    private var currentLanguageCode: String = "auto"

    @Volatile
    private var currentVoiceGender: String = "male"

    @Volatile
    private var lastSpokenEndedAtMs: Long = 0L

    @Volatile
    var lastSpokenText: String = ""
        private set

    @Volatile
    private var enrollmentCaptureStream: ByteArrayOutputStream? = null
    private val enrollmentCaptureLock = Any()

    private var onAudioUtteranceCallback: ((ByteArray) -> Unit)? = null
    private var ttsWatchdogRunnable: Runnable? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post { _isSpeaking.value = true }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        clearTtsWatchdog()
                        _isSpeaking.value = false
                        lastSpokenEndedAtMs = System.currentTimeMillis()
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        clearTtsWatchdog()
                        _isSpeaking.value = false
                        lastSpokenEndedAtMs = System.currentTimeMillis()
                    }
                }
            })
        } else {
            Log.w(TAG, "TTS initialization failed with status $status")
        }
    }

    @SuppressLint("MissingPermission")
    fun startContinuousListening(
        languageCode: String = "auto",
        onAudioUtterance: (ByteArray) -> Unit,
    ) {
        currentLanguageCode = languageCode
        onAudioUtteranceCallback = onAudioUtterance
        _voiceError.value = null

        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _continuousMode.value = false
            _isListening.value = false
            _voiceError.value = "Microphone permission is required."
            return
        }

        if (_continuousMode.value && recordJob?.isActive == true) {
            return
        }

        _continuousMode.value = true
        _partialTranscript.value = ""
        recordJob?.cancel()
        recordJob = engineScope.launch {
            runContinuousAudioLoop()
        }
    }

    fun updateLanguage(languageCode: String) {
        currentLanguageCode = languageCode
    }

    fun setVoiceGender(gender: String) {
        currentVoiceGender = if (gender.equals("female", ignoreCase = true)) "female" else "male"
    }

    fun setTranscriptPreview(text: String) {
        _partialTranscript.value = text
    }

    fun stopListening() {
        _continuousMode.value = false
        _isListening.value = false
        _rmsLevel.value = 0f
        _partialTranscript.value = ""
        recordJob?.cancel()
        recordJob = null
        releaseAudioRecorder()
    }

    @SuppressLint("MissingPermission")
    private suspend fun runContinuousAudioLoop() {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 4)
        val bufferSize = maxOf(minBuf, FRAME_BYTES * 8)

        while (engineScope.isActive && _continuousMode.value) {
            val recorder = createBestAudioRecord(bufferSize)
            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                _continuousMode.value = false
                _isListening.value = false
                _voiceError.value = "Unable to access device microphone."
                return
            }

            audioRecord = recorder
            attachAudioEffects(recorder.audioSessionId)

            var needsReinit = false
            try {
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw IllegalStateException("AudioRecord failed to enter recording state")
                }
                _isListening.value = true
                _voiceError.value = null

                val shortBuf = ShortArray(FRAME_SAMPLES)
                val byteBuf = ByteArray(FRAME_BYTES)
                val preRoll = ArrayDeque<ByteArray>(PRE_ROLL_FRAMES + 1)
                val speechStream = ByteArrayOutputStream(32 * 1024)

                var ambientRms = 80f
                var inSpeech = false
                var wasSpeaking = false
                var consecutiveVoiceFrames = 0
                var consecutiveSilenceFrames = 0
                var totalSpeechFrames = 0
                var bargeInFrames = 0
                var zeroReadErrors = 0

                while (engineScope.isActive && _continuousMode.value) {
                    val readCount = recorder.read(shortBuf, 0, FRAME_SAMPLES)
                    if (readCount <= 0) {
                        zeroReadErrors++
                        if (zeroReadErrors >= 20) {
                            needsReinit = true
                            break
                        }
                        delay(20)
                        continue
                    }
                    zeroReadErrors = 0

                    var sumSq = 0.0
                    for (i in 0 until readCount) {
                        val s = shortBuf[i].toInt()
                        sumSq += (s * s).toDouble()
                        byteBuf[i * 2] = (s and 0xFF).toByte()
                        byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                    }
                    val rms = sqrt(sumSq / readCount).toFloat()
                    _rmsLevel.value = (rms / 1200f).coerceIn(0.05f, 1f)

                    val frameCopy = byteBuf.copyOf(readCount * 2)

                    val activeEnrollment = enrollmentCaptureStream
                    if (activeEnrollment != null) {
                        synchronized(enrollmentCaptureLock) {
                            enrollmentCaptureStream?.write(frameCopy)
                        }
                        inSpeech = false
                        consecutiveVoiceFrames = 0
                        consecutiveSilenceFrames = 0
                        totalSpeechFrames = 0
                        speechStream.reset()
                        continue
                    }

                    val speakingNow = _isSpeaking.value || (System.currentTimeMillis() - lastSpokenEndedAtMs < 650L)

                    if (speakingNow) {
                        wasSpeaking = true
                        // During TTS playback, detect user's voice speaking over JANI for instant barge-in
                        val bargeThreshold = maxOf(850f, ambientRms * 4.5f)
                        if (rms > bargeThreshold) {
                            bargeInFrames++
                            if (bargeInFrames >= 3) {
                                stopSpeaking()
                                wasSpeaking = false
                                bargeInFrames = 0
                                inSpeech = true
                                consecutiveVoiceFrames = 0
                                consecutiveSilenceFrames = 0
                                totalSpeechFrames = 0
                                speechStream.reset()
                                preRoll.forEach { speechStream.write(it) }
                                speechStream.write(frameCopy)
                                totalSpeechFrames++
                                _partialTranscript.value = "Hearing your voice..."
                            }
                        } else {
                            bargeInFrames = 0
                            if (preRoll.size >= PRE_ROLL_FRAMES) preRoll.removeFirst()
                            preRoll.addLast(frameCopy)
                        }
                        continue
                    }

                    if (wasSpeaking) {
                        wasSpeaking = false
                        preRoll.clear()
                    }

                    bargeInFrames = 0
                    val startThreshold = maxOf(175f, ambientRms * 2.25f)
                    val keepThreshold = maxOf(125f, ambientRms * 1.65f)

                    if (!inSpeech) {
                        if (preRoll.size >= PRE_ROLL_FRAMES) preRoll.removeFirst()
                        preRoll.addLast(frameCopy)

                        if (rms > startThreshold) {
                            consecutiveVoiceFrames++
                            if (consecutiveVoiceFrames >= 2 || rms > startThreshold * 1.50f) {
                                inSpeech = true
                                consecutiveVoiceFrames = 0
                                consecutiveSilenceFrames = 0
                                totalSpeechFrames = 0
                                speechStream.reset()
                                preRoll.forEach { speechStream.write(it) }
                                _partialTranscript.value = "Hearing your voice..."
                            }
                        } else {
                            consecutiveVoiceFrames = 0
                            ambientRms = (ambientRms * 0.94f + rms * 0.06f).coerceIn(30f, 220f)
                        }
                    } else {
                        speechStream.write(frameCopy)
                        totalSpeechFrames++

                        if (rms > keepThreshold) {
                            consecutiveSilenceFrames = 0
                        } else {
                            consecutiveSilenceFrames++
                        }

                        if (consecutiveSilenceFrames >= SILENCE_END_FRAMES || totalSpeechFrames >= MAX_SPEECH_FRAMES) {
                            val capturedPcm = speechStream.toByteArray()
                            val voiceFramesCount = totalSpeechFrames - consecutiveSilenceFrames
                            inSpeech = false
                            consecutiveSilenceFrames = 0
                            totalSpeechFrames = 0
                            speechStream.reset()
                            preRoll.clear()

                            if (voiceFramesCount >= MIN_SPEECH_FRAMES && SpeakerVerifier.isSpeechLike(capturedPcm)) {
                                val trimmedPcm = SpeakerVerifier.trimSilencePcm(capturedPcm)
                                if (SpeakerVerifier.isSpeechLike(trimmedPcm)) {
                                    _partialTranscript.value = "Processing speech..."
                                    val boostedPcm = normalizePcm16(trimmedPcm)
                                    val wav = wrapPcmAsWav(boostedPcm, SAMPLE_RATE, 1, 16)
                                    onAudioUtteranceCallback?.invoke(wav)
                                } else {
                                    _partialTranscript.value = ""
                                }
                            } else {
                                _partialTranscript.value = ""
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord loop recover: ${e.localizedMessage}")
                needsReinit = _continuousMode.value
            } finally {
                _isListening.value = false
                _rmsLevel.value = 0f
                releaseAudioRecorder()
            }

            if (!needsReinit || !_continuousMode.value) {
                break
            }
            delay(180)
        }
    }

    /**
     * Captures a short clean WAV clip for owner voiceprint enrollment or live testing
     * without conflicting with the already-open continuous AudioRecord stream.
     */
    @SuppressLint("MissingPermission")
    suspend fun captureEnrollmentWav(durationMs: Long = 3_200L): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return@withContext Result.failure(IllegalStateException("Microphone permission is required to verify voice."))
        }

        val buffer = ByteArrayOutputStream(SAMPLE_RATE * 2 * 4)
        if (_continuousMode.value && _isListening.value) {
            try {
                enrollmentCaptureStream = buffer
                delay(durationMs)
            } finally {
                enrollmentCaptureStream = null
            }
        } else {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAME_BYTES * 4)
            val rec = createBestAudioRecord(maxOf(minBuf, FRAME_BYTES * 8))
                ?: return@withContext Result.failure(IllegalStateException("Unable to open microphone for enrollment."))
            try {
                rec.startRecording()
                val shortBuf = ShortArray(FRAME_SAMPLES)
                val byteBuf = ByteArray(FRAME_BYTES)
                val deadline = System.currentTimeMillis() + durationMs
                while (System.currentTimeMillis() < deadline) {
                    val count = rec.read(shortBuf, 0, FRAME_SAMPLES)
                    if (count <= 0) continue
                    var sumSq = 0.0
                    for (i in 0 until count) {
                        val s = shortBuf[i].toInt()
                        sumSq += (s * s).toDouble()
                        byteBuf[i * 2] = (s and 0xFF).toByte()
                        byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                    }
                    _rmsLevel.value = (sqrt(sumSq / count).toFloat() / 1200f).coerceIn(0.05f, 1f)
                    buffer.write(byteBuf, 0, count * 2)
                }
            } finally {
                _rmsLevel.value = 0f
                runCatching {
                    rec.stop()
                    rec.release()
                }
            }
        }

        val rawPcm = buffer.toByteArray()
        if (rawPcm.size < FRAME_BYTES * 6 || !SpeakerVerifier.isSpeechLike(rawPcm)) {
            return@withContext Result.failure(IllegalStateException("Aawaz saaf nahi mili — thoda kareeb aur wazeh bol kar dubara koshish karein."))
        }
        val boosted = normalizePcm16(rawPcm)
        Result.success(wrapPcmAsWav(boosted, SAMPLE_RATE, 1, 16))
    }

    @SuppressLint("MissingPermission")
    private fun createBestAudioRecord(bufferSize: Int): AudioRecord? {
        // Prefer standard MIC first for clean full-gain voice across all Android devices
        val sources = listOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
        for (src in sources) {
            val rec = runCatching {
                AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec?.release() }
        }
        return null
    }

    private fun attachAudioEffects(sessionId: Int) {
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
    }

    private fun releaseAudioRecorder() {
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
    }

    private fun normalizePcm16(pcmBytes: ByteArray): ByteArray {
        if (pcmBytes.size < 4) return pcmBytes
        var peakAbs = 0
        var i = 0
        while (i + 1 < pcmBytes.size) {
            val sample = ((pcmBytes[i + 1].toInt() shl 8) or (pcmBytes[i].toInt() and 0xFF)).toShort().toInt()
            val absVal = abs(sample)
            if (absVal > peakAbs) peakAbs = absVal
            i += 2
        }
        // Only boost clear foreground speech, cap gain at 3.5x so ambient room noise is never over-amplified
        if (peakAbs < 450 || peakAbs >= 16_000) return pcmBytes

        val gain = (16_000f / peakAbs.toFloat()).coerceIn(1f, 3.5f)
        val out = ByteArray(pcmBytes.size)
        i = 0
        while (i + 1 < pcmBytes.size) {
            val sample = ((pcmBytes[i + 1].toInt() shl 8) or (pcmBytes[i].toInt() and 0xFF)).toShort().toInt()
            val scaled = (sample * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i] = (scaled and 0xFF).toByte()
            out[i + 1] = ((scaled ushr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private fun wrapPcmAsWav(pcmData: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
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
        writeIntLE(header, 24, sampleRate)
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

    fun speak(text: String, languageCode: String = "en") {
        mainHandler.post {
            val cleanText = text.replace(Regex("[*#_`]+"), " ").trim().take(1200)
            if (cleanText.isBlank() || !ttsReady) return@post

            clearTtsWatchdog()
            lastSpokenText = cleanText

            val targetLocale = resolveTtsLocale(languageCode)
            applyHumanVoiceProfile(targetLocale, currentVoiceGender)

            _isSpeaking.value = true
            val uttId = "jani_utt_${System.currentTimeMillis()}"
            val result = tts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, uttId)
            if (result != TextToSpeech.SUCCESS) {
                _isSpeaking.value = false
                return@post
            }

            val maxWaitMs = (cleanText.length * 95L).coerceIn(3_500L, 26_000L)
            val watchdog = Runnable {
                if (_isSpeaking.value) {
                    _isSpeaking.value = false
                    lastSpokenEndedAtMs = System.currentTimeMillis()
                }
            }
            ttsWatchdogRunnable = watchdog
            mainHandler.postDelayed(watchdog, maxWaitMs)
        }
    }

    private fun resolveTtsLocale(languageCode: String): Locale {
        val urPk = Locale.forLanguageTag("ur-PK")
        val urIn = Locale.forLanguageTag("ur-IN")
        val hiIn = Locale.forLanguageTag("hi-IN")
        val preferred = when (languageCode) {
            "ur" -> urPk
            "hi" -> hiIn
            else -> Locale.US
        }
        val support = tts?.isLanguageAvailable(preferred) ?: TextToSpeech.LANG_NOT_SUPPORTED
        if (support >= TextToSpeech.LANG_AVAILABLE) {
            return preferred
        }
        if (languageCode == "ur") {
            val urInSupport = tts?.isLanguageAvailable(urIn) ?: TextToSpeech.LANG_NOT_SUPPORTED
            if (urInSupport >= TextToSpeech.LANG_AVAILABLE) return urIn
            val hiFallback = tts?.isLanguageAvailable(hiIn) ?: TextToSpeech.LANG_NOT_SUPPORTED
            if (hiFallback >= TextToSpeech.LANG_AVAILABLE) return hiIn
        }
        return Locale.US
    }

    private fun applyHumanVoiceProfile(locale: Locale, gender: String) {
        val engine = tts ?: return
        engine.language = locale
        val isFemale = gender.equals("female", ignoreCase = true)

        val voices = runCatching {
            engine.voices?.filter { v ->
                val notInstalled = v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
                v.locale.language.equals(locale.language, ignoreCase = true) &&
                    (!notInstalled || v.isNetworkConnectionRequired)
            }?.sortedByDescending { v ->
                var score = v.quality
                val lower = v.name.lowercase()
                if (v.isNetworkConnectionRequired || "network" in lower || "wavenet" in lower || "neural" in lower) {
                    score += 180
                }
                if ((isFemale && isFemaleVoiceTag(v.name)) || (!isFemale && isMaleVoiceTag(v.name))) {
                    score += 500
                }
                score
            }.orEmpty()
        }.getOrDefault(emptyList())

        val matchedGenderVoice = voices.firstOrNull { v ->
            if (isFemale) isFemaleVoiceTag(v.name) else isMaleVoiceTag(v.name)
        } ?: voices.firstOrNull()

        if (matchedGenderVoice != null) {
            runCatching { engine.voice = matchedGenderVoice }
            val exactGenderMatch = if (isFemale) isFemaleVoiceTag(matchedGenderVoice.name) else isMaleVoiceTag(matchedGenderVoice.name)
            engine.setPitch(
                if (exactGenderMatch) 1.0f
                else if (isFemale) 1.10f else 0.90f
            )
        } else {
            engine.setPitch(if (isFemale) 1.10f else 0.90f)
        }
        engine.setSpeechRate(0.98f)
    }

    private fun isFemaleVoiceTag(name: String): Boolean {
        val n = name.lowercase()
        return "female" in n || "cfn" in n || "sfg" in n || "tpf" in n || "iob" in n ||
            "hia" in n || "hie" in n || "-f-" in n || "_f_" in n || "f00" in n
    }

    private fun isMaleVoiceTag(name: String): Boolean {
        val n = name.lowercase()
        return ("male" in n && "female" !in n) || "urm" in n || "iom" in n || "hid" in n ||
            "hic" in n || "tpm" in n || "-m-" in n || "_m_" in n || "m00" in n
    }

    fun stopSpeaking() {
        mainHandler.post {
            clearTtsWatchdog()
            tts?.stop()
            if (_isSpeaking.value) {
                lastSpokenEndedAtMs = System.currentTimeMillis()
            }
            _isSpeaking.value = false
        }
    }

    fun release() {
        stopListening()
        engineScope.cancel()
        mainHandler.post {
            clearTtsWatchdog()
        }
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    private fun clearTtsWatchdog() {
        ttsWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        ttsWatchdogRunnable = null
    }
}
