package com.ahuman.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import com.ahuman.assistant.ui.components.StatusRow

@Composable
fun SetupScreen(
    viewModel: AHumanViewModel,
    onDone: () -> Unit,
) {
    val dashboard = viewModel.dashboard.collectAsStateWithLifecycle().value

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
                title = "Setup",
                subtitle = "Two permissions are needed. Both can be revoked at any time in Android Settings.",
            )

            SectionCard {
                Text("1 · Notification access", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Allows AHuman to see WhatsApp notifications so it can offer its own reply notification. Android grants access to the whole notification shade — AHuman only acts on conversations you authorise, ignores every other app, and never stores message text.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                StatusRow("Access", if (dashboard.notificationAccessGranted) "Granted" else "Not granted", dashboard.notificationAccessGranted)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { viewModel.openNotificationAccessSettings() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (dashboard.notificationAccessGranted) "Review notification access" else "Open notification access")
                }
            }

            SectionCard {
                Text("2 · Show notifications", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "AHuman needs to show its own notification so you can type and forward a reply. If notifications are switched off, AHuman cannot offer a reply notification.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                StatusRow("Notifications", if (dashboard.postalNotificationsGranted) "Enabled" else "Disabled", dashboard.postalNotificationsGranted)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { viewModel.openAppNotificationSettings() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open app notification settings")
                }
            }

            SectionCard {
                Text("3 · WhatsApp", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                StatusRow("WhatsApp installed", if (dashboard.whatsappInstalled) "Yes" else "Not found", dashboard.whatsappInstalled)
            }

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    viewModel.refreshDashboard()
                    onDone()
                },
                enabled = dashboard.notificationAccessGranted && dashboard.postalNotificationsGranted,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text("Continue")
            }
            if (!(dashboard.notificationAccessGranted && dashboard.postalNotificationsGranted)) {
                Text(
                    "Grant both permissions above to continue. You can still open the dashboard from the Home tab if you want to look around first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
