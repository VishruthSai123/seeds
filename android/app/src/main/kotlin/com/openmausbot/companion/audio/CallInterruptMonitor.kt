package com.openmausbot.companion.audio

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Hears the person over the bot's own voice. It opens only while the call is
 * speaking and only when the device can cancel the speaker's echo; without
 * that every pause would be the bot hearing itself. A short run of loud
 * frames is the interrupt, so a cough or a door does not cut the reply.
 */
class CallInterruptMonitor(@Suppress("UNUSED_PARAMETER") context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var generation = 0
    private var record: AudioRecord? = null
    private var canceller: AcousticEchoCanceler? = null

    fun start(onSpeech: () -> Unit): Boolean {
        synchronized(this) {
            if (job != null) return true
            if (!AcousticEchoCanceler.isAvailable()) return false
            val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return false
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(min, SAMPLE_RATE),
                )
            } catch (_: Throwable) {
                null
            }
            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                return false
            }
            val echo = try {
                AcousticEchoCanceler.create(recorder.audioSessionId)
            } catch (_: Throwable) {
                null
            }
            if (echo == null || !runCatching { echo.enabled = true; echo.enabled }.getOrDefault(false)) {
                runCatching { echo?.release() }
                runCatching { recorder.release() }
                return false
            }
            try {
                recorder.startRecording()
            } catch (_: Throwable) {
                runCatching { echo.release() }
                runCatching { recorder.release() }
                return false
            }
            record = recorder
            canceller = echo
            val mine = ++generation
            job = scope.launch { listen(recorder, mine, onSpeech) }
            return true
        }
    }

    fun stop() {
        val active: AudioRecord?
        val echo: AcousticEchoCanceler?
        synchronized(this) {
            generation += 1
            job?.cancel()
            job = null
            active = record
            echo = canceller
            record = null
            canceller = null
        }
        runCatching { active?.stop() }
        runCatching { active?.release() }
        runCatching { echo?.release() }
    }

    /**
     * Release the monitor for good. The call owns one of these; leaving the
     * screen used to cancel only the current listen job and leave this scope
     * behind, which is one allocation and one dispatcher slot per call that
     * never came back. Idempotent, and safe to call from `onDispose`.
     */
    fun close() {
        stop()
        scope.cancel()
    }

    private suspend fun listen(recorder: AudioRecord, mine: Int, onSpeech: () -> Unit) {
        val frame = ShortArray(FRAME_SAMPLES)
        var loud = 0
        var warm = 0
        try {
            while (scope.isActive && job != null) {
                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) break
                if (warm < WARMUP_FRAMES) {
                    warm += 1
                    continue
                }
                if (rms(frame, read) > SPEECH_RMS) loud += 1 else loud = 0
                if (loud >= SPEECH_FRAMES) {
                    synchronized(this) {
                        if (generation != mine) return
                        generation += 1
                        job = null
                    }
                    runCatching { recorder.stop() }
                    runCatching { recorder.release() }
                    synchronized(this) {
                        record = null
                        canceller?.release()
                        canceller = null
                    }
                    withContext(Dispatchers.Main) { onSpeech() }
                    return
                }
            }
        } catch (_: Throwable) {
            // A stop from the call lands here; the finally below releases whatever is left.
        } finally {
            synchronized(this) {
                if (record === recorder) {
                    record = null
                    runCatching { canceller?.release() }
                    canceller = null
                }
            }
        }
    }

    private fun rms(frame: ShortArray, read: Int): Float {
        var sum = 0.0
        for (index in 0 until read) {
            val value = frame[index] / 32768.0
            sum += value * value
        }
        return if (read == 0) 0f else sqrt(sum / read).toFloat()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 320
        /** 80 ms after the reply starts: the speaker's first syllable is not an interruption. */
        const val WARMUP_FRAMES = 4
        const val SPEECH_RMS = 0.035f
        /** 60 ms of loud frames; with the 80 ms warmup, barge-in lands at about 140 ms. */
        const val SPEECH_FRAMES = 3
    }
}
