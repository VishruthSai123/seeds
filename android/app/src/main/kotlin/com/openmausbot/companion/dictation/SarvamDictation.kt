package com.openmausbot.companion.dictation

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.openmausbot.companion.core.Session
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dictation and call turns heard by the paired computer's Sarvam Saaras model.
 *
 * The phone records a 16 kHz mono clip, trims it to the speech with a short
 * pre-roll, and uploads it to `/api/tts/transcribe`; the server picks the voice
 * provider (Sarvam when Sarvam is the voice) and returns the words. This is the
 * same clip contract as the desktop page recorder, so both screens hear through
 * one model instead of the phone's own recognizer.
 *
 * A call turn ends after [listenForTurn]'s silence gap, at the 25 s cap Sarvam's
 * REST transcription allows, or when [finishTurn] is tapped. Composer dictation
 * records until the mic is tapped again.
 */
class SarvamDictation(
    context: Context,
    private val session: Session,
    private val hasRecordAudio: () -> Boolean,
    private val requestRecordAudio: (onResult: (Boolean) -> Unit) -> Unit,
) : DefaultLifecycleObserver, DictationEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val focus = DictationAudioFocusGate(context.applicationContext)
    private val lock = Any()
    private val screenLifecycle = AtomicReference<Lifecycle?>(null)

    private var generation = 0
    private var record: AudioRecord? = null
    private var captureJob: Job? = null
    @Volatile private var finishRequested = false
    @Volatile private var discard = false
    @Volatile private var callActive = false
    @Volatile private var partialInFlight = false
    @Volatile private var finalizing = false
    private var partialCount = 0
    private var lastPartialAt = 0L
    private var endpointMs: Long? = null
    @Volatile private var onTurn: ((String) -> Unit)? = null

    private val _isListening = MutableStateFlow(false)
    private val _isStarting = MutableStateFlow(false)
    private val _transcript = MutableStateFlow("")
    private val _error = MutableStateFlow<String?>(null)
    private val _stage = MutableStateFlow(DictationStage.IDLE)
    private val _level = MutableStateFlow(0f)
    private val _interruptions = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override var base: String = ""
        private set

    override val isListening: StateFlow<Boolean> = _isListening.asStateFlow()
    override val isStarting: StateFlow<Boolean> = _isStarting.asStateFlow()
    override val transcript: StateFlow<String> = _transcript.asStateFlow()
    override val error: StateFlow<String?> = _error.asStateFlow()
    override val stage: StateFlow<DictationStage> = _stage.asStateFlow()
    override val level: StateFlow<Float> = _level.asStateFlow()
    override val interruptions: SharedFlow<Unit> = _interruptions.asSharedFlow()

    override fun toggle(capturing: String) {
        if (_isStarting.value) return
        if (_isListening.value) {
            finishCapture()
            return
        }
        start(capturing, endpoint = null, turn = null)
    }

    override fun stop() {
        var active: AudioRecord? = null
        synchronized(lock) {
            generation += 1
            discard = true
            finishRequested = true
            callActive = false
            onTurn = null
            active = record
            record = null
            _isListening.value = false
            _isStarting.value = false
            _stage.value = DictationStage.IDLE
            _level.value = 0f
        }
        runCatching { active?.stop() }
        focus.abandon()
    }

    /** Composer dictation: stop the clip now and upload it; the transcript lands when the computer answers. */
    override fun finishDictation() {
        finishCapture()
    }

    override fun listenForTurn(endpointGapMillis: Long, onTurn: (String) -> Unit) {
        callActive = true
        start(capturing = "", endpoint = endpointGapMillis, turn = onTurn)
    }

    override fun finishTurn(): Boolean {
        synchronized(lock) {
            if (onTurn == null) return false
            finishRequested = true
            _stage.value = DictationStage.TRANSCRIBING
            runCatching { record?.stop() }
            return true
        }
    }

    override fun locksComposer(): Boolean = _isListening.value || _isStarting.value

    override fun bind(owner: LifecycleOwner) {
        val next = owner.lifecycle
        val previous = screenLifecycle.getAndSet(next)
        if (previous !== next) {
            previous?.removeObserver(this)
            if (previous != null) stop()
            next.addObserver(this)
        }
    }

    override fun unbind(owner: LifecycleOwner) {
        val current = owner.lifecycle
        if (screenLifecycle.compareAndSet(current, null)) {
            current.removeObserver(this)
            stop()
            _error.value = null
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        if (callActive) return
        if (screenLifecycle.get() === owner.lifecycle) stop()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        if (screenLifecycle.compareAndSet(owner.lifecycle, null)) {
            owner.lifecycle.removeObserver(this)
            stop()
            _error.value = null
        }
    }

    private fun start(capturing: String, endpoint: Long?, turn: ((String) -> Unit)?) {
        var gen = 0
        var needsPermission = false
        synchronized(lock) {
            if (_isListening.value || _isStarting.value) return
            generation += 1
            gen = generation
            base = capturing.trim()
            _transcript.value = ""
            _error.value = null
            _stage.value = DictationStage.STARTING
            _level.value = 0f
            endpointMs = endpoint
            onTurn = turn
            finishRequested = false
            discard = false
            finalizing = false
            partialInFlight = false
            partialCount = 0
            lastPartialAt = 0L
            _isStarting.value = true
            needsPermission = !hasRecordAudio()
        }
        if (!needsPermission) {
            beginCapture(gen)
            return
        }
        requestRecordAudio { granted ->
            synchronized(lock) {
                if (gen != generation) return@requestRecordAudio
                if (!granted) {
                    failLocked(gen, SpeechDictation.MIC_DENIED_MESSAGE)
                    return@requestRecordAudio
                }
            }
            beginCapture(gen)
        }
    }

    private fun beginCapture(gen: Int) {
        val sampleRate = SAMPLE_RATE
        val minBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBytes <= 0) {
            fail(gen, SpeechDictation.START_FAILED_MESSAGE)
            return
        }
        val bufferBytes = maxOf(minBytes, sampleRate)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        } catch (_: Throwable) {
            null
        }
        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder?.release() }
            fail(gen, SpeechDictation.START_FAILED_MESSAGE)
            return
        }
        if (!focus.request(onInterrupted = { onAudioInterrupted(gen) })) {
            recorder.release()
            fail(gen, SpeechDictation.START_FAILED_MESSAGE)
            return
        }
        try {
            recorder.startRecording()
        } catch (_: Throwable) {
            recorder.release()
            focus.abandon()
            fail(gen, SpeechDictation.START_FAILED_MESSAGE)
            return
        }
        synchronized(lock) {
            if (gen != generation) {
                runCatching { recorder.stop() }
                recorder.release()
                focus.abandon()
                return
            }
            record = recorder
            _isStarting.value = false
            _isListening.value = true
            _stage.value = DictationStage.LISTENING
        }
        captureJob = scope.launch(Dispatchers.IO) { capture(gen, recorder, sampleRate) }
    }

    private suspend fun capture(gen: Int, recorder: AudioRecord, sampleRate: Int) {
        val frames = ArrayList<ShortArray>()
        val frame = ShortArray(FRAME_SAMPLES)
        val endpoint = endpointMs
        var spoke = false
        var speechMs = 0L
        var quietMs = 0L
        var elapsedMs = 0L
        var lastLevelAt = -1L
        try {
            while (!finishRequested && !discard) {
                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) break
                val frameMs = read * 1000L / sampleRate
                elapsedMs += frameMs
                val level = rms(frame, read)
                if (elapsedMs - lastLevelAt >= LEVEL_INTERVAL_MS) {
                    _level.value = level.coerceIn(0f, 1f)
                    lastLevelAt = elapsedMs
                }
                if (level > SPEECH_RMS) {
                    speechMs += frameMs
                    quietMs = 0L
                    if (!spoke && speechMs >= MIN_SPEECH_MS) {
                        spoke = true
                        _stage.value = DictationStage.SPEECH
                    }
                } else if (spoke) {
                    quietMs += frameMs
                    if (quietMs >= SPEECH_HANGOVER_MS && _stage.value == DictationStage.SPEECH) {
                        _stage.value = DictationStage.LISTENING
                    }
                }
                frames += frame.copyOf(read)
                if (!spoke && frames.size > PREROLL_FRAMES) frames.removeAt(0)
                if (endpoint != null && spoke && onTurn != null && elapsedMs <= PARTIAL_WINDOW_MS) {
                    val now = SystemClock.elapsedRealtime()
                    if (!partialInFlight && partialCount < MAX_PARTIALS && now - lastPartialAt >= PARTIAL_INTERVAL_MS) {
                        partialInFlight = true
                        partialCount += 1
                        lastPartialAt = now
                        launchPartial(gen, frames.toList(), sampleRate)
                    }
                }
                if (endpoint != null && spoke && quietMs >= endpoint) break
                if (endpoint != null && !spoke && elapsedMs >= IDLE_TURN_MS) break
                if (elapsedMs >= MAX_TURN_MS) break
            }
        } catch (_: Throwable) {
            // A stop from another thread lands here; the finally block releases.
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            focus.abandon()
            synchronized(lock) { if (record === recorder) record = null }
        }

        if (discard || gen != generation) return
        finalizing = true
        if (!spoke || frames.isEmpty()) {
            withContext(Dispatchers.Main) { deliver(gen, "") }
            return
        }
        withContext(Dispatchers.Main) {
            if (gen != generation) return@withContext
            _isListening.value = false
            _isStarting.value = true
            _stage.value = DictationStage.TRANSCRIBING
            _level.value = 0f
        }
        val text = try {
            session.transcribe(wav(frames, sampleRate))
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            withContext(Dispatchers.Main) {
                fail(gen, error.message ?: SpeechDictation.TRANSCRIBE_FAILED_MESSAGE)
            }
            return
        }
        withContext(Dispatchers.Main) { deliver(gen, text) }
    }

    /**
     * A short, overlapping REST transcription while the person speaks. It is
     * not a provider stream: it gives the call real words and a real level
     * before the final clip, with the same key and the same route. The final
     * transcript always wins; a late partial is discarded by [finalizing].
     */
    private fun launchPartial(gen: Int, snapshot: List<ShortArray>, sampleRate: Int) {
        scope.launch(Dispatchers.IO) {
            try {
                val text = session.transcribe(wav(snapshot, sampleRate))
                if (text.isNotBlank() && gen == generation && !finalizing && !discard) {
                    _transcript.value = text
                }
            } catch (_: Throwable) {
                // A partial is best effort; the final clip is the contract.
            } finally {
                partialInFlight = false
            }
        }
    }

    private fun finishCapture() {
        synchronized(lock) {
            finishRequested = true
            runCatching { record?.stop() }
        }
    }

    private fun deliver(gen: Int, text: String) {
        var callback: ((String) -> Unit)? = null
        synchronized(lock) {
            if (gen != generation) return
            _isListening.value = false
            _isStarting.value = false
            _stage.value = DictationStage.IDLE
            _level.value = 0f
            _transcript.value = text
            callback = onTurn
            onTurn = null
        }
        callback?.invoke(text)
    }

    private fun fail(gen: Int, message: String) {
        synchronized(lock) { failLocked(gen, message) }
    }

    private fun failLocked(gen: Int, message: String) {
        if (gen != generation) return
        _error.value = message
        _isListening.value = false
        _isStarting.value = false
        _stage.value = DictationStage.IDLE
        _level.value = 0f
        val callback = onTurn
        onTurn = null
        if (callback != null) {
            // A call turn has no text field; let the call hear again instead of
            // hanging on "Sending…" when the computer cannot transcribe.
            scope.launch { callback("") }
        }
    }

    private fun onAudioInterrupted(gen: Int) {
        var wasCall = false
        synchronized(lock) {
            if (gen != generation) return
            wasCall = callActive
            discard = true
            finishRequested = true
            runCatching { record?.stop() }
            _isListening.value = false
            _isStarting.value = false
            _stage.value = DictationStage.IDLE
            _level.value = 0f
            onTurn = null
        }
        if (wasCall) _interruptions.tryEmit(Unit)
    }

    private fun rms(frame: ShortArray, read: Int): Float {
        var sum = 0.0
        for (index in 0 until read) {
            val value = frame[index] / 32768.0
            sum += value * value
        }
        return if (read == 0) 0f else sqrt(sum / read).toFloat()
    }

    private fun wav(frames: List<ShortArray>, rate: Int): ByteArray {
        val samples = frames.sumOf { it.size }
        val dataBytes = samples * 2
        val out = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray(Charsets.US_ASCII))
        out.putInt(36 + dataBytes)
        out.put("WAVE".toByteArray(Charsets.US_ASCII))
        out.put("fmt ".toByteArray(Charsets.US_ASCII))
        out.putInt(16)
        out.putShort(1)
        out.putShort(1)
        out.putInt(rate)
        out.putInt(rate * 2)
        out.putShort(2)
        out.putShort(16)
        out.put("data".toByteArray(Charsets.US_ASCII))
        out.putInt(dataBytes)
        for (frame in frames) {
            for (sample in frame) out.putShort(sample)
        }
        return out.array()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 1_024
        const val SPEECH_RMS = 0.015f
        /** A cough is not a turn; 240 ms of voiced frames is. */
        const val MIN_SPEECH_MS = 240L
        /** About 350 ms of quiet is the visual end of speech, before the endpoint. */
        const val SPEECH_HANGOVER_MS = 350L
        const val LEVEL_INTERVAL_MS = 80L
        /** About half a second of audio kept before the first loud frame. */
        const val PREROLL_FRAMES = 8
        /** Sarvam's REST speech-to-text accepts clips up to 30 s. */
        const val MAX_TURN_MS = 25_000L
        /** A silent turn cycles the recorder so a dead AudioRecord cannot wedge the call. */
        const val IDLE_TURN_MS = 20_000L
        const val PARTIAL_INTERVAL_MS = 900L
        const val PARTIAL_WINDOW_MS = 8_000L
        const val MAX_PARTIALS = 4
    }
}
