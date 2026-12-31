package com.ahuman.assistant.data.contacts

import com.ahuman.assistant.model.ContactPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON (de)serialisation for the reserved per-contact AI preference structure.
 * Kept dependency-free (org.json) and separate from the database layer.
 */
object ContactPreferencesCodec {

    fun encode(prefs: ContactPreferences): String {
        val json = JSONObject()
        prefs.preferredTone?.let { json.put("preferredTone", it) }
        prefs.formality?.let { json.put("formality", it.toDouble()) }
        if (prefs.languages.isNotEmpty()) {
            json.put("languages", JSONArray(prefs.languages.sorted()))
        }
        prefs.emojiUsage?.let { json.put("emojiUsage", it.toDouble()) }
        prefs.replyLength?.let { json.put("replyLength", it) }
        prefs.personalisationConfidence?.let { json.put("personalisationConfidence", it.toDouble()) }
        if (prefs.evaluatedInteractions != 0) {
            json.put("evaluatedInteractions", prefs.evaluatedInteractions)
        }
        return json.toString()
    }

    fun decode(raw: String): ContactPreferences {
        val json = JSONObject(raw)
        val languages = LinkedHashSet<String>()
        json.optJSONArray("languages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val value = arr.optString(i, "")
                if (value.isNotBlank()) languages.add(value)
            }
        }
        return ContactPreferences(
            preferredTone = json.optString("preferredTone").takeIf { it.isNotBlank() && json.has("preferredTone") },
            formality = json.optDouble("formality").takeIf { !it.isNaN() }?.toFloat(),
            languages = languages,
            emojiUsage = json.optDouble("emojiUsage").takeIf { !it.isNaN() }?.toFloat(),
            replyLength = json.optString("replyLength").takeIf { it.isNotBlank() && json.has("replyLength") },
            personalisationConfidence = json.optDouble("personalisationConfidence").takeIf { !it.isNaN() }?.toFloat(),
            evaluatedInteractions = json.optInt("evaluatedInteractions", 0),
        )
    }
}
