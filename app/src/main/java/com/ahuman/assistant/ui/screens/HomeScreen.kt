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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.ai.model.ModelState
import com.ahuman.assistant.diagnostics.DiagnosticEvent
import com.ahuman.assistant.notification.DispatchOutcome
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.MetricCell
import com.ahuman.assistant.ui.components.Pill
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import com.ahuman.assistant.ui.components.StatusRow

@Composable
fun HomeScreen(
    viewModel: AHumanViewModel,
    onOpenSetup: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenKnowledge: () -> Unit,
    onOpenReview: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLearning: () -> Unit,
) {
    val dashboard = viewModel.dashboard.collectAsStateWithLifecycle().value
    val diagnostics = viewModel.diagnostics.collectAsStateWithLifecycle().value
    val contacts = viewModel.contacts.collectAsStateWithLifecycle().value
    val lastOutcome = viewModel.lastDispatchOutcome.collectAsStateWithLifecycle().value
    val repliesForwarded = viewModel.repliesForwarded.collectAsStateWithLifecycle().value
    val suggestionsGenerated = viewModel.suggestionsGenerated.collectAsStateWithLifecycle().value
    val suggestionsAccepted = viewModel.suggestionsAccepted.collectAsStateWithLifecycle().value
    val suggestionsEdited = viewModel.suggestionsEdited.collectAsStateWithLifecycle().value
    val exchanges = viewModel.exchanges.collectAsStateWithLifecycle().value
    val profiles = viewModel.learningProfiles.collectAsStateWithLifecycle().value
    val authorised = contacts.filter { it.authorised }
    val activeContacts = authorised.filter { it.allowsProcessing }
    val pendingSuggestions = exchanges.values.count { it.readySuggestion != null }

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
                title = "Home",
                subtitle = "On-device assistant for WhatsApp. Everything stays on this phone: no internet permission, no cloud, no analytics.",
            )

            if (dashboard.globalPaused) {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(
                            "Paused",
                            MaterialTheme.colorScheme.tertiaryContainer,
                            MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            "Assistant paused (emergency stop). Nothing is processed, suggested or sent.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Global pause", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Overrides every contact and is the emergency stop. When on, AHuman ignores all incoming WhatsApp notifications, cancels suggestions and invalidates every open reply session.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = dashboard.globalPaused,
                        onCheckedChange = { viewModel.setGlobalPaused(it) },
                    )
                }
            }

            SectionCard {
                Text("Status", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                StatusRow("Notification access", if (dashboard.notificationAccessGranted) "Granted" else "Not granted", dashboard.notificationAccessGranted)
                StatusRow("Our notifications", if (dashboard.postalNotificationsGranted) "Enabled" else "Disabled", dashboard.postalNotificationsGranted)
                StatusRow("Listener service", if (dashboard.listenerConnected) "Connected" else "Not connected", dashboard.listenerConnected)
                StatusRow("WhatsApp", if (dashboard.whatsappInstalled) "Installed" else "Not found", dashboard.whatsappInstalled)
                StatusRow("On-device AI runtime", if (dashboard.aiRuntimeAvailable) "Available" else "Unavailable", dashboard.aiRuntimeAvailable)
                val modelOk = dashboard.modelInstalled
                StatusRow(
                    "AI model",
                    when {
                        !modelOk -> "Not installed"
                        dashboard.modelState == ModelState.LOADED -> "Loaded"
                        dashboard.modelState == ModelState.LOADING -> "Loading"
                        else -> "Installed"
                    },
                    modelOk,
                )
                if (dashboard.notificationAccessGranted && !dashboard.listenerConnected) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Notification access is granted, but Android has not bound the listener service yet. AHuman asks the system to reconnect automatically; you can also retry now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.reconnectListener() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Reconnect listener")
                    }
                }
                if (!dashboard.notificationAccessGranted || !dashboard.postalNotificationsGranted) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onOpenSetup, modifier = Modifier.fillMaxWidth()) {
                        Text("Open setup")
                    }
                }
                if (!modelOk) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onOpenModels, modifier = Modifier.fillMaxWidth()) {
                        Text("Set up on-device AI model")
                    }
                }
            }

            SectionCard {
                Text("Assistant activity", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    MetricCell("Active contacts", activeContacts.size.toString(), Modifier.weight(1f))
                    MetricCell("Authorised contacts", authorised.size.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    MetricCell("Suggestions generated", suggestionsGenerated.toString(), Modifier.weight(1f))
                    MetricCell("Suggestions accepted", suggestionsAccepted.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    MetricCell("Suggestions edited & sent", suggestionsEdited.toString(), Modifier.weight(1f))
                    MetricCell("Replies forwarded", repliesForwarded.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    MetricCell("Unique incoming messages (this session)", diagnostics.uniqueIncomingMessages.toString(), Modifier.weight(1f))
                    MetricCell("Open reply sessions", diagnostics.activeSessions.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Suggestions generated counts personalised AI suggestions offered. Replies forwarded counts every reply AHuman forwarded (manual, suggestion or automated) and is persisted across restarts. Incoming message counters reset when the app process stops.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (pendingSuggestions > 0) {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Suggestion waiting for you", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "$pendingSuggestions personalised suggestion(s) are ready in memory. Nothing is sent until you choose Send, Edit or Ignore.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onOpenReview, modifier = Modifier.fillMaxWidth()) { Text("Open review") }
                }
            }

            if (lastOutcome != null) {
                SectionCard {
                    Text("Last reply result", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        lastOutcome.userMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (lastOutcome == DispatchOutcome.ACCEPTED_UNVERIFIED) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
            }

            SectionCard {
                Text("Learning overview", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                val learning = authorised.filter { (profiles[it.id]?.totalExamples ?: 0) > 0 }
                if (authorised.isEmpty()) {
                    EmptyState(
                        title = "No authorised contacts yet",
                        body = "Once a WhatsApp message arrives and AHuman sees the conversation, authorise it from Contacts. Authorised profiles and their permissions persist across restarts.",
                    )
                } else {
                    Text(
                        "${activeContacts.size} of ${authorised.size} authorised contact(s) have learning enabled; ${learning.size} have learned style data.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val paused = authorised.count { it.paused }
                    if (paused > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "$paused contact(s) are individually paused.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onOpenContacts, modifier = Modifier.weight(1f)) { Text("Contacts") }
                    OutlinedButton(onClick = onOpenLearning, modifier = Modifier.weight(1f)) { Text("Progress") }
                }
            }

            SectionCard {
                Text("Tools", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onOpenModels, modifier = Modifier.weight(1f)) { Text("AI model") }
                    OutlinedButton(onClick = onOpenKnowledge, modifier = Modifier.weight(1f)) { Text("Knowledge") }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onOpenReview, modifier = Modifier.weight(1f)) { Text("Review") }
                    OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.weight(1f)) { Text("Diagnostics") }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("Privacy & settings") }
            }

            Text(
                "Honest status: a successful forward means Android accepted the send request. It is not proof that WhatsApp delivered the message — check WhatsApp yourself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
