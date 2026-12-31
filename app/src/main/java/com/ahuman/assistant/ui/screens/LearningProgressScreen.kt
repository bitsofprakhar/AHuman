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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.learning.ConfidenceEngine
import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.Pill
import com.ahuman.assistant.ui.components.ProgressLine
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard

@Composable
fun LearningProgressScreen(
    viewModel: AHumanViewModel,
    onBack: () -> Unit,
    onOpenContact: (String) -> Unit,
) {
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val profiles by viewModel.learningProfiles.collectAsStateWithLifecycle()
    val targetPercent by viewModel.readinessTargetPercent.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()

    val authorised = contacts.filter { it.authorised }
    val now = remember(profiles, targetPercent) { System.currentTimeMillis() }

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
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                ScreenHeader(
                    title = "Learning progress",
                    subtitle = "Confidence is computed only from evaluated outcomes (private drafts compared with your replies, suggestion acceptance/edits/rejections). Receiving messages alone never raises it.",
                    modifier = Modifier.weight(1f),
                )
            }

            SectionCard {
                Text("This session", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Learning examples recorded: ${diagnostics.learningExamplesRecorded} · shadow drafts generated: ${diagnostics.shadowDraftsGenerated} · evaluated: ${diagnostics.shadowDraftsEvaluated} · skipped: ${diagnostics.shadowDraftsSkipped}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Suggestions: generated ${diagnostics.suggestionsGenerated}, accepted ${diagnostics.suggestionsAccepted}, edited ${diagnostics.suggestionsEdited}, rejected ${diagnostics.suggestionsRejected}, ignored ${diagnostics.suggestionsIgnored}, regenerated ${diagnostics.suggestionsRegenerated}, superseded ${diagnostics.suggestionsSuperseded}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Sensitive messages filtered: ${diagnostics.sensitiveMessagesFiltered} · sensitive replies not learned: ${diagnostics.sensitiveRepliesNotLearned} · automation sent: ${diagnostics.automationSent} · automation blocked: ${diagnostics.automationBlocked}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (authorised.isEmpty()) {
                SectionCard {
                    EmptyState(
                        title = "No authorised contacts yet",
                        body = "Authorise a contact from the Contacts tab, enable learning and reply manually through AHuman to start collecting evidence.",
                    )
                }
            } else {
                authorised.forEach { contact ->
                    val profile = profiles[contact.id]
                    val summary = remember(profile, targetPercent, now) {
                        ConfidenceEngine.summarize(profile ?: com.ahuman.assistant.learning.LearningProfile(contactId = contact.id), now, targetPercent)
                    }
                    SectionCard(modifier = Modifier.clickable { onOpenContact(contact.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(contact.displayLabel, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${profile?.mode?.title ?: ContactMode.MANUAL_LEARNING.title} · Ref ${contact.shortRef}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Pill(
                                text = "${summary.confidencePercent}%",
                                containerColor = if (summary.readyForAssisted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (summary.readyForAssisted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                        }
                        Spacer(Modifier.height(10.dp))
                        ProgressLine(
                            label = "Readiness target ${summary.readinessPercent}%",
                            fraction = summary.confidencePercent / 100f,
                            detail = summary.confidenceLabel,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("Examples ${summary.examples}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Shadow evals ${summary.shadowEvaluations}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "Acceptance ${summary.suggestionAcceptancePercent?.let { "$it%" } ?: "—"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (profile != null && profile.confidence.totalOutcomes > 0) {
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Needs more learning: " + summary.areasNeedingLearning.firstOrNull().orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Text(
                "Reaching the ${targetPercent}% readiness target unlocks Assisted reply mode for a contact. It never enables Limited automation by itself and never grants permission to send anything without your explicit action.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
