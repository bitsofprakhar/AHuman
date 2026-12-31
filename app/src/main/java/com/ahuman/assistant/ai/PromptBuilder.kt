package com.ahuman.assistant.ai

import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.LanguageDetector
import com.ahuman.assistant.learning.LearningEngine
import com.ahuman.assistant.learning.LearningProfile
import java.util.Locale

data class BuiltPrompt(
    val systemPrompt: String,
    val userPrompt: String,
)

/**
 * Builds the chat prompt for the shared on-device model from the contact's
 * bounded statistics + the current (in-memory) message. No raw history is
 * included; only short derived descriptors.
 */
object PromptBuilder {

    fun build(
        incomingText: String,
        profile: LearningProfile,
        language: String,
        knowledgeContext: String?,
        mode: ContactMode,
        variant: Int,
        historyText: String? = null,
    ): BuiltPrompt {
        val s = profile.style
        val hasStyle = profile.totalExamples >= 3 && s.weight > 0.5f

        val sb = StringBuilder()
        sb.append("You are helping the user reply to a WhatsApp message on their phone. ")
        sb.append("Write the reply exactly as the user would write it. ")
        sb.append("Reply with ONLY the message text: no quotes, no explanations, no prefix like \"Reply:\".\n")

        val langInstruction = when (language) {
            LanguageDetector.HI -> "Write the reply in Hindi (Devanagari script), like a native speaker chatting."
            LanguageDetector.HINGLISH -> "Write the reply in Hinglish: Hindi words written in English letters, mixed with English, the way friends chat on WhatsApp."
            else -> "Write the reply in simple, natural English, like a real person texting."
        }
        sb.append(langInstruction).append('\n')

        if (hasStyle) {
            sb.append("The user's texting style (learned from their real replies):\n")
            val lengthLabel = when {
                s.avgChars <= 30f -> "very short (about ${s.avgChars.toInt().coerceIn(4, 30)} characters, 1 line)"
                s.avgChars <= 90f -> "short to medium (about ${s.avgChars.toInt()} characters)"
                else -> "detailed (about ${s.avgChars.toInt()} characters)"
            }
            sb.append("- Typical length: $lengthLabel\n")
            val formality = when {
                s.formality >= 0.68f -> "formal and polite (may use aap/ji/please)"
                s.formality <= 0.32f -> "very casual and informal (uses yaar/bhai/slang freely)"
                else -> "neutral and friendly"
            }
            sb.append("- Tone: $formality\n")
            sb.append(
                when {
                    s.emojiMessageRate >= 0.45f -> "- Emoji: uses emoji in most messages"
                    s.emojiMessageRate >= 0.15f -> "- Emoji: uses an emoji sometimes"
                    else -> "- Emoji: rarely or never uses emoji"
                },
            ).append('\n')
            sb.append(
                when {
                    s.lowercaseRatio >= 0.85f -> "- Capitalisation: mostly lowercase\n"
                    s.lowercaseRatio <= 0.5f -> "- Capitalisation: uses proper capitals\n"
                    else -> "- Capitalisation: mixed\n"
                },
            )
            if (s.exclamationRate >= 0.5f) sb.append("- Frequently uses exclamation marks\n")
            if (s.exclamationRate < 0.05f && s.periodEndRate < 0.15f) sb.append("- Usually no full stop at the end\n")
            if (s.directness >= 0.7f) sb.append("- Prefers direct, to-the-point answers\n")
            if (s.humour >= 0.5f) sb.append("- Often playful or funny when the moment fits\n")

            val topAck = topKeys(profile.patterns.acknowledgements, 3)
            if (topAck.isNotEmpty()) sb.append("- Often acknowledges with: ").append(topAck.joinToString(", ")).append('\n')
            val topGreet = topKeys(profile.patterns.greetings, 3)
            if (topGreet.isNotEmpty()) sb.append("- Greets with: ").append(topGreet.joinToString(", ")).append('\n')
            val topClose = topKeys(profile.patterns.closers, 2)
            if (topClose.isNotEmpty()) sb.append("- Signs off with: ").append(topClose.joinToString(", ")).append('\n')
            val topEmoji = topKeys(profile.patterns.emoji, 5)
            if (topEmoji.isNotEmpty()) sb.append("- Favourite emoji: ").append(topEmoji.joinToString(" ")).append('\n')
            val topLaugh = topKeys(profile.patterns.laughter, 2)
            if (topLaugh.isNotEmpty()) sb.append("- Laughs with: ").append(topLaugh.joinToString(", ")).append('\n')
            val topPhrases = topKeys(profile.vocab.phrases, 6)
            if (topPhrases.isNotEmpty()) sb.append("- Common phrases the user uses: ").append(topPhrases.joinToString("; ")).append('\n')
            val topWords = topKeys(profile.vocab.words, 10)
            if (topWords.isNotEmpty()) sb.append("- Frequently used words: ").append(topWords.joinToString(", ")).append('\n')

            val intentKey = com.ahuman.assistant.learning.IntentClassifier.classifyIncoming(incomingText).name
            profile.intents[intentKey]?.takeIf { it.count >= 2 }?.let { st ->
                sb.append("- For messages like this, the user's replies average about ${st.avgChars.toInt()} characters")
                if (st.usesQuestion >= 0.5f) sb.append(" and often ask a question back")
                sb.append(".\n")
            }
        } else {
            sb.append("Keep the reply short, natural and matching the language of the message.\n")
        }

        if (!knowledgeContext.isNullOrBlank()) {
            sb.append("Facts the user saved about themselves (use them only if relevant; never invent facts):\n")
            sb.append(knowledgeContext).append('\n')
        }
        sb.append("Rules: never invent the user's location, plans, promises, money, OTPs or personal details. ")
        sb.append("If the message asks for something you cannot know, give a safe neutral reply that does not make up facts.\n")
        if (variant > 0) {
            sb.append("Give a different wording from the previous attempt (attempt ${variant + 1}).\n")
        }

        val user = StringBuilder()
        if (!historyText.isNullOrBlank()) {
            user.append("Recent messages (oldest first):\n").append(historyText.trim().take(600)).append("\n\n")
        }
        user.append("Them: ").append(incomingText.trim().take(600)).append('\n')
        user.append("Your reply:")
        return BuiltPrompt(sb.toString(), user.toString())
    }

    private fun topKeys(map: Map<String, Float>, n: Int): List<String> =
        map.entries.sortedByDescending { it.value }.take(n).map { it.key }

    /**
     * Cleans raw model output: strips role prefixes, quotes, extra lines and
     * repetition loops. Returns null when nothing usable remains.
     */
    fun cleanOutput(raw: String): String? {
        var text = raw.replace("\r", "").trim()
        if (text.isEmpty()) return null
        // Cut common template artefacts if the model starts a new turn.
        val stopMarkers = listOf("<|im_end|>", "<|endoftext|>", "<|eot_id|>", "User:", "Human:", "Them:")
        for (m in stopMarkers) {
            val idx = text.indexOf(m)
            if (idx > 0) text = text.substring(0, idx).trim()
        }
        // Remove leading role labels.
        text = text.replace(Regex("^(assistant|your reply|reply|you)\\s*:\\s*", RegexOption.IGNORE_CASE), "").trim()
        // Take the first non-empty line(s) up to 3 lines, as a chat message.
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        text = lines.take(3).joinToString("\n")
        // Strip wrapping quotes if both sides match.
        if (text.length >= 2 && ((text.startsWith("\"") && text.endsWith("\"")) || (text.startsWith("“") && text.endsWith("”")))) {
            text = text.substring(1, text.length - 1).trim()
        }
        // Remove repeated sentence/word loops that small models sometimes produce.
        text = collapseRepetition(text)
        if (text.length > 400) text = text.take(400).trim()
        if (text.isBlank() || text.none { it.isLetter() || Character.isSurrogate(it) || it in "😀😂🤣❤️👍🙏" }) return null
        // Reject obvious non-replies.
        val lower = text.lowercase(Locale.ROOT)
        if (lower == "your reply:" || lower == "reply:" || lower.startsWith("as an ai")) return null
        return text
    }

    private fun collapseRepetition(text: String): String {
        var t = text
        // Repeated word tokens ("ok ok ok ok").
        t = t.replace(Regex("(?i)\\b(\\p{L}{1,12})(\\s+\\1\\b){3,}"), "$1")
        // Repeated short sentences ("haan haan haan haan").
        t = t.replace(Regex("(?i)(\\b\\p{L}{1,12}\\b)[\\s,.!]*\\1[\\s,.!]*\\1[\\s,.!]*\\1"), "$1")
        return t.trim()
    }
}
