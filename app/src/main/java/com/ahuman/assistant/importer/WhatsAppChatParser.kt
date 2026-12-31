package com.ahuman.assistant.importer

import com.ahuman.assistant.ai.SensitiveContentFilter
import com.ahuman.assistant.learning.ConversationIntent
import com.ahuman.assistant.learning.IntentClassifier
import java.util.Locale

/** One parsed chat line. Raw text is only held in memory while importing. */
data class ParsedChatMessage(
    val timestampMs: Long?,
    val sender: String,
    val text: String,
    val outgoingByUser: Boolean,
    val isSystem: Boolean,
)

data class ImportPair(
    val incomingText: String,
    val replyText: String,
    val incomingTimestampMs: Long?,
    val incomingIntent: ConversationIntent,
)

data class ImportResult(
    val pairs: List<ImportPair>,
    val totalLines: Int,
    val parsedMessages: Int,
    val skippedSystem: Int,
    val skippedMedia: Int,
    val skippedSensitive: Int,
    val skippedUnpaired: Int,
)

/**
 * Local parser for WhatsApp exported chat text files (`_chat.txt`).
 *
 * Format handled (WhatsApp Android "Without media", 2020–2026):
 *   12/31/26, 9:41 PM - Alice: hello
 *   [12/31/2026, 9:41:05 PM] Alice: hello
 *   31/12/26, 21:41 - Alice: hello
 * Continuation lines (a following line without a date prefix) are appended to
 * the previous message. Media placeholders and system messages are excluded.
 * Nothing is uploaded; the file is read through the system file picker.
 */
object WhatsAppChatParser {

    private val SYSTEM_MARKERS = listOf(
        "messages and calls are end-to-end encrypted",
        "<media omitted>", "image omitted", "video omitted", "audio omitted", "sticker omitted",
        "gif omitted", "document omitted", "contact card omitted", "missed voice call",
        "missed video call", "this message was deleted", "you deleted this message",
        "changed the subject", "changed this group's icon", "changed the group description",
        "added you", "removed you", "joined using this group's invite link", "left", "created group",
        "security code changed", "disappearing messages", "your safety number", "tap to learn more",
        "waiting for this message", "message was edited",
    )

    // Date-first formats
    private val RX_MDY_12H = Regex("""^\[?(\d{1,2})/(\d{1,2})/(\d{2,4}),?\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([AaPp]\.?[Mm]\.?)\s*\]?\s*[-–]?\s*(.*)$""")
    private val RX_DMY_24H = Regex("""^\[?(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{2,4}),?\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(?:([AaPp]\.?[Mm]\.?)\s*)?\]?\s*[-–]?\s*(.*)$""")
    private val RX_YMD_24H = Regex("""^\[?(\d{4})[/.\-](\d{1,2})[/.\-](\d{1,2}),?\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*\]?\s*[-–]?\s*(.*)$""")

    private val SERVER_PREFIX = Regex("""^([^:]{1,60}):\s?(.*)$""")

    fun parse(content: String, userNames: Set<String>): ImportResult {
        val lines = content.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val rawMessages = ArrayList<ParsedChatMessage>()
        var current: ParsedChatMessage? = null
        var buffer = StringBuilder()
        var skippedSystem = 0
        var parsed = 0

        fun flush() {
            val c = current ?: return
            val text = buffer.toString().trim()
            if (text.isNotEmpty()) {
                rawMessages += c.copy(text = text)
            }
            current = null
            buffer = StringBuilder()
        }

        for (line in lines) {
            val raw = line.trimEnd()
            if (raw.isEmpty()) continue
            val parsedLine = parseLine(raw)
            if (parsedLine != null) {
                flush()
                current = parsedLine
                buffer.append(parsedLine.text)
                parsed++
            } else {
                // Continuation of the previous message (multi-line message). Orphan
                // system notices (no date prefix) are dropped rather than glued on.
                if (isSystemText(raw)) {
                    skippedSystem++
                } else if (current != null) {
                    buffer.append('\n').append(raw.trim())
                }
            }
        }
        flush()

        var skippedMedia = 0
        var skippedSensitive = 0
        var skippedUnpaired = 0
        val pairs = ArrayList<ImportPair>()
        var pendingIncoming: ParsedChatMessage? = null

        val normalizedUsers = userNames.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        val authored = rawMessages.map { m ->
            m.copy(outgoingByUser = m.sender.trim().lowercase(Locale.ROOT) in normalizedUsers)
        }

        for (msg in authored) {
            if (isMediaPlaceholder(msg.text)) {
                skippedMedia++
                pendingIncoming = null
                continue
            }
            if (msg.isSystem || isSystemText(msg.text)) {
                skippedSystem++
                pendingIncoming = null
                continue
            }
            if (msg.outgoingByUser) {
                val incoming = pendingIncoming
                if (incoming == null) {
                    skippedUnpaired++
                    continue
                }
                pendingIncoming = null
                // Conservative: sensitive content on either side is never learned from.
                if (SensitiveContentFilter.isSensitive(incoming.text) || SensitiveContentFilter.isSensitive(msg.text)) {
                    skippedSensitive++
                    continue
                }
                pairs += ImportPair(
                    incomingText = incoming.text,
                    replyText = msg.text,
                    incomingTimestampMs = incoming.timestampMs,
                    incomingIntent = IntentClassifier.classifyIncoming(incoming.text),
                )
            } else {
                pendingIncoming = msg
            }
        }
        return ImportResult(
            pairs = pairs,
            totalLines = lines.size,
            parsedMessages = parsed,
            skippedSystem = skippedSystem,
            skippedMedia = skippedMedia,
            skippedSensitive = skippedSensitive,
            skippedUnpaired = skippedUnpaired,
        )
    }

    private fun parseLine(line: String): ParsedChatMessage? {
        // [YYYY-MM-DD, HH:MM]
        RX_YMD_24H.matchEntire(line)?.let { m ->
            val g = m.groupValues
            buildMessage(month = g[2].toInt(), day = g[3].toInt(), year = g[1].toInt(),
                hour = g[4].toInt(), minute = g[5].toInt(), second = g[6].toIntOrNull(), rest = g[7])
                ?.let { return it }
        }
        // M/D/YY, h:mm AM/PM (WhatsApp Android default in many locales, incl. India)
        RX_MDY_12H.matchEntire(line)?.let { m ->
            val g = m.groupValues
            val month = g[1].toInt()
            val day = g[2].toInt()
            val hour = hour12(g[4].toInt(), g[7])
            if (month in 1..12 && day in 1..31) {
                buildMessage(month = month, day = day, year = normalizeYear(g[3]),
                    hour = hour, minute = g[5].toInt(), second = g[6].toIntOrNull(), rest = g[8])
                    ?.let { return it }
            }
        }
        // D/M/YY, HH:mm or h:mm AM/PM (WhatsApp Android 24-hour / bracketed variants)
        RX_DMY_24H.matchEntire(line)?.let { m ->
            val g = m.groupValues
            val hour = if (g[7].isNotBlank()) hour12(g[4].toInt(), g[7]) else g[4].toInt()
            buildMessage(month = g[2].toInt(), day = g[1].toInt(), year = normalizeYear(g[3]),
                hour = hour, minute = g[5].toInt(), second = g[6].toIntOrNull(), rest = g[8])
                ?.let { return it }
        }
        return null
    }

    private fun buildMessage(
        month: Int,
        day: Int,
        year: Int,
        hour: Int,
        minute: Int,
        second: Int?,
        rest: String,
    ): ParsedChatMessage? {
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) return null
        val fullYear = if (year < 100) 2000 + year else year
        var sender = ""
        var text = rest
        var isSystem = false
        val body = rest.trim()
        if (body.contains(": ")) {
            val m = SERVER_PREFIX.matchEntire(body)
            if (m != null) {
                sender = m.groupValues[1].trim()
                text = m.groupValues[2]
            }
        } else if (body.isNotEmpty()) {
            // No "Sender: " prefix → system message. Still detect an author if the
            // body is "<name> <system phrase>".
            val firstToken = body.substringBefore(' ')
            if (isSystemText(body)) {
                sender = firstToken
                text = body
                isSystem = true
            } else {
                text = body
            }
        } else {
            return null
        }
        val ts = timestampMillis(fullYear, month, day, hour, minute, second ?: 0)
        return ParsedChatMessage(
            timestampMs = ts,
            sender = sender,
            text = text.trim(),
            outgoingByUser = false,
            isSystem = isSystem,
        )
    }

    private fun hour12(hour: Int, amPm: String): Int {
        val h = hour % 12
        val pm = amPm.lowercase(Locale.ROOT).replace(".", "").startsWith("p")
        return if (pm) h + 12 else h
    }

    private fun normalizeYear(y: String): Int = if (y.length <= 2) y.toInt() + 2000 else y.toInt()

    private fun timestampMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long? =
        runCatching {
            val cal = java.util.Calendar.getInstance()
            cal.clear()
            cal.set(year, month - 1, day, hour, minute, second)
            cal.timeInMillis
        }.getOrNull()

    fun isSystemText(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return SYSTEM_MARKERS.any { lower.contains(it) }
    }

    fun isMediaPlaceholder(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT).trim()
        val media = listOf(
            "<media omitted>", "image omitted", "video omitted", "audio omitted", "sticker omitted",
            "gif omitted", "document omitted", "contact card omitted", "null", "<attached:",
        )
        if (media.any { lower == it || lower.startsWith(it) || lower.startsWith("<attached:") }) return true
        if (lower.startsWith("\u200eimage omitted") || lower.startsWith("\u200evideo omitted") ||
            lower.startsWith("\u200eaudio omitted") || lower.startsWith("\u200esticker omitted") ||
            lower.startsWith("\u200edocument omitted")
        ) return true
        if (lower.startsWith("media omitted") || lower == "<media omitted>") return true
        return false
    }

    /**
     * Assigns outgoing authorship: WhatsApp text exports have no "is from me"
     * marker, so AHuman asks the user to confirm which sender name is theirs.
     */
    fun rewriteWithUser(messages: List<ParsedChatMessage>, userSenderNames: Set<String>): List<ParsedChatMessage> {
        val normalized = userSenderNames.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        return messages.map { m ->
            m.copy(outgoingByUser = m.sender.trim().lowercase(Locale.ROOT) in normalized)
        }
    }

    /** All distinct sender names in a parsed file, for the "which one is you?" confirmation. */
    fun distinctSenders(content: String): List<String> {
        val lines = content.replace("\uFEFF", "").replace("\r\n", "\n").split('\n')
        val senders = LinkedHashSet<String>()
        for (line in lines) {
            val msg = parseLine(line.trimEnd()) ?: continue
            if (msg.sender.isNotBlank() && !msg.isSystem) senders += msg.sender
        }
        return senders.take(30).toList()
    }
}
