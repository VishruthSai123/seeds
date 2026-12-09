package com.openmausbot.companion.ui

import android.graphics.BitmapFactory
import android.os.SystemClock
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.openmausbot.companion.R
import com.openmausbot.companion.audio.CallInterruptMonitor
import com.openmausbot.companion.audio.CallSpeaker
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.CallNarration
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.SendReceipt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Call mode — the bot on the line, on the phone. The microphone is open while
 * the bot works and closed only while it speaks, so a correction can reach a
 * running turn at the moment it matters. Saying something over the bot stops
 * it (with echo cancellation), and a tap always does.
 *
 * Turn-taking is the silence endpointer in [com.openmausbot.companion.dictation.SarvamDictation.listenForTurn]:
 * the turn ends [CallRules.ENDPOINT_GAP_MILLIS] after the transcript last
 * changed, and the mic button sends it at once. Steered or queued is the
 * harness's receipt, shown instead of guessed. A small live picture of this
 * computer sits in the corner, and opens full-screen without ending the call.
 * Approvals and questions are announced, not answered by voice; answering
 * them happens in the chat.
 */
@Composable
internal fun CallScreen(bot: Bot, onDismiss: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val microphone = environment.dictation
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speaker = remember { CallSpeaker(context) }
    val interruptMonitor = remember { CallInterruptMonitor(context) }
    val state by session.state.collectAsState()
    val pinnedThreadId = remember(bot.id) { bot.threadId }
    val current = state.bot(bot.id) ?: bot
    val task = remember(state, current, pinnedThreadId) { current.tasks?.firstOrNull { it.threadId == pinnedThreadId } }
    val busy = task?.busy == true || (current.threadId == pinnedThreadId && current.busy == true)
    val messages = remember(state, pinnedThreadId) { state.visibleTranscript(pinnedThreadId) }
    val transcript by microphone.transcript.collectAsState()
    val microphoneError by microphone.error.collectAsState()
    val speaking by speaker.isSpeaking.collectAsState()
    val previewFrame = state.preview
    val previewImage: ImageBitmap? = remember(previewFrame) {
        previewFrame?.data
            ?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
            ?.asImageBitmap()
    }
    val showPreview = ComputerPolicy.thisComputer(current)

    var phase by remember { mutableStateOf(CallPhase.LISTENING) }
    var note by remember { mutableStateOf<String?>(null) }
    var sentNote by remember { mutableStateOf<String?>(null) }
    var previewExpanded by remember { mutableStateOf(false) }
    var bargeIn by remember { mutableStateOf(false) }
    // Everything already on screen when the call starts has been read or
    // ignored — a call must not open by reciting the backlog.
    val spokenIds = remember { mutableSetOf<String>() }
    val narrationKeys = remember { mutableSetOf<String>() }
    var pendingNarration by remember { mutableStateOf<CallNarration?>(null) }
    var serverNarrationSeen by remember { mutableStateOf(false) }
    val announcedRequests = remember { mutableSetOf<String>() }
    var started by remember { mutableStateOf(false) }
    var sayGeneration by remember { mutableStateOf(0) }
    var callStartedAt by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var elapsed by remember { mutableLongStateOf(0L) }

    LaunchedEffect(callStartedAt) {
        while (true) {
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

    fun listen() {
        phase = CallPhase.LISTENING
        note = null
        microphone.listenForTurn(CallRules.ENDPOINT_GAP_MILLIS) { heard ->
            val said = heard.trim()
            if (said.isEmpty()) {
                listen()
                return@listenForTurn
            }
            // Keep the line open while the harness takes the words: a correction
            // during the bot's work is the whole point of the call.
            listen()
            scope.launch {
                val receipt = session.send(said, Chat.BotChat(current.copy(threadId = pinnedThreadId)))
                sentNote = when (receipt) {
                    is SendReceipt.Sent -> if (receipt.steered) "Sent into the current task" else null
                    is SendReceipt.Queued -> "Queued until this step ends"
                    null -> "Couldn't send that. Try again."
                }
            }
        }
    }

    /** The mic button while listening: send now, without waiting for the endpointer. */
    fun finishListening() {
        if (!microphone.finishTurn()) {
            listen()
            return
        }
        note = null
    }

    /**
     * Speak with the microphone closed, then return whether this call is
     * still the one that asked (an interrupt or hang-up bumps the generation).
     */
    suspend fun say(text: String): Boolean {
        sayGeneration += 1
        val mine = sayGeneration
        phase = CallPhase.SPEAKING
        microphone.stop()
        return try {
            val prepared = session.prepareSpeech(text, current.voice)
            if (!prepared.ready) {
                note = CallRules.noVoiceNote(current.name)
                return sayGeneration == mine
            }
            val clips = ArrayList<ByteArray>(prepared.utterances.size)
            for (utterance in prepared.utterances) {
                if (sayGeneration != mine) return false
                clips += session.speak(utterance, current.voice)
            }
            if (sayGeneration != mine) return false
            speaker.speak(clips) && sayGeneration == mine
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            note = error.message ?: "Couldn't speak that."
            sayGeneration == mine
        }
    }

    fun sayThenListen(text: String) {
        scope.launch {
            val stillMine = say(text)
            if (stillMine && phase == CallPhase.SPEAKING) listen()
        }
    }

    LaunchedEffect(Unit) {
        if (started) return@LaunchedEffect
        started = true
        callStartedAt = SystemClock.elapsedRealtime()
        spokenIds += messages.map { it.id }
        for (message in messages) CallRules.narrationKey(message)?.let(narrationKeys::add)
        // Working is not a reason to stop hearing the person.
        listen()
    }

    LaunchedEffect(Unit) {
        session.callNarrations.collect { event ->
            if (event.threadId != pinnedThreadId) return@collect
            serverNarrationSeen = true
            if (event.text.isBlank() && event.phase != "end") return@collect
            if (event.phase == "progress" && System.currentTimeMillis() > event.expiresAt) return@collect
            if (event.key.isBlank() || event.key in narrationKeys) return@collect
            if (event.messageId != null && event.messageId in spokenIds) return@collect
            val held = pendingNarration
            if (held == null || event.priority >= held.priority) pendingNarration = event
        }
    }

    LaunchedEffect(pendingNarration, messages, speaking, transcript, phase, busy) {
        val event = pendingNarration ?: return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (event.text.isBlank()) {
            pendingNarration = null
            return@LaunchedEffect
        }
        if (event.phase == "progress" && now > event.expiresAt) {
            pendingNarration = null
            return@LaunchedEffect
        }
        if (messages.any { it.card?.isPending == true }) return@LaunchedEffect
        if (speaking || transcript.isNotBlank() || phase == CallPhase.SPEAKING) return@LaunchedEffect
        if (event.key in narrationKeys) {
            pendingNarration = null
            return@LaunchedEffect
        }
        if (event.messageId != null && event.messageId in spokenIds) {
            pendingNarration = null
            return@LaunchedEffect
        }
        when (val action = CallRules.narrationAction(
            event = event,
            now = now,
            spokenNarrations = narrationKeys,
            phase = phase,
            userSpeaking = transcript.isNotBlank(),
            speakerSpeaking = speaking,
        )) {
            is CallAction.SayProgress -> {
                narrationKeys += action.key
                action.messageId?.let { spokenIds += it }
                pendingNarration = null
                sayThenListen(action.text)
            }
            else -> {
                if (now > event.expiresAt) pendingNarration = null
            }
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
                sayThenListen(action.text)
            }
            is CallAction.SayReply -> {
                spokenIds += fresh.filter {
                    it.role == Message.Role.BOT && it.kind == Message.Kind.TEXT && !it.text.isNullOrBlank()
                }.map { it.id }
                sayThenListen(action.text)
            }
            is CallAction.SayProgress -> {
                narrationKeys += action.key
                sayThenListen(action.text)
            }
            CallAction.Listen -> listen()
            CallAction.None -> Unit
        }
    }

    LaunchedEffect(microphoneError) { microphoneError?.let { note = it } }

    // Only the bot's voice closes the mic; a voice over it is the interruption.
    LaunchedEffect(speaking) {
        if (speaking) {
            bargeIn = interruptMonitor.start {
                sayGeneration += 1
                speaker.stop()
                interruptMonitor.stop()
                listen()
            }
        } else {
            interruptMonitor.stop()
            bargeIn = false
        }
    }

    DisposableEffect(showPreview) {
        if (showPreview) session.watchPreview()
        onDispose {
            if (showPreview) session.stopWatchingPreview()
            interruptMonitor.stop()
        }
    }

    fun hangUp() {
        sayGeneration += 1
        microphone.stop()
        speaker.stop()
        interruptMonitor.stop()
        onDismiss()
    }

    fun interrupt() {
        if (phase != CallPhase.SPEAKING) return
        sayGeneration += 1
        speaker.stop()
        interruptMonitor.stop()
        listen()
    }

    DisposableEffect(Unit) {
        onDispose {
            microphone.stop()
            speaker.stop()
            interruptMonitor.stop()
            interruptMonitor.close()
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
        val listening = phase == CallPhase.LISTENING
        val leftIcon = if (listening) R.drawable.ic_mic else R.drawable.ic_pan_tool
        val leftLabel = when {
            listening -> "Send what I said"
            phase == CallPhase.SPEAKING -> "Interrupt and speak"
            else -> "Speak"
        }
        val leftEnabled = listening || phase == CallPhase.SPEAKING || phase == CallPhase.WORKING
        val runningTool = messages.lastOrNull { it.kind == Message.Kind.ACTIVITY && it.tool?.ok == null }?.tool
        val latestActivity = messages.lastOrNull { it.kind == Message.Kind.ACTIVITY && it.tool != null }
        val narrated = latestActivity?.turnId?.let { turn ->
            messages.lastOrNull {
                it.kind == Message.Kind.ACTIVITY && it.turnId == turn && !it.tool?.narration.isNullOrBlank()
            }?.tool?.narration
        }
        val step = runningTool?.let(CallRules::narrationText) ?: narrated ?: current.activity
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
                    }
                    Spacer(Modifier.weight(1f))
                    BotAvatar(
                        bot = current,
                        size = 132.dp,
                        state = if (phase == CallPhase.SPEAKING) MausState.HAPPY else MausState.forChat(Chat.BotChat(current), messages.lastOrNull()),
                        contentDescription = "${current.name} avatar",
                        modifier = Modifier.graphicsLayer {
                            val scale = if (phase == CallPhase.SPEAKING) breathe else 1f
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
                        text = if (listening && busy) "${current.name} is working…" else CallRules.phaseText(phase, current.name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = secondaryTint,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (busy && step?.isNotBlank() == true && phase != CallPhase.SPEAKING) {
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
                    sentNote?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelMedium,
                            color = tint,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (listening) {
                        Text(
                            text = "Tap the mic when you're done",
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint.copy(alpha = 0.75f),
                        )
                    }
                    if (transcript.isNotEmpty() && phase == CallPhase.LISTENING) {
                        Text(
                            text = transcript,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            modifier = Modifier.padding(horizontal = 28.dp),
                        )
                    }
                    note?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 28.dp),
                        )
                    }
                    if (phase == CallPhase.SPEAKING) {
                        Text(
                            text = if (bargeIn) "Say anything to interrupt" else "Tap to interrupt",
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint.copy(alpha = 0.75f),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(40.dp),
                        modifier = Modifier.padding(bottom = 36.dp),
                    ) {
                        TouchTarget(
                            onClick = {
                                when {
                                    listening -> finishListening()
                                    phase == CallPhase.SPEAKING -> interrupt()
                                    else -> listen()
                                }
                            },
                            enabled = leftEnabled,
                            size = 72.dp,
                            contentDescription = leftLabel,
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
