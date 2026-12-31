package com.ahuman.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.ahuman.assistant.notification.NotificationReplyBuilder
import com.ahuman.assistant.storage.OnboardingStore
import com.ahuman.assistant.ui.AHumanApp
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.theme.AHumanTheme

class MainActivity : ComponentActivity() {

    private val viewModel: AHumanViewModel by viewModels()
    private var welcomeCompleted by mutableStateOf(false)
    /** Session id requested by the notification's "Edit" action, or null. */
    private var editSessionId by mutableStateOf<String?>(null)

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            viewModel.refreshDashboard()
            if (granted) ensureNotificationAccessPrompt()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        welcomeCompleted = OnboardingStore.isWelcomeCompleted(this)
        consumeEditIntent(intent)
        setContent {
            AHumanTheme {
                AHumanApp(
                    viewModel = viewModel,
                    startOnWelcome = !welcomeCompleted,
                    onWelcomeFinished = {
                        OnboardingStore.setWelcomeCompleted(this)
                        welcomeCompleted = true
                    },
                    editSessionId = editSessionId,
                    onEditSessionConsumed = { editSessionId = null },
                )
            }
        }
        requestPostNotificationsIfNeeded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeEditIntent(intent)
    }

    private fun consumeEditIntent(intent: Intent?) {
        if (intent?.action == NotificationReplyBuilder.ACTION_EDIT_SUGGESTION) {
            val id = intent.getStringExtra(NotificationReplyBuilder.EXTRA_SESSION_ID)
            if (!id.isNullOrBlank()) editSessionId = id
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshDashboard()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Under memory pressure release the LLM so the system does not kill the app mid-notification.
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            (application as? AHumanApplication)?.container?.coordinator?.onLowMemory()
        }
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun ensureNotificationAccessPrompt() {
        viewModel.refreshDashboard()
    }
}
