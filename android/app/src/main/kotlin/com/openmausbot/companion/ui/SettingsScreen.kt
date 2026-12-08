package com.openmausbot.companion.ui

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.ActivityDetail
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.Session
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What little the phone gets to configure — the port of
 * `ios/App/SettingsView.swift`, arranged as the 2.0 settings page: quiet blue
 * section labels, one grouped card per section, linked actions in the accent,
 * and switches on the rows they change.
 *
 * Almost nothing, on purpose: Phone settings, API keys and pairing all live
 * on the computer, because losing the phone must not mean losing the ability to
 * lock it out (§13). This is a status page with an unpair button.
 *
 * It is also the screen the unpaired home reaches, which is why both actions are
 * optional. `SettingsView(onConnect:)` in `ios/App/SettingsView.swift` does the
 * same thing: someone who answered "Not now" can still get to notifications
 * without first entering the connection flow they just declined, and the parts
 * that need a pairing — routines, unpairing, the address — are simply not there
 * to be pressed.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenRoutines: (() -> Unit)? = null,
    onOpenConnectedApps: (() -> Unit)? = null,
    onOpenVoice: (() -> Unit)? = null,
    /** Offered instead of the computer's details when there is no pairing. */
    onConnect: (() -> Unit)? = null,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val connection by session.connection.collectAsState()
    val connections by session.connections.collectAsState()
    val status by session.status.collectAsState()
    val notifications by environment.notifications.access.collectAsState()
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val alwaysOnEnabled by environment.alwaysOnEnabled.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val haptics = rememberHaptics()

    var editingAddress by remember { mutableStateOf(false) }
    var addressText by remember { mutableStateOf("") }
    var addressError by remember { mutableStateOf<String?>(null) }
    var showingFullAddress by remember { mutableStateOf(false) }
    var addressCopied by remember { mutableStateOf(false) }
    var reconnecting by remember { mutableStateOf(false) }
    var confirmingUnpair by remember { mutableStateOf(false) }
    var pendingComputerRemoval by remember { mutableStateOf<Connection?>(null) }
    var choosingActivity by remember { mutableStateOf(false) }
    var editingQuickReplies by remember { mutableStateOf(false) }

    val version = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.5.0"
    }

    Column(modifier = Modifier.fillMaxSize()) {
        AppTopBar(title = "Settings", onBack = onBack)

        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = AppGutter, end = AppGutter, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            SettingsSection("Appearance") {
                SettingsValueRow("Theme", "Follow system")
                AppSettingsDivider()
                SettingsValueRow("Language", "Follow system")
            }
            Footnote("Seeds follows the phone's dark or light appearance.")

            SettingsSection("Notifications") {
                SettingsLink(
                    text = NotificationPermissionController.buttonText(notifications),
                    imageVector = Icons.Filled.Notifications,
                    onClick = environment.notifications::act,
                    enabled = NotificationPermissionController.buttonEnabled(notifications),
                )
                AppSettingsDivider()
                AppSettingsToggle(
                    title = "Stay connected",
                    subtitle = "Get alerts even when Seeds is closed. Uses a little more battery.",
                    checked = alwaysOnEnabled,
                    onCheckedChange = { environment.onToggleAlwaysOn() },
                )
            }
            Footnote("Allow notifications to get alerts from your bots.")

            SettingsSection("Chats") {
                AppSettingsToggle(
                    title = "Tool activity",
                    subtitle = if (activityDetail == ActivityDetail.HIDDEN) {
                        "Chats show messages only, not the tools a bot uses."
                    } else {
                        "Show the steps a bot takes while it works."
                    },
                    checked = activityDetail != ActivityDetail.HIDDEN,
                    onCheckedChange = { on ->
                        environment.chatPreferences.setActivityDetail(
                            if (on) ActivityDetail.FULL else ActivityDetail.HIDDEN,
                        )
                    },
                )
                AppSettingsDivider()
                SettingsValueRow(
                    label = "Activity detail",
                    value = activityDetail.label,
                    onClick = { choosingActivity = true },
                )
                AppSettingsDivider()
                SettingsLink(
                    text = "Quick replies",
                    icon = R.drawable.ic_chat_bubbles,
                    onClick = { editingQuickReplies = true },
                )
            }
            Footnote(activityDetail.caption)

            SettingsSection("Chat list") {
                SettingsValueRow("Layout", "Cards")
                AppSettingsDivider()
                SettingsValueRow("Density", "Standard")
            }
            Footnote("Each bot's face, name and latest line. Hold a bot to see its threads.")

            if (onOpenRoutines != null || onOpenConnectedApps != null || onOpenVoice != null) {
                SettingsSection("AI") {
                    onOpenVoice?.let { openVoice ->
                        SettingsLink("Voice", icon = R.drawable.ic_volume_up, onClick = openVoice)
                    }
                    if (onOpenConnectedApps != null && onOpenVoice != null) AppSettingsDivider()
                    onOpenConnectedApps?.let { openConnectedApps ->
                        SettingsLink("Connected apps", icon = R.drawable.ic_hub, onClick = openConnectedApps)
                    }
                    if (onOpenRoutines != null && (onOpenConnectedApps != null || onOpenVoice != null)) {
                        AppSettingsDivider()
                    }
                    onOpenRoutines?.let { openRoutines ->
                        SettingsLink("Threads & routines", icon = R.drawable.ic_schedule, onClick = openRoutines)
                    }
                }
                Footnote(SettingsPolicy.WORKSPACE_FOOTER)
            }

            if (connection != null) {
                SettingsSection("Computers") {
                    ConnectedComputerRow(connection!!, status)
                    AppSettingsDivider()
                    SettingsLink(
                        text = "Connect another computer",
                        imageVector = Icons.Filled.Add,
                        onClick = {
                            haptics.play(TactileAction.CONNECT_ANOTHER_COMPUTER)
                            session.beginPairing()
                        },
                    )
                    AppSettingsDivider()
                    AddressRow(
                        address = SettingsPolicy.addressText(connection!!),
                        expanded = showingFullAddress,
                        copied = addressCopied,
                        onToggle = { showingFullAddress = !showingFullAddress },
                        onCopy = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipEntry(
                                        ClipData.newPlainText(
                                            ADDRESS_CLIP_LABEL,
                                            SettingsPolicy.addressText(connection!!),
                                        ),
                                    ),
                                )
                                addressCopied = true
                                delay(COPIED_LABEL_MILLIS)
                                addressCopied = false
                            }
                        },
                    )
                    AppSettingsDivider()
                    SettingsLink(
                        text = "Edit address",
                        imageVector = Icons.Filled.Edit,
                        onClick = {
                            addressText = SettingsPolicy.addressText(connection!!)
                            addressError = null
                            editingAddress = true
                        },
                    )
                }
            } else {
                SettingsSection("Computers") {
                    SettingsLink(
                        text = "Connect a computer",
                        imageVector = Icons.Filled.Add,
                        onClick = { onConnect?.invoke() ?: session.beginPairing() },
                    )
                }
            }
            Footnote("Each computer is paired separately. One is active at a time.")

            val otherComputers = connections.filter { it.id != connection?.id }
            if (otherComputers.isNotEmpty()) {
                SettingsSection("Other computers") {
                    otherComputers.forEachIndexed { index, computer ->
                        AppSettingsRow(
                            title = computer.name,
                            subtitle = "Use this computer",
                            onClick = {
                                haptics.play(TactileAction.SWITCH_COMPUTER)
                                session.switchComputer(computer.id)
                            },
                        )
                        AppSettingsDivider()
                        SettingsButton("Remove ${computer.name}", destructive = true) {
                            pendingComputerRemoval = computer
                        }
                        if (index != otherComputers.lastIndex) AppSettingsDivider()
                    }
                }
            }

            if (connection != null) {
                SettingsSection("Troubleshooting") {
                    Footnote(troubleshootingText(status))
                    AppSettingsDivider()
                    SettingsLink(
                        text = if (reconnecting) "Reconnecting…" else "Try reconnecting",
                        onClick = {
                            if (reconnecting) return@SettingsLink
                            scope.launch {
                                reconnecting = true
                                session.refresh()
                                reconnecting = false
                            }
                        },
                        enabled = !reconnecting,
                    )
                }
            }

            SettingsSection("About") {
                SettingsValueRow("Version", version)
                AppSettingsDivider()
                SettingsValueRow("Computer", connection?.name ?: "Not connected")
            }
            Footnote(SettingsPolicy.NOT_HERE)

            if (connection != null) {
                SettingsSection(null) {
                    SettingsButton(
                        text = if (connections.size > 1) "Remove this computer" else "Unpair this phone",
                        destructive = true,
                    ) { confirmingUnpair = true }
                }
                Footnote(SettingsPolicy.UNPAIR_FOOTER)
            }
        }
    }

    if (editingAddress) {
        AlertDialog(
            onDismissRequest = { editingAddress = false },
            title = { Text("Edit address") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(SettingsPolicy.EDIT_ADDRESS_MESSAGE, fontSize = 14.sp)
                    OutlinedTextField(
                        value = addressText,
                        onValueChange = {
                            addressText = it
                            addressError = null
                        },
                        placeholder = { Text("https://mac.example or 192.168.1.42:8810") },
                        singleLine = true,
                        isError = addressError != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    addressError?.let {
                        Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (session.updateAddress(addressText)) {
                            editingAddress = false
                        } else {
                            addressError = AddressEdit.INVALID
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingAddress = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmingUnpair) {
        AlertDialog(
            onDismissRequest = { confirmingUnpair = false },
            title = { Text(if (connections.size > 1) "Remove ${connection?.name}?" else SettingsPolicy.UNPAIR_CONFIRM_TITLE) },
            text = {
                Text(
                    if (connections.size > 1) {
                        "This removes the saved connection from this phone only. Another saved computer will stay available."
                    } else {
                        SettingsPolicy.UNPAIR_CONFIRM_MESSAGE
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingUnpair = false
                        session.signOut()
                    },
                ) {
                    Text(
                        text = if (connections.size > 1) "Remove" else "Unpair",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingUnpair = false }) { Text("Cancel") }
            },
        )
    }

    pendingComputerRemoval?.let { computer ->
        AlertDialog(
            onDismissRequest = { pendingComputerRemoval = null },
            title = { Text("Remove ${computer.name}?") },
            text = { Text("This removes the saved connection from this phone only.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingComputerRemoval = null
                        session.forgetConnection(computer.id)
                    },
                ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingComputerRemoval = null }) { Text("Cancel") }
            },
        )
    }

    if (choosingActivity) {
        AlertDialog(
            onDismissRequest = { choosingActivity = false },
            title = { Text("Activity detail") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ActivityDetail.entries.forEach { detail ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = MIN_TOUCH_TARGET)
                                .selectable(
                                    selected = detail == activityDetail,
                                    role = Role.RadioButton,
                                    onClick = {
                                        environment.chatPreferences.setActivityDetail(detail)
                                        choosingActivity = false
                                    },
                                )
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = detail == activityDetail, onClick = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(detail.label, textAlign = TextAlign.Start)
                                Text(detail.caption, fontSize = 12.sp, color = secondaryTint)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { choosingActivity = false }) { Text("Cancel") } },
        )
    }

    if (editingQuickReplies) {
        QuickRepliesEditor(
            preferences = environment.chatPreferences,
            onDismiss = { editingQuickReplies = false },
        )
    }
}

@Composable
private fun SettingsSection(title: String?, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        title?.let { AppSectionLabel(it) }
        AppCard {
            Column { content() }
        }
    }
}

@Composable
private fun SettingsValueRow(
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    AppSettingsRow(title = label, value = value, onClick = onClick)
}

@Composable
private fun SettingsLink(
    text: String,
    onClick: () -> Unit,
    icon: Int? = null,
    imageVector: ImageVector? = null,
    enabled: Boolean = true,
) {
    AppSettingsLink(
        text = text,
        onClick = onClick,
        enabled = enabled,
        leading = when {
            icon != null -> {
                {
                    Icon(
                        painter = painterResource(icon),
                        contentDescription = null,
                        tint = if (enabled) appAccent else secondaryTint.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            imageVector != null -> {
                {
                    Icon(
                        imageVector = imageVector,
                        contentDescription = null,
                        tint = if (enabled) appAccent else secondaryTint.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            else -> null
        },
    )
}

@Composable
private fun ConnectedComputerRow(connection: Connection, status: Session.Status) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppRowMinHeight)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_display),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = connection.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                AppStatusDot(
                    color = if (status is Session.Status.Live) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        secondaryTint
                    },
                    size = 7.dp,
                )
                Text(
                    text = SettingsPolicy.statusText(status),
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryTint,
                )
            }
        }
        Icon(
            imageVector = Icons.Filled.Check,
            contentDescription = null,
            tint = appAccent,
            modifier = Modifier.size(19.dp),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = secondaryTint.copy(alpha = 0.7f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * The address, short enough to read at a glance and long enough to copy — the
 * port of the connection details in `ios/App/SettingsView.swift:346-371`.
 */
@Composable
private fun AddressRow(
    address: String,
    expanded: Boolean,
    copied: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Address", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        if (expanded) {
            SelectionContainer {
                Text(
                    text = address,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    color = secondaryTint,
                )
            }
        } else {
            Text(
                text = shortenedAddress(address),
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                color = secondaryTint,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                text = if (expanded) "Hide full address" else "Show full address",
                style = MaterialTheme.typography.labelLarge,
                color = appAccent,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onToggle)
                    .padding(vertical = 4.dp),
            )
            Text(
                text = if (copied) "Copied" else "Copy",
                style = MaterialTheme.typography.labelLarge,
                color = appAccent,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onCopy)
                    .padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun SettingsButton(
    text: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    icon: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    AppSettingsAction(
        text = text,
        onClick = onClick,
        enabled = enabled,
        destructive = destructive,
        icon = icon?.let {
            {
                Icon(
                    painter = painterResource(it),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        trailing = trailing ?: if (destructive) null else {
            {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = secondaryTint,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
    )
}

@Composable
private fun Footnote(text: String) {
    AppFootnote(text)
}

private const val ADDRESS_CLIP_LABEL = "OpenMausMobile computer address"

/** Long enough for "Copied" to be read, short enough not to linger (iOS `:363-367`). */
private const val COPIED_LABEL_MILLIS = 2_000L

/**
 * What the Troubleshooting section says before offering to reconnect — the port
 * of `ConnectionSecurityView.troubleshootingText` (`ios/App/SettingsView.swift:445-458`).
 */
internal fun troubleshootingText(status: Session.Status): String = when (status) {
    Session.Status.Live -> "This computer is connected and responding normally."
    Session.Status.Connecting -> "Seeds is trying the saved connection automatically."
    Session.Status.Unauthorized -> "This phone was removed from the computer. Pair it again to reconnect."
    Session.Status.Unpaired -> "This phone is not paired with a computer."
    is Session.Status.Offline -> status.message
}

/**
 * The address with its middle taken out, so a long tailnet name still shows the
 * host and the port it ends in — `shortened` in `ios/App/SettingsView.swift:460-464`.
 */
internal fun shortenedAddress(address: String): String {
    if (address.length <= 14) return address
    val leading = minOf(20, maxOf(8, address.length - 8))
    return address.take(leading) + "…" + address.takeLast(6)
}

