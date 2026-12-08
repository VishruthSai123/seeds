package com.openmausbot.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatSummary
import com.openmausbot.companion.core.Room
import com.openmausbot.companion.core.SearchHit
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.core.chat
import com.openmausbot.companion.core.chatSummaries
import com.openmausbot.companion.core.forTask
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The roster ΓÇö the port of `ios/App/ChatListView.swift`.
 *
 * Messages-shaped: a header with you on the left and settings on the right, your
 * groups across the top, every bot below with the unread dot in the bot's own
 * colour at the left edge, and a bar floating at the bottom. The bar's pill is
 * Updates ΓÇö only the bots that need you, are working, or have something you have
 * not read ΓÇö beside round search and new-bot buttons. Everything scrolls under
 * the bar, which is why the list leaves [BAR_CLEARANCE] below its last row.
 *
 * Ordering is not decided here. `chatSummaries` (`:core`) folds pinned ΓåÆ unread ΓåÆ
 * last activity and hides hidden bots; [RosterLayout] decides which of those are
 * rows and which are tiles; the screen renders what it is handed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RosterScreen(navigator: CompanionNavigator) {
    val environment = LocalCompanion.current
    val session = environment.session
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val state by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    // The same preference the transcript folds by, from the same store: a reader
    // who turned activity off must not still read tool names here.
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()

    var bar by rememberSaveable(stateSaver = RosterBarSaver) { mutableStateOf(RosterBar()) }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var showingUpdates by remember { mutableStateOf(false) }
    var showingNewGroup by remember { mutableStateOf(false) }
    var showingNewSection by remember { mutableStateOf(false) }
    // One createBot at a time: a second tap while the first is in flight
    // would race two bots into existence.
    var creatingBot by remember { mutableStateOf(false) }
    var managingThreads by remember { mutableStateOf<Chat?>(null) }

    val query = bar.query

    // Local filtering is always on; the computer is only asked past two
    // characters and after a quiet moment (┬º10).
    LaunchedEffect(query) {
        when (val decision = SearchPolicy.decide(query)) {
            SearchPolicy.Decision.Clear -> {
                hits = emptyList()
                searching = false
            }
            is SearchPolicy.Decision.Remote -> {
                searching = true
                delay(SearchPolicy.DEBOUNCE_MILLIS)
                hits = session.search(decision.query)
                searching = false
            }
        }
    }

    // Folding the fleet walks every thread's transcript, so it is keyed on the
    // state and the activity level alone: typing filters the fold instead of
    // repeating it.
    val summaries = remember(state, activityDetail) { state.chatSummaries(activityDetail) }
    // Only a search has rows to filter; the unsearched roster is assembled
    // section by section below.
    val rows = remember(summaries, query, state.queuedThreadIds) {
        rosterThreadRows(summaries, query, state.queuedThreadIds)
    }
    val approvals = remember(state) { state.pendingApprovals }
    val waiting = remember(state, approvals) { RosterLayout.waitingChats(state, approvals) }
    // One pass over the fleet rather than one per row: resolving a face walks the
    // chat's visible transcript.
    val faces = remember(state, summaries) {
        summaries.associate { it.id to MausState.forChat(it.chat, state) }
    }
    val summariesById = remember(summaries) { summaries.associateBy { it.id } }
    // Hoisted out of the list: read inside a lazy item, `state` would make that
    // item's recompose scope the whole fleet.
    val rooms = state.rooms
    val tiles = remember(state) {
        rooms.associate { it.id to RosterLayout.memberBots(state, it) }
    }
    // Read by the bar over the list and by nothing inside it, so the rows never
    // recompose for it. `approvals` is handed over rather than walked again.
    val updates = remember(state, approvals) { state.updates(approvals) }
    // The cross-bot Needs attention section rides above every roster section.
    val attention = remember(state) { state.crossBotAttention() }

    val botCard: @Composable (ChatSummary) -> Unit = { summary ->
        BotCard(
            summary = summary,
            face = if (summary.chat.busy) MausState.WORKING else MausState.HAPPY,
            waiting = summary.id in waiting,
            onClick = {
                navigator.open(environment.chatPreferences.restoringThread(summary.chat, connection?.id))
            },
            onLongPress = {
                haptics.play(HapticCue.SELECT)
                managingThreads = summary.chat
            },
        )
    }
    val roomCard: @Composable (Room, String) -> Unit = { room, preview ->
        RoomCard(
            room = room,
            members = tiles[room.id].orEmpty(),
            preview = preview,
            onClick = { navigator.open(Chat.RoomChat(room)) },
        )
    }
    val canStartGroup = state.bots.isNotEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            RosterHeader(
                name = connection?.name,
                status = status,
                onSettings = { navigator.push(Destination.Settings) },
                onRoutines = { navigator.push(Destination.Routines) },
                onInbox = { showingUpdates = true },
            )
            StatusBanner()

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        // Session.refresh waits until the stream leaves connecting
                        // (or 10s), so the spinner means what it appears to mean.
                        session.refresh()
                        refreshing = false
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                // Unsearched, the empty state is about bots: channels are tiles
                // in the strip, not rows.
                val nothingToList =
                    if (query.isEmpty()) !RosterLayout.listsAnyBot(summaries) else rows.isEmpty()
                if (nothingToList && hits.isEmpty()) {
                    if (status == Session.Status.Connecting) {
                        EmptyState(
                            title = "Connecting...",
                            description = "Bots appear as soon as this phone reaches " +
                                (connection?.name ?: "your computer") + ".",
                        )
                    } else {
                        EmptyState(
                            title = if (query.isEmpty()) "No bots yet" else "Nothing matches",
                            description = if (query.isEmpty()) {
                                "Bots you create on your computer show up here."
                            } else {
                                "No thread matches \"$query\"."
                            },
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = BAR_CLEARANCE),
                ) {
                    item(key = "chats-search") {
                        AppSearchField(
                            value = bar.query,
                            onValueChange = { bar = bar.openSearch().typed(it) },
                            placeholder = "Search chats",
                            onClear = { bar = bar.cancelSearch() },
                            modifier = Modifier
                                .padding(horizontal = AppGutter)
                                .padding(top = 2.dp, bottom = 16.dp),
                        )
                    }
                    if (RosterLayout.showsGroups(query)) {
                        if (attention.isNotEmpty()) {
                            item(key = "attention-label") {
                                SectionLabel("Needs attention", Modifier.padding(top = 2.dp, bottom = 4.dp))
                            }
                            items(attention, key = { "attention-${it.id}" }) { entry ->
                                AttentionRow(entry = entry, onOpen = {
                                    state.bots.firstOrNull { it.id == entry.botId }
                                        ?.let { bot -> Chat.BotChat(bot.forTask(entry.task.threadId) ?: bot) }
                                        ?.let(navigator::open)
                                })
                            }
                        }
                        val pinned = state.pinnedBots.mapNotNull { summariesById[it.id] }
                        if (pinned.isNotEmpty()) {
                            item(key = "pinned-label") {
                                SectionLabel("Pinned", Modifier.padding(top = 2.dp, bottom = 8.dp))
                            }
                            botCardGrid("pinned", pinned, botCard)
                        }
                        val unsectioned = (listOfNotNull(state.unsectionedChief) + state.unsectionedBots)
                            .distinctBy { it.id }
                            .mapNotNull { summariesById[it.id] }
                        if (unsectioned.isNotEmpty()) {
                            botCardGrid("bots", unsectioned, botCard)
                        }
                        val roomCards = (state.unsectionedChannels + state.botChats).map { room ->
                            RoomCardData(room, summariesById[room.id]?.preview.orEmpty())
                        }
                        if (roomCards.isNotEmpty() || canStartGroup) {
                            item(key = "groups-label") {
                                SectionLabel("Group chats", Modifier.padding(top = 10.dp, bottom = 8.dp))
                            }
                            roomCardGrid(
                                prefix = "groups",
                                rooms = roomCards,
                                roomCard = { room -> roomCard(room.room, room.preview) },
                            )
                            if (canStartGroup) {
                                item(key = "new-group-card") {
                                    NewGroupCard(onClick = {
                                        haptics.play(TactileAction.START_NEW_GROUP)
                                        showingNewGroup = true
                                    })
                                }
                            }
                        }
                        // Chiefs, then the section's channels, then its bots ΓÇö
                        // the order of `rosterSections` in `ChatListView.swift`.
                        state.sidebarSections.forEach { section ->
                            item(key = "section-${section.id}") {
                                SectionLabel(section.name, Modifier.padding(top = 18.dp, bottom = 8.dp))
                            }
                            val sectionBots = (section.chiefs + section.bots).mapNotNull { summariesById[it.id] }
                            if (sectionBots.isNotEmpty()) {
                                botCardGrid("section-${section.id}", sectionBots, botCard)
                            }
                            if (section.channels.isNotEmpty()) {
                                item(key = "section-${section.id}-channels-label") {
                                    SectionLabel("Group chats", Modifier.padding(top = 6.dp, bottom = 8.dp))
                                }
                                roomCardGrid(
                                    prefix = "section-${section.id}-rooms",
                                    rooms = section.channels.map { room ->
                                        RoomCardData(room, summariesById[room.id]?.preview.orEmpty())
                                    },
                                    roomCard = { room -> roomCard(room.room, room.preview) },
                                )
                            }
                        }
                    }

                    if (query.isNotEmpty() && hits.isNotEmpty()) {
                        item(key = "search-header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SectionLabel("Messages")
                                Spacer(Modifier.weight(1f))
                                if (searching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .padding(end = 20.dp)
                                            .size(14.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                            }
                        }
                        items(hits, key = { it.id }) { hit ->
                            SearchHitRow(
                                hit = hit,
                                onClick = {
                                    scope.launch {
                                        // Session.open switches task, sets the
                                        // active branch, loads the `around` page
                                        // and focuses the message ΓÇö the chat
                                        // screen honours the focus when it opens.
                                        session.open(hit)?.let {
                                            haptics.play(TactileAction.OPEN_SEARCH_RESULT)
                                            navigator.open(it)
                                        }
                                    }
                                },
                            )
                        }
                        item(key = "chats-label") {
                            SectionLabel("Threads", Modifier.padding(top = 14.dp, bottom = 4.dp))
                        }
                    }

                    if (query.isNotEmpty()) {
                        itemsIndexed(rows, key = { _, summary -> summary.chat.threadId }) { _, summary ->
                            ChatRow(
                                summary = summary,
                                face = faces[summary.id] ?: MausState.IDLE,
                                waiting = summary.id in waiting,
                                last = true,
                                onClick = {
                                    navigator.open(
                                        environment.chatPreferences.restoringThread(summary.chat, connection?.id),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        RosterBottomBar(
            updates = updates,
            onOpenUpdates = {
                haptics.play(TactileAction.OPEN_UPDATES)
                showingUpdates = true
            },
            onOpenWalkie = {
                haptics.play(HapticCue.SELECT)
                navigator.push(Destination.Walkie)
            },
            onCreateBot = {
                if (!creatingBot) {
                    creatingBot = true
                    scope.launch {
                        try {
                            session.createBot()?.let {
                                haptics.play(TactileAction.CREATE_BOT_SUCCESS)
                                navigator.open(Chat.BotChat(it))
                            }
                        } finally {
                            creatingBot = false
                        }
                    }
                }
            },
            canCreateBot = !creatingBot,
            onCreateSection = {
                haptics.play(TactileAction.START_NEW_SECTION)
                showingNewSection = true
            },
            // The same rule the sheet picks from: two copies of "which bots can
            // be sectioned" could disagree about a hidden one.
            canCreateSection = remember(state) { SectionRules.selectable(state).isNotEmpty() },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    if (showingUpdates) {
        UpdatesSheet(
            onOpen = { chat ->
                showingUpdates = false
                navigator.open(chat)
            },
            onDismiss = { showingUpdates = false },
        )
    }

    if (showingNewGroup) {
        NewGroupSheet(
            onCreated = { room ->
                showingNewGroup = false
                navigator.open(Chat.RoomChat(room))
            },
            onDismiss = { showingNewGroup = false },
        )
    }

    if (showingNewSection) {
        NewSectionSheet(onDismiss = { showingNewSection = false })
    }

    managingThreads?.let { chat ->
        TaskSheet(
            chat = chat,
            onDismiss = { managingThreads = null },
            onSelectTask = { target ->
                managingThreads = null
                session.state.value.chat(target)?.let(navigator::open)
            },
        )
    }
}

/** Room for the floating bar, so the last row can scroll clear of it. */
private val BAR_CLEARANCE = 96.dp

/** Two flags and a string: enough to survive a rotation with the search still up. */
private val RosterBarSaver = listSaver<RosterBar, Any>(
    save = { listOf(it.searchOpen, it.query) },
    restore = { RosterBar(searchOpen = it[0] as Boolean, query = it[1] as String) },
)

/**
 * You (the computer you are paired with) on the left, settings on the right, and
 * where you are in between. Search and both creations are not here any more ΓÇö
 * they live in the bar at the bottom and at the end of the groups strip.
 */
@Composable
private fun RosterHeader(
    name: String?,
    status: Session.Status,
    onSettings: () -> Unit,
    onRoutines: () -> Unit,
    onInbox: () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = AppGutter, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.AccountCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = "Seeds",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            AppIconButton(
                icon = Icons.Outlined.Email,
                contentDescription = "Inbox",
                onClick = onInbox,
                tint = MaterialTheme.colorScheme.primary,
            )
            AppIconButton(
                icon = Icons.Outlined.DateRange,
                contentDescription = "Threads and routines",
                onClick = onRoutines,
                tint = MaterialTheme.colorScheme.primary,
            )
            AppIconButton(
                icon = Icons.Outlined.Settings,
                contentDescription = "Settings",
                onClick = onSettings,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = AppGutter, end = AppGutter, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_display),
                contentDescription = null,
                tint = secondaryTint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = name ?: "No computer connected",
                style = MaterialTheme.typography.bodyMedium,
                color = secondaryTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 7.dp),
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = secondaryTint,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.weight(1f))
            AppStatusDot(
                color = if (status is Session.Status.Live) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    secondaryTint
                },
                size = 8.dp,
            )
            Text(
                text = when (status) {
                    Session.Status.Live -> "Connected"
                    Session.Status.Connecting -> "Connecting"
                    Session.Status.Unauthorized -> "Unpaired"
                    Session.Status.Unpaired -> "Offline"
                    is Session.Status.Offline -> "Offline"
                },
                style = MaterialTheme.typography.bodySmall,
                color = secondaryTint,
                modifier = Modifier.padding(start = 7.dp),
            )
        }
    }
}

/** A heading over a stretch of the list. */
@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = RosterLayout.sectionLabel(text),
        style = MaterialTheme.typography.labelLarge,
        color = secondaryTint,
        modifier = modifier.padding(horizontal = 22.dp),
    )
}

/**
 * A bot as the 2.0 card: a soft wash of its own colour, the mascot, its name,
 * and the one line that says whether it needs you. Two fit a row; the grid
 * helpers below keep a lone card half-width so it lines up with the rest.
 */
@Composable
private fun BotCard(
    summary: ChatSummary,
    face: MausState,
    waiting: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val chat = summary.chat
    val accent = remember(chat.color) { Color(MausPalette.argb(chat.color)) }
    val shape = RoundedCornerShape(24.dp)
    val status = when {
        waiting -> "Waiting on you"
        chat.busy -> "Working…"
        chat.unread && summary.preview.isNotBlank() -> summary.preview
        else -> "Ready"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(shape)
            .background(Color(0xFF1B1B1B))
            .drawWithCache {
                val glow = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.44f),
                        accent.copy(alpha = 0.13f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width / 2f, size.height * 0.26f),
                    radius = size.height * 0.48f,
                )
                onDrawBehind { drawRect(glow) }
            }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = "Open ${chat.name}",
                onLongClickLabel = "See ${chat.name} threads",
                onClick = onClick,
                onLongClick = onLongPress,
            )
            .padding(horizontal = 14.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            ChatAvatar(
                chat = chat,
                size = 62.dp,
                state = face,
                animated = false,
                contentDescription = chat.name,
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 4.dp, bottom = 1.dp)
                    .size(24.dp)
                    .background(Color.Black.copy(alpha = 0.72f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_display),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.86f),
                    modifier = Modifier.size(14.dp),
                )
            }
            if (chat.unread && !chat.busy) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 2.dp)
                        .size(10.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
        }
        Text(
            text = chat.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = status,
            style = MaterialTheme.typography.bodySmall,
            color = if (waiting) accent else secondaryTint,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
    }
}

/** A room as a card: the first two faces and the last thing said. */
@Composable
private fun RoomCard(
    room: Room,
    members: List<Bot>,
    preview: String,
    onClick: () -> Unit,
) {
    val accent = remember(members.firstOrNull()?.color) {
        Color(MausPalette.argb(members.firstOrNull()?.color ?: "blue"))
    }
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(shape)
            .background(Color(0xFF1B1B1B))
            .drawWithCache {
                val glow = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.40f),
                        accent.copy(alpha = 0.12f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width / 2f, size.height * 0.27f),
                    radius = size.height * 0.50f,
                )
                onDrawBehind { drawRect(glow) }
            }
            .clickable(role = Role.Button, onClickLabel = "Open ${room.name}", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy((-26).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                members.getOrNull(0)?.let { bot ->
                    BotAvatar(bot = bot, size = 54.dp, state = MausState.HAPPY, animated = false)
                }
                members.getOrNull(1)?.let { bot ->
                    BotAvatar(bot = bot, size = 46.dp, state = MausState.HAPPY, animated = false)
                }
                if (members.isEmpty()) {
                    MausAvatar(color = "blue", size = 54.dp, state = MausState.HAPPY, animated = false)
                }
            }
        }
        Text(
            text = room.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = preview.ifBlank { "Group chat" },
            style = MaterialTheme.typography.bodySmall,
            color = secondaryTint,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
    }
}

@Composable
private fun NewGroupCard(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppGutter)
            .height(56.dp)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = "New group",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

private data class RoomCardData(val room: Room, val preview: String)

private fun LazyListScope.botCardGrid(
    prefix: String,
    summaries: List<ChatSummary>,
    card: @Composable (ChatSummary) -> Unit,
) {
    items(summaries.chunked(2), key = { pair -> "$prefix-${pair.first().id}" }) { pair ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppGutter)
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            pair.forEach { summary ->
                Box(modifier = Modifier.weight(1f)) { card(summary) }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

private fun LazyListScope.roomCardGrid(
    prefix: String,
    rooms: List<RoomCardData>,
    roomCard: @Composable (RoomCardData) -> Unit,
) {
    items(rooms.chunked(2), key = { pair -> "$prefix-${pair.first().room.id}" }) { pair ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppGutter)
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            pair.forEach { room ->
                Box(modifier = Modifier.weight(1f)) { roomCard(room) }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/**
 * Every group, across the top, with the tile that makes one at the end ΓÇö the
 * place iOS puts it, and the reason the header no longer carries a second plus.
 */
@Composable
private fun GroupsStrip(
    title: String,
    rooms: List<Room>,
    members: Map<String, List<Bot>>,
    onOpen: (Room) -> Unit,
    onCreate: (() -> Unit)?,
) {
    Column(
        modifier = Modifier.padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel(title)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            items(rooms, key = { it.id }) { room ->
                GroupTile(
                    room = room,
                    members = members[room.id].orEmpty(),
                    onClick = { onOpen(room) },
                )
            }
            if (onCreate != null) {
                item(key = "new-group") { NewGroupTile(onClick = onCreate) }
            }
        }
    }
}

/**
 * A room as a round tile: the first two members' mascots stacked, its name
 * beneath.
 */
@Composable
private fun GroupTile(room: Room, members: List<Bot>, onClick: () -> Unit) {
    GroupTileFrame(
        label = room.name,
        labelColor = MaterialTheme.colorScheme.onSurface,
        onClick = onClick,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .background(secondaryTint.copy(alpha = 0.14f), CircleShape),
        )
        members.getOrNull(0)?.let {
            BotAvatar(
                bot = it,
                size = 34.dp,
                state = MausState.HAPPY,
                animated = false,
                modifier = Modifier.offset(x = (-9).dp, y = (-6).dp),
            )
        }
        members.getOrNull(1)?.let {
            Box(
                modifier = Modifier
                    .offset(x = 11.dp, y = 9.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .padding(2.dp),
            ) {
                BotAvatar(bot = it, size = 30.dp, state = MausState.HAPPY, animated = false)
            }
        }
        if (room.unread) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(14.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .padding(2.dp)
                    .background(BubbleColor.mine, CircleShape),
            )
        }
    }
}

/** The empty tile at the end of the strip: this is where a group is made. */
@Composable
private fun NewGroupTile(onClick: () -> Unit) {
    val outline = secondaryTint.copy(alpha = 0.6f)
    GroupTileFrame(label = "New group", labelColor = secondaryTint, onClick = onClick) {
        Spacer(
            modifier = Modifier
                .size(64.dp)
                .drawWithCache {
                    val width = 1.5.dp.toPx()
                    val dash = 4.dp.toPx()
                    val style = Stroke(
                        width = width,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash), 0f),
                    )
                    val radius = size.minDimension / 2f - width / 2f
                    onDrawBehind { drawCircle(color = outline, radius = radius, style = style) }
                },
        )
        Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = null,
            tint = secondaryTint,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun GroupTileFrame(
    label: String,
    labelColor: Color,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center, content = content)
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChatRow(
    summary: ChatSummary,
    face: MausState,
    waiting: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val chat = summary.chat
    val now = remember(summary.lastActivity) { System.currentTimeMillis() }
    val accent = remember(chat.color) { Color(MausPalette.argb(chat.color)) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // The unread dot, in the bot's own colour, at the very edge.
        Box(
            modifier = Modifier
                .width(22.dp)
                .align(Alignment.CenterVertically),
            contentAlignment = Alignment.Center,
        ) {
            if (chat.unread && !chat.busy) {
                Box(Modifier.size(10.dp).background(accent, CircleShape))
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ChatAvatar(
                chat = chat,
                size = 52.dp,
                state = face,
                modifier = Modifier.padding(top = 12.dp),
            )

            Box(modifier = Modifier.weight(1f)) {
                Column(
                    modifier = Modifier.padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = chat.name,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            // The bot's job, the way the desktop shows it.
                            if (chat.subtitle.isNotEmpty()) {
                                Text(
                                    text = chat.subtitle,
                                    fontSize = 13.sp,
                                    color = secondaryTint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .background(
                                            secondaryTint.copy(alpha = 0.15f),
                                            CircleShape,
                                        )
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                        Text(
                            text = RelativeStamp.list(
                                summary.lastActivity,
                                now,
                                locale = Locale.getDefault(),
                            ),
                            fontSize = 15.sp,
                            color = secondaryTint,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = secondaryTint.copy(alpha = 0.5f),
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        // One line for every bot, so the rows keep one rhythm.
                        Text(
                            text = summary.preview.ifEmpty { " " },
                            fontSize = 15.sp,
                            color = secondaryTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (chat.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(top = 3.dp)
                                    .size(12.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }

                    if (waiting) {
                        Row(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .background(accent, CircleShape)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Notifications,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "Waiting on you",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }
                    }
                }

                if (!last) HorizontalDivider(modifier = Modifier.align(Alignment.BottomStart))
            }
        }
    }
}

/**
 * The bar over the bottom of the list: Updates beside search and new bot, or ΓÇö
 * once search is open ΓÇö the field beside Cancel.
 *
 * Cancel is what closes it, and it takes the query with it: that is what puts the
 * groups strip back and returns the list to bots only.
 */
@Composable
private fun RosterBottomBar(
    updates: List<ChatUpdate>,
    onOpenUpdates: () -> Unit,
    onOpenWalkie: () -> Unit,
    onCreateBot: () -> Unit,
    canCreateBot: Boolean,
    onCreateSection: () -> Unit,
    canCreateSection: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.38f to MaterialTheme.colorScheme.background.copy(alpha = 0.9f),
                    1f to MaterialTheme.colorScheme.background,
                ),
            )
            .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UpdatesBar(
            updates = updates,
            onOpen = onOpenUpdates,
            modifier = Modifier.weight(1f),
        )
        WalkieBarButton(onClick = onOpenWalkie)
        NewBotBarButton(
            enabled = canCreateBot,
            onCreate = onCreateBot,
            onCreateSection = onCreateSection,
            canCreateSection = canCreateSection,
        )
    }
}

@Composable
private fun NewBotBarButton(
    enabled: Boolean,
    onCreate: () -> Unit,
    onCreateSection: () -> Unit,
    canCreateSection: Boolean,
) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
            .combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = "New bot",
                onLongClickLabel = "New section",
                onClick = onCreate,
                onLongClick = { if (canCreateSection) onCreateSection() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = "New bot. Hold for a new section.",
            tint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(27.dp),
        )
    }
}

/** The waveform that opens Walkie: the 2.0 mark for "talk to your bots". */
@Composable
private fun WalkieBarButton(onClick: () -> Unit) {
    TouchTarget(
        onClick = onClick,
        size = 56.dp,
        contentDescription = "Walkie — hold to talk to a bot",
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(26.dp)) {
                val stroke = 2.2.dp.toPx()
                val middle = size.height / 2f
                val columns = listOf(
                    0.16f to 0.34f,
                    0.38f to 0.66f,
                    0.62f to 0.46f,
                    0.84f to 0.24f,
                )
                columns.forEach { (x, height) ->
                    val half = size.height * height / 2f
                    drawLine(
                        color = Color.White,
                        start = Offset(size.width * x, middle - half),
                        end = Offset(size.width * x, middle + half),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

private val BAR_HEIGHT = 52.dp

@Composable
private fun SearchHitRow(hit: SearchHit, onClick: () -> Unit) {
    val now = remember(hit.id) { System.currentTimeMillis() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // Who said it. Two hits with the same words are otherwise identical.
        Icon(
            // A person for what you said, the Maus mark for what a bot said ΓÇö
            // iOS makes the same split with person.fill and a speech bubble.
            painter = if (SearchHitRole.isFromUser(hit.role)) {
                rememberVectorPainter(Icons.Filled.Person)
            } else {
                painterResource(R.drawable.ic_maus_mark)
            },
            contentDescription = SearchHitRole.contentDescription(hit.role, hit.name),
            tint = secondaryTint,
            modifier = Modifier
                .size(26.dp)
                .background(secondaryTint.copy(alpha = 0.13f), CircleShape)
                .padding(5.dp),
        )

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(hit.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                hit.task?.takeIf { it.isNotEmpty() }?.let {
                    Text(it, fontSize = 12.sp, color = secondaryTint)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = RelativeStamp.list(hit.at, now, locale = Locale.getDefault()),
                    fontSize = 12.sp,
                    color = secondaryTint,
                )
            }
            Text(
                text = hit.snippet,
                fontSize = 14.sp,
                color = secondaryTint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Connection state, shown only when it is not "fine". */
@Composable
fun StatusBanner() {
    val session = LocalCompanion.current.session
    val status by session.status.collectAsState()
    val banner: Pair<String, Color>? = when (val current = status) {
        Session.Status.Live, Session.Status.Unpaired, Session.Status.Connecting -> null
        is Session.Status.Offline -> current.message to Color(MausPalette.argb("orange"))
        Session.Status.Unauthorized ->
            "This phone was unpaired on the computer." to MaterialTheme.colorScheme.error
    }
    val (text, tint) = banner ?: return
    Text(
        text = text,
        fontSize = 13.sp,
        color = tint,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(secondaryTint.copy(alpha = 0.12f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
