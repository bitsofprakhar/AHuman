package com.ahuman.assistant.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.ai.SuggestionSource
import com.ahuman.assistant.ai.SuggestionUnavailableReason
import com.ahuman.assistant.context.PendingExchange
import com.ahuman.assistant.context.SuggestionState
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.notification.NotificationReplyBuilder
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.NoticeBanner
import com.ahuman.assistant.ui.components.Pill
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard

private data class ReviewEntry(val exchange: PendingExchange, val contact: ContactProfile?)

@Composable
fun ReviewScreen(
    viewModel: AHumanViewModel,
    onOpenSuggestion: (String) -> Unit,
    onOpenModels: () -> Unit,
    onOpenKnowledge: () -> Unit,
) {
    val exchanges by viewModel.exchanges.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val dashboard by viewModel.dashboard.collectAsStateWithLifecycle()

    val entries = exchanges.values
        .sortedByDescending { it.receivedAtMs }
        .map { ReviewEntry(it, contacts.firstOrNull { c -> c.id == it.contactId }) }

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
                title = "Review",
                subtitle = "Pending replies and personalised suggestions for authorised contacts. Suggestions live in memory only and expire with the reply session. Nothing is sent without your explicit action.",
            )

            if (!dashboard.modelInstalled) {
                SectionCard {
                    Text("On-device AI model not installed", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Suggestions and private shadow drafts need the local language model. Manual replies and learning from your replies still work. Personal-knowledge answers (where you are, your name, etc.) work without the model when you save facts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onOpenModels, modifier = Modifier.fillMaxWidth()) { Text("Open AI model setup") }
                }
            }

            if (entries.isEmpty()) {
                SectionCard {
                    EmptyState(
                        title = "Nothing waiting right now",
                        body = "When an authorised contact with learning enabled sends a WhatsApp message, AHuman shows an interactive notification. In Assisted mode the suggestion also appears here so you can Send, Edit, Regenerate, Ignore or write manually.",
                    )
                }
            } else {
                entries.forEach { entry ->
                    ExchangeCard(
                        entry = entry,
                        onOpen = { onOpenSuggestion(entry.exchange.sessionId) },
                        onOpenKnowledge = onOpenKnowledge,
                    )
                }
            }

            Text(
                "Tip: \"Edit\" opens a screen where the suggestion is pre-filled in a text field. Sending an edited reply teaches AHuman how its suggestion differed from what you actually wanted.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExchangeCard(
    entry: ReviewEntry,
    onOpen: () -> Unit,
    onOpenKnowledge: () -> Unit,
) {
    val ex = entry.exchange
    val contactLabel = entry.contact?.displayLabel ?: "Contact"
    SectionCard(modifier = Modifier.clickable(enabled = ex.readySuggestion != null) { onOpen() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(contactLabel, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${ex.mode.title} · ${com.ahuman.assistant.learning.LanguageDetector.label(ex.language)} · ${ex.intent.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (ex.suggestion) {
                is SuggestionState.Generating -> Pill("Writing…", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                is SuggestionState.Ready -> Pill("Suggestion ready", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                is SuggestionState.Unavailable -> Pill("No suggestion", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                SuggestionState.None -> Pill("Manual", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text("Incoming message", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (ex.assessment.sensitive) com.ahuman.assistant.ai.SensitiveContentFilter.redactedPreview(ex.assessment) else ex.incomingText,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        when (val s = ex.suggestion) {
            is SuggestionState.Ready -> {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(
                            "Suggested reply · ${s.source.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(s.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                if (!ex.needsUserInputReason.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(ex.needsUserInputReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Review & send") }
                }
                Text(
                    "Tap to Send, Edit, Regenerate, Ignore or write manually. Never sent automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is SuggestionState.Unavailable -> {
                Text(
                    NotificationReplyBuilder.unavailableText(s.reason, ex.needsUserInputReason),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (s.reason == SuggestionUnavailableReason.NEEDS_USER_INPUT) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(onClick = onOpenKnowledge, modifier = Modifier.fillMaxWidth()) {
                        Text("Add this to your personal knowledge")
                    }
                }
            }
            is SuggestionState.Generating -> {
                Text("Generating a personalised suggestion on this device…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SuggestionState.None -> {
                Text(
                    if (ex.assessment.sensitive) "Sensitive message: excluded from AI and learning. Reply manually in WhatsApp."
                    else if (ex.hasPrivateDraft) "Private draft ready for shadow learning. Reply in the notification as you normally would — the draft is never shown or sent."
                    else if (ex.mode == com.ahuman.assistant.learning.ContactMode.MANUAL_LEARNING) "Manual learning mode. Reply through the notification; AHuman learns from your reply."
                    else "Reply through the notification.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
