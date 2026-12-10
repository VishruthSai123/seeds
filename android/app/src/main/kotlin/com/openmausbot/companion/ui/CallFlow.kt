package com.openmausbot.companion.ui

/**
 * A call's phase. These are states with entry conditions and timeouts, not
 * labels for whichever branch last drew something.
 */
enum class CallPhase {
    IDLE,
    CONNECTING,
    READY,
    LISTENING,
    USER_SPEAKING,
    TRANSCRIBING,
    THINKING,
    AGENT_SPEAKING,
    INTERRUPTED,
    RECONNECTING,
    ERROR,
}

/** What the world told the call. */
sealed interface CallEvent {
    data object Open : CallEvent
    data object SessionLive : CallEvent
    data object SessionLost : CallEvent
    data object MicStarted : CallEvent
    data object MicStopped : CallEvent
    data object SpeechStarted : CallEvent
    data object SpeechEnded : CallEvent
    data object TranscribeStarted : CallEvent
    data object FinalTranscript : CallEvent
    data object TurnStarted : CallEvent
    data object TurnEnded : CallEvent
    data object SpeechOutputStarted : CallEvent
    data object PlaybackFinished : CallEvent
    data object BargeIn : CallEvent
    data object InterruptHandled : CallEvent
    data object Retry : CallEvent
    data object Close : CallEvent
    data class Failed(val message: String? = null) : CallEvent
}

/** A watchdog result: the phase it moves to, and what the screen should say. */
data class CallTimeout(val next: CallPhase, val note: String? = null)

/**
 * The call's transition table, with no audio in it. Audio and network effects
 * are driven from the phase by the screen, so a transition can always be
 * tested in virtual time.
 *
 * Invariants:
 * - a final transcript always becomes [CallPhase.THINKING];
 * - agent audio always leaves stale listening/thinking and becomes speaking;
 * - barge-in interrupts only the bot's speech, then returns to listening;
 * - a reconnect never returns to speaking: the phone listens again;
 * - every non-idle phase has a way back to listening or error.
 */
object CallFlow {
    fun next(current: CallPhase, event: CallEvent): CallPhase = when (event) {
        CallEvent.Open -> CallPhase.CONNECTING
        CallEvent.Close -> CallPhase.IDLE
        CallEvent.SessionLost -> if (current == CallPhase.IDLE) current else CallPhase.RECONNECTING
        CallEvent.SessionLive -> when (current) {
            CallPhase.CONNECTING, CallPhase.RECONNECTING, CallPhase.ERROR -> CallPhase.READY
            else -> current
        }
        CallEvent.MicStarted -> when (current) {
            CallPhase.CONNECTING, CallPhase.READY, CallPhase.RECONNECTING, CallPhase.ERROR,
            CallPhase.TRANSCRIBING, CallPhase.THINKING, CallPhase.INTERRUPTED,
            -> CallPhase.LISTENING
            else -> current
        }
        CallEvent.MicStopped -> when (current) {
            CallPhase.LISTENING, CallPhase.USER_SPEAKING, CallPhase.TRANSCRIBING -> CallPhase.READY
            else -> current
        }
        CallEvent.SpeechStarted -> when (current) {
            CallPhase.LISTENING, CallPhase.READY, CallPhase.USER_SPEAKING, CallPhase.INTERRUPTED, CallPhase.THINKING -> CallPhase.USER_SPEAKING
            CallPhase.AGENT_SPEAKING -> CallPhase.INTERRUPTED
            else -> current
        }
        CallEvent.SpeechEnded -> if (current == CallPhase.USER_SPEAKING) CallPhase.LISTENING else current
        CallEvent.TranscribeStarted -> when (current) {
            CallPhase.LISTENING, CallPhase.USER_SPEAKING -> CallPhase.TRANSCRIBING
            else -> current
        }
        CallEvent.FinalTranscript -> if (current == CallPhase.TRANSCRIBING || current == CallPhase.USER_SPEAKING || current == CallPhase.LISTENING) {
            CallPhase.THINKING
        } else {
            current
        }
        CallEvent.TurnStarted -> when (current) {
            CallPhase.READY, CallPhase.LISTENING, CallPhase.INTERRUPTED, CallPhase.ERROR -> CallPhase.THINKING
            else -> current
        }
        CallEvent.TurnEnded -> when (current) {
            CallPhase.READY, CallPhase.LISTENING, CallPhase.USER_SPEAKING, CallPhase.THINKING, CallPhase.TRANSCRIBING -> CallPhase.READY
            else -> current
        }
        CallEvent.SpeechOutputStarted -> when (current) {
            CallPhase.IDLE, CallPhase.CONNECTING, CallPhase.RECONNECTING, CallPhase.ERROR -> current
            else -> CallPhase.AGENT_SPEAKING
        }
        CallEvent.PlaybackFinished -> when (current) {
            CallPhase.AGENT_SPEAKING, CallPhase.INTERRUPTED, CallPhase.LISTENING -> CallPhase.READY
            else -> current
        }
        CallEvent.BargeIn -> if (current == CallPhase.AGENT_SPEAKING) CallPhase.INTERRUPTED else current
        CallEvent.InterruptHandled -> if (current == CallPhase.INTERRUPTED) CallPhase.READY else current
        CallEvent.Retry -> when (current) {
            CallPhase.ERROR, CallPhase.RECONNECTING -> CallPhase.READY
            else -> current
        }
        is CallEvent.Failed -> if (current == CallPhase.IDLE) current else CallPhase.ERROR
    }

    /**
     * A phase that has outlived its entry budget. `retried` distinguishes the
     * first transcription stall from the second.
     */
    fun timeout(phase: CallPhase, elapsedMs: Long, retried: Boolean = false): CallTimeout? = when (phase) {
        CallPhase.CONNECTING -> if (elapsedMs >= 15_000) {
            CallTimeout(CallPhase.ERROR, "Couldn't reach the computer. Tap to retry.")
        } else {
            null
        }
        CallPhase.TRANSCRIBING -> when {
            elapsedMs >= 12_000 -> CallTimeout(CallPhase.ERROR, "Couldn't hear that. Tap to try again.")
            elapsedMs >= 8_000 && !retried -> CallTimeout(CallPhase.ERROR, "That's taking too long. Tap to try again.")
            else -> null
        }
        CallPhase.AGENT_SPEAKING -> if (elapsedMs >= 120_000) {
            CallTimeout(CallPhase.READY, "That was a long reply, so I've stopped it.")
        } else {
            null
        }
        CallPhase.INTERRUPTED -> if (elapsedMs >= 500) CallTimeout(CallPhase.READY) else null
        CallPhase.RECONNECTING -> if (elapsedMs >= 45_000) {
            CallTimeout(CallPhase.ERROR, "Lost the connection to the computer. Tap to retry.")
        } else {
            null
        }
        else -> null
    }

    /** The one note a quiet listening phase adds; it never leaves the state. */
    fun quietNote(phase: CallPhase, elapsedMs: Long): String? =
        if (phase == CallPhase.LISTENING && elapsedMs >= 90_000) "Still here." else null
}
