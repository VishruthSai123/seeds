package com.openmausbot.companion.ui

import com.openmausbot.companion.core.CallNarration
import com.openmausbot.companion.core.ConfigFlag
import com.openmausbot.companion.core.ConfigStatus
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.OptionCard
import com.openmausbot.companion.core.ToolActivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The call loop's decisions, read off `react()` in `ios/App/CallView.swift`. */
class CallRulesTest {
    private fun text(id: String, role: Message.Role = Message.Role.BOT, body: String = "Done.", terminal: Boolean = true) =
        Message(id = id, role = role, kind = Message.Kind.TEXT, at = 1.0, text = body, turnTerminal = terminal)

    private fun chip(
        id: String,
        spoken: String?,
        narration: String? = null,
        itemId: String? = null,
        ok: Boolean? = null,
    ) = Message(
        id = id,
        role = Message.Role.BOT,
        kind = Message.Kind.ACTIVITY,
        at = 1.0,
        tool = ToolActivity("read", ok = ok, spoken = spoken, narration = narration, itemId = itemId),
    )

    private fun card(id: String, requestId: String, tool: String?) =
        Message(id = id, role = Message.Role.BOT, kind = Message.Kind.OPTIONS, at = 1.0, card = OptionCard("Allow?", "", listOf("Allow", "Deny"), requestId = requestId, tool = tool))

    private fun react(
        fresh: List<Message> = emptyList(),
        pendingCard: Message? = null,
        announced: Set<String> = emptySet(),
        phase: CallPhase = CallPhase.THINKING,
        busy: Boolean = false,
        speakerSpeaking: Boolean = false,
        userSpeaking: Boolean = false,
        spokenNarrations: Set<String> = emptySet(),
        progressFromServer: Boolean = false,
    ) = CallRules.react("Scout", fresh, pendingCard, announced, phase, busy, speakerSpeaking, userSpeaking, spokenNarrations, progressFromServer)

    @Test
    fun `a pending card is announced once, and never over the bot's own voice`() {
        val permission = card("m1", "req-1", tool = "bash")
        assertEquals(
            CallAction.Announce("Scout is asking for permission. Open the chat to answer it."),
            react(pendingCard = permission, phase = CallPhase.LISTENING),
        )
        assertEquals(
            CallAction.Announce("Scout has a question. Open the chat to answer it."),
            react(pendingCard = card("m2", "req-2", tool = null), phase = CallPhase.THINKING),
        )
        assertEquals(CallAction.None, react(pendingCard = permission, announced = setOf("req-1"), phase = CallPhase.LISTENING))
        assertEquals(CallAction.None, react(pendingCard = permission, phase = CallPhase.AGENT_SPEAKING))
        assertEquals(CallAction.None, react(pendingCard = permission, phase = CallPhase.LISTENING, userSpeaking = true))
    }

    @Test
    fun `a reply is read, the newest one, and never the person's own words`() {
        assertEquals(CallAction.SayReply("Second."), react(fresh = listOf(text("a", body = "First."), text("b", body = "Second."))))
        assertEquals(CallAction.None, react(fresh = listOf(text("u", role = Message.Role.USER, body = "hi")), busy = false, phase = CallPhase.LISTENING))
        assertEquals(CallAction.Listen, react(fresh = listOf(text("e", body = "   ")), phase = CallPhase.THINKING))
        assertEquals(CallAction.None, react(fresh = listOf(text("b", body = "Second.")), phase = CallPhase.LISTENING, userSpeaking = true))
    }

    @Test
    fun `mid-turn prose is not a reply, the call waits for the terminal answer`() {
        val prose = text("p", body = "I'll bring Notepad up.", terminal = false)
        assertEquals(CallAction.None, react(fresh = listOf(prose), phase = CallPhase.LISTENING, busy = true))
        assertEquals(
            CallAction.SayReply("Done."),
            react(fresh = listOf(prose, text("done")), phase = CallPhase.LISTENING, busy = false),
        )
    }

    @Test
    fun `one narration per action, the model's words preferred over the old label`() {
        assertEquals(
            CallAction.SayProgress("I'm reading the logs.", "item-1"),
            react(
                fresh = listOf(chip("c", "Reading the logs", narration = "I'm reading the logs.", itemId = "item-1")),
                phase = CallPhase.LISTENING,
                busy = true,
            ),
        )
        assertEquals(
            CallAction.SayProgress("Reading the logs", "c|Reading the logs"),
            react(fresh = listOf(chip("c", "Reading the logs")), phase = CallPhase.LISTENING, busy = true),
        )
        assertEquals(
            CallAction.None,
            react(
                fresh = listOf(chip("c", "Reading the logs", narration = "I'm reading the logs.", itemId = "item-1")),
                phase = CallPhase.LISTENING,
                busy = true,
                spokenNarrations = setOf("item-1"),
            ),
        )
        assertEquals(CallAction.None, react(fresh = listOf(chip("c", null)), phase = CallPhase.THINKING, busy = true))
        assertEquals(
            CallAction.None,
            react(fresh = listOf(chip("c", "Reading", itemId = "item-1", ok = true)), phase = CallPhase.LISTENING, busy = true),
        )
        assertEquals(
            CallAction.None,
            react(fresh = listOf(chip("c", "Reading")), phase = CallPhase.LISTENING, busy = true, userSpeaking = true),
        )
        assertEquals(
            CallAction.None,
            react(fresh = listOf(chip("c", "Reading")), phase = CallPhase.LISTENING, busy = true, speakerSpeaking = true),
        )
        assertEquals(
            CallAction.None,
            react(
                fresh = listOf(chip("c", "Reading the logs")),
                phase = CallPhase.LISTENING,
                busy = true,
                progressFromServer = true,
            ),
            "once the server sends first-class narration, the chat messages must not bypass its rate limit",
        )
    }

    @Test
    fun `two different actions are both named without a timer`() {
        val first = chip("c1", "Step one", narration = "I'm checking step one.", itemId = "item-1")
        val second = chip("c2", "Step two", narration = "I'm checking step two.", itemId = "item-2")
        assertEquals(
            CallAction.SayProgress("I'm checking step two.", "item-2"),
            react(fresh = listOf(first, second), phase = CallPhase.LISTENING, busy = true),
        )
        assertEquals(
            CallAction.SayProgress("I'm checking step one.", "item-1"),
            react(
                fresh = listOf(first),
                phase = CallPhase.LISTENING,
                busy = true,
                spokenNarrations = setOf("item-2"),
            ),
        )
    }

    @Test
    fun `server call narration starts, progresses, expires, dedupes, and ends without talking over the person`() {
        val start = CallNarration(
            threadId = "t1",
            phase = "start",
            text = "I'll run the tests.",
            priority = 100,
            seq = 1,
            key = "item-1",
            at = 1_000,
            expiresAt = 31_000,
        )
        assertEquals(
            CallAction.SayProgress("I'll run the tests.", "item-1", "start"),
            CallRules.narrationAction(start, 2_000, emptySet(), CallPhase.LISTENING, false, false),
        )
        assertEquals(
            CallAction.None,
            CallRules.narrationAction(start, 2_000, setOf("item-1"), CallPhase.LISTENING, false, false),
        )
        assertEquals(
            CallAction.None,
            CallRules.narrationAction(start, 2_000, emptySet(), CallPhase.LISTENING, true, false),
        )
        assertEquals(
            CallAction.None,
            CallRules.narrationAction(start, 2_000, emptySet(), CallPhase.LISTENING, false, true),
        )

        val progress = start.copy(phase = "progress", text = "Reading the logs.", priority = 50, key = "item-2", expiresAt = 20_000)
        assertEquals(
            CallAction.SayProgress("Reading the logs.", "item-2", "progress"),
            CallRules.narrationAction(progress, 19_000, emptySet(), CallPhase.LISTENING, false, false),
        )
        assertEquals(
            CallAction.None,
            CallRules.narrationAction(progress, 20_001, emptySet(), CallPhase.LISTENING, false, false),
        )
        assertEquals(
            CallAction.SayProgress("I'll run the tests.", "item-1", "start"),
            CallRules.narrationAction(start, 100_000, emptySet(), CallPhase.LISTENING, false, false),
            "a start held while the person spoke is not dropped by a progress expiry",
        )
        assertEquals(
            CallAction.None,
            CallRules.narrationAction(progress.copy(text = ""), 19_000, emptySet(), CallPhase.LISTENING, false, false),
        )
    }

    @Test
    fun `busy keeps the microphone open, idle reopens it once the speaker is quiet`() {
        assertEquals(CallAction.None, react(phase = CallPhase.LISTENING, busy = true))
        assertEquals(CallAction.None, react(phase = CallPhase.TRANSCRIBING, busy = true))
        assertEquals(CallAction.None, react(phase = CallPhase.THINKING, busy = true))
        assertEquals(CallAction.Listen, react(phase = CallPhase.THINKING, busy = false))
        assertEquals(CallAction.Listen, react(phase = CallPhase.TRANSCRIBING, busy = false))
        assertEquals(CallAction.None, react(phase = CallPhase.THINKING, busy = false, speakerSpeaking = true))
        assertEquals(CallAction.None, react(phase = CallPhase.LISTENING, busy = false))
    }

    @Test
    fun `streamed speech cuts at the first short sentence and leaves the tail`() {
        assertEquals(18, CallRules.speechCut("I'll open Notepad. Then I will wait.", flush = false))
        assertEquals(90, CallRules.speechCut("word ".repeat(40), flush = false))
        assertEquals(0, CallRules.speechCut("Too short", flush = false))
        assertEquals(9, CallRules.speechCut("Too short", flush = true))
    }

    @Test
    fun `the terminal answer tail is anchored to the last answer in the stream`() {
        val stream = "I'll check the logs. Reading them now. The log shows three failures."
        val answer = "The log shows three failures."
        assertEquals("", CallRules.answerTail(answer, stream, stream.length))
        assertEquals("three failures.", CallRules.answerTail(answer, stream, stream.length - 15))
        assertEquals(answer, CallRules.answerTail(answer, "I'll check.", 0))
        assertEquals(answer, CallRules.answerTail(answer, "unrelated words", 40))
    }

    @Test
    fun `raw code, JSON, URLs and commands are never streamed to the voice`() {
        assertTrue(CallRules.speakableStream("I'll open Notepad now."))
        assertFalse(CallRules.speakableStream("{\"path\": \"secret.txt\"}"))
        assertFalse(CallRules.speakableStream("see https://example.com"))
        assertFalse(CallRules.speakableStream("run npm test"))
        assertFalse(CallRules.speakableStream("```kotlin\nfun main() {}\n```"))
    }

    @Test
    fun `the phase line and the notes read as the Swift's`() {
        assertEquals("Listening…", CallRules.phaseText(CallPhase.LISTENING, "Scout"))
        assertEquals("Scout is working…", CallRules.phaseText(CallPhase.THINKING, "Scout"))
        assertEquals("Set up a voice in Settings → Voice to hear Scout.", CallRules.noVoiceNote("Scout"))
        assertEquals(550L, CallRules.ENDPOINT_GAP_MILLIS)
    }

    @Test
    fun `voice settings offer the key only under ElevenLabs`() {
        val ready = ConfigStatus(tts = ConfigFlag(configured = true))
        val system = ConfigStatus(tts = ConfigFlag(configured = true, provider = "system"))
        assertEquals("Ready", VoiceSettingsRules.statusText(ready))
        assertEquals("Not set up", VoiceSettingsRules.statusText(ConfigStatus(tts = ConfigFlag(configured = false))))
        assertNull(VoiceSettingsRules.statusText(null))
        assertTrue(VoiceSettingsRules.showsKeyField(ready))
        assertTrue(VoiceSettingsRules.showsKeyField(null))
        assertFalse(VoiceSettingsRules.showsKeyField(system))
        assertEquals("Replace key", VoiceSettingsRules.saveLabel(ready))
        assertEquals("Save key", VoiceSettingsRules.saveLabel(null))
        assertTrue(VoiceSettingsRules.canSave("sk", saving = false))
        assertFalse(VoiceSettingsRules.canSave("  ", saving = false))
        assertFalse(VoiceSettingsRules.canSave("sk", saving = true))
        assertTrue(VoiceSettingsRules.canRemove(ready, saving = false))
        assertFalse(VoiceSettingsRules.canRemove(null, saving = false))
    }
}
