package me.thenano.yamibo.yamibo_app.model

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class TimeInfo(
    val text: String,
    val specialText: String? = null,
    val epoch: Long,
) {
    companion object {
        fun parse(rawText: String): TimeInfo {
            val dateMatch = Regex("""\d{4}-\d{1,2}-\d{1,2}(?: \d{1,2}:\d{1,2}(?::\d{1,2})?)?""").find(rawText)
            val dateText = dateMatch?.value ?: rawText
            val specialText = if (rawText != dateText) rawText else null
            val epoch = textToEpoch(dateText)
            return TimeInfo(text = dateText, specialText = specialText, epoch = epoch)
        }

        fun textToEpoch(text: String): Long {
            val parts = text.split("-", " ", ":")
            if (parts.size < 3) return 0L
            fun field(index: Int) = parts.getOrNull(index)?.padStart(2, '0') ?: "00"
            val date = "${parts[0]}-${field(1)}-${field(2)}"
            val time = "${field(3)}:${field(4)}:${field(5)}"
            return Instant.parseOrNull("${date}T$time+08:00")?.epochSeconds ?: 0L
        }
    }
}
