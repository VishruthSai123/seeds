package com.openmausbot.companion.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CallFlowTest {
    @Test
    fun `the happy path is explicit at every step`() {
        var phase = CallPhase.IDLE
        phase = CallFlow.next(phase, CallEvent.Open)
        assertEquals(CallPhase.CONNECTING, phase)
        phase = CallFlow.next(phase, CallEvent.SessionLive)
        assertEquals(CallPhase.READY, phase)
        phase = CallFlow.next(phase, CallEvent.MicStarted)
        assertEquals(CallPhase.LISTENING, phase)
        phase = CallFlow.next(phase, CallEvent.SpeechStarted)
        assertEquals(CallPhase.USER_SPEAKING, phase)
        phase = CallFlow.next(phase, CallEvent.TranscribeStarted)
        assertEquals(CallPhase.TRANSCRIBING, phase)
        phase = CallFlow.next(phase, CallEvent.FinalTranscript)
        assertEquals(CallPhase.THINKING, phase)
        phase = CallFlow.next(phase, CallEvent.SpeechOutputStarted)
        assertEquals(CallPhase.AGENT_SPEAKING, phase)
        phase = CallFlow.next(phase, CallEvent.PlaybackFinished)
        assertEquals(CallPhase.LISTENING, phase)
    }

    @Test
    fun `a final transcript triggers thinking even when the engine never showed speech`() {
        assertEquals(CallPhase.THINKING, CallFlow.next(CallPhase.LISTENING, CallEvent.FinalTranscript))
        assertEquals(CallPhase.THINKING, CallFlow.next(CallPhase.TRANSCRIBING, CallEvent.FinalTranscript))
    }

    @Test
    fun `agent audio cancels stale listening and thinking`() {
        assertEquals(CallPhase.AGENT_SPEAKING, CallFlow.next(CallPhase.LISTENING, CallEvent.SpeechOutputStarted))
        assertEquals(CallPhase.AGENT_SPEAKING, CallFlow.next(CallPhase.THINKING, CallEvent.SpeechOutputStarted))
        assertEquals(CallPhase.AGENT_SPEAKING, CallFlow.next(CallPhase.USER_SPEAKING, CallEvent.SpeechOutputStarted))
    }

    @Test
    fun `barge-in interrupts only speech, then listens`() {
        assertEquals(CallPhase.INTERRUPTED, CallFlow.next(CallPhase.AGENT_SPEAKING, CallEvent.BargeIn))
        assertEquals(CallPhase.INTERRUPTED, CallFlow.next(CallPhase.AGENT_SPEAKING, CallEvent.SpeechStarted))
        assertEquals(CallPhase.LISTENING, CallFlow.next(CallPhase.LISTENING, CallEvent.BargeIn))
        assertEquals(CallPhase.LISTENING, CallFlow.next(CallPhase.INTERRUPTED, CallEvent.InterruptHandled))
        assertEquals(CallPhase.LISTENING, CallFlow.next(CallPhase.LISTENING, CallEvent.InterruptHandled))
    }

    @Test
    fun `reconnect returns to ready, never to speaking or old audio`() {
        assertEquals(CallPhase.RECONNECTING, CallFlow.next(CallPhase.AGENT_SPEAKING, CallEvent.SessionLost))
        assertEquals(CallPhase.RECONNECTING, CallFlow.next(CallPhase.LISTENING, CallEvent.SessionLost))
        assertEquals(CallPhase.READY, CallFlow.next(CallPhase.RECONNECTING, CallEvent.SessionLive))
        assertEquals(CallPhase.AGENT_SPEAKING, CallFlow.next(CallPhase.AGENT_SPEAKING, CallEvent.SessionLive))
    }

    @Test
    fun `every active phase has a timeout or a listener path out`() {
        assertEquals(CallPhase.ERROR, CallFlow.next(CallPhase.LISTENING, CallEvent.Failed()))
        assertEquals(CallPhase.ERROR, CallFlow.next(CallPhase.THINKING, CallEvent.Failed()))
        assertEquals(CallPhase.READY, CallFlow.next(CallPhase.ERROR, CallEvent.Retry))
        assertEquals(CallPhase.LISTENING, CallFlow.next(CallPhase.AGENT_SPEAKING, CallEvent.PlaybackFinished))
        assertEquals(CallPhase.LISTENING, CallFlow.next(CallPhase.THINKING, CallEvent.TurnEnded))
        assertEquals(CallPhase.LISTENING, CallFlow.next(CallPhase.TRANSCRIBING, CallEvent.TurnEnded))
    }

    @Test
    fun `a new microphone start recovers a silent transcribing phase`() {
        assertEquals(CallPhase.LISTENING, CallFlow.next(CallPhase.TRANSCRIBING, CallEvent.MicStarted))
        assertEquals(CallPhase.THINKING, CallFlow.next(CallPhase.THINKING, CallEvent.MicStarted))
    }

    @Test
    fun `timeouts match the budget`() {
        assertNull(CallFlow.timeout(CallPhase.CONNECTING, 14_999))
        assertNotNull(CallFlow.timeout(CallPhase.CONNECTING, 15_000))
        assertNull(CallFlow.timeout(CallPhase.TRANSCRIBING, 7_999))
        assertNotNull(CallFlow.timeout(CallPhase.TRANSCRIBING, 8_000))
        assertNull(CallFlow.timeout(CallPhase.TRANSCRIBING, 8_000, retried = true))
        assertEquals(CallPhase.ERROR, CallFlow.timeout(CallPhase.TRANSCRIBING, 12_000, retried = true)?.next)
        assertNull(CallFlow.timeout(CallPhase.AGENT_SPEAKING, 119_999))
        assertEquals(CallPhase.LISTENING, CallFlow.timeout(CallPhase.AGENT_SPEAKING, 120_000)?.next)
        assertNull(CallFlow.timeout(CallPhase.INTERRUPTED, 499))
        assertEquals(CallPhase.LISTENING, CallFlow.timeout(CallPhase.INTERRUPTED, 500)?.next)
        assertNull(CallFlow.timeout(CallPhase.RECONNECTING, 44_999))
        assertEquals(CallPhase.ERROR, CallFlow.timeout(CallPhase.RECONNECTING, 45_000)?.next)
    }

    @Test
    fun `a long quiet call stays listening and says so`() {
        assertNull(CallFlow.quietNote(CallPhase.LISTENING, 89_999))
        assertEquals("Still here.", CallFlow.quietNote(CallPhase.LISTENING, 90_000))
        assertNull(CallFlow.quietNote(CallPhase.THINKING, 90_000))
    }
}
