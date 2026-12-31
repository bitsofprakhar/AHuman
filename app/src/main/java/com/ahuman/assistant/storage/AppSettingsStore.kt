package com.ahuman.assistant.storage

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Application-wide, non-sensitive settings and counters.
 *
 * Stored in a private SharedPreferences file. Contains only booleans, small
 * numbers and aggregate counters — never contact names, messages, replies,
 * prompts or personal facts.
 */
class AppSettingsStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    private val _globalPaused = MutableStateFlow(prefs.getBoolean(KEY_GLOBAL_PAUSED, false))
    val globalPaused: StateFlow<Boolean> = _globalPaused.asStateFlow()

    private val _automationMasterEnabled = MutableStateFlow(prefs.getBoolean(KEY_AUTOMATION_MASTER, false))
    /** Master switch for limited automation. Off by default; global pause is the emergency stop. */
    val automationMasterEnabled: StateFlow<Boolean> = _automationMasterEnabled.asStateFlow()

    private val _readinessTargetPercent = MutableStateFlow(
        prefs.getInt(KEY_READINESS_TARGET, DEFAULT_READINESS_TARGET).coerceIn(MIN_TARGET, MAX_TARGET),
    )
    /** Assisted-suggestion readiness target in percent (default 80, configurable 50–95). */
    val readinessTargetPercent: StateFlow<Int> = _readinessTargetPercent.asStateFlow()

    private val _modelIdleUnloadMinutes = MutableStateFlow(
        prefs.getInt(KEY_IDLE_UNLOAD_MINUTES, DEFAULT_IDLE_UNLOAD_MINUTES).coerceIn(1, 60),
    )
    val modelIdleUnloadMinutes: StateFlow<Int> = _modelIdleUnloadMinutes.asStateFlow()

    private val _generationMaxTokens = MutableStateFlow(
        prefs.getInt(KEY_MAX_TOKENS, DEFAULT_MAX_TOKENS).coerceIn(16, 200),
    )
    val generationMaxTokens: StateFlow<Int> = _generationMaxTokens.asStateFlow()

    private val _generationTemperature = MutableStateFlow(
        prefs.getFloat(KEY_TEMPERATURE, DEFAULT_TEMPERATURE).coerceIn(0f, 1.2f),
    )
    val generationTemperature: StateFlow<Float> = _generationTemperature.asStateFlow()

    private val _generationTimeoutSeconds = MutableStateFlow(
        prefs.getInt(KEY_TIMEOUT_SECONDS, DEFAULT_TIMEOUT_SECONDS).coerceIn(5, 60),
    )
    val generationTimeoutSeconds: StateFlow<Int> = _generationTimeoutSeconds.asStateFlow()

    private val _activeModelId = MutableStateFlow(prefs.getString(KEY_ACTIVE_MODEL, null))
    val activeModelId: StateFlow<String?> = _activeModelId.asStateFlow()

    private val _repliesForwarded = MutableStateFlow(prefs.getInt(KEY_REPLIES_FORWARDED, 0))
    val repliesForwarded: StateFlow<Int> = _repliesForwarded.asStateFlow()

    private val _suggestionsGenerated = MutableStateFlow(prefs.getInt(KEY_SUGGESTIONS_GENERATED, 0))
    val suggestionsGenerated: StateFlow<Int> = _suggestionsGenerated.asStateFlow()

    private val _suggestionsAccepted = MutableStateFlow(prefs.getInt(KEY_SUGGESTIONS_ACCEPTED, 0))
    val suggestionsAccepted: StateFlow<Int> = _suggestionsAccepted.asStateFlow()

    private val _suggestionsEdited = MutableStateFlow(prefs.getInt(KEY_SUGGESTIONS_EDITED, 0))
    val suggestionsEdited: StateFlow<Int> = _suggestionsEdited.asStateFlow()

    private val _automationSent = MutableStateFlow(prefs.getInt(KEY_AUTOMATION_SENT, 0))
    val automationSent: StateFlow<Int> = _automationSent.asStateFlow()

    fun setGlobalPaused(paused: Boolean) {
        prefs.edit().putBoolean(KEY_GLOBAL_PAUSED, paused).apply()
        _globalPaused.value = paused
    }

    fun setAutomationMasterEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTOMATION_MASTER, enabled).apply()
        _automationMasterEnabled.value = enabled
    }

    fun setReadinessTargetPercent(percent: Int) {
        val v = percent.coerceIn(MIN_TARGET, MAX_TARGET)
        prefs.edit().putInt(KEY_READINESS_TARGET, v).apply()
        _readinessTargetPercent.value = v
    }

    fun setModelIdleUnloadMinutes(minutes: Int) {
        val v = minutes.coerceIn(1, 60)
        prefs.edit().putInt(KEY_IDLE_UNLOAD_MINUTES, v).apply()
        _modelIdleUnloadMinutes.value = v
    }

    fun setGenerationMaxTokens(tokens: Int) {
        val v = tokens.coerceIn(16, 200)
        prefs.edit().putInt(KEY_MAX_TOKENS, v).apply()
        _generationMaxTokens.value = v
    }

    fun setGenerationTemperature(temp: Float) {
        val v = temp.coerceIn(0f, 1.2f)
        prefs.edit().putFloat(KEY_TEMPERATURE, v).apply()
        _generationTemperature.value = v
    }

    fun setGenerationTimeoutSeconds(seconds: Int) {
        val v = seconds.coerceIn(5, 60)
        prefs.edit().putInt(KEY_TIMEOUT_SECONDS, v).apply()
        _generationTimeoutSeconds.value = v
    }

    fun setActiveModelId(id: String?) {
        prefs.edit().apply {
            if (id == null) remove(KEY_ACTIVE_MODEL) else putString(KEY_ACTIVE_MODEL, id)
        }.apply()
        _activeModelId.value = id
    }

    fun incrementRepliesForwarded() {
        val v = _repliesForwarded.value + 1
        prefs.edit().putInt(KEY_REPLIES_FORWARDED, v).apply()
        _repliesForwarded.value = v
    }

    fun incrementSuggestionsGenerated() {
        val v = _suggestionsGenerated.value + 1
        prefs.edit().putInt(KEY_SUGGESTIONS_GENERATED, v).apply()
        _suggestionsGenerated.value = v
    }

    fun incrementSuggestionsAccepted() {
        val v = _suggestionsAccepted.value + 1
        prefs.edit().putInt(KEY_SUGGESTIONS_ACCEPTED, v).apply()
        _suggestionsAccepted.value = v
    }

    fun incrementSuggestionsEdited() {
        val v = _suggestionsEdited.value + 1
        prefs.edit().putInt(KEY_SUGGESTIONS_EDITED, v).apply()
        _suggestionsEdited.value = v
    }

    fun incrementAutomationSent() {
        val v = _automationSent.value + 1
        prefs.edit().putInt(KEY_AUTOMATION_SENT, v).apply()
        _automationSent.value = v
    }

    fun clear() {
        prefs.edit().clear().apply()
        _globalPaused.value = false
        _automationMasterEnabled.value = false
        _readinessTargetPercent.value = DEFAULT_READINESS_TARGET
        _modelIdleUnloadMinutes.value = DEFAULT_IDLE_UNLOAD_MINUTES
        _generationMaxTokens.value = DEFAULT_MAX_TOKENS
        _generationTemperature.value = DEFAULT_TEMPERATURE
        _generationTimeoutSeconds.value = DEFAULT_TIMEOUT_SECONDS
        _activeModelId.value = null
        _repliesForwarded.value = 0
        _suggestionsGenerated.value = 0
        _suggestionsAccepted.value = 0
        _suggestionsEdited.value = 0
        _automationSent.value = 0
    }

    companion object {
        const val PREFS_NAME = "ahuman_settings"
        const val KEY_GLOBAL_PAUSED = "global_paused"
        const val KEY_AUTOMATION_MASTER = "automation_master_enabled"
        const val KEY_READINESS_TARGET = "readiness_target_percent"
        const val KEY_IDLE_UNLOAD_MINUTES = "model_idle_unload_minutes"
        const val KEY_MAX_TOKENS = "generation_max_tokens"
        const val KEY_TEMPERATURE = "generation_temperature"
        const val KEY_TIMEOUT_SECONDS = "generation_timeout_seconds"
        const val KEY_ACTIVE_MODEL = "active_model_id"
        const val KEY_REPLIES_FORWARDED = "replies_forwarded"
        const val KEY_SUGGESTIONS_GENERATED = "suggestions_generated"
        const val KEY_SUGGESTIONS_ACCEPTED = "suggestions_accepted"
        const val KEY_SUGGESTIONS_EDITED = "suggestions_edited"
        const val KEY_AUTOMATION_SENT = "automation_sent"

        const val DEFAULT_READINESS_TARGET = 80
        const val MIN_TARGET = 50
        const val MAX_TARGET = 95
        const val DEFAULT_IDLE_UNLOAD_MINUTES = 5
        const val DEFAULT_MAX_TOKENS = 80
        const val DEFAULT_TEMPERATURE = 0.7f
        const val DEFAULT_TIMEOUT_SECONDS = 20
    }
}
