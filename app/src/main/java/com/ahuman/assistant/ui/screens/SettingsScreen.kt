package com.ahuman.assistant.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import com.ahuman.assistant.ui.components.StatusRow

@Composable
fun SettingsScreen(
    viewModel: AHumanViewModel,
    onOpenModels: () -> Unit,
    onOpenKnowledge: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenLearning: () -> Unit,
    onOpenSetup: () -> Unit,
) {
    val dashboard by viewModel.dashboard.collectAsStateWithLifecycle()
    val target by viewModel.readinessTargetPercent.collectAsStateWithLifecycle()
    val automationMaster by viewModel.automationMasterEnabled.collectAsStateWithLifecycle()
    var showResetDialog by remember { mutableStateOf<Int?>(null) } // 0 = data only, 1 = data + models
    val context = LocalContext.current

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
                title = "Settings",
                subtitle = "Privacy, security and assistant behaviour. AHuman has no internet permission for normal operation: the only network use is downloading a model file you explicitly request from the official source.",
            )

            SectionCard {
                Text("Permissions & access", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                StatusRow("Notification access", if (dashboard.notificationAccessGranted) "Granted" else "Not granted", dashboard.notificationAccessGranted)
                StatusRow("Our notifications", if (dashboard.postalNotificationsGranted) "Enabled" else "Disabled", dashboard.postalNotificationsGranted)
                StatusRow("Listener service", if (dashboard.listenerConnected) "Connected" else "Not connected", dashboard.listenerConnected)
                StatusRow("WhatsApp", if (dashboard.whatsappInstalled) "Installed" else "Not found", dashboard.whatsappInstalled)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onOpenSetup, modifier = Modifier.weight(1f)) { Text("Setup") }
                    OutlinedButton(onClick = { viewModel.openNotificationAccessSettings() }, modifier = Modifier.weight(1f)) { Text("Notification access") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { viewModel.openAppDetailsSettings() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Android app settings (permissions, storage)")
                }
            }

            SectionCard {
                Text("Emergency stop & automation", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Global pause", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Emergency stop. When on: no notifications processed, no suggestions, no automation, all open sessions invalidated and temporary context discarded.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = dashboard.globalPaused, onCheckedChange = { viewModel.setGlobalPaused(it) })
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Automation master switch", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Off by default. Must be on, together with Limited automation mode on an individual contact and all safety gates, for any automated reply. Global pause always overrides it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = automationMaster, onCheckedChange = { viewModel.setAutomationMaster(it) })
                }
            }

            SectionCard {
                Text("Personalisation", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Assisted-suggestion readiness target: $target%. Confidence must reach this target with enough evidence and context diversity before Assisted or Limited automation mode can be selected for a contact. Reaching it never enables sending on its own.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = target.toFloat(),
                    onValueChange = { viewModel.setReadinessTarget(it.toInt().coerceIn(50, 95)) },
                    valueRange = 50f..95f,
                    steps = 8,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onOpenLearning, modifier = Modifier.weight(1f)) { Text("Learning progress") }
                    OutlinedButton(onClick = onOpenKnowledge, modifier = Modifier.weight(1f)) { Text("Personal knowledge") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenModels, modifier = Modifier.fillMaxWidth()) { Text("AI model & generation settings") }
            }

            SectionCard {
                Text("Privacy & security", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "• Encrypted storage: contact profiles, learned preferences, personal facts and session metadata are encrypted with AES-256-GCM keys held in the Android Keystore (non-exportable).\n" +
                        "• Raw incoming messages and outgoing replies are never persisted. Temporary conversation context (≤10 minutes, ≤32 exchanges, ≤4 history lines per contact) lives in memory only.\n" +
                        "• Sensitive-content filter: OTPs, passwords/credentials, banking details, payment requests, personal details and links are excluded from learning, AI prompts and automation, and never shown in notification previews.\n" +
                        "• No logs: AHuman writes no message content to Logcat and keeps diagnostics as aggregate counters and event codes only.\n" +
                        "• Backups excluded: allowBackup=false and data-extraction rules exclude every domain.\n" +
                        "• Permission revocation: revoking notification access invalidates every open session and clears temporary context immediately.\n" +
                        "• Encryption failure: if a record cannot be decrypted it is skipped and never crashes; deleting the profile or resetting clears it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) { Text("Open diagnostics") }
            }

            // ---- Data deletion ------------------------------------------------------------
            SectionCard {
                Text("Delete local data", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Individual profiles can be deleted from the Contacts tab or a contact's profile screen (including their learned preferences). The options below delete everything at once.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { showResetDialog = 0 },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Delete all personal data") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { showResetDialog = 1 }, modifier = Modifier.fillMaxWidth()) {
                    Text("Delete all personal data AND downloaded models")
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Personal data = contact profiles, permissions, learned preferences and evaluation history, personal facts, diagnostics, sessions and settings. Models are large GGUF files you downloaded separately and can be kept or removed independently.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard {
                Text("About", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "AHuman — on-device personalised WhatsApp reply assistant.\nVersion: ${appVersion(context)}\nEngine: llama.cpp (MIT, bundled native CPU runtime) + Qwen2.5 GGUF models (Apache-2.0, downloaded from the official Hugging Face repository on request).\nAHuman is an independent project and is not affiliated with WhatsApp or Meta.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    showResetDialog?.let { kind ->
        AlertDialog(
            onDismissRequest = { showResetDialog = null },
            title = { Text(if (kind == 1) "Delete all data and models?" else "Delete all personal data?") },
            text = {
                Text(
                    if (kind == 1)
                        "This permanently deletes every contact profile, learned preference, personal fact, setting, diagnostic event, open reply session AND every downloaded/imported AI model file from this device. This cannot be undone. WhatsApp conversations are not affected."
                    else
                        "This permanently deletes every contact profile, learned preference, personal fact, setting, diagnostic event and open reply session from this device. The onboarding flag is kept. Downloaded AI models are kept. WhatsApp conversations are not affected. This cannot be undone.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (kind == 1) viewModel.resetAllIncludingModels() else viewModel.resetAll()
                        showResetDialog = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showResetDialog = null }) { Text("Cancel") } },
        )
    }
}

private fun appVersion(context: android.content.Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
}.getOrDefault("unknown")
