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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.ai.PromptBuilder
import com.ahuman.assistant.ai.SuggestionSource
import com.ahuman.assistant.ai.SuggestionUnavailableReason
import com.ahuman.assistant.context.SuggestionState
import com.ahuman.assistant.notification.NotificationReplyBuilder
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.NoticeBanner
import com.ahuman.assistant.ui.components.Pill
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard

@Composable
fun SuggestionDetailScreen(
    viewModel: AHumanViewModel,
    sessionId: String,
    onBack: () -> Unit,
) {
    val exchanges by viewModel.exchanges.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val drafts by viewModel.reviewDrafts.collectAsStateWithLifecycle()
    val notice by viewModel.reviewNotice.collectAsStateWithLifecycle()

    val exchange = exchanges[sessionId]
    val contact = exchange?.let { ex -> contacts.firstOrNull { it.id == ex.contactId } }
    val ready = exchange?.let { it.suggestion as? SuggestionState.Ready }

    // Pre-fill the edit field once when the suggestion arrives.
    var editText by remember(sessionId) { mutableStateOf("") }
    var initialised by remember(sessionId) { mutableStateOf(false) }
    LaunchedEffect(ready?.generationId, ready?.text) {
        if (ready != null && !initialised) {
            editText = ready.text
            initialised = true
        } else if (ready != null && editText.isBlank()) {
            editText = ready.text
        }
    }
    val isEdited = ready != null && editText.trim() != ready.text.trim()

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
                IconButton(onClick = {
                    viewModel.discardReviewDraft(sessionId)
                    onBack()
                }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                ScreenHeader(
                    title = contact?.displayLabel ?: "Suggested reply",
                    subtitle = exchange?.let { "${it.mode.title} · ${com.ahuman.assistant.learning.LanguageDetector.label(it.language)} · ${it.intent.label}" } ?: "",
                    modifier = Modifier.weight(1f),
                )
            }

            if (notice != null) {
                NoticeBanner(notice ?: "", isError = notice?.contains("Nothing was sent", ignoreCase = true) == true)
                TextButton(onClick = { viewModel.clearReviewNotice() }) { Text("Dismiss") }
            }

            if (exchange == null) {
                SectionCard {
                    EmptyState(
                        title = "This exchange has ended",
                        body = "The reply session expired, was already handled, or was replaced by a newer message. Nothing was sent.",
                    )
                }
                return@Column
            }

            SectionCard {
                Text("Incoming message", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text(
                        if (exchange.assessment.sensitive) com.ahuman.assistant.ai.SensitiveContentFilter.redactedPreview(exchange.assessment) else exchange.incomingText,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
                if (exchange.assessment.sensitive) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "This message was classified as sensitive (${exchange.assessment.label}). It was not sent to the AI model and will not be learned from. Reply manually in WhatsApp.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            when (val s = exchange.suggestion) {
                is SuggestionState.Ready -> {
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Suggested reply", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Pill(
                                s.source.label,
                                if (s.source == SuggestionSource.MODEL) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
                                if (s.source == SuggestionSource.MODEL) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(
                                s.text,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                            )
                        }
                        if (s.source == SuggestionSource.PERSONAL_KNOWLEDGE) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Built directly from a fact you saved in Personal knowledge (not AI). Edit it before sending if it is not how you'd say it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (s.latencyMs > 0) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Generated on this device in ${s.latencyMs} ms from your learned style for this contact.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!exchange.needsUserInputReason.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(exchange.needsUserInputReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(12.dp))
                        if (s.source == SuggestionSource.MODEL) {
                            Button(onClick = { viewModel.sendSuggestionFromReview(sessionId) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Send suggested reply")
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }

                    SectionCard {
                        Text("Edit before sending", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Change the suggestion to match what you would actually say. Your edit is learned as your real reply and the difference from the suggestion is recorded.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = editText,
                            onValueChange = {
                                editText = it.take(500)
                                viewModel.updateReviewDraft(sessionId, editText)
                            },
                            label = { Text("Your reply") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 6,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { viewModel.sendEditedSuggestion(sessionId) },
                            enabled = editText.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (isEdited) "Send edited reply" else "Send reply") }
                    }

                    SectionCard {
                        Text("Other actions", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.regenerateSuggestion(sessionId) },
                                enabled = s.source == SuggestionSource.MODEL,
                                modifier = Modifier.weight(1f),
                            ) { Text("Regenerate") }
                            OutlinedButton(
                                onClick = {
                                    viewModel.rejectSuggestion(sessionId)
                                    onBack()
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Reject") }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.pauseLearningForExchange(sessionId)
                                    onBack()
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Pause learning") }
                            OutlinedButton(
                                onClick = {
                                    viewModel.discardReviewDraft(sessionId)
                                    onBack()
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Write manually") }
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                viewModel.rejectSuggestion(sessionId)
                                viewModel.discardReviewDraft(sessionId)
                                onBack()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Ignore suggestion") }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "\"Write manually\" and \"Ignore\" leave the notification's Reply field available so you can type your own reply there. \"Reject\" and \"Ignore\" are recorded as negative feedback; \"Regenerate\" asks the model for a different wording.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                is SuggestionState.Generating -> {
                    SectionCard {
                        Text("Writing a suggestion…", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Generating locally on this device. You can still reply manually in the notification.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                is SuggestionState.Unavailable -> {
                    SectionCard {
                        Text("No suggestion available", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            NotificationReplyBuilder.unavailableText(s.reason, exchange.needsUserInputReason),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (s.reason == SuggestionUnavailableReason.NEEDS_USER_INPUT && exchange.intent != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "AHuman does not invent your location, plans or commitments. Reply manually, or save the missing fact in Personal knowledge so a grounded suggestion can be offered next time.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { viewModel.pauseLearningForExchange(sessionId); onBack() },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Pause learning for this contact") }
                    }
                }
                SuggestionState.None -> {
                    SectionCard {
                        Text(
                            if (exchange.mode == com.ahuman.assistant.learning.ContactMode.MANUAL_LEARNING)
                                "Manual learning mode"
                            else "Reply from the notification",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (exchange.mode == com.ahuman.assistant.learning.ContactMode.MANUAL_LEARNING)
                                "Type your reply in AHuman's notification. AHuman compares its private draft (if any) with what you wrote and updates this contact's profile."
                            else "Use the Reply, Send suggestion, Edit, Regenerate, Ignore or Pause learning actions on AHuman's notification.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { viewModel.pauseLearningForExchange(sessionId); onBack() },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Pause learning for this contact") }
                    }
                }
            }

            Text(
                "Honest status: sending accepts the reply action only when the verified WhatsApp reply target is still valid. A successful send means Android accepted the request, not proof of delivery.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
