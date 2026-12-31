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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahuman.assistant.ai.model.DownloadPhase
import com.ahuman.assistant.ai.model.DownloadStatus
import com.ahuman.assistant.ai.model.ImportedModel
import com.ahuman.assistant.ai.model.ModelSpec
import com.ahuman.assistant.ai.model.ModelState
import com.ahuman.assistant.ui.AHumanViewModel
import com.ahuman.assistant.ui.components.LoadingLine
import com.ahuman.assistant.ui.components.NoticeBanner
import com.ahuman.assistant.ui.components.Pill
import com.ahuman.assistant.ui.components.ScreenHeader
import com.ahuman.assistant.ui.components.SectionCard
import com.ahuman.assistant.ui.components.StatusRow
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun ModelManagementScreen(
    viewModel: AHumanViewModel,
    onBack: () -> Unit,
) {
    val dashboard by viewModel.dashboard.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val importedModels by viewModel.importedModels.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val readiness by viewModel.readiness.collectAsStateWithLifecycle()
    val activeModelId by viewModel.activeModelId.collectAsStateWithLifecycle()
    val notice by viewModel.modelNotice.collectAsStateWithLifecycle()

    val context = LocalContext.current
    var confirmDeleteSpec by remember { mutableStateOf<ModelSpec?>(null) }
    var confirmDeleteImported by remember { mutableStateOf<ImportedModel?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = displayNameFor(context, uri) ?: "imported.gguf"
            val size = sizeFor(context, uri)
            viewModel.importGguf(name, size) { context.contentResolver.openInputStream(uri) }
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
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                ScreenHeader(
                    title = "AI model",
                    subtitle = "One shared, genuinely on-device Small Language Model (llama.cpp runtime). No cloud inference and no paid API.",
                    modifier = Modifier.weight(1f),
                )
            }

            if (!dashboard.aiRuntimeAvailable) {
                NoticeBanner(
                    "The native AI runtime could not be loaded on this device/ABI. Model download and import would not help. Manual learning from your replies still works.",
                    isError = true,
                )
            }

            SectionCard {
                Text("Runtime status", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                StatusRow("Native runtime (llama.cpp, CPU only)", if (dashboard.aiRuntimeAvailable) "Available" else "Unavailable", dashboard.aiRuntimeAvailable)
                StatusRow("Active model", dashboard.modelLabel ?: "None installed", dashboard.modelInstalled)
                StatusRow(
                    "Model in memory",
                    when (modelStatus.state) {
                        ModelState.LOADED -> "Loaded (${bytes(modelStatus.modelSizeBytes)}${if (modelStatus.lastLoadMs > 0) ", loaded in ${modelStatus.lastLoadMs} ms" else ""})"
                        ModelState.LOADING -> "Loading…"
                        ModelState.FAILED -> "Load failed (${modelStatus.lastError ?: "unknown"})"
                        ModelState.UNLOADED -> "Not loaded"
                    },
                    modelStatus.state == ModelState.LOADED,
                )
                if (modelStatus.state == ModelState.LOADED || modelStatus.generationCount > 0) {
                    Text(
                        "Loaded on demand and unloaded after inactivity to save RAM and battery. Generations this session: ${modelStatus.generationCount}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { viewModel.unloadModel() },
                        enabled = modelStatus.state == ModelState.LOADED && !modelStatus.activeGeneration,
                        modifier = Modifier.weight(1f),
                    ) { Text("Unload now") }
                    Button(
                        onClick = { viewModel.runReadinessTest() },
                        enabled = dashboard.modelInstalled && !readiness.running,
                        modifier = Modifier.weight(1f),
                    ) { Text(if (readiness.running) "Testing…" else "Readiness test") }
                }
                if (readiness.running) {
                    Spacer(Modifier.height(8.dp))
                    LoadingLine("Loading the model and generating a short test reply on this device…")
                }
                readiness.result?.let { r ->
                    Spacer(Modifier.height(8.dp))
                    NoticeBanner(r.message, isError = !r.success)
                }
            }

            if (notice != null) {
                NoticeBanner(notice ?: "", isError = notice?.contains("failed", ignoreCase = true) == true || notice?.contains("Failed", ignoreCase = true) == true)
            }

            SectionCard {
                Text("Recommended models (direct download)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Models are downloaded over HTTPS from the official Hugging Face repositories of their publishers. The complete file is verified against a pinned SHA-256 before it is used. No model is bundled in the APK.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                viewModel.catalogModels().filter { !it.requiresManualImport }.forEachIndexed { index, spec ->
                    val status = downloadStates[spec.id] ?: DownloadStatus(spec.id, totalBytes = spec.sizeBytes)
                    val installed = status.phase == DownloadPhase.INSTALLED || viewModel.isModelSpecInstalled(spec)
                    val active = activeModelId == spec.id || (activeModelId == null && installed && spec.recommended)
                    ModelCard(
                        spec = spec,
                        status = status,
                        installed = installed,
                        active = active,
                        busy = modelStatus.activeGeneration,
                        onDownload = { viewModel.downloadModel(spec) },
                        onPause = { viewModel.pauseDownload(spec.id) },
                        onCancel = { viewModel.cancelDownload(spec.id) },
                        onRetry = { viewModel.retryDownload(spec) },
                        onDismissError = { viewModel.dismissDownloadError(spec.id) },
                        onVerify = { viewModel.verifyModel(spec) },
                        onUse = { viewModel.selectModel(spec.id) },
                        onDelete = { confirmDeleteSpec = spec },
                    )
                    if (index != viewModel.catalogModels().filter { !it.requiresManualImport }.lastIndex) {
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }

            SectionCard {
                Text("Licence-gated model (manual import)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                viewModel.catalogModels().filter { it.requiresManualImport }.forEach { spec ->
                    Text(spec.displayName, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(spec.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Licence: ${spec.licenseName} — you must accept the publisher's terms yourself before downloading the file from their official page.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { context.startActivitySafely(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(viewModel.catalogModels().first { it.requiresManualImport }.officialPageUrl))) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Open official page") }
                    Button(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        enabled = dashboard.aiRuntimeAvailable,
                        modifier = Modifier.weight(1f),
                    ) { Text("Import GGUF") }
                }
                Text(
                    "Import uses Android's system file picker. The chosen file is copied into AHuman's private storage and hashed; it is never uploaded anywhere. Imported models must be GGUF chat models compatible with llama.cpp (e.g. Gemma 3 1B IT QAT Q4_0, Qwen2.5, Llama 3.2).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (importedModels.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    importedModels.forEach { imported ->
                        val active = activeModelId == imported.id
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(imported.displayName, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "${bytes(imported.sizeBytes)} · SHA-256 ${imported.sha256.take(12)}…",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (active) Pill("Active", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                                    else TextButton(onClick = { viewModel.selectModel(imported.id) }) { Text("Use") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { viewModel.verifyImported(imported) }) { Text("Verify integrity") }
                                    TextButton(onClick = { confirmDeleteImported = imported }) { Text("Delete") }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            SectionCard {
                Text("Generation settings", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "These settings control local generation only. Shorter replies cost less battery and time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                NumberSetting(
                    label = "Maximum reply tokens: $viewModel.generationMaxTokens",
                    value = viewModel.generationMaxTokens.collectAsStateWithLifecycle().value,
                    range = 16..200,
                    onChange = { viewModel.setGenerationMaxTokens(it) },
                )
                Spacer(Modifier.height(8.dp))
                val temp by viewModel.generationTemperature.collectAsStateWithLifecycle()
                Text("Temperature: ${"%.2f".format(Locale.US, temp)} (lower = more predictable, higher = more varied)", style = MaterialTheme.typography.bodySmall)
                Slider(value = temp, onValueChange = { viewModel.setGenerationTemperature((it * 20).toInt() / 20f) }, valueRange = 0f..1.2f)
                Spacer(Modifier.height(4.dp))
                NumberSetting(
                    label = "Generation timeout: $viewModel.generationTimeoutSeconds s",
                    value = viewModel.generationTimeoutSeconds.collectAsStateWithLifecycle().value,
                    range = 5..60,
                    onChange = { viewModel.setGenerationTimeoutSeconds(it) },
                )
                Spacer(Modifier.height(12.dp))
                val idle by viewModel.idleUnloadMinutes.collectAsStateWithLifecycle()
                NumberSetting(
                    label = "Unload model after inactivity: $idle min",
                    value = idle,
                    range = 1..30,
                    onChange = { viewModel.setModelIdleUnloadMinutes(it) },
                )
            }

            SectionCard {
                Text("About the selected model", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                val spec = viewModel.catalogModels().firstOrNull { it.recommended }
                if (spec != null) {
                    Text(spec.displayName, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(spec.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Download size ${bytes(spec.sizeBytes)} · approx. RAM while loaded ${spec.approxRamMb} MB · context ${spec.contextTokens} tokens · licence ${spec.licenseName} (${spec.licenseUrl})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Why this model: Qwen2.5 0.5B Instruct Q4_K_M is Apache-2.0 (redistributable), supports English, Hindi (Devanagari) and romanised Hindi/Hinglish, is small enough for a phone CPU and stays responsive on Exynos 1380. The 1.5B Q4_K_M is offered for better quality when RAM allows. Models are shared by every contact; personalisation comes from the per-contact preference profile in the prompt, never from per-contact fine-tuning.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    confirmDeleteSpec?.let { spec ->
        AlertDialog(
            onDismissRequest = { confirmDeleteSpec = null },
            title = { Text("Delete model?") },
            text = { Text("Deletes ${spec.displayName} (${bytes(spec.sizeBytes)}) from this device. Suggestions will be unavailable until another model is installed. Contact profiles and learned preferences are kept.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteModel(spec)
                        confirmDeleteSpec = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("Delete model") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteSpec = null }) { Text("Cancel") } },
        )
    }
    confirmDeleteImported?.let { imported ->
        AlertDialog(
            onDismissRequest = { confirmDeleteImported = null },
            title = { Text("Delete imported model?") },
            text = { Text("Deletes \"${imported.displayName}\" (${bytes(imported.sizeBytes)}) from AHuman's private storage.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteImportedModel(imported)
                        confirmDeleteImported = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("Delete model") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteImported = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ModelCard(
    spec: ModelSpec,
    status: DownloadStatus,
    installed: Boolean,
    active: Boolean,
    busy: Boolean,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onVerify: () -> Unit,
    onUse: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(spec.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                when {
                    active -> Pill("Active", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                    installed -> Pill("Installed", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                    spec.recommended -> Pill("Recommended", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                }
            }
            Text(spec.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Download ${bytes(spec.sizeBytes)} · needs about ${bytes(spec.sizeBytes + 200L * 1024 * 1024)} free while downloading · approx. RAM ${spec.approxRamMb} MB · ${spec.licenseName}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            when (status.phase) {
                DownloadPhase.DOWNLOADING -> {
                    LinearProgressIndicator(progress = { status.progress }, modifier = Modifier.fillMaxWidth().height(8.dp))
                    Text(
                        "${bytes(status.downloadedBytes)} / ${bytes(status.totalBytes)} (${(status.progress * 100).toInt()}%)" +
                            if (status.bytesPerSec > 0) " · ${bytes(status.bytesPerSec)}/s" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onPause, modifier = Modifier.weight(1f)) { Text("Pause") }
                        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    }
                }
                DownloadPhase.PAUSED -> {
                    LinearProgressIndicator(progress = { status.progress }, modifier = Modifier.fillMaxWidth().height(8.dp))
                    Text("Paused at ${bytes(status.downloadedBytes)} of ${bytes(status.totalBytes)}. Resume continues from where it stopped.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onDownload, modifier = Modifier.weight(1f)) { Text("Resume") }
                        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    }
                }
                DownloadPhase.VERIFYING -> {
                    LoadingLine("Verifying SHA-256 of the downloaded file…")
                }
                DownloadPhase.INSTALLED -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!active) Button(onClick = onUse, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Use this model") }
                        OutlinedButton(onClick = onVerify, modifier = Modifier.weight(1f)) { Text("Verify integrity") }
                        OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) { Text("Delete") }
                    }
                }
                DownloadPhase.FAILED -> {
                    NoticeBanner(errorText(status.errorCode), isError = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRetry, modifier = Modifier.weight(1f)) { Text(if (status.errorCode == "checksum_mismatch") "Download again" else "Retry") }
                        OutlinedButton(onClick = onDismissError, modifier = Modifier.weight(1f)) { Text("Dismiss") }
                    }
                }
                DownloadPhase.IDLE -> {
                    if (status.downloadedBytes > 0) {
                        Text("${bytes(status.downloadedBytes)} already downloaded.", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onDownload, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text(if (status.downloadedBytes > 0) "Continue download" else "Download")
                        }
                        if (status.downloadedBytes > 0) {
                            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Clear partial") }
                        }
                    }
                    if (busy) {
                        Text("A generation is in progress. Wait for it to finish before loading or changing models.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun NumberSetting(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt().coerceIn(range.first, range.last)) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = ((range.last - range.first) / 10 - 1).coerceAtLeast(0),
        )
    }
}

private fun errorText(code: String?): String = when (code) {
    "insufficient_storage" -> "Not enough free storage. Free some space and retry."
    "network_error" -> "Network error. Check your connection and retry — the download resumes from the same point."
    "checksum_mismatch" -> "Integrity verification failed: the file does not match the expected SHA-256. It was deleted. Please download again."
    "size_mismatch" -> "Downloaded file size did not match the expected size. Please retry."
    "storage_error" -> "Could not save the file. Check free storage and retry."
    else -> "Download failed (${code ?: "unknown"})."
}

private fun bytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024) String.format(Locale.US, "%.2f GB", mb / 1024.0) else String.format(Locale.US, "%.1f MB", mb)
}

private fun displayNameFor(context: android.content.Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}

private fun sizeFor(context: android.content.Context, uri: Uri): Long? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()
}

private fun android.content.Context.startActivitySafely(intent: android.content.Intent) {
    runCatching {
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }
}
