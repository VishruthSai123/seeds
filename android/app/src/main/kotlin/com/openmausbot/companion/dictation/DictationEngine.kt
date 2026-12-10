package com.openmausbot.companion.dictation

import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Where a dictation engine is in the capture, not where the screen thinks it is. */
enum class DictationStage {
    IDLE,
    STARTING,
    LISTENING,
    SPEECH,
    TRANSCRIBING,
}

/**
 * What the composer and the call screen need from a microphone. Two engines
 * implement it: the phone's own recognizer and the server's Sarvam Saaras
 * model, which records the clip here and transcribes it on the paired computer.
 */
interface DictationEngine {
    val isListening: StateFlow<Boolean>
    val isStarting: StateFlow<Boolean>
    val transcript: StateFlow<String>
    val error: StateFlow<String?>

    /** The recorder's own stage: a call shows "I hear you" only from this. */
    val stage: StateFlow<DictationStage>

    /** Input loudness, 0..1, for a live level meter; not a transcript. */
    val level: StateFlow<Float>

    /** Audio focus was lost while a turn was open; the screen must reopen the mic. */
    val interruptions: SharedFlow<Unit>

    /** Composer text frozen when listening started. */
    val base: String

    fun toggle(capturing: String)
    fun stop()

    /** Stop composer dictation and keep what was heard. */
    fun finishDictation()

    /** One call turn; the silence endpointer ends it after [endpointGapMillis]. */
    fun listenForTurn(endpointGapMillis: Long, onTurn: (String) -> Unit)

    /**
     * End the waiting turn now. The engine delivers the transcript through the
     * callback passed to [listenForTurn]; false means no turn was waiting.
     */
    fun finishTurn(): Boolean

    /** True while starting or listening — the composer must not accept edits. */
    fun locksComposer(): Boolean

    fun bind(owner: LifecycleOwner)
    fun unbind(owner: LifecycleOwner)
}
