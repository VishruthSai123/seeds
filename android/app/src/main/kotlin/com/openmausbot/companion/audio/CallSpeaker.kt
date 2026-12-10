package com.openmausbot.companion.audio

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Sequential playback of the utterances a call fetched from the computer.
 *
 * A playback session opens as soon as synthesis of the first sentence starts,
 * and each clip is played the moment it arrives. [stop] — an interrupt or a
 * hang-up — bumps the generation so a clip in flight never starts and a
 * synthesis that is still running cannot enqueue after the person spoke.
 */
class CallSpeaker internal constructor(
    private val engineFactory: () -> PreviewAudioEngine,
    private val focus: PreviewAudioFocus,
) {
    constructor(context: Context) : this(
        engineFactory = { MediaPlayerPreviewEngine() },
        focus = AudioFocusGate(context.applicationContext, usage = android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var generation = 0
    private var engine: PreviewAudioEngine? = null
    private var finished: CompletableDeferred<Boolean>? = null
    private var job: Job? = null
    private var activeChannel: Channel<ByteArray>? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    /** Speak every clip in order. Returns false when stopped early. */
    suspend fun speak(clips: List<ByteArray>): Boolean {
        val playback = begin()
        return try {
            for (clip in clips) playback.enqueue(clip)
            playback.finish()
        } catch (_: CancellationException) {
            playback.stop()
            false
        } catch (_: Throwable) {
            playback.stop()
            false
        }
    }

    /**
     * Open a playback that starts with the first enqueued clip. The caller can
     * synthesize and enqueue sentence by sentence; [CallPlayback.finish] waits
     * for the last clip.
     */
    fun begin(): CallPlayback {
        val mine: Int
        val channel = Channel<ByteArray>(capacity = 4)
        synchronized(lock) {
            stopLocked()
            generation += 1
            mine = generation
            _isSpeaking.value = true
            this.activeChannel = channel
            val playbackJob = scope.launch { playLoop(mine, channel) }
            job = playbackJob
        }
        focus.request(onInterrupted = { stop() })
        return CallPlayback(mine, channel)
    }

    fun stop() {
        synchronized(lock) {
            generation += 1
            stopLocked()
            _isSpeaking.value = false
            focus.abandon()
        }
    }

    /** Release the playback scope for good; idempotent. */
    fun close() {
        stop()
        scope.cancel()
    }

    private suspend fun playLoop(mine: Int, channel: Channel<ByteArray>) {
        try {
            for (clip in channel) {
                if (!playClip(mine, clip)) return
            }
            synchronized(lock) {
                if (generation == mine) {
                    _isSpeaking.value = false
                    focus.abandon()
                    job = null
                    activeChannel = null
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            synchronized(lock) {
                if (generation == mine) {
                    _isSpeaking.value = false
                    focus.abandon()
                }
            }
        }
    }

    private suspend fun playClip(mine: Int, clip: ByteArray): Boolean {
        val done = CompletableDeferred<Boolean>()
        val started = synchronized(lock) {
            if (generation != mine) return false
            val next = engineFactory()
            next.onCompletion = { done.complete(true) }
            next.onError = { done.complete(false) }
            engine = next
            finished = done
            runCatching { next.start(clip) }.getOrDefault(false)
        }
        if (!started) {
            synchronized(lock) { releaseCurrentLocked() }
            return synchronized(lock) { generation == mine }
        }
        done.await()
        synchronized(lock) {
            if (generation != mine) return false
            releaseCurrentLocked()
        }
        return true
    }

    private fun stopLocked() {
        engine?.stop()
        releaseCurrentLocked()
        finished?.complete(false)
        finished = null
        job?.cancel()
        job = null
        activeChannel?.cancel()
        activeChannel = null
    }

    private fun releaseCurrentLocked() {
        engine?.release()
        engine = null
    }

    inner class CallPlayback internal constructor(
        private val mine: Int,
        private val channel: Channel<ByteArray>,
    ) {
        /** Suspend while four clips are already waiting: the synthesizer is never far ahead of the voice. */
        suspend fun enqueue(clip: ByteArray) {
            if (clip.isEmpty()) return
            channel.send(clip)
        }

        /** Close the queue and wait for the last clip. False when an interrupt won. */
        suspend fun finish(): Boolean {
            channel.close()
            val active = synchronized(lock) { if (generation == mine) job else null }
            active?.join()
            return synchronized(lock) { generation == mine }
        }

        fun stop() {
            channel.cancel()
            this@CallSpeaker.stop()
        }
    }
}
