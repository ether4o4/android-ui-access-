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
        speech.finish("Dr. Lee paid 3.50. She left.")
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
