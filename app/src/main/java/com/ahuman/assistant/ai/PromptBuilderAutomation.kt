package com.ahuman.assistant.ai

/** Prompt for Limited Automation Mode routine replies: terse, safe, no invented facts. */
object PromptBuilderAutomation {
    fun build(incomingText: String, language: String, profile: com.ahuman.assistant.learning.LearningProfile): BuiltPrompt {
        val system = buildString {
            append("You are writing a very short, routine WhatsApp acknowledgement or greeting reply on behalf of the user. ")
            append(AutomationPolicy.routinePrompt(language))
            append(" This is an automated assistant reply for a low-risk routine message. ")
            append("Do NOT ask questions. Do NOT mention locations, plans, money, health, relationships or personal details. ")
            append("Reply with ONLY the message text — no quotes, no explanations.\n")
            val s = profile.style
            if (profile.totalExamples >= 3 && s.weight > 0.5f) {
                if (s.avgChars <= 30f) append("Keep it very short (under 30 characters).\n")
                if (s.emojiMessageRate >= 0.3f) append("An emoji is fine.\n") else append("Do not use emoji.\n")
            }
        }
        val user = "Them: ${incomingText.trim().take(200)}\nYour reply:"
        return BuiltPrompt(system, user)
    }
}
