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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.knowledge.FactCategory
import com.ahuman.assistant.knowledge.GroundedTopic
import com.ahuman.assistant.knowledge.PersonalFact
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.GroundedReplyEngineResult
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.NoticeBanner
import com.ahuman.assistant.ui.components.Pill
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun KnowledgeScreen(
    viewModel: AHumanViewModel,
    onBack: () -> Unit,
) {
    val facts by viewModel.facts.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val notice by viewModel.factNotice.collectAsStateWithLifecycle()

    var editorOpen by remember { mutableStateOf(false) }
    var editingFact by remember { mutableStateOf<PersonalFact?>(null) }
    var deleteTarget by remember { mutableStateOf<PersonalFact?>(null) }
    val now = System.currentTimeMillis()
    val authorised = contacts.filter { it.authorised }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                ScreenHeader(
                    title = "Personal knowledge",
                    subtitle = "Facts you choose to save so AHuman can answer simple questions about you without inventing anything. Stored encrypted on this device.",
                    modifier = Modifier.weight(1f),
                )
            }

            if (notice != null) {
                NoticeBanner(notice ?: "", isError = false)
                TextButton(onClick = { viewModel.clearFactNotice() }) { Text("Dismiss") }
            }

            Button(onClick = { editingFact = null; editorOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Add a fact")
            }

            // Quick status preset example from the brief.
            if (facts.none { it.category == FactCategory.STATUS }) {
                SectionCard {
                    Text("Quick status", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Example: when a friend asks \"Kaha hai?\" AHuman can only answer if you saved your current status (for example \"Room\"). Without a saved status it will ask you to reply yourself instead of guessing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.addFact(FactCategory.STATUS, "Current status", "Room", emptySet(), null) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Set status to \"Room\"") }
                }
            }

            SectionCard {
                Text("Saved facts (${facts.size})", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                if (facts.isEmpty()) {
                    EmptyState(
                        title = "No personal facts yet",
                        body = "Save your name, college, profession, interests, preferred languages, a temporary status or routine preferences. Facts are never collected automatically.",
                    )
                } else {
                    facts.sortedByDescending { it.updatedAtMs }.forEachIndexed { index, fact ->
                        FactRow(
                            fact = fact,
                            expired = fact.isExpired(now),
                            contactLabels = fact.contactIds.mapNotNull { id -> authorised.firstOrNull { it.id == id }?.displayLabel ?: "Deleted contact" },
                            onEdit = { editingFact = fact; editorOpen = true },
                            onDelete = { deleteTarget = fact },
                        )
                        if (index != facts.lastIndex) Spacer(Modifier.height(10.dp))
                    }
                }
            }

            SectionCard {
                Text("Temporary facts & expiry", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "When adding a fact choose an expiry (1 hour, 8 hours, 1 day, 7 days or no expiry). Expired facts stop being used immediately and are shown struck-through until you delete them. Temporary status and availability are the usual candidates.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard {
                Text("What AHuman never does", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "• It never reads your location, microphone, camera, contacts or other apps.\n• It never invents a location, plan, promise or personal detail. If no reliable fact exists for a question like \"Kal college aaega?\" it asks you to write the reply yourself.\n• It never sends a personal fact to any server (the app has no internet permission and all inference is on-device).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (editorOpen) {
        FactEditorDialog(
            existing = editingFact,
            contacts = authorised,
            onDismiss = { editorOpen = false },
            onSave = { category, label, value, contactIds, expiresAt ->
                val existing = editingFact
                if (existing == null) {
                    viewModel.addFact(category, label, value, contactIds, expiresAt)
                    if (value.isNotBlank()) editorOpen = false
                } else {
                    viewModel.updateFact(
                        existing.copy(
                            category = category,
                            label = label.trim().ifEmpty { category.title },
                            value = value.trim(),
                            contactIds = contactIds,
                            expiresAtMs = expiresAt,
                            updatedAtMs = System.currentTimeMillis(),
                        ),
                    )
                    if (value.isNotBlank()) editorOpen = false
                }
            },
        )
    }

    deleteTarget?.let { fact ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete fact?") },
            text = { Text("Delete \"${fact.label}: ${fact.value}\" from this device? This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = { viewModel.deleteFact(fact.id); deleteTarget = null },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun FactRow(
    fact: PersonalFact,
    expired: Boolean,
    contactLabels: List<String>,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        fact.label.ifBlank { fact.category.title },
                        style = MaterialTheme.typography.titleMedium,
                        color = if (expired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        fact.category.title + " · " + visibilityLabel(fact, contactLabels),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (expired) Pill("Expired", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                else if (fact.expiresAtMs != null) Pill("Temporary", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
            }
            Text(
                fact.value,
                style = MaterialTheme.typography.bodyMedium,
                color = if (expired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            val expiry = fact.expiresAtMs?.let { " · expires ${formatShort(it)}" } ?: ""
            Text(
                "Updated ${formatShort(fact.updatedAtMs)}$expiry",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onEdit) { Text("Edit") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

private fun visibilityLabel(fact: PersonalFact, labels: List<String>): String =
    if (fact.contactIds.isEmpty()) "Visible to all authorised contacts"
    else "Only " + labels.joinToString(", ").ifEmpty { "${fact.contactIds.size} contact(s)" }

@Composable
private fun FactEditorDialog(
    existing: PersonalFact?,
    contacts: List<com.ahuman.assistant.model.ContactProfile>,
    onDismiss: () -> Unit,
    onSave: (FactCategory, String, String, Set<String>, Long?) -> Unit,
) {
    var category by remember { mutableStateOf(existing?.category ?: FactCategory.STATUS) }
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var value by remember { mutableStateOf(existing?.value ?: "") }
    var selectedContacts by remember { mutableStateOf(existing?.contactIds ?: emptySet()) }
    var expiryChoice by remember { mutableStateOf(if (existing?.expiresAtMs != null) "Custom" else "None") }
    val expiryOptions = listOf("None", "1 hour", "8 hours", "1 day", "7 days")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add a personal fact" else "Edit fact") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Category", style = MaterialTheme.typography.labelMedium)
                FactCategory.entries.toList().chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { c ->
                            FilterChip(
                                selected = category == c,
                                onClick = { category = c },
                                label = { Text(c.title.substringBefore(" /").take(18), style = MaterialTheme.typography.bodySmall) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Text(category.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(60) },
                    label = { Text("Label (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.take(300) },
                    label = { Text(if (category == FactCategory.STATUS) "Value (e.g. Room, Office, Home)" else "Value") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Temporary (expires)", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    expiryOptions.take(3).forEach { opt ->
                        FilterChip(selected = expiryChoice == opt, onClick = { expiryChoice = opt }, label = { Text(opt.take(7), style = MaterialTheme.typography.bodySmall) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    expiryOptions.drop(3).forEach { opt ->
                        FilterChip(selected = expiryChoice == opt, onClick = { expiryChoice = opt }, label = { Text(opt, style = MaterialTheme.typography.bodySmall) })
                    }
                }
                Text("Who can this fact be used for?", style = MaterialTheme.typography.labelMedium)
                if (contacts.isEmpty()) {
                    Text(
                        "No authorised contacts yet. The fact will be visible to every authorised contact once you add them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = selectedContacts.isEmpty(),
                            onClick = { selectedContacts = emptySet() },
                            label = { Text("All authorised", style = MaterialTheme.typography.bodySmall) },
                        )
                    }
                    contacts.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(
                                selected = c.id in selectedContacts,
                                onClick = {
                                    selectedContacts = if (c.id in selectedContacts) selectedContacts - c.id else selectedContacts + c.id
                                },
                                label = { Text(c.displayLabel, style = MaterialTheme.typography.bodySmall) },
                            )
                        }
                    }
                }
                if (category == FactCategory.STATUS) {
                    Text(
                        "Tip: if you write a full sentence as the status value (e.g. \"Room pe hu\"), it is used verbatim for \"Kaha hai?\" — otherwise AHuman adds \"pe hu\" / \"I'm at\" for you.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = value.isNotBlank(),
                onClick = {
                    val expiresAt = expiryFor(expiryChoice, existing)
                    val ids = if (selectedContacts.size == contacts.size && contacts.isNotEmpty()) emptySet() else selectedContacts
                    onSave(category, label.trim().ifEmpty { category.title }, value.trim(), ids, expiresAt)
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun expiryFor(choice: String, existing: PersonalFact?): Long? {
    val now = System.currentTimeMillis()
    return when (choice) {
        "1 hour" -> now + 60L * 60 * 1000
        "8 hours" -> now + 8 * 60L * 60 * 1000
        "1 day" -> now + 24 * 60L * 60 * 1000
        "7 days" -> now + 7 * 24 * 60L * 60 * 1000
        else -> existing?.expiresAtMs
    }
}

private fun formatShort(ms: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = ms }
    val now = Calendar.getInstance()
    val sameDay = cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) && cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    val fmt = if (sameDay) "HH:mm" else "d MMM, HH:mm"
    return SimpleDateFormat(fmt, Locale.getDefault()).format(Date(ms))
}
