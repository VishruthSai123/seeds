package com.openmausbot.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openmausbot.companion.R
import com.openmausbot.companion.audio.CallSpeaker
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Walkie: one bot, one button, one continuous conversation.
 *
 * The microphone is the same [com.openmausbot.companion.dictation.SarvamDictation]
 * the call screen uses, so hearing works exactly where the computer's voice
 * provider is configured. Releasing the button transcribes the clip and stops
 * at the words; nothing is sent until the person reads them and taps Send.
 * Replies are read by the same [CallSpeaker] as a live call, and the four
 * controls under the list are replay, stop, read aloud, and open chat.
 *
 * Entry point: the waveform on the roster's bottom bar. The bot chosen here is
 * a local selection only — every send goes to that bot's current thread, and
 * the chat still owns the transcript.
 */
@Composable
fun WalkieScreen(
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenChat: (Chat) -> Unit,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val dictation = environment.dictation
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val state by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    val speaker = remember { CallSpeaker(context) }
    val speaking by speaker.isSpeaking.collectAsState()

    val bots = remember(state) { state.bots.filter { it.hidden != true } }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = bots.firstOrNull { it.id == selectedId } ?: bots.firstOrNull()

    var preview by remember(selected?.id) { mutableStateOf("") }
    var lastReply by remember(selected?.id) { mutableStateOf<Message?>(null) }
    var awaitingReply by remember(selected?.id) { mutableStateOf(false) }
    var replyBaseline by remember(selected?.id) { mutableStateOf<String?>(null) }
    var sending by remember(selected?.id) { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var autoRead by rememberSaveable { mutableStateOf(false) }

    val listening by dictation.isListening.collectAsState()
    val starting by dictation.isStarting.collectAsState()
    val dictationError by dictation.error.collectAsState()

    LaunchedEffect(selected?.id) {
        if (selected == null) selectedId = null
        else if (selected.id != selectedId) selectedId = selected.id
    }
    LaunchedEffect(selected?.id, state) {
        if (selected == null) {
            lastReply = null
            return@LaunchedEffect
        }
        val bot = state.bot(selected.id) ?: selected
        val messages = state.visibleTranscript(bot.threadId)
        lastReply = messages.lastOrNull { it.role == Message.Role.BOT && it.kind == Message.Kind.TEXT && !it.text.isNullOrBlank() }
    }
    LaunchedEffect(listening) {
        if (listening) haptics.play(HapticCue.SELECT)
    }
    LaunchedEffect(dictationError) {
        dictationError?.takeIf { it.isNotBlank() }?.let { note = it }
    }
    // The permission sheet is the one thing that can delay the first hold;
    // asking as the room opens means the button is ready when the finger is.
    LaunchedEffect(Unit) { environment.mic.ensure { } }

    DisposableEffect(lifecycleOwner) {
        dictation.bind(lifecycleOwner)
        onDispose {
            dictation.unbind(lifecycleOwner)
            speaker.stop()
        }
    }
    DisposableEffect(Unit) {
        onDispose { speaker.stop() }
    }

    fun startTalking() {
        if (selected == null || sending) return
        if (listening || starting) return
        speaker.stop()
        note = null
        dictation.listenForTurn(HOLD_ENDPOINT) { heard ->
            val words = heard.trim()
            if (words.isEmpty()) {
                note = "I didn't catch that. Hold the button and speak again."
            } else {
                preview = words
            }
        }
    }

    fun stopTalking() {
        if (!dictation.finishTurn()) dictation.stop()
    }

    suspend fun read(message: Message, bot: Bot) {
        val words = message.text?.trim().orEmpty()
        if (words.isEmpty()) return
        try {
            val prepared = session.prepareSpeech(words, bot.voice)
            if (!prepared.ready) {
                note = "This bot has no voice yet. Choose one in Settings → Voice."
                return
            }
            val clips = ArrayList<ByteArray>(prepared.utterances.size)
            for (utterance in prepared.utterances) {
                clips += session.speak(utterance, bot.voice)
            }
            speaker.speak(clips)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            note = error.message ?: "Couldn't read that reply."
        }
    }

    fun replay() {
        val message = lastReply ?: return
        val bot = selected ?: return
        speaker.stop()
        scope.launch { read(message, bot) }
    }

    fun toggleReadAloud() {
        autoRead = !autoRead
        if (autoRead) {
            replay()
        } else {
            speaker.stop()
        }
    }

    fun send() {
        val text = preview.trim()
        val bot = selected ?: return
        if (text.isEmpty() || sending) return
        val chat = state.bot(bot.id)?.let { Chat.BotChat(it) } ?: Chat.BotChat(bot)
        replyBaseline = state.visibleTranscript(chat.threadId)
            .lastOrNull { it.role == Message.Role.BOT && it.kind == Message.Kind.TEXT }
            ?.id
        note = null
        sending = true
        awaitingReply = true
        scope.launch {
            try {
                val receipt = session.send(text, chat)
                if (receipt == null) {
                    awaitingReply = false
                    note = session.actionError ?: "Couldn't send that. Check the computer connection."
                } else {
                    preview = ""
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                awaitingReply = false
                note = error.message ?: "Couldn't send that."
            } finally {
                sending = false
            }
        }
    }

    // A reply is whatever bot text appeared after the send. Waiting for busy
    // to fall means the last line is the final answer, not a half-written one.
    LaunchedEffect(state, awaitingReply, selected?.id, replyBaseline) {
        if (!awaitingReply) return@LaunchedEffect
        val bot = selected ?: return@LaunchedEffect
        val current = state.bot(bot.id) ?: bot
        if (current.busy == true) return@LaunchedEffect
        val messages = state.visibleTranscript(current.threadId)
        val latest = messages.lastOrNull {
            it.role == Message.Role.BOT && it.kind == Message.Kind.TEXT && !it.text.isNullOrBlank()
        } ?: return@LaunchedEffect
        if (latest.id == replyBaseline) return@LaunchedEffect
        awaitingReply = false
        lastReply = latest
        if (autoRead) scope.launch { read(latest, current) }
    }

    val statusLine = when {
        listening -> "Listening… release to see the words"
        starting -> "Writing down what you said…"
        sending -> "Sending to ${selected?.name ?: "your bot"}…"
        awaitingReply -> "${selected?.name ?: "Your bot"} is answering…"
        speaking -> "${selected?.name ?: "Your bot"} is speaking"
        else -> "You'll see the words before they're sent."
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        WalkieHeader(
            computer = connection?.name ?: "Seeds",
            online = status is Session.Status.Live,
            onSettings = onOpenSettings,
            onClose = onClose,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF1F1F1F))
                    .padding(vertical = 6.dp),
            ) {
                if (bots.isEmpty()) {
                    Text(
                        text = "No bots on this computer yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = secondaryTint,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(bots, key = { it.id }) { bot ->
                            WalkieBotRow(
                                bot = bot,
                                selected = bot.id == selected?.id,
                                onClick = {
                                    haptics.play(HapticCue.SELECT)
                                    speaker.stop()
                                    selectedId = bot.id
                                    preview = ""
                                    note = null
                                },
                            )
                        }
                    }
                }
            }

            if (preview.isNotBlank()) {
                WalkiePreview(
                    text = preview,
                    onTextChange = { preview = it },
                    name = selected?.name ?: "bot",
                    sending = sending,
                    onSend = ::send,
                    onDiscard = { preview = "" },
                )
            }

            val hint = note ?: statusLine
            Text(
                text = hint,
                style = MaterialTheme.typography.bodyMedium,
                color = if (note != null) MaterialTheme.colorScheme.error else secondaryTint,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )

            WalkieActions(
                canReplay = lastReply != null && !speaking,
                canStop = speaking || listening || starting,
                autoRead = autoRead,
                onReplay = ::replay,
                onStop = {
                    speaker.stop()
                    dictation.stop()
                    awaitingReply = false
                },
                onReadAloud = ::toggleReadAloud,
                onOpenChat = {
                    selected?.let { bot ->
                        onOpenChat(state.bot(bot.id)?.let(Chat::BotChat) ?: Chat.BotChat(bot))
                    }
                },
            )

            HoldToTalk(
                name = selected?.name ?: "your bot",
                listening = listening,
                starting = starting,
                enabled = selected != null && !sending,
                onStart = ::startTalking,
                onStop = ::stopTalking,
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun WalkieHeader(
    computer: String,
    online: Boolean,
    onSettings: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 22.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Walkie",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.padding(top = 3.dp),
            ) {
                AppStatusDot(
                    color = if (online) MaterialTheme.colorScheme.secondary else secondaryTint,
                    size = 8.dp,
                )
                Text(
                    text = computer,
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondaryTint,
                )
            }
        }
        WalkieRoundButton(
            icon = Icons.Filled.Settings,
            contentDescription = "Walkie settings",
            onClick = onSettings,
        )
        Spacer(Modifier.width(10.dp))
        WalkieRoundButton(
            icon = Icons.Filled.Close,
            contentDescription = "Close Walkie",
            onClick = onClose,
        )
    }
}

@Composable
private fun WalkieRoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun WalkieBotRow(bot: Bot, selected: Boolean, onClick: () -> Unit) {
    val accent = appAccent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Color(0xFF1C2834) else Color.Transparent)
            .then(
                if (selected) {
                    Modifier.border(1.5.dp, accent, RoundedCornerShape(18.dp))
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClickLabel = "Choose ${bot.name}", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BotAvatar(
            bot = bot,
            size = 34.dp,
            state = if (bot.busy == true) MausState.WORKING else MausState.HAPPY,
            animated = false,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = bot.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when {
                    bot.busy == true -> bot.activity ?: "Working…"
                    bot.unread -> "New reply"
                    else -> "Ready"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = secondaryTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (bot.unread && bot.busy != true) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(accent, CircleShape),
            )
        }
    }
}

@Composable
private fun WalkiePreview(
    text: String,
    onTextChange: (String) -> Unit,
    name: String,
    sending: Boolean,
    onSend: () -> Unit,
    onDiscard: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "You'll send",
            style = MaterialTheme.typography.labelMedium,
            color = secondaryTint,
        )
        BasicTextField(
            value = text,
            onValueChange = onTextChange,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Tap Send to talk to $name",
                style = MaterialTheme.typography.bodySmall,
                color = secondaryTint,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Discard",
                style = MaterialTheme.typography.labelLarge,
                color = secondaryTint,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(enabled = !sending, role = Role.Button, onClick = onDiscard)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(enabled = !sending, role = Role.Button, onClick = onSend)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(
                    text = if (sending) "Sending…" else "Send",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun WalkieActions(
    canReplay: Boolean,
    canStop: Boolean,
    autoRead: Boolean,
    onReplay: () -> Unit,
    onStop: () -> Unit,
    onReadAloud: () -> Unit,
    onOpenChat: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WalkieAction(
            label = "Replay",
            enabled = canReplay,
            onClick = onReplay,
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = null,
                tint = if (canReplay) MaterialTheme.colorScheme.onSurface else secondaryTint.copy(alpha = 0.4f),
                modifier = Modifier.size(23.dp),
            )
        }
        WalkieAction(
            label = "Stop",
            enabled = canStop,
            onClick = onStop,
            modifier = Modifier.weight(1f),
        ) {
            val stopTint = if (canStop) {
                MaterialTheme.colorScheme.onSurface
            } else {
                secondaryTint.copy(alpha = 0.4f)
            }
            Canvas(modifier = Modifier.size(18.dp)) {
                drawRoundRect(
                    color = stopTint,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
                )
            }
        }
        WalkieAction(
            label = "Read aloud",
            enabled = true,
            onClick = onReadAloud,
            active = autoRead,
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                painter = painterResource(if (autoRead) R.drawable.ic_volume_up else R.drawable.ic_volume_off),
                contentDescription = null,
                tint = if (autoRead) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(23.dp),
            )
        }
        WalkieAction(
            label = "Open chat",
            enabled = true,
            onClick = onOpenChat,
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_chat_bubbles),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(23.dp),
            )
        }
    }
}

@Composable
private fun WalkieAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(CircleShape)
                .background(
                    if (active) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (active) MaterialTheme.colorScheme.primary else secondaryTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HoldToTalk(
    name: String,
    listening: Boolean,
    starting: Boolean,
    enabled: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val active = listening || starting
    val label = when {
        listening -> "Listening… release when done"
        starting -> "Writing down the words…"
        else -> "Hold to talk to $name"
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .clip(CircleShape)
            .background(
                if (enabled) {
                    if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
                    else MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
            )
            .pointerInput(enabled, name) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        onStart()
                        tryAwaitRelease()
                        onStop()
                    },
                )
            }
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick(label = "Start or stop talking") {
                    if (active) onStop() else onStart()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (active) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    val stroke = 2.dp.toPx()
                    val middle = size.height / 2f
                    val columns = listOf(0.2f to 0.35f, 0.5f to 0.85f, 0.8f to 0.5f)
                    columns.forEach { (x, h) ->
                        drawLine(
                            color = Color.White,
                            start = androidx.compose.ui.geometry.Offset(size.width * x, middle - size.height * h / 2f),
                            end = androidx.compose.ui.geometry.Offset(size.width * x, middle + size.height * h / 2f),
                            strokeWidth = stroke,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        )
                    }
                }
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_mic),
                    contentDescription = null,
                    tint = if (enabled) MaterialTheme.colorScheme.onPrimary else secondaryTint,
                    modifier = Modifier.size(23.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) MaterialTheme.colorScheme.onPrimary else secondaryTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Long enough that only a silence endpointer would fire; the finger is the end. */
private const val HOLD_ENDPOINT = 120_000L
