package com.openmausbot.companion.dictation

import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.StateFlow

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
