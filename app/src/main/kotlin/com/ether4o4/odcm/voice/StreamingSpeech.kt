package com.ether4o4.odcm.voice

/** Main-thread buffer for a single model reply. Keep punctuation with the spoken phrase. */
internal class StreamingSpeech(private val speak: (String) -> Unit) {
    var hasReceivedText = false
        private set
    private val pending = StringBuilder()
    private val submitted = StringBuilder()

    val hasSpoken get() = submitted.isNotEmpty()

    fun append(delta: String, emit: Boolean = true) {
        hasReceivedText = true
        pending.append(delta)
        if (!emit) return
        while (true) {
            val text = pending.toString()
            val boundary = sentence.findAll(text.take(MAX_CHUNK + 1)).firstOrNull { match ->
                val period = match.range.first
                match.range.last < MAX_CHUNK &&
                    (text[period] != '.' || !abbreviation.containsMatchIn(text.substring(0, period)))
            }?.range?.last?.plus(1)
            val end = boundary ?: if (text.length > MAX_CHUNK) {
                text.lastIndexOf(' ', MAX_CHUNK).takeIf { it > 0 }
                    ?: (MAX_CHUNK - if (text[MAX_CHUNK - 1].isHighSurrogate()) 1 else 0)
            } else return
            val phrase = pending.substring(0, end)
            pending.delete(0, end)
            if (phrase.isNotBlank()) {
                if (!hasSpoken) submitted.append(phrase.trimStart()) else submitted.append(phrase)
                speak(phrase.trim())
            } else if (hasSpoken) submitted.append(phrase)
        }
    }

    fun finish(text: String) {
        val prefix = submitted.toString().trimEnd()
        val remaining = when {
            prefix.isEmpty() -> text
            text.startsWith(prefix) -> text.drop(prefix.length)
            else -> return
        }
        if (remaining.isNotBlank()) speak(remaining.trim())
    }

    private companion object {
        const val MAX_CHUNK = 180
        val sentence = Regex("""[.!?]+["”’)]*(?=\s)|\n""")
        val abbreviation = Regex("""(?:\b(?:Mr|Mrs|Ms|Dr|Prof|Sr|Jr|St|vs|etc)|\b[A-Za-z])$""", RegexOption.IGNORE_CASE)
    }
}
