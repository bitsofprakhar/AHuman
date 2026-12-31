package com.ahuman.assistant.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.LoadingLine
import com.ahuman.assistant.ui.components.NoticeBanner
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import java.util.Locale

/**
 * Optional local bootstrapping from a WhatsApp exported chat text file
 * (Phase 9). The file is selected through Android's system file picker and
 * parsed entirely on-device; raw chat text is never persisted.
 */
@Composable
fun ChatImportScreen(
    viewModel: AHumanViewModel,
    initialContactId: String,
    onBack: () -> Unit,
) {
    val state by viewModel.importState.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val authorised = contacts.filter { it.authorised }
    var pendingFile by remember { mutableStateOf<Pair<String, String>?>(null) } // name, content
    var resetConfirm by remember { mutableStateOf(false) }
    var selectedContactId by remember { mutableStateOf(initialContactId.ifBlank { null }) }

    LaunchedEffect(initialContactId) {
        if (initialContactId.isNotBlank() && state.contactId == null) viewModel.setImportContact(initialContactId)
    }
    LaunchedEffect(state.contactId) {
        if (state.contactId != null) selectedContactId = state.contactId
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = displayName(context, uri) ?: "chat.txt"
            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            if (content == null) {
                viewModel.resetImport()
            } else {
                pendingFile = name to content
            }
        }
    }
    LaunchedEffect(pendingFile) {
        pendingFile?.let { (name, content) ->
            viewModel.beginImport(name, content)
            pendingFile = null
        }
    }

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
                    title = "Import chat export",
                    subtitle = "Optional. Bootstrap one contact's communication style from a WhatsApp chat export you select yourself. Processed locally; raw chats are never stored.",
                    modifier = Modifier.weight(1f),
                )
            }

            SectionCard {
                Text("1 · Select the exported chat file", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "In WhatsApp: open the chat → ⋮ → More → Export chat → Without media. Save or share the .txt file, then pick it here with the system file picker. AHuman never reads WhatsApp's private database.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = { picker.launch(arrayOf("text/plain", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Choose chat export file")
                }
                if (state.fileName != null) {
                    Spacer(Modifier.height(6.dp))
                    Text("Selected: ${state.fileName}", style = MaterialTheme.typography.bodySmall)
                }
            }

            if (state.senders.isNotEmpty() && state.preview == null) {
                SectionCard {
                    Text("2 · Confirm which sender is you", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Exported chat files do not reliably mark which messages are yours. Choose your name as it appears in this chat. Only pairs of (their message → your reply) are learned.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    state.senders.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { sender ->
                                FilterChip(
                                    selected = state.confirmUser == sender,
                                    onClick = { viewModel.confirmImportUser(sender) },
                                    label = { Text(sender.take(24), style = MaterialTheme.typography.bodySmall) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { viewModel.confirmImportUser(null) }) {
                        Text("None of these is me (system-only / skip)")
                    }
                }
            } else if (state.senders.isEmpty() && state.fileName != null && state.preview == null) {
                SectionCard {
                    Text("No sender names found", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text("AHuman could not read any WhatsApp message lines from this file. Make sure it is the exported _chat.txt (not a zip or a media file).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { viewModel.resetImport() }) { Text("Start over") }
                }
            }

            state.error?.let { err ->
                NoticeBanner(err, isError = true)
            }

            state.preview?.let { preview ->
                SectionCard {
                    Text("3 · Preview before learning", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    PreviewRow("Usable (incoming → your reply) pairs", preview.usablePairs.toString())
                    PreviewRow("Parsed messages", preview.parsedMessages.toString())
                    PreviewRow("System messages skipped", preview.skippedSystem.toString())
                    PreviewRow("Media placeholders skipped", preview.skippedMedia.toString())
                    PreviewRow("Sensitive pairs excluded", preview.skippedSensitive.toString())
                    PreviewRow("Unpaired / other skipped", preview.skippedUnpaired.toString())
                    PreviewRow("Average reply length", "${preview.averageReplyChars} characters")
                    PreviewRow("Replies with emoji", "${preview.emojiReplyPercent}%")
                    PreviewRow(
                        "Detected languages in your replies",
                        preview.languages.entries.joinToString(", ") { "${com.ahuman.assistant.learning.LanguageDetector.label(it.key)} (${it.value})" }.ifEmpty { "—" },
                    )
                }

                SectionCard {
                    Text("4 · Associate with a contact", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text("Choose the authorised contact whose conversation this export is. The learned preferences stay in that contact's independent profile.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    if (authorised.isEmpty()) {
                        EmptyState(title = "No authorised contacts", body = "Authorise the contact in the Contacts tab first, then return here.")
                    } else {
                        authorised.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { c ->
                                    FilterChip(
                                        selected = (state.contactId ?: selectedContactId) == c.id,
                                        onClick = {
                                            selectedContactId = c.id
                                            viewModel.setImportContact(c.id)
                                        },
                                        label = { Text(c.displayLabel.take(20), style = MaterialTheme.typography.bodySmall) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                SectionCard {
                    Text("5 · Learn from this export", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    val chosenId = state.contactId ?: selectedContactId
                    Text(
                        "Imported examples update the contact's style statistics with reduced weight (so old chats do not overwhelm your recent replies) but do not raise the confidence score, which comes only from real evaluated outcomes. Raw pairs are discarded immediately after each update.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    if (state.applying) {
                        LinearProgressIndicator(
                            progress = { if (state.total > 0) state.progress.toFloat() / state.total else 0f },
                            modifier = Modifier.fillMaxWidth().height(8.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        LoadingLine("Learning from ${state.progress} of ${state.total} pairs…")
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { viewModel.cancelImport() }, modifier = Modifier.fillMaxWidth()) { Text("Cancel import") }
                    } else if (state.applied != null) {
                        NoticeBanner("Import complete: ${state.applied} example(s) applied. Sensitive pairs were excluded. Raw chat text was not stored.", isError = false)
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { onBack() }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { resetConfirm = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Reset learning for this contact") }
                    } else {
                        Button(
                            onClick = { viewModel.applyImport() },
                            enabled = preview.usablePairs > 0 && chosenId != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Start learning from this export") }
                        if (preview.usablePairs == 0) {
                            Spacer(Modifier.height(6.dp))
                            Text("No usable pairs were found with the selected sender.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        } else if (chosenId == null) {
                            Spacer(Modifier.height(6.dp))
                            Text("Select the contact above to continue.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (state.fileName != null && state.preview != null && state.applied == null) {
                TextButton(onClick = { viewModel.resetImport() }) { Text("Start over with a different file") }
            }

            Text(
                "Only WhatsApp text exports you select are read. Media placeholders, system messages, deleted-message notices, OTPs, credentials, banking details, payment requests, personal identifiers and links are excluded before learning. Nothing leaves the device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (resetConfirm) {
        val chosenId = state.contactId ?: selectedContactId
        val label = authorised.firstOrNull { it.id == chosenId }?.displayLabel ?: "this contact"
        AlertDialog(
            onDismissRequest = { resetConfirm = false },
            title = { Text("Reset learning for $label?") },
            text = { Text("Deletes all learned preferences and evaluation history for this contact, including everything learned from this and earlier imports. Your authorisation and label are kept. This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        if (chosenId != null) viewModel.resetLearningAfterImport(chosenId)
                        resetConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("Reset learning") }
            },
            dismissButton = { TextButton(onClick = { resetConfirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PreviewRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun displayName(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
