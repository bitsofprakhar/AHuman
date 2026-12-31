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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.diagnostics.DiagnosticEntry
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.MetricCell
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import com.ahuman.assistant.ui.components.StatusRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DiagnosticsScreen(viewModel: AHumanViewModel, onBack: (() -> Unit)? = null) {
    val dashboard = viewModel.dashboard.collectAsStateWithLifecycle().value
    val diagnostics = viewModel.diagnostics.collectAsStateWithLifecycle().value

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    androidx.compose.material3.IconButton(onClick = onBack) {
                        androidx.compose.material3.Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                }
                ScreenHeader(
                    title = "Diagnostics",
                    subtitle = "Aggregate counts and event codes only. No message content, contact names or phone numbers are shown or logged. All counters are in memory and reset when the process stops.",
                    modifier = Modifier.weight(1f),
                )
            }

            SectionCard {
                Text("System health", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                StatusRow("Notification access", if (dashboard.notificationAccessGranted) "Granted" else "Not granted", dashboard.notificationAccessGranted)
                StatusRow("Our notifications", if (dashboard.postalNotificationsGranted) "Enabled" else "Disabled", dashboard.postalNotificationsGranted)
                StatusRow("Listener service", if (dashboard.listenerConnected) "Connected" else "Not connected", dashboard.listenerConnected)
                StatusRow("WhatsApp", if (dashboard.whatsappInstalled) "Installed" else "Not found", dashboard.whatsappInstalled)
                StatusRow("Global pause", if (dashboard.globalPaused) "On" else "Off", !dashboard.globalPaused)
                if (dashboard.notificationAccessGranted && !dashboard.listenerConnected) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.reconnectListener() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Reconnect listener")
                    }
                }
            }

            SectionCard {
                Text("Incoming pipeline", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Raw notification events are every WhatsApp post callback AHuman received. Unique incoming messages exclude group summaries, notification updates and reposts of the same message.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Raw notification events", diagnostics.rawNotificationEvents.toString(), Modifier.weight(1f))
                    MetricCell("Unique incoming messages", diagnostics.uniqueIncomingMessages.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Updates / reposts skipped", diagnostics.updateOrRepostSkipped.toString(), Modifier.weight(1f))
                    MetricCell("Group summaries ignored", diagnostics.groupSummariesIgnored.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Unsupported / ignored", diagnostics.unsupportedNotifications.toString(), Modifier.weight(1f))
                    MetricCell("Redacted", diagnostics.redactedNotifications.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Group chats", diagnostics.groupConversationsIgnored.toString(), Modifier.weight(1f))
                    MetricCell("Generic titles skipped", diagnostics.genericTitleSkipped.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Ambiguous identity", diagnostics.ambiguousIdentitySkipped.toString(), Modifier.weight(1f))
                    MetricCell("Unauthorised", diagnostics.unauthorisedConversationsSkipped.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Global pause skipped", diagnostics.pausedSkipped.toString(), Modifier.weight(1f))
                    MetricCell("Contact paused skipped", diagnostics.contactPausedSkipped.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Learning disabled skipped", diagnostics.learningDisabledSkipped.toString(), Modifier.weight(1f))
                    MetricCell("No notification permission", diagnostics.notificationPermissionDenied.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Reply actions OK", diagnostics.supportedReplyActions.toString(), Modifier.weight(1f))
                    MetricCell("Unsupported reply actions", diagnostics.unsupportedReplyActions.toString(), Modifier.weight(1f))
                }
            }

            SectionCard {
                Text("Reply action verification", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Unsupported reply actions: ${diagnostics.unsupportedReplyActions}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (diagnostics.lastActionUnsupportedReason != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Last reason code: ${diagnostics.lastActionUnsupportedReason}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard {
                Text("Interactive notifications and replies", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Notifications shown", diagnostics.interactiveNotificationsPosted.toString(), Modifier.weight(1f))
                    MetricCell("Active sessions", diagnostics.activeSessions.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Replies captured", diagnostics.repliesCaptured.toString(), Modifier.weight(1f))
                    MetricCell("Dispatch accepted (unverified)", diagnostics.dispatchAcceptedUnverified.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Dispatch failed", diagnostics.dispatchFailed.toString(), Modifier.weight(1f))
                    MetricCell("Empty replies", diagnostics.emptyReplies.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Expired sessions", diagnostics.sessionsExpired.toString(), Modifier.weight(1f))
                    MetricCell("Duplicates / stale blocked", diagnostics.duplicateOrStaleRepliesBlocked.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Invalidated by removal", diagnostics.sessionsInvalidatedByRemoval.toString(), Modifier.weight(1f))
                    MetricCell("Invalidated by replacement", diagnostics.sessionsInvalidatedByReplacement.toString(), Modifier.weight(1f))
                }
            }

            SectionCard {
                Text("Learning, AI & privacy", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Sensitive messages filtered", diagnostics.sensitiveMessagesFiltered.toString(), Modifier.weight(1f))
                    MetricCell("Sensitive replies not learned", diagnostics.sensitiveRepliesNotLearned.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Learning examples recorded", diagnostics.learningExamplesRecorded.toString(), Modifier.weight(1f))
                    MetricCell("Chat import examples", diagnostics.chatImportExamples.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Shadow drafts generated", diagnostics.shadowDraftsGenerated.toString(), Modifier.weight(1f))
                    MetricCell("Shadow drafts evaluated", diagnostics.shadowDraftsEvaluated.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Shadow drafts skipped", diagnostics.shadowDraftsSkipped.toString(), Modifier.weight(1f))
                    MetricCell("Shadow drafts failed", diagnostics.shadowDraftsFailed.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Suggestions generated", diagnostics.suggestionsGenerated.toString(), Modifier.weight(1f))
                    MetricCell("Suggestions failed", diagnostics.suggestionsFailed.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Suggestions accepted", diagnostics.suggestionsAccepted.toString(), Modifier.weight(1f))
                    MetricCell("Suggestions edited", diagnostics.suggestionsEdited.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Suggestions rejected / ignored", "${diagnostics.suggestionsRejected} / ${diagnostics.suggestionsIgnored}", Modifier.weight(1f))
                    MetricCell("Regenerated / superseded", "${diagnostics.suggestionsRegenerated} / ${diagnostics.suggestionsSuperseded}", Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Generations cancelled", diagnostics.generationsCancelled.toString(), Modifier.weight(1f))
                    MetricCell("Generations timed out", diagnostics.generationsTimedOut.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Automation sent", diagnostics.automationSent.toString(), Modifier.weight(1f))
                    MetricCell("Automation blocked", diagnostics.automationBlocked.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCell("Personal knowledge used", diagnostics.personalKnowledgeUsed.toString(), Modifier.weight(1f))
                    MetricCell("Needed user input", diagnostics.personalKnowledgeNeedsInput.toString(), Modifier.weight(1f))
                }
                if (diagnostics.lastGenerationErrorCode != null || diagnostics.lastAutomationBlockedCode != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Last generation error: ${diagnostics.lastGenerationErrorCode ?: "—"} · last automation block: ${diagnostics.lastAutomationBlockedCode ?: "—"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent events", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { viewModel.clearDiagnosticsHistory() }) { Text("Clear") }
                }
                Spacer(Modifier.height(8.dp))
                if (diagnostics.recentEvents.isEmpty()) {
                    EmptyState(
                        title = "No events yet",
                        body = "Events appear here as WhatsApp notifications arrive and as you reply.",
                    )
                } else {
                    diagnostics.recentEvents.forEachIndexed { index, entry ->
                        EventRow(entry)
                        if (index != diagnostics.recentEvents.lastIndex) {
                            HorizontalDivider(Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
            }

            SectionCard {
                Text("Danger zone", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Deletes every stored contact profile (including encrypted identity, permissions and preferences), revokes authorisations, clears seen conversations, open reply sessions, the global pause setting and diagnostics.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { viewModel.resetAll() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Reset all local data")
                }
            }
        }
    }
}

@Composable
private fun EventRow(entry: DiagnosticEntry) {
    val time = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = time,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(entry.event.name, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            if (!entry.detail.isNullOrBlank()) {
                Text(
                    entry.detail,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
