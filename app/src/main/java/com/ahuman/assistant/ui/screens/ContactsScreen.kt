package com.ahuman.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.model.ContactPreferences
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.model.IdentityConfidence
import com.ahuman.assistant.model.IdentitySource
import com.ahuman.assistant.storage.SeenConversation
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.Pill
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ContactsScreen(
    viewModel: AHumanViewModel,
    onOpenProfile: (String) -> Unit = {},
    onOpenImport: (String) -> Unit = {},
) {
    val allContacts by viewModel.contacts.collectAsStateWithLifecycle()
    val seen by viewModel.seen.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var detailContactId by rememberSaveable { mutableStateOf<String?>(null) }
    var editLabelContactId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteContactId by rememberSaveable { mutableStateOf<String?>(null) }

    val authorised = remember(allContacts) { allContacts.filter { it.authorised } }
    val revoked = remember(allContacts) { allContacts.filter { !it.authorised } }
    val knownKeys = remember(allContacts) { allContacts.map { it.identityKey }.toSet() }
    val detected = remember(seen, knownKeys) { seen.filter { it.identityKey !in knownKeys } }

    val q = query.trim()
    fun matches(vararg fields: String?): Boolean =
        q.isEmpty() || fields.any { it != null && it.contains(q, ignoreCase = true) }

    val filteredAuthorised = authorised.filter { matches(it.displayLabel, it.shortRef, it.lastObservedLabel, confidenceLabel(it.identityConfidence)) }
    val filteredRevoked = revoked.filter { matches(it.displayLabel, it.shortRef) }
    val filteredDetected = detected.filter { matches(it.displayLabel, shortContactRef(it.contactId)) }
    val searchActive = q.isNotEmpty()

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ScreenHeader(
                title = "Contacts",
                subtitle = "Each conversation has an independent profile stored encrypted on this device. Permissions default to off, and global pause always overrides every contact.",
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(60) },
                label = { Text("Search contacts") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            SectionCard {
                Text("Authorised (${filteredAuthorised.size})", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                when {
                    authorised.isEmpty() -> EmptyState(
                        title = "No authorised contacts",
                        body = "Authorise a conversation from Recently detected below. New profiles always start with learning switched off.",
                    )
                    filteredAuthorised.isEmpty() -> EmptyState(
                        title = "No authorised contacts match \"$q\"",
                        body = "Try a different name or internal reference.",
                    )
                    else -> filteredAuthorised.forEachIndexed { index, contact ->
                        AuthorisedContactCard(
                            contact = contact,
                            onToggleLearning = { viewModel.setLearningEnabled(contact.id, it) },
                            onTogglePaused = { viewModel.setPaused(contact.id, it) },
                            onOpenDetails = { onOpenProfile(contact.id) },
                            onAcceptNameChange = { viewModel.applyNameChange(contact.id) },
                            onDismissNameChange = { viewModel.dismissNameChange(contact.id) },
                        )
                        if (index != filteredAuthorised.lastIndex) HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    }
                }
            }

            if (revoked.isNotEmpty()) {
                SectionCard {
                    Text("Removed authorisations (${filteredRevoked.size})", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Profiles you revoked stay stored (encrypted) until you delete them or authorise them again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (filteredRevoked.isEmpty()) {
                        EmptyState(title = "No matches", body = "No removed profiles match \"$q\".")
                    } else {
                        filteredRevoked.forEachIndexed { index, contact ->
                            RevokedContactRow(
                                contact = contact,
                                onReauthorise = { viewModel.reauthorise(contact.id) },
                                onDelete = { deleteContactId = contact.id },
                            )
                            if (index != filteredRevoked.lastIndex) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        }
                    }
                }
            }

            SectionCard {
                Text("Recently detected (${filteredDetected.size})", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Conversation metadata observed from WhatsApp notifications, held in memory only until you authorise it. No message text is stored here. A conversation appears only if it is a supported one-to-one chat with a usable reply action.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                when {
                    detected.isEmpty() -> EmptyState(
                        title = "Nothing waiting to be authorised",
                        body = "Ask your test contact to send a normal WhatsApp message while AHuman's notification access is on.",
                    )
                    filteredDetected.isEmpty() -> EmptyState(
                        title = "No detected conversations match \"$q\"",
                        body = "Try a different name or internal reference.",
                    )
                    else -> filteredDetected.forEachIndexed { index, item ->
                        PendingConversationRow(
                            item = item,
                            onAuthorise = { label -> viewModel.authoriseFromSeen(item, label) },
                        )
                        if (index != filteredDetected.lastIndex) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                }
            }

            if (searchActive) {
                Text(
                    "Showing results for \"$q\" across authorised, removed and recently detected conversations.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                "Display names such as \"Unknown\" are treated as legitimate contact names. Identity always prefers WhatsApp's stable conversation identifier over the name.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val currentContacts = allContacts

    val editTarget = currentContacts.firstOrNull { it.id == editLabelContactId }
    if (editTarget != null) {
        ContactLabelDialog(
            contact = editTarget,
            onConfirm = { label ->
                viewModel.updateLabel(editTarget.id, label)
                editLabelContactId = null
            },
            onDismiss = { editLabelContactId = null },
        )
    }

    val deleteTarget = currentContacts.firstOrNull { it.id == deleteContactId }
    if (deleteTarget != null) {
        ContactDeleteDialog(
            contact = deleteTarget,
            onConfirm = {
                viewModel.deleteProfile(deleteTarget.id)
                deleteContactId = null
            },
            onDismiss = { deleteContactId = null },
        )
    }
}

@Composable
private fun AuthorisedContactCard(
    contact: ContactProfile,
    onToggleLearning: (Boolean) -> Unit,
    onTogglePaused: (Boolean) -> Unit,
    onOpenDetails: () -> Unit,
    onAcceptNameChange: () -> Unit,
    onDismissNameChange: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(contact.displayLabel, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Ref ${contact.shortRef} · ${confidenceLabel(contact.identityConfidence)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpenDetails) { Text("Details") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill(contact)
            if (contact.nameChangePending) {
                Pill(
                    text = "Name changed",
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }

        if (contact.nameChangePending && !contact.lastObservedLabel.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "WhatsApp now shows this conversation as \"${contact.lastObservedLabel}\". Your label has not been changed. Update it?",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDismissNameChange) { Text("Keep current") }
                        Button(onClick = onAcceptNameChange) { Text("Update label") }
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Learning mode", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (contact.learningEnabled) "AHuman shows its reply notification for this conversation." else "Off — incoming messages are only counted, not prompted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = contact.learningEnabled, onCheckedChange = onToggleLearning)
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pause this contact", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (contact.paused) "Paused — all processing is skipped for this contact." else "Not paused.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = contact.paused, onCheckedChange = onTogglePaused)
        }
    }
}

@Composable
private fun StatusPill(contact: ContactProfile) {
    val (text, container, content) = when {
        contact.paused -> Triple("Paused", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        contact.learningEnabled -> Triple("Active", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        else -> Triple("Learning off", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Pill(text = text, containerColor = container, contentColor = content)
}

@Composable
private fun RevokedContactRow(
    contact: ContactProfile,
    onReauthorise: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(contact.displayLabel, style = MaterialTheme.typography.bodyLarge)
            Text(
                "Ref ${contact.shortRef} · authorisation removed",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onReauthorise) { Text("Re-authorise") }
        TextButton(onClick = onDelete) { Text("Delete") }
    }
}

@Composable
private fun PendingConversationRow(
    item: SeenConversation,
    onAuthorise: (String) -> Unit,
) {
    var dialogOpen by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf(item.displayLabel) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.displayLabel.ifBlank { "Unnamed conversation" }, style = MaterialTheme.typography.bodyLarge)
            Text(
                "Ref ${shortContactRef(item.contactId)} · ${sourceLabel(item.source)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = { dialogOpen = true }) { Text("Authorise") }
    }

    if (dialogOpen) {
        AlertDialog(
            onDismissRequest = { dialogOpen = false },
            title = { Text("Authorise this conversation?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Choose a label for this conversation. The label and identity are stored encrypted on this device. Learning mode starts OFF and can be enabled afterwards.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (item.source == IdentitySource.CONVERSATION_TITLE) {
                        Text(
                            "No stable conversation identifier was available, so identity is matched by title only (lower confidence). Two chats with the same name cannot be told apart.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it.take(40) },
                        label = { Text("Label") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onAuthorise(label.trim().ifEmpty { item.displayLabel })
                    dialogOpen = false
                }) { Text("Authorise") }
            },
            dismissButton = {
                TextButton(onClick = { dialogOpen = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ContactDetailDialog(
    contact: ContactProfile,
    onDismiss: () -> Unit,
    onEditLabel: () -> Unit,
    onToggleLearning: (Boolean) -> Unit,
    onTogglePaused: (Boolean) -> Unit,
    onRevoke: () -> Unit,
    onDelete: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(contact.displayLabel) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailLine("Internal ID", contact.id)
                DetailLine("Identity method", sourceLabel(contact.identitySource))
                DetailLine("Identity confidence", contact.identityConfidence.name.lowercase(Locale.ROOT))
                DetailLine("Identity reference", maskedIdentity(contact.identityKey))
                DetailLine("Authorisation", if (contact.authorised) "Authorised" else "Revoked")
                DetailLine("Learning mode", if (contact.learningEnabled) "On" else "Off")
                DetailLine("Per-contact pause", if (contact.paused) "Paused" else "Not paused")
                DetailLine("Created", formatTimestamp(contact.createdAtMs))
                DetailLine("Last updated", formatTimestamp(contact.updatedAtMs))
                DetailLine("Last seen", contact.lastSeenAtMs?.let(::formatTimestamp) ?: "Not seen since authorisation")
                if (!contact.lastObservedLabel.isNullOrBlank() && contact.lastObservedLabel != contact.displayLabel) {
                    DetailLine("WhatsApp display name", contact.lastObservedLabel ?: "")
                }
                DetailLine("Assistant preferences", preferencesSummary(contact.preferences))

                HorizontalDivider(Modifier.padding(vertical = 4.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Learning mode", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = contact.learningEnabled, onCheckedChange = onToggleLearning)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pause this contact", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = contact.paused, onCheckedChange = onTogglePaused)
                }
                OutlinedButton(onClick = onEditLabel, modifier = Modifier.fillMaxWidth()) { Text("Edit label") }
                if (contact.authorised) {
                    OutlinedButton(onClick = onRevoke, modifier = Modifier.fillMaxWidth()) { Text("Remove authorisation") }
                }
                Button(
                    onClick = onDelete,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Delete profile") }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ContactLabelDialog(
    contact: ContactProfile,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var label by remember { mutableStateOf(contact.displayLabel) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit label") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "This label is only used inside AHuman and in its notifications. It does not change anything in WhatsApp.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(40) },
                    label = { Text("Label") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = label.isNotBlank(),
                onClick = { onConfirm(label.trim()) },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ContactDeleteDialog(
    contact: ContactProfile,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete contact profile?") },
        text = {
            Text(
                "This permanently removes \"${contact.displayLabel}\" (ref ${contact.shortRef}) from this device, including its encrypted identity, permissions and preferences. Any open reply session for this contact is cancelled. This cannot be undone.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text("Delete profile") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun shortContactRef(contactId: String): String = contactId.removePrefix("ct_").take(6)

private fun sourceLabel(source: IdentitySource): String = when (source) {
    IdentitySource.SHORTCUT_ID -> "Stable conversation ID"
    IdentitySource.CONVERSATION_TITLE -> "Title match (fallback)"
}

private fun confidenceLabel(confidence: IdentityConfidence): String = when (confidence) {
    IdentityConfidence.HIGH -> "Stable ID"
    IdentityConfidence.LOW -> "Title match"
}

private fun maskedIdentity(identityKey: String): String {
    val raw = identityKey.substringAfter(':', identityKey)
    return when {
        raw.length <= 4 -> "••••"
        raw.length <= 12 -> "…" + raw.takeLast(4)
        else -> raw.take(2) + "…" + raw.takeLast(4)
    }
}

private fun preferencesSummary(prefs: ContactPreferences): String =
    if (prefs.isEmpty) "Not configured yet (reserved for later phases)" else "Configured"

private fun formatTimestamp(ms: Long): String =
    SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(ms))
