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
            val end = nextBoundary() ?: return
            val phrase = pending.substring(0, end)
            pending.delete(0, end)
            if (phrase.isNotBlank()) {
                if (!hasSpoken) submitted.append(phrase.trimStart()) else submitted.append(phrase)
                speak(phrase.trim())
            } else if (hasSpoken) submitted.append(phrase)
        }
    }

    private fun nextBoundary(): Int? {
        // Leave one character of lookahead so punctuation inside a token (e.g. 1,500.25)
        // or punctuation at the end of an unfinished delta doesn't trigger synthesis.
        val window = pending.take(MAX_CHUNK + 1).toString()
        val opening = !hasSpoken
        val target = if (opening) OPENING_TARGET else MAX_CHUNK
        for (match in punctuation.findAll(window)) {
            val mark = match.range.first
            val end = match.range.last + 1
            if (end > target) break
            when (window[mark]) {
                '.' -> if (abbreviation.containsMatchIn(window.substring(0, mark))) continue
                ',', ':', ';', '—', '–' -> if (!opening || mark < MIN_OPENING) continue
            }
            return end
        }
        // Limit the first inference even when the speaker uses a long, unpunctuated sentence.
        // Keep later chunks together for prosody while the first one is playing.
        if (pending.length <= target) return null
        for (end in target downTo (if (opening) MIN_OPENING else 1)) {
            if (isWordBoundary(window, end)) return end
        }
        if (opening) {
            for (end in (target + 1) until window.length) {
                if (isWordBoundary(window, end)) return end
            }
        }
        if (pending.length <= MAX_CHUNK) return null
        val lastSpace = window.indexOfLast { it.isWhitespace() }
        if (lastSpace > 0) return lastSpace
        return MAX_CHUNK - if (window[MAX_CHUNK - 1].isHighSurrogate()) 1 else 0
    }

    private fun isWordBoundary(text: String, end: Int) =
        text[end].isWhitespace() && !text[end - 1].isWhitespace() &&
            (text[end - 1] != '.' || !abbreviation.containsMatchIn(text.substring(0, end - 1)))

    fun finish(text: String) {
        val answer = text.trim()
        val prefix = submitted.toString().trimEnd()
        val remaining = when {
            prefix.isEmpty() -> answer
            answer.startsWith(prefix) -> answer.drop(prefix.length)
            else -> return
        }
        if (remaining.isNotBlank()) speak(remaining.trim())
    }

    private companion object {
        const val MAX_CHUNK = 180
        const val MIN_OPENING = 24
        const val OPENING_TARGET = 64
        val punctuation = Regex("""(?:[.!?]+|[,;:—–])["”’')\]]*(?=\s)|\n""")
        val abbreviation = Regex("""\b(?:Mr|Mrs|Ms|Dr|Prof|Sr|Jr|St|vs|etc|[A-Za-z])$""", RegexOption.IGNORE_CASE)
    }
}
