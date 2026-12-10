package com.ether4o4.odcm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingSpeechTest {
    @Test fun emitsCompleteSentenceBeforeFinishAndFlushesOnlyTheRemainder() {
        val phrases = mutableListOf<String>()
        val speech = StreamingSpeech(phrases::add)
        speech.append("  Dr.")
        speech.append(" Lee paid 3.")
        speech.append("50. ")
        assertEquals(listOf("Dr. Lee paid 3.50."), phrases)
        speech.append("She left")
        speech.finish("  Dr. Lee paid 3.50. She left. ")
        assertEquals(listOf("Dr. Lee paid 3.50.", "She left."), phrases)
    }

    @Test fun fallbackSpeaksFinalResponseAndPausePreservesItsPrefix() {
        val phrases = mutableListOf<String>()
        StreamingSpeech(phrases::add).finish("Complete response.")
        val speech = StreamingSpeech(phrases::add)
        speech.append("First. ", emit = false)
        speech.append("Second. ")
        speech.finish("First. Second.")
        assertEquals(listOf("Complete response.", "First.", "Second."), phrases)
    }

    @Test fun startsAtAnOpeningClauseAndKeepsTheRestOfTheSentenceTogether() {
        val phrases = mutableListOf<String>()
        val speech = StreamingSpeech(phrases::add)
        val first = "When the afternoon rain clears,"
        val tail = "we can walk to the park, get some tea, and head home."
        speech.append(first.dropLast(1))
        speech.append(",")
        assertTrue(phrases.isEmpty())
        speech.append(" ")
        assertEquals(listOf(first), phrases)
        speech.append(tail)
        speech.finish("$first $tail")
        assertEquals(listOf(first, tail), phrases)
    }

    @Test fun startsUnpunctuatedReplyAtAWordWhileTheTailIsStillArriving() {
        val phrases = mutableListOf<String>()
        val speech = StreamingSpeech(phrases::add)
        val start = "We can look at the list together and choose a time that works for everyone"
        val answer = "$start when we meet tomorrow."
        start.forEach { speech.append(it.toString()) }
        assertEquals(1, phrases.size)
        assertTrue(start.startsWith(phrases.first() + " "))
        assertTrue(phrases.first().length <= 64)
        speech.finish(answer) // Final result can arrive before all delta callbacks.
        assertEquals(answer, phrases.joinToString(" "))
    }

    @Test fun preservesNumbersAndTitlesAcrossSplitDeltas() {
        val phrases = mutableListOf<String>()
        val speech = StreamingSpeech(phrases::add)
        val first = "After Dr. Ye estimated the cost at 1,250.50,"
        first.forEach { speech.append(it.toString()) }
        assertTrue(phrases.isEmpty())
        speech.append(" ")
        assertEquals(listOf(first), phrases)
        speech.finish("$first everyone agreed.")
        assertEquals(listOf(first, "everyone agreed."), phrases)
    }

    @Test fun boundsLongPhrasesAtWordsAndNeverSplitsSurrogatePairs() {
        val phrases = mutableListOf<String>()
        val speech = StreamingSpeech(phrases::add)
        val text = ("a".repeat(179) + "😀" + " ").repeat(3).trim()
        speech.append(text)
        speech.finish(text)
        assertTrue(phrases.all { it.length <= 180 && !it.last().isHighSurrogate() && !it.first().isLowSurrogate() })
        assertEquals(text.replace(" ", ""), phrases.joinToString(""))
    }
}
