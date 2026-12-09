package com.openmausbot.companion.ui

import com.openmausbot.companion.core.CallNarration
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.ToolActivity

/** Where a call is — `CallView.Phase` on iOS. */
enum class CallPhase { LISTENING, SENDING, WORKING, SPEAKING }

/** What the call does next, decided from what just changed. */
sealed class CallAction {
    /** A pending approval or question: announce it, then listen. */
    data class Announce(val text: String) : CallAction()

    /** The bot's reply landed: read it, then listen. */
    data class SayReply(val text: String) : CallAction()

    /** A step worth naming while the bot works: say it once, then keep listening. */
    data class SayProgress(
        val text: String,
        val key: String,
        val phase: String = "progress",
        val messageId: String? = null,
    ) : CallAction()

    /** The bot went idle with nothing to say: open the mic. */
    data object Listen : CallAction()

    data object None : CallAction()
}

/**
 * The call loop's decisions, with no audio in them — the rules half of
 * `ios/App/CallView.swift`.
 *
 * The mic is open while the bot works. Only the bot's own voice closes it:
 * the half-duplex rule exists so a recognizer never hears the assistant and
 * sends it back as a message. A silent working turn is not a reason to stop
 * listening; that is the moment the person most wants to add a correction.
 */
object CallRules {
    /** The turn ends this long after the transcript last changed — the desktop's endpointer. */
    const val ENDPOINT_GAP_MILLIS: Long = 850L

    /** The line a call may say for an action: the model's own words, else the older label. */
    fun narrationText(tool: ToolActivity): String? =
        tool.narration?.trim()?.takeIf { it.isNotEmpty() }
            ?: tool.spoken?.trim()?.takeIf { it.isNotEmpty() }

    /** One action has one key, so a patch or a retry cannot make the call repeat it. */
    fun narrationKey(message: Message): String? {
        val tool = message.tool ?: return null
        return tool.itemId?.trim()?.takeIf { it.isNotEmpty() }
            ?: "${message.id}|${narrationText(tool) ?: tool.name}"
    }

    fun phaseText(phase: CallPhase, name: String): String = when (phase) {
        CallPhase.LISTENING -> "Listening…"
        CallPhase.SENDING -> "Sending…"
        CallPhase.WORKING -> "$name is working…"
        CallPhase.SPEAKING -> "Speaking"
    }

    fun noVoiceNote(name: String): String = "Set up a voice in Settings → Voice to hear $name."

    /**
     * Approvals and questions are announced, not answered by voice: saying
     * "yes" to a permission is not the kind of thing to infer from a sentence
     * that happened to contain the word.
     */
    fun announcement(name: String, isPermission: Boolean): String =
        "$name ${if (isPermission) "is asking for permission" else "has a question"}. Open the chat to answer it."

    /**
     * The server's first-class call narration: start/progress/end, already
     * rate-limited and grounded in a real activity. The phone only decides
     * quietness, expiry, and dedupe; an end marker (blank text) is a stop, not
     * a line, because the terminal answer message is the spoken summary.
     */
    fun narrationAction(
        event: CallNarration,
        now: Long,
        spokenNarrations: Set<String>,
        phase: CallPhase,
        userSpeaking: Boolean,
        speakerSpeaking: Boolean,
    ): CallAction {
        if (event.text.isBlank()) return CallAction.None
        if (event.key.isBlank() || event.key in spokenNarrations) return CallAction.None
        if (event.phase == "progress" && now > event.expiresAt) return CallAction.None
        if (userSpeaking || speakerSpeaking || phase == CallPhase.SPEAKING) return CallAction.None
        return CallAction.SayProgress(event.text, event.key, event.phase, event.messageId)
    }

    /**
     * `react()` in the Swift. [fresh] are the messages that arrived since the
     * last look; [pendingCard] the newest unanswered card; [announced] the
     * request ids already spoken. [userSpeaking] keeps the bot from talking
     * over the person; [spokenNarrations] holds the action keys already said.
     */
    fun react(
        name: String,
        fresh: List<Message>,
        pendingCard: Message?,
        announced: Set<String>,
        phase: CallPhase,
        busy: Boolean,
        speakerSpeaking: Boolean,
        userSpeaking: Boolean = false,
        spokenNarrations: Set<String> = emptySet(),
        progressFromServer: Boolean = false,
    ): CallAction {
        val request = pendingCard?.card?.requestId
        val quiet = !speakerSpeaking && !userSpeaking
        if (pendingCard != null && request != null && request !in announced && phase != CallPhase.SPEAKING && quiet) {
            return CallAction.Announce(announcement(name, pendingCard.card?.tool != null))
        }
        val reply = fresh.lastOrNull {
            it.role == Message.Role.BOT && it.kind == Message.Kind.TEXT && it.turnTerminal == true && !it.text.isNullOrBlank()
        }
        if (reply != null && quiet) return CallAction.SayReply(reply.text.orEmpty())
        // A reply waiting for the person to finish is kept by the caller, not marked spoken here.
        if (reply != null) return CallAction.None
        if (busy && quiet && phase != CallPhase.SPEAKING && !progressFromServer) {
            val progress = fresh.lastOrNull { message ->
                val tool = message.tool
                message.role == Message.Role.BOT &&
                    message.kind == Message.Kind.ACTIVITY &&
                    tool != null &&
                    tool.ok == null &&
                    !narrationText(tool).isNullOrBlank() &&
                    narrationKey(message) !in spokenNarrations
            }
            if (progress != null) {
                val tool = progress.tool ?: return CallAction.None
                val text = narrationText(tool) ?: return CallAction.None
                return CallAction.SayProgress(text, narrationKey(progress) ?: progress.id)
            }
        }
        if (!busy && (phase == CallPhase.WORKING || phase == CallPhase.SENDING) && !speakerSpeaking) {
            return CallAction.Listen
        }
        return CallAction.None
    }
}
