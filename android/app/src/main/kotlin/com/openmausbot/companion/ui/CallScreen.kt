package com.openmausbot.companion.ui

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.openmausbot.companion.R
import com.openmausbot.companion.audio.CallAudioRoute
import com.openmausbot.companion.audio.CallInterruptMonitor
import com.openmausbot.companion.audio.CallSpeaker
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.CallNarration
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.SendReceipt
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.dictation.DictationStage
import com.openmausbot.companion.lifecycle.CallAudioService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val SPEECH_PROGRESS = 60
private const val SPEECH_START = 90
private const val SPEECH_ANSWER = 200
private const val ACK_DELAY_MS = 900L
private const val TALK_HOLD_MS = 250L
private const val PREPARE_TIMEOUT_MS = 10_000L
private const val CLIP_TIMEOUT_MS = 15_000L

private data class SpeechRequest(
    val text: String,
    val key: String,
    val priority: Int,
    val expiresAt: Long = Long.MAX_VALUE,
    val clip: ByteArray? = null,
    val epoch: Int = 0,
)

private const val SPEECH_IDLE_MS = 600L

/**
 * Call mode — the bot on the line. The microphone is live while the bot works
 * and closes only while it speaks, so a correction can reach a running turn at
 * the moment it matters. Saying something over the bot stops it, and a tap
 * always does. Every phase in [CallFlow] has an entry condition, a watchdog and
 * a way back to listening.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun CallScreen(bot: Bot, onDismiss: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val microphone = environment.dictation
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speaker = remember { CallSpeaker(context) }
    val interruptMonitor = remember { CallInterruptMonitor(context) }
    val route = remember { CallAudioRoute(context) }
    val state by session.state.collectAsState()
    val status by session.status.collectAsState()
    val pinnedThreadId = remember(bot.id) { bot.threadId }
    val current = state.bot(bot.id) ?: bot
    val task = remember(state, current, pinnedThreadId) { current.tasks?.firstOrNull { it.threadId == pinnedThreadId } }
    val busy = task?.busy == true || (current.threadId == pinnedThreadId && current.busy == true)
    val busyNow by rememberUpdatedState(busy)
    val messages = remember(state, pinnedThreadId) { state.visibleTranscript(pinnedThreadId) }
    val stream = state.streaming[pinnedThreadId].orEmpty()
    val transcript by microphone.transcript.collectAsState()
    val stage by microphone.stage.collectAsState()
    val level by microphone.level.collectAsState()
    val microphoneError by microphone.error.collectAsState()
    val speaking by speaker.isSpeaking.collectAsState()
    val routeLabel by route.label.collectAsState()
    val previewFrame = state.preview
    val previewImage: ImageBitmap? = remember(previewFrame) {
        previewFrame?.data
            ?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
            ?.asImageBitmap()
    }
    val showPreview = ComputerPolicy.thisComputer(current)

    var phase by remember { mutableStateOf(CallPhase.CONNECTING) }
    var phaseSince by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var note by remember { mutableStateOf<String?>(null) }
    var sentNote by remember { mutableStateOf<String?>(null) }
    var previewExpanded by remember { mutableStateOf(false) }
    var bargeIn by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var sayGeneration by remember { mutableIntStateOf(0) }
    var callStartedAt by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var sentAt by remember { mutableLongStateOf(0L) }
    var transcribeRetried by remember { mutableStateOf(false) }
    var ackClip by remember { mutableStateOf<ByteArray?>(null) }
    var ackTurn by remember { mutableLongStateOf(0L) }
    var lastAckAt by remember { mutableLongStateOf(0L) }
    var streamSpokenChars by remember { mutableIntStateOf(0) }
    var streamSpeechActive by remember { mutableStateOf(false) }
    var streamUnsafe by remember { mutableStateOf(false) }
    var wasBusy by remember { mutableStateOf(false) }

    val spokenIds = remember { mutableSetOf<String>() }
    val narrationKeys = remember { mutableSetOf<String>() }
    val spokenTexts = remember { mutableSetOf<String>() }
    var pendingNarration by remember { mutableStateOf<CallNarration?>(null) }
    var serverNarrationSeen by remember { mutableStateOf(false) }
    val announcedRequests = remember { mutableSetOf<String>() }

    val speechQueue = remember { Channel<SpeechRequest>(Channel.UNLIMITED) }
    var currentSpeech by remember { mutableStateOf<SpeechRequest?>(null) }
    var speechJob by remember { mutableStateOf<Job?>(null) }
    var voiceReady by remember { mutableStateOf(false) }
    var voiceEpoch by remember { mutableIntStateOf(0) }
    var currentPlayback by remember { mutableStateOf<CallSpeaker.CallPlayback?>(null) }
    var streamMuted by remember { mutableStateOf(false) }
    var ignoreAssistant by remember { mutableStateOf(false) }

    fun advance(event: CallEvent, why: String? = null) {
        val next = CallFlow.next(phase, event)
        if (next != phase) {
            CallTrace.mark("phase", next.name)
            phase = next
            phaseSince = SystemClock.elapsedRealtime()
        }
        if (why != null) note = why
    }

    var turnSink: (String) -> Unit = {}
    fun startMic() {
        if (session.status.value != Session.Status.Live) {
            advance(CallEvent.SessionLost)
            return
        }
        if (microphone.isListening.value || microphone.isStarting.value || microphone.stage.value == DictationStage.STARTING) return
        note = null
        microphone.listenForTurn(Long.MAX_VALUE) { heard -> turnSink(heard) }
    }

    fun drainSpeech(keep: (SpeechRequest) -> Boolean) {
        val held = ArrayList<SpeechRequest>()
        while (true) {
            val next = speechQueue.tryReceive().getOrNull() ?: break
            held += next
        }
        for (item in held) if (keep(item)) speechQueue.trySend(item)
    }

    fun clearSpeech(muteOldTurn: Boolean = false) {
        voiceEpoch += 1
        sayGeneration += 1
        speechJob?.cancel()
        currentPlayback?.stop()
        currentPlayback = null
        currentSpeech = null
        voiceReady = false
        streamMuted = true
        if (muteOldTurn) ignoreAssistant = true
        speechJob = null
        drainSpeech { false }
    }

    fun sendTurn(said: String) {
        sentAt = SystemClock.elapsedRealtime()
        transcribeRetried = false
        microphone.stop()
        clearSpeech()
        streamMuted = false
        ignoreAssistant = false
        pendingNarration = null
        streamSpokenChars = session.state.value.streaming[pinnedThreadId].orEmpty().length
        streamSpeechActive = false
        streamUnsafe = false
        advance(CallEvent.FinalTranscript)
        scope.launch {
            val receipt = session.send(said, Chat.BotChat(current.copy(threadId = pinnedThreadId)))
            sentNote = when (receipt) {
                is SendReceipt.Sent -> if (receipt.steered) "Sent into the current task" else null
                is SendReceipt.Queued -> "Queued until this step ends"
                null -> "Couldn't send that. Try again."
            }
            if (receipt == null) {
                advance(CallEvent.Failed("Couldn't send that. Tap to try again."))
            } else {
                advance(CallEvent.TurnStarted)
            }
        }
    }

    fun onTurn(heard: String) {
        val said = heard.trim()
        if (said.isEmpty()) {
            microphone.stop()
            val failure = microphone.error.value
            if (!failure.isNullOrBlank()) {
                advance(CallEvent.Failed(failure))
            } else {
                advance(CallEvent.MicStopped)
            }
            return
        }
        CallTrace.mark("final_transcript", "chars=${said.length}")
        sendTurn(said)
    }
    turnSink = { heard -> onTurn(heard) }

    fun markText(text: String) {
        val key = CallRules.spokenKey(text)
        if (key.isNotEmpty()) spokenTexts += key
        while (spokenTexts.size > 40) spokenTexts.remove(spokenTexts.first())
    }

    fun enqueue(request: SpeechRequest) {
        if (request.priority < SPEECH_ANSWER && request.key in narrationKeys) return
        if (request.text.isNotBlank() && CallRules.spokenKey(request.text) in spokenTexts) {
            narrationKeys += request.key
            return
        }
        if (request.priority >= SPEECH_ANSWER) {
            val playing = currentSpeech
            val interruptProgress = playing != null && playing.priority < SPEECH_ANSWER && !playing.key.startsWith("stream:")
            if (interruptProgress) {
                sayGeneration += 1
                speechJob?.cancel()
                currentPlayback?.stop()
                currentPlayback = null
                voiceReady = false
            }
            drainSpeech { held -> held.priority >= request.priority || held.key.startsWith("stream:") }
        }
        if (request.text.isNotBlank()) markText(request.text)
        if (request.key.isNotBlank()) narrationKeys += request.key
        speechQueue.trySend(request.copy(epoch = voiceEpoch))
    }

    suspend fun synthesize(request: SpeechRequest, playback: CallSpeaker.CallPlayback): Boolean {
        if (request.epoch != voiceEpoch) return false
        if (phase == CallPhase.ERROR || phase == CallPhase.RECONNECTING) return false
        if (session.status.value != Session.Status.Live) return false
        CallTrace.mark("speech_request", request.key)
        val preset = request.clip
        val generation = sayGeneration
        val ack = ackClip
        val ackJob = if (ack != null && !voiceReady && SystemClock.elapsedRealtime() - lastAckAt > 20_000) {
            scope.launch {
                delay(1_200)
                if (!voiceReady && request.epoch == voiceEpoch && session.status.value == Session.Status.Live) {
                    val sent = runCatching { playback.enqueue(ack) }.isSuccess
                    if (sent) {
                        lastAckAt = SystemClock.elapsedRealtime()
                        ackTurn = sentAt
                        voiceReady = true
                        CallTrace.mark("ack", request.key)
                    }
                }
            }
        } else {
            null
        }
        try {
            val utterances = if (preset != null) {
                emptyList()
            } else {
                val prepared = withTimeoutOrNull(PREPARE_TIMEOUT_MS) {
                    session.prepareSpeech(request.text, current.voice)
                }
                if (prepared == null) {
                    note = "The voice is slow right now. I'll keep listening."
                    CallTrace.mark("synth_failed", "prepare_timeout")
                    return false
                }
                if (!prepared.ready) {
                    note = CallRules.noVoiceNote(current.name)
                    CallTrace.mark("synth_failed", "not_ready")
                    return false
                }
                prepared.utterances
            }
            if (preset == null && utterances.isEmpty()) return true
            CallTrace.mark("prepared", "utterances=${utterances.size} chars=${request.text.length}")
            if (preset != null) {
                if (sayGeneration != generation || request.epoch != voiceEpoch) return false
                playback.enqueue(preset)
                note = null
                if (!voiceReady) {
                    voiceReady = true
                    CallTrace.mark("first_clip", request.key)
                }
            } else {
                for (utterance in utterances) {
                    if (sayGeneration != generation || request.epoch != voiceEpoch) return false
                    val clip = withTimeoutOrNull(CLIP_TIMEOUT_MS) {
                        session.speak(utterance, current.voice)
                    }
                    if (clip == null) {
                        note = "The voice is slow right now. I'll keep listening."
                        CallTrace.mark("synth_failed", "clip_timeout")
                        if (request.key.startsWith("stream:")) {
                            streamSpeechActive = false
                            streamUnsafe = true
                        }
                        return false
                    }
                    if (sayGeneration != generation || request.epoch != voiceEpoch) return false
                    playback.enqueue(clip)
                    CallTrace.mark("clip", "bytes=${clip.size}")
                    note = null
                    if (!voiceReady) {
                        voiceReady = true
                        CallTrace.mark("first_clip", request.key)
                    }
                }
            }
            return true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (sayGeneration == generation) note = error.message ?: "Couldn't speak that."
            CallTrace.mark("synth_failed", error::class.simpleName ?: "throwable")
            return false
        } finally {
            ackJob?.cancel()
        }
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            elapsed = SystemClock.elapsedRealtime() - callStartedAt
            delay(1_000)
        }
    }
    LaunchedEffect(sentNote) {
        if (sentNote != null) {
            delay(4_000)
            sentNote = null
        }
    }

    LaunchedEffect(Unit) {
        if (started) return@LaunchedEffect
        started = true
        callStartedAt = SystemClock.elapsedRealtime()
        CallAudioService.start(context, current.name)
        route.start()
        spokenIds += messages.map { it.id }
        for (message in messages) CallRules.narrationKey(message)?.let(narrationKeys::add)
        runCatching { session.speak("Okay.", current.voice) }.getOrNull()?.let { ackClip = it }
        if (status == Session.Status.Live) {
            advance(CallEvent.SessionLive)
        } else {
            advance(CallEvent.Open)
        }
    }

    DisposableEffect(showPreview) {
        if (showPreview) session.watchPreview()
        onDispose {
            if (showPreview) session.stopWatchingPreview()
        }
    }

    LaunchedEffect(showPreview) {
        if (!showPreview) return@LaunchedEffect
        repeat(6) {
            delay(3_000)
            if (session.state.value.preview != null) return@LaunchedEffect
            session.stopWatchingPreview()
            delay(250)
            session.watchPreview()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            voiceEpoch += 1
            sayGeneration += 1
            speechJob?.cancel()
            currentPlayback?.stop()
            currentPlayback = null
            speechQueue.close()
            microphone.stop()
            speaker.stop()
            speaker.close()
            interruptMonitor.stop()
            interruptMonitor.close()
            route.stop()
            CallAudioService.stop(context)
        }
    }

    LaunchedEffect(status) {
        when (status) {
            Session.Status.Live -> {
                if (phase == CallPhase.CONNECTING || phase == CallPhase.RECONNECTING || phase == CallPhase.ERROR) {
                    advance(CallEvent.SessionLive)
                    if (busyNow) advance(CallEvent.TurnStarted)
                }
            }
            is Session.Status.Offline, Session.Status.Connecting -> {
                if (phase != CallPhase.CONNECTING && phase != CallPhase.ERROR && phase != CallPhase.IDLE) {
                    clearSpeech()
                    microphone.stop()
                    pendingNarration = null
                    advance(CallEvent.SessionLost)
                }
            }
            Session.Status.Unauthorized -> {
                clearSpeech()
                microphone.stop()
                advance(CallEvent.Failed("This phone is no longer paired. Pair it again from the computer."))
            }
            Session.Status.Unpaired -> advance(CallEvent.Failed("Pair with a computer first."))
        }
    }

    LaunchedEffect(stage) {
        when (stage) {
            DictationStage.STARTING -> CallAudioService.start(context, current.name)
            DictationStage.LISTENING -> {
                advance(CallEvent.MicStarted)
                CallAudioService.start(context, current.name)
            }
            DictationStage.SPEECH -> {
                note = null
                advance(CallEvent.SpeechStarted)
            }
            DictationStage.TRANSCRIBING -> advance(CallEvent.TranscribeStarted)
            DictationStage.IDLE -> Unit
        }
    }

    LaunchedEffect(microphoneError) {
        if (!microphoneError.isNullOrBlank()) advance(CallEvent.Failed(microphoneError))
    }

    LaunchedEffect(microphone.interruptions) {
        microphone.interruptions.collect {
            microphone.stop()
            if (phase == CallPhase.LISTENING || phase == CallPhase.USER_SPEAKING) {
                advance(CallEvent.MicStopped, "Microphone stopped.")
            }
        }
    }

    LaunchedEffect(routeLabel) {
        if (stage == DictationStage.LISTENING || stage == DictationStage.SPEECH) {
            microphone.stop()
            advance(CallEvent.MicStopped, "Audio route changed. Mic off.")
        }
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            val request = withTimeoutOrNull(SPEECH_IDLE_MS) { speechQueue.receive() }
            if (request == null) {
                val playback = currentPlayback ?: continue
                if (!speechQueue.isEmpty) continue
                // Keep the handle until finish returns: a barge-in during the
                // last clip must still be able to stop it.
                val finished = playback.finish()
                if (currentPlayback === playback) currentPlayback = null
                if (!finished) continue
                if (phase != CallPhase.ERROR && phase != CallPhase.RECONNECTING) {
                    advance(CallEvent.PlaybackFinished)
                    if (busyNow) advance(CallEvent.TurnStarted) else advance(CallEvent.TurnEnded)
                }
                continue
            }
            if (request.epoch != voiceEpoch) continue
            if (System.currentTimeMillis() > request.expiresAt) continue
            if (phase == CallPhase.ERROR || phase == CallPhase.RECONNECTING) continue
            // Input and output are independent: agent audio waits while the
            // push-to-talk microphone is active, and starts as soon as it is off.
            if (microphone.stage.value == DictationStage.LISTENING || microphone.stage.value == DictationStage.SPEECH) {
                speechQueue.trySend(request)
                delay(150)
                continue
            }
            var playback = currentPlayback
            if (playback == null) {
                playback = speaker.begin()
                currentPlayback = playback
                voiceReady = false
                withContext(Dispatchers.IO) { microphone.stop() }
                advance(CallEvent.SpeechOutputStarted)
                CallTrace.mark("playback_open", request.key)
            }
            currentSpeech = request
            sayGeneration += 1
            val activePlayback = playback
            val job = launch {
                val ok = synthesize(request, activePlayback)
                if (!ok) {
                    if (currentPlayback === activePlayback) currentPlayback = null
                    activePlayback.stop()
                }
            }
            speechJob = job
            job.join()
            if (currentSpeech === request) currentSpeech = null
            if (speechJob === job) speechJob = null
        }
    }

    LaunchedEffect(stream, busy, stage, phase) {
        if (stream.isBlank()) return@LaunchedEffect
        if (streamMuted) return@LaunchedEffect
        if (stage == DictationStage.SPEECH || phase == CallPhase.USER_SPEAKING || phase == CallPhase.TRANSCRIBING) return@LaunchedEffect
        if (stream.length < streamSpokenChars) {
            streamSpokenChars = 0
            streamSpeechActive = false
        }
        val pending = stream.substring(streamSpokenChars)
        val cut = CallRules.speechCut(pending, flush = !busy)
        if (cut <= 0) return@LaunchedEffect
        val chunk = pending.substring(0, cut)
        streamSpokenChars += cut
        if (chunk.isBlank()) return@LaunchedEffect
        streamSpeechActive = true
        CallTrace.mark("assistant_text", "chars=${stream.length}")
        if (CallRules.speakableStream(chunk)) {
            enqueue(SpeechRequest(chunk, "stream:${streamSpokenChars}", SPEECH_PROGRESS))
        } else {
            // The final answer goes through the server's speakable transform,
            // which turns links and code into words; speaking a raw stream
            // chunk would read them aloud. Fall back to the whole answer.
            streamUnsafe = true
            streamSpeechActive = false
        }
    }

    LaunchedEffect(busy) {
        if (busy && !wasBusy) {
            streamSpokenChars = 0
            streamSpeechActive = false
            streamUnsafe = false
            streamMuted = false
            ignoreAssistant = false
        }
        wasBusy = busy
    }

    LaunchedEffect(pendingNarration, messages, speaking, transcript, phase, busy) {
        val event = pendingNarration ?: return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (event.text.isBlank()) {
            pendingNarration = null
            val playing = currentSpeech
            if (event.phase == "end" && playing != null && playing.priority < SPEECH_ANSWER && !playing.key.startsWith("stream:")) {
                sayGeneration += 1
                speechJob?.cancel()
                currentPlayback?.stop()
                currentPlayback = null
                voiceReady = false
            }
            if (event.phase == "end") {
                drainSpeech { held -> held.priority >= SPEECH_ANSWER || held.key.startsWith("stream:") }
            }
            return@LaunchedEffect
        }
        if (event.phase == "progress" && now > event.expiresAt) {
            pendingNarration = null
            return@LaunchedEffect
        }
        if (event.key.isBlank() || event.key in narrationKeys) {
            pendingNarration = null
            return@LaunchedEffect
        }
        if (ignoreAssistant) {
            pendingNarration = null
            return@LaunchedEffect
        }
        if (CallRules.spokenKey(event.text) in spokenTexts) {
            narrationKeys += event.key
            pendingNarration = null
            return@LaunchedEffect
        }
        if (messages.any { it.card?.isPending == true }) {
            pendingNarration = null
            return@LaunchedEffect
        }
        if (speaking || transcript.isNotBlank() || phase == CallPhase.AGENT_SPEAKING || phase == CallPhase.TRANSCRIBING) return@LaunchedEffect
        when (CallRules.narrationAction(event, now, narrationKeys, phase, transcript.isNotBlank(), speaking)) {
            is CallAction.SayProgress -> {
                pendingNarration = null
                enqueue(SpeechRequest(
                    text = event.text,
                    key = event.key,
                    priority = if (event.phase == "start") SPEECH_START else SPEECH_PROGRESS,
                    expiresAt = event.expiresAt,
                ))
            }
            else -> if (now > event.expiresAt) pendingNarration = null
        }
    }

    LaunchedEffect(messages, busy, transcript, speaking, phase, serverNarrationSeen) {
        if (!started) return@LaunchedEffect
        val fresh = messages.filter { it.id !in spokenIds }
        val pendingCard = messages.lastOrNull { it.card?.isPending == true }
        when (val action = CallRules.react(
            name = current.name,
            fresh = fresh,
            pendingCard = pendingCard,
            announced = announcedRequests,
            phase = phase,
            busy = busy,
            speakerSpeaking = speaking,
            userSpeaking = transcript.isNotBlank(),
            spokenNarrations = narrationKeys,
            progressFromServer = serverNarrationSeen,
        )) {
            is CallAction.Announce -> {
                pendingCard?.card?.requestId?.let { announcedRequests += it }
                enqueue(SpeechRequest(action.text, "announce:${pendingCard?.card?.requestId ?: action.text}", SPEECH_ANSWER))
            }
            is CallAction.SayReply -> {
                val replyIds = fresh.filter {
                    it.role == Message.Role.BOT && it.kind == Message.Kind.TEXT && !it.text.isNullOrBlank()
                }.map { it.id }
                spokenIds += replyIds
                if (ignoreAssistant) return@LaunchedEffect
                val replyId = replyIds.lastOrNull() ?: action.text.hashCode().toString()
                if (streamSpeechActive) {
                    val remaining = CallRules.answerTail(action.text, stream, streamSpokenChars)
                    streamSpeechActive = false
                    if (remaining.isNotBlank()) {
                        enqueue(SpeechRequest(remaining, "answer:$replyId", SPEECH_ANSWER))
                    }
                } else {
                    streamUnsafe = false
                    enqueue(SpeechRequest(action.text, "answer:$replyId", SPEECH_ANSWER))
                }
            }
            is CallAction.SayProgress -> {
                if (!ignoreAssistant) enqueue(SpeechRequest(action.text, action.key, SPEECH_PROGRESS))
            }
            CallAction.Listen -> Unit
            CallAction.None -> Unit
        }
    }

    LaunchedEffect(Unit) {
        session.callNarrations.collect { event ->
            if (event.threadId != pinnedThreadId) return@collect
            CallTrace.mark("narration", "${event.phase}:${event.key}")
            serverNarrationSeen = true
            if (event.text.isBlank() && event.phase != "end") return@collect
            if (event.phase == "progress" && System.currentTimeMillis() > event.expiresAt) return@collect
            if (event.key.isBlank() || event.key in narrationKeys) return@collect
            if (event.messageId != null && event.messageId in spokenIds) return@collect
            val held = pendingNarration
            if (held == null || event.priority >= held.priority) pendingNarration = event
        }
    }

    LaunchedEffect(phase, speaking, streamSpeechActive, transcript, sentAt) {
        if (phase != CallPhase.THINKING || sentAt <= 0 || speaking || streamSpeechActive || transcript.isNotBlank()) return@LaunchedEffect
        delay(ACK_DELAY_MS)
        val clip = ackClip ?: return@LaunchedEffect
        if (phase == CallPhase.THINKING && sentAt != ackTurn && !speaker.isSpeaking.value && !streamSpeechActive && transcript.isBlank()) {
            ackTurn = sentAt
            lastAckAt = SystemClock.elapsedRealtime()
            enqueue(SpeechRequest("", "ack:$sentAt", SPEECH_START, clip = clip))
        }
    }

    // Push-to-talk only: the microphone is never opened by VAD, playback, or a turn ending.
    LaunchedEffect(speaking, routeLabel) {
        interruptMonitor.stop()
        bargeIn = false
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            delay(250)
            val since = SystemClock.elapsedRealtime() - phaseSince
            if (phase == CallPhase.TRANSCRIBING && !transcribeRetried && since >= 8_000) {
                transcribeRetried = true
                microphone.stop()
                advance(CallEvent.TurnEnded, "Couldn't hear that. Mic is off.")
                continue
            }
            val timeout = CallFlow.timeout(phase, since, transcribeRetried)
            if (timeout != null) {
                if (phase == CallPhase.TRANSCRIBING) transcribeRetried = true
                if (timeout.next == CallPhase.ERROR || timeout.next == CallPhase.READY) {
                    clearSpeech()
                }
                val event = when {
                    timeout.next == CallPhase.ERROR -> CallEvent.Failed(timeout.note)
                    phase == CallPhase.AGENT_SPEAKING -> CallEvent.PlaybackFinished
                    phase == CallPhase.INTERRUPTED -> CallEvent.InterruptHandled
                    else -> CallEvent.TurnEnded
                }
                advance(event, timeout.note)
                if (timeout.next == CallPhase.ERROR) microphone.stop()
                continue
            }
            when (phase) {
                CallPhase.LISTENING -> {
                    if (microphone.stage.value == DictationStage.IDLE && since > 1_500) {
                        microphone.stop()
                        advance(CallEvent.MicStopped, "Microphone stopped.")
                    }
                    if (microphone.stage.value == DictationStage.STARTING && since > 5_000) {
                        microphone.stop()
                        advance(CallEvent.Failed("Couldn't start the microphone. Tap Talk to try again."))
                    }
                }
                CallPhase.THINKING -> {
                    val answerWaiting = session.state.value.visibleTranscript(pinnedThreadId)
                        .any { it.turnTerminal == true && it.id !in spokenIds }
                    if (!busyNow && !answerWaiting && !speaker.isSpeaking.value && currentSpeech == null && speechQueue.isEmpty && since > 1_500) {
                        advance(CallEvent.TurnEnded)
                    }
                }
                CallPhase.AGENT_SPEAKING -> {
                    if (!speaker.isSpeaking.value && currentSpeech == null && speechQueue.isEmpty && since > 1_500) {
                        advance(CallEvent.PlaybackFinished)
                    }
                }
                else -> Unit
            }
        }
    }

    fun finishListening() {
        if (!microphone.finishTurn()) {
            microphone.stop()
            advance(CallEvent.MicStopped)
        }
    }

    fun beginTalk() {
        when (phase) {
            CallPhase.AGENT_SPEAKING, CallPhase.INTERRUPTED -> {
                clearSpeech(muteOldTurn = true)
                interruptMonitor.stop()
                advance(CallEvent.BargeIn)
                startMic()
            }
            CallPhase.READY, CallPhase.THINKING, CallPhase.ERROR -> startMic()
            CallPhase.LISTENING, CallPhase.USER_SPEAKING -> Unit
            else -> Unit
        }
    }

    fun retry() {
        note = null
        advance(CallEvent.Retry)
        if (status != Session.Status.Live) session.connect()
    }

    fun hangUp() {
        clearSpeech()
        microphone.stop()
        interruptMonitor.stop()
        onDismiss()
    }

    var talkWasListening by remember { mutableStateOf(false) }

    fun talkDown() {
        CallTrace.mark("talk_down", phase.name)
        val stageNow = microphone.stage.value
        talkWasListening = stageNow == DictationStage.LISTENING || stageNow == DictationStage.SPEECH
        if (!talkWasListening) beginTalk()
    }

    fun talkUp(longHold: Boolean) {
        val stageNow = microphone.stage.value
        val micOn = stageNow == DictationStage.LISTENING || stageNow == DictationStage.SPEECH
        CallTrace.mark("talk_up", "was=$talkWasListening mic=$micOn hold=$longHold")
        if (!micOn) return
        if (longHold || talkWasListening) {
            finishListening()
        }
    }

    Dialog(
        onDismissRequest = ::hangUp,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler {
            if (previewExpanded) previewExpanded = false else hangUp()
        }
        val tint = Color(MausPalette.argb(current.color))
        val pulse = rememberInfiniteTransition(label = "speaking")
        val breathe by pulse.animateFloat(
            initialValue = 1f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
            label = "breathe",
        )
        val listening = stage == DictationStage.LISTENING || stage == DictationStage.SPEECH
        val micOn = listening
        val leftIcon = if (phase == CallPhase.AGENT_SPEAKING || phase == CallPhase.INTERRUPTED) R.drawable.ic_pan_tool else R.drawable.ic_mic
        val leftLabel = when {
            micOn -> "Send"
            phase == CallPhase.AGENT_SPEAKING || phase == CallPhase.INTERRUPTED -> "Interrupt"
            phase == CallPhase.ERROR -> "Try again"
            else -> "Talk"
        }
        val leftEnabled = phase != CallPhase.TRANSCRIBING && phase != CallPhase.CONNECTING && phase != CallPhase.RECONNECTING
        val runningTool = messages.lastOrNull { it.kind == Message.Kind.ACTIVITY && it.tool?.ok == null }?.tool
        val latestActivity = messages.lastOrNull { it.kind == Message.Kind.ACTIVITY && it.tool != null }
        val narrated = latestActivity?.turnId?.let { turn ->
            messages.lastOrNull {
                it.kind == Message.Kind.ACTIVITY && it.turnId == turn && !it.tool?.narration.isNullOrBlank()
            }?.tool?.narration
        }
        val step = runningTool?.let(CallRules::narrationText) ?: narrated ?: current.activity
        val quietNote = CallFlow.quietNote(phase, SystemClock.elapsedRealtime() - phaseSince)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .systemBarsPadding(),
        ) {
            if (previewExpanded) {
                FullPreview(
                    name = current.name,
                    image = previewImage,
                    speaking = speaking,
                    onMinimize = { previewExpanded = false },
                    onHangUp = ::hangUp,
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = callClock(elapsed),
                            style = MaterialTheme.typography.labelLarge,
                            color = secondaryTint,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = if (micOn) "Mic on" else "Mic off",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (micOn) MaterialTheme.colorScheme.primary else secondaryTint.copy(alpha = 0.7f),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = routeLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = secondaryTint.copy(alpha = 0.7f),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    BotAvatar(
                        bot = current,
                        size = 132.dp,
                        state = if (phase == CallPhase.AGENT_SPEAKING) MausState.HAPPY else MausState.forChat(Chat.BotChat(current), messages.lastOrNull()),
                        contentDescription = "${current.name} avatar",
                        modifier = Modifier.graphicsLayer {
                            val scale = if (phase == CallPhase.AGENT_SPEAKING) breathe else 1f
                            scaleX = scale
                            scaleY = scale
                        },
                    )
                    Text(text = current.name, style = MaterialTheme.typography.headlineLarge)
                    task?.title?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint.copy(alpha = 0.8f),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            modifier = Modifier.padding(horizontal = 28.dp),
                        )
                    }
                    Text(
                        text = if (phase == CallPhase.AGENT_SPEAKING && !voiceReady) "Getting the voice…" else CallRules.phaseText(phase, current.name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = secondaryTint,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (phase == CallPhase.LISTENING || phase == CallPhase.USER_SPEAKING) {
                        InputLevel(level = level, active = stage == DictationStage.SPEECH)
                    }
                    if (busy && step?.isNotBlank() == true && phase != CallPhase.AGENT_SPEAKING) {
                        Text(
                            text = step,
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint.copy(alpha = 0.75f),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            modifier = Modifier
                                .padding(horizontal = 32.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    if (transcript.isNotBlank() && (phase == CallPhase.LISTENING || phase == CallPhase.USER_SPEAKING || phase == CallPhase.TRANSCRIBING || phase == CallPhase.THINKING)) {
                        Text(
                            text = if (stage == DictationStage.SPEECH) "$transcript…" else transcript,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            modifier = Modifier.padding(horizontal = 28.dp),
                        )
                    }
                    sentNote?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelMedium,
                            color = tint,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (listening && stage == DictationStage.LISTENING && transcript.isBlank()) {
                        Text(
                            text = "Release a hold to send, or tap Send",
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint.copy(alpha = 0.75f),
                        )
                    }
                    if (phase == CallPhase.READY && !micOn) {
                        Text(
                            text = "Mic is off. Tap Talk or hold to speak.",
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint.copy(alpha = 0.75f),
                        )
                    }
                    if (phase == CallPhase.THINKING && !micOn) {
                        Text(
                            text = "Agent working. Mic is off.",
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint.copy(alpha = 0.75f),
                        )
                    }
                    quietNote?.let {
                        Text(text = it, style = MaterialTheme.typography.bodySmall, color = secondaryTint.copy(alpha = 0.6f))
                    }
                    note?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (phase == CallPhase.ERROR) MaterialTheme.colorScheme.error else secondaryTint,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 28.dp),
                        )
                    }
                    if (phase == CallPhase.AGENT_SPEAKING) {
                        Text(
                            text = "Tap or hold to interrupt",
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint.copy(alpha = 0.75f),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(40.dp),
                        modifier = Modifier.padding(bottom = 36.dp),
                    ) {
                        TalkTarget(
                            onDown = ::talkDown,
                            onUp = ::talkUp,
                            enabled = leftEnabled,
                            label = leftLabel,
                            modifier = Modifier.graphicsLayer { alpha = if (leftEnabled) 1f else 0.35f },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(leftIcon),
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        TouchTarget(onClick = ::hangUp, size = 72.dp, contentDescription = "End call") {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .background(MaterialTheme.colorScheme.error, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_call_end),
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                    }
                }
                if (showPreview) {
                    CallPreviewCard(
                        name = current.name,
                        image = previewImage,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 52.dp, end = 12.dp)
                            .width(132.dp)
                            .aspectRatio(16f / 10f),
                        onClick = { previewExpanded = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun InputLevel(level: Float, active: Boolean) {
    val bars = 5
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(26.dp),
    ) {
        for (index in 0 until bars) {
            val shape = (1f - kotlin.math.abs(index - (bars - 1) / 2f) / bars).coerceIn(0.2f, 1f)
            val height = if (active) (4f + level * shape * 22f).dp else 4.dp
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(height)
                    .background(
                        if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        CircleShape,
                    ),
            )
        }
    }
}

@Composable
private fun TalkTarget(
    onDown: () -> Unit,
    onUp: (Boolean) -> Unit,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val down = rememberUpdatedState(onDown)
    val up = rememberUpdatedState(onUp)
    val live = rememberUpdatedState(enabled)
    Box(
        modifier = modifier
            .size(72.dp)
            .clip(CircleShape)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        if (!live.value) return@detectTapGestures
                        val started = SystemClock.elapsedRealtime()
                        down.value()
                        try {
                            tryAwaitRelease()
                        } catch (_: CancellationException) {
                            // A cancelled gesture is still a release: submit what was heard.
                        }
                        up.value(SystemClock.elapsedRealtime() - started >= TALK_HOLD_MS)
                    },
                )
            }
            .semantics {
                contentDescription = label
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun CallPreviewCard(name: String, image: ImageBitmap?, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = "Live screen of $name's computer. Tap to expand.",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
                Text(text = "Screen", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
            }
        }
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(5.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(if (image != null) Color(MausPalette.argb("green")) else Color.White.copy(alpha = 0.5f), CircleShape),
            )
            Text(text = "LIVE", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun FullPreview(name: String, image: ImageBitmap?, speaking: Boolean, onMinimize: () -> Unit, onHangUp: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = "$name's computer, full screen",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = Color.White)
                Text("Connecting to $name's screen…", color = Color.White.copy(alpha = 0.75f))
            }
        }
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onMinimize) {
                Text("Back to call", color = Color.White)
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = if (speaking) "Speaking" else "Live",
                color = if (speaking) Color.White else Color(MausPalette.argb("green")),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "$name's screen", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
            TextButton(onClick = onHangUp) {
                Text("Hang up", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun callClock(elapsedMs: Long): String {
    val seconds = elapsedMs / 1_000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

/**
 * The only latency contract a release build can be checked against: monotonic
 * timestamps in logcat. `adb logcat -s SeedsCall` shows final transcript →
 * assistant text → first clip → playback; the differences are the budget.
 */
private object CallTrace {
    fun mark(event: String, detail: String = "") {
        Log.i("SeedsCall", "${SystemClock.elapsedRealtime()} $event $detail".trim())
    }
}
