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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.ConfidenceEngine
import com.ahuman.assistant.learning.LanguageDetector
import com.ahuman.assistant.learning.LearningProfile
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.model.IdentityConfidence
import com.ahuman.assistant.model.IdentitySource
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.EmptyState
import com.ahuman.assistant.ui.components.Pill
import com.ahuman.assistant.ui.components.ProgressLine
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import com.ahuman.assistant.ui.components.StatusRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ContactProfileScreen(
    viewModel: AHumanViewModel,
    contactId: String,
    onBack: () -> Unit,
    onOpenImport: () -> Unit,
) {
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val profiles by viewModel.learningProfiles.collectAsStateWithLifecycle()
    val targetPercent by viewModel.readinessTargetPercent.collectAsStateWithLifecycle()
    val automationMaster by viewModel.automationMasterEnabled.collectAsStateWithLifecycle()
    val automationNotice by viewModel.lastAutomationNotice.collectAsStateWithLifecycle()
    val dashboard by viewModel.dashboard.collectAsStateWithLifecycle()

    val contact = contacts.firstOrNull { it.id == contactId }
    val profile = profiles[contactId] ?: LearningProfile(contactId = contactId)
    val summary = remember(profile, targetPercent) { ConfidenceEngine.summarize(profile, System.currentTimeMillis(), targetPercent) }

    var editLabelOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var resetLearningOpen by remember { mutableStateOf(false) }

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
                    title = contact?.displayLabel ?: "Contact profile",
                    subtitle = if (contact != null) "Ref ${contact.shortRef} · ${identityLabel(contact)}" else "Profile not found",
                    modifier = Modifier.weight(1f),
                )
            }

            if (contact == null) {
                SectionCard {
                    EmptyState(
                        title = "This contact no longer exists",
                        body = "The profile was deleted or has not been loaded yet.",
                    )
                }
                return@Column
            }

            // ---- Identity & state ------------------------------------------------
            SectionCard {
                Text("Contact identity", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                StatusRow("Authorised", if (contact.authorised) "Yes" else "No", contact.authorised)
                StatusRow("Learning enabled", if (contact.learningEnabled) "Yes" else "No", contact.learningEnabled)
                StatusRow("Paused", if (contact.paused) "Paused" else "Not paused", !contact.paused)
                StatusRow(
                    "Identity confidence",
                    if (contact.identityConfidence == IdentityConfidence.HIGH) "Stable conversation ID" else "Title match (lower confidence)",
                    contact.identityConfidence == IdentityConfidence.HIGH,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "Internal ID: ${contact.id} · created ${formatTs(contact.createdAtMs)}" +
                        (contact.lastSeenAtMs?.let { " · last seen ${formatTs(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (contact.nameChangePending && !contact.lastObservedLabel.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "WhatsApp now shows this conversation as \"${contact.lastObservedLabel}\". Your label was not changed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { viewModel.dismissNameChange(contact.id) }) { Text("Keep current") }
                                Button(onClick = { viewModel.applyNameChange(contact.id) }) { Text("Update label") }
                            }
                        }
                    }
                }
            }

            // ---- Permissions ------------------------------------------------------
            SectionCard {
                Text("Permissions", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                ToggleRow(
                    title = "Learning mode",
                    subtitle = if (contact.learningEnabled) "AHuman prompts you for this conversation and learns from your replies." else "Off — incoming messages are only counted, not prompted.",
                    checked = contact.learningEnabled,
                    onCheckedChange = { viewModel.setLearningEnabled(contact.id, it) },
                )
                ToggleRow(
                    title = "Pause this contact",
                    subtitle = if (contact.paused) "Paused — all processing is skipped for this contact." else "Not paused.",
                    checked = contact.paused,
                    onCheckedChange = { viewModel.setPaused(contact.id, it) },
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { editLabelOpen = true }, modifier = Modifier.weight(1f)) { Text("Edit label") }
                    if (contact.authorised) {
                        OutlinedButton(onClick = { viewModel.revokeAuthorisation(contact.id) }, modifier = Modifier.weight(1f)) { Text("Revoke") }
                    } else {
                        OutlinedButton(onClick = { viewModel.reauthorise(contact.id) }, modifier = Modifier.weight(1f)) { Text("Re-authorise") }
                    }
                }
            }

            // ---- Operating mode ---------------------------------------------------
            SectionCard {
                Text("Operating mode", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Each contact has its own mode. Assisted and Limited automation unlock only after the readiness target is reached with real evaluation evidence.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                ContactMode.values().forEach { mode ->
                    val selected = profile.mode == mode
                    val enabled = mode == ContactMode.MANUAL_LEARNING || summary.readyForAssisted
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(mode.title, style = MaterialTheme.typography.bodyMedium)
                            Text(modeExplanation(mode), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (selected) {
                            Pill("Current", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                        } else {
                            TextButton(
                                enabled = enabled,
                                onClick = { viewModel.setContactMode(contact.id, mode) },
                            ) { Text("Use") }
                        }
                    }
                }
                if (!summary.readyForAssisted) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Assisted and Limited automation are locked until the readiness target (${summary.readinessPercent}%) is reached. Current confidence: ${summary.confidencePercent}%.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (profile.mode == ContactMode.LIMITED_AUTOMATION) {
                    Spacer(Modifier.height(8.dp))
                    ToggleRow(
                        title = "Automation master switch",
                        subtitle = if (automationMaster) "On — routine low-risk messages may be auto-answered when every safety gate passes."
                        else "Off — nothing is sent automatically. Turn on only if you accept automated routine replies.",
                        checked = automationMaster,
                        onCheckedChange = { viewModel.setAutomationMaster(it) },
                    )
                    Text(
                        "Automation rules: off by default; only routine greetings/acknowledgements/thanks; never financial, OTP, location, medical, legal, relationship, promises, questions or sensitive content; 10-minute cooldown; max 3/day; first automated reply is disclosed as auto-reply by AHuman assistant; global pause is the emergency stop. Latest gate result: ${automationNotice ?: "none yet"}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (automationNotice != null && profile.mode == ContactMode.LIMITED_AUTOMATION) {
                    TextButton(onClick = { viewModel.clearAutomationNotice() }) { Text("Dismiss notice") }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Blocked automation attempts: ${profile.automation.blockedTotal} · sent: ${profile.automation.totalSent} · today: ${profile.automation.sentToday}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ---- Learning progress -----------------------------------------------
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Learning progress", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Pill(
                        "${summary.confidencePercent}% confidence",
                        MaterialTheme.colorScheme.secondaryContainer,
                        MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Spacer(Modifier.height(10.dp))
                ProgressLine(
                    label = "Personalisation readiness (target ${summary.readinessPercent}%)",
                    fraction = summary.confidencePercent / 100f,
                    detail = "${summary.confidencePercent}%",
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "${summary.confidenceLabel} · ${summary.evidenceNote}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCellSmall("Learning examples", "${summary.examples}", Modifier.weight(1f))
                    MetricCellSmall("Shadow evaluations", "${summary.shadowEvaluations}", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricCellSmall("Suggestion acceptance", summary.suggestionAcceptancePercent?.let { "$it%" } ?: "—", Modifier.weight(1f))
                    MetricCellSmall("Evaluated outcomes", "${profile.confidence.totalOutcomes}", Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Text("Learned preferences", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                if (profile.totalExamples == 0) {
                    EmptyState(
                        title = "No learned preferences yet",
                        body = if (contact.learningEnabled) "Reply manually through AHuman to a few messages from this contact. AHuman learns only from your replies; raw messages are never stored."
                        else "Enable learning mode above to start learning how you reply to this contact.",
                    )
                } else {
                    val s = profile.style
                    PreferenceRow("Languages", languageSummary(profile))
                    PreferenceRow("Tone", summary.toneLabel)
                    PreferenceRow("Reply length", "${summary.replyLengthLabel} (avg ${s.avgChars.toInt()} characters, ${s.avgWords.toInt()} words)")
                    PreferenceRow("Emoji", emojiSummary(s.emojiMessageRate, s.emojiPerMessage, profile))
                    PreferenceRow("Capitalisation", when {
                        s.lowercaseRatio >= 0.85f -> "Mostly lowercase"
                        s.lowercaseRatio <= 0.5f -> "Uses proper capitals"
                        else -> "Mixed capitals"
                    })
                    PreferenceRow("Punctuation", punctuationSummary(s.exclamationRate, s.periodEndRate, s.questionRate, s.ellipsisRate))
                    PreferenceRow("Friendliness", "${(s.friendliness * 100).toInt()}% · humour ${(s.humour * 100).toInt()}%")
                    PreferenceRow("Directness", if (s.directness >= 0.65f) "Direct and terse" else if (s.directness <= 0.4f) "Elaborate and soft" else "Balanced")
                    val greet = topKeys(profile.patterns.greetings)
                    if (greet.isNotEmpty()) PreferenceRow("Greetings you use", greet.joinToString(", "))
                    val ack = topKeys(profile.patterns.acknowledgements)
                    if (ack.isNotEmpty()) PreferenceRow("Acknowledgements", ack.joinToString(", "))
                    val closers = topKeys(profile.patterns.closers)
                    if (closers.isNotEmpty()) PreferenceRow("Sign-offs", closers.joinToString(", "))
                    val laugh = topKeys(profile.patterns.laughter)
                    if (laugh.isNotEmpty()) PreferenceRow("Laughter style", laugh.joinToString(", "))
                    val emoji = topKeys(profile.patterns.emoji)
                    if (emoji.isNotEmpty()) PreferenceRow("Favourite emoji", emoji.joinToString(" "))
                    val phrases = topKeys(profile.vocab.phrases, 5)
                    if (phrases.isNotEmpty()) PreferenceRow("Common phrases", phrases.joinToString(" · "))
                    val timing = timingSummary(profile)
                    if (timing != null) PreferenceRow("Reply timing", timing)
                    if (profile.intents.isNotEmpty()) {
                        PreferenceRow(
                            "Context",
                            profile.intents.entries.sortedByDescending { it.value.count }.take(4)
                                .joinToString("; ") { "${it.key.lowercase().replace('_', ' ')}: ~${it.value.avgChars.toInt()} chars (${it.value.count}×)" },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Areas needing more learning", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                summary.areasNeedingLearning.forEach { area ->
                    Text("• $area", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // ---- Shadow evaluation detail -----------------------------------------
            if (profile.shadow.evaluated > 0) {
                SectionCard {
                    Text("Private draft evaluation (shadow learning)", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "In manual learning mode AHuman writes a private draft that is never shown or sent, then compares it with what you actually wrote. These numbers are averages over ${profile.shadow.evaluated} evaluation(s).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    ProgressLine("Overall match", profile.shadow.avgOverall)
                    Spacer(Modifier.height(6.dp))
                    ProgressLine("Word / semantic similarity", profile.shadow.avgSemantic)
                    Spacer(Modifier.height(6.dp))
                    ProgressLine("Tone match", profile.shadow.avgTone)
                    Spacer(Modifier.height(6.dp))
                    ProgressLine("Length match", profile.shadow.avgLength)
                    Spacer(Modifier.height(6.dp))
                    ProgressLine("Emoji match", profile.shadow.avgEmoji)
                    Spacer(Modifier.height(6.dp))
                    ProgressLine("Language match", profile.shadow.languageMatchRate)
                    Spacer(Modifier.height(6.dp))
                    ProgressLine("Intent match", profile.shadow.avgIntent)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Drafts generated: ${profile.shadow.draftsGenerated} · failed: ${profile.shadow.draftsFailed} · last evaluated: ${profile.shadow.lastEvaluatedAtMs.takeIf { it > 0 }?.let(::formatTs) ?: "never"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---- Suggestion feedback ------------------------------------------------
            if (profile.corrections.suggestionsShown > 0) {
                SectionCard {
                    Text("Suggestion feedback", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        MetricCellSmall("Shown", "${profile.corrections.suggestionsShown}", Modifier.weight(1f))
                        MetricCellSmall("Accepted", "${profile.corrections.accepted}", Modifier.weight(1f))
                        MetricCellSmall("Edited", "${profile.corrections.edited}", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        MetricCellSmall("Rejected", "${profile.corrections.rejected}", Modifier.weight(1f))
                        MetricCellSmall("Ignored", "${profile.corrections.ignored}", Modifier.weight(1f))
                        MetricCellSmall("Regenerated", "${profile.corrections.regenerated}", Modifier.weight(1f))
                    }
                    if (profile.corrections.recentOutcomes.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Recent outcomes: " + profile.corrections.recentOutcomes.joinToString(" ") { if (it) "✓" else "✗" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Sensitive skipped: ${profile.sensitiveSkipped} · imported examples: ${profile.importedExamples}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---- Import & reset -------------------------------------------------------
            SectionCard {
                Text("Learning tools", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Optionally bootstrap this contact's style from a WhatsApp chat export you select yourself. The file is parsed locally, sensitive lines are excluded and raw chat text is never stored.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onOpenImport, modifier = Modifier.fillMaxWidth()) {
                    Text("Import WhatsApp chat export")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { resetLearningOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Reset learning for this contact")
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { deleteOpen = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Delete profile") }
            }

            if (!dashboard.aiRuntimeAvailable) {
                Text(
                    "Note: the native AI runtime is not loadable on this device/ABI. Suggestions and shadow learning are unavailable; manual learning from replies still works.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    if (editLabelOpen && contact != null) {
        LabelEditDialog(
            current = contact.displayLabel,
            onConfirm = {
                viewModel.updateLabel(contact.id, it)
                editLabelOpen = false
            },
            onDismiss = { editLabelOpen = false },
        )
    }
    if (deleteOpen && contact != null) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text("Delete contact profile?") },
            text = {
                Text(
                    "This permanently removes \"${contact.displayLabel}\" (ref ${contact.shortRef}) from this device, including its encrypted identity, permissions, learned preferences and learning history. Any open reply session for this contact is cancelled. This cannot be undone.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteProfile(contact.id)
                        deleteOpen = false
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Delete profile") }
            },
            dismissButton = { TextButton(onClick = { deleteOpen = false }) { Text("Cancel") } },
        )
    }
    if (resetLearningOpen && contact != null) {
        AlertDialog(
            onDismissRequest = { resetLearningOpen = false },
            title = { Text("Reset learning for this contact?") },
            text = {
                Text("Deletes all learned preferences, shadow evaluation history, confidence evidence and suggestion feedback for this contact, and returns it to Manual learning mode. Your authorisation and label are kept. This cannot be undone.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.resetContactLearning(contact.id)
                        resetLearningOpen = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Reset learning") }
            },
            dismissButton = { TextButton(onClick = { resetLearningOpen = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun MetricCellSmall(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PreferenceRow(label: String, value: String) {
    Column(Modifier.padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LabelEditDialog(current: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var label by remember { mutableStateOf(current) }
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
                OutlinedTextField(value = label, onValueChange = { label = it.take(40) }, label = { Text("Label") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(enabled = label.isNotBlank(), onClick = { onConfirm(label.trim()) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun identityLabel(contact: ContactProfile): String = when (contact.identitySource) {
    IdentitySource.SHORTCUT_ID -> "Stable conversation ID"
    IdentitySource.CONVERSATION_TITLE -> "Title match (fallback)"
}

private fun modeExplanation(mode: ContactMode): String = when (mode) {
    ContactMode.MANUAL_LEARNING -> "You type every reply. AHuman learns from your replies and writes private drafts for shadow comparison."
    ContactMode.ASSISTED -> "AHuman suggests a personalised reply; you choose Send suggestion, Edit, Regenerate, or write manually. Nothing is sent without your tap."
    ContactMode.LIMITED_AUTOMATION -> "Off by default. Only short, low-risk routine replies may be sent automatically when every safety gate passes. Global pause stops it instantly."
}

private fun languageSummary(profile: LearningProfile): String {
    val n = profile.languageMix.normalized()
    val parts = buildList {
        if (n.hi > 0.02f) add("Hindi (Devanagari) ${(n.hi * 100).toInt()}%")
        if (n.hinglish > 0.02f) add("Hinglish ${(n.hinglish * 100).toInt()}%")
        if (n.en > 0.02f) add("English ${(n.en * 100).toInt()}%")
    }
    return parts.joinToString(" · ").ifEmpty { "Not learned yet" }
}

private fun emojiSummary(rate: Float, perMessage: Float, profile: LearningProfile): String {
    val level = when {
        rate >= 0.6f -> "Frequent"
        rate >= 0.3f -> "Regular"
        rate >= 0.1f -> "Occasional"
        else -> "Rare"
    }
    val fav = topKeys(profile.patterns.emoji, 4)
    return "$level (${(rate * 100).toInt()}% of replies, avg ${"%.1f".format(perMessage)} per reply)" + if (fav.isNotEmpty()) " · ${fav.joinToString(" ")}" else ""
}

private fun punctuationSummary(exclaim: Float, period: Float, question: Float, ellipsis: Float): String {
    val parts = buildList {
        if (exclaim >= 0.4f) add("often uses !")
        if (period < 0.1f) add("rarely ends with .")
        if (question >= 0.35f) add("often asks questions")
        if (ellipsis >= 0.3f) add("uses ...")
        if (isEmpty()) add("plain")
    }
    return parts.joinToString(", ").replaceFirstChar { it.uppercase() }
}

private fun timingSummary(profile: LearningProfile): String? {
    val bucket = profile.timing.replyBuckets.maxByOrNull { it.value } ?: return null
    if (profile.style.weight <= 0f) return null
    val typical = when (bucket.key) {
        "<1m" -> "usually replies within a minute"
        "1-5m" -> "usually replies in 1–5 minutes"
        "5-30m" -> "usually replies in 5–30 minutes"
        "30m-2h" -> "usually replies within 2 hours"
        else -> "often replies after a few hours"
    }
    val topHours = profile.timing.activeHours.withIndex().sortedByDescending { it.value }.take(2).filter { it.value > 0f }.map { it.index }
    val hoursText = if (topHours.isNotEmpty()) " · most active around ${topHours.joinToString(", ") { "%02d:00".format(it) }}" else ""
    return typical + hoursText
}

private fun topKeys(map: Map<String, Float>, n: Int = 3): List<String> =
    map.entries.sortedByDescending { it.value }.take(n).map { it.key }

private fun formatTs(ms: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(ms))
