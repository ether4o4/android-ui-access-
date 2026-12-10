package com.ether4o4.odcm.voice

import android.os.Bundle
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HeadsetInterruptionListenerTest {
    private val main get() = shadowOf(Looper.getMainLooper())
    private val latest get() = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
    private var route: Int? = 7
    private var interrupted = 0
    private val listener = HeadsetInterruptionListener(RuntimeEnvironment.getApplication(), { route }, { interrupted++ })

    @After fun stop() { listener.stop() }

    private fun watch(text: String) {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        listener.watch(text)
        main.idle()
    }

    private fun result(vararg choices: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, ArrayList(choices.toList()))
    }

    @Test fun startsOnlyAfterPrivatePlaybackAndAcceptsAnExactFinalControlOnce() {
        route = null
        watch("Your message is ready.")
        main.idleFor(Duration.ofSeconds(1))
        assertNull(latest)
        route = 7
        main.idleFor(Duration.ofMillis(200))
        val mic = shadowOf(latest)
        assertTrue(mic.lastRecognizerIntent.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
        assertFalse(mic.lastRecognizerIntent.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        mic.triggerOnPartialResults(result("wait"))
        assertEquals(0, interrupted)
        mic.triggerOnResults(result("Wait!"))
        assertEquals(1, interrupted)
        assertTrue(mic.isDestroyed)
        mic.triggerOnResults(result("Wait!"))
        assertEquals(1, interrupted)
        main.idleFor(Duration.ofSeconds(1))
        assertTrue(shadowOf(latest).isDestroyed)
    }

    @Test fun echoesAcrossChunkBoundariesAndArbitraryCommandsCannotInterrupt() {
        watch("Please wa")
        listener.watch("it for me.")
        shadowOf(latest).triggerOnResults(result("Wait"))
        assertEquals(0, interrupted)
        main.idleFor(Duration.ofSeconds(1))
        shadowOf(latest).triggerOnResults(result("Wait and open Gmail", "wait"))
        assertEquals(0, interrupted)
        main.idleFor(Duration.ofSeconds(1))
        shadowOf(latest).triggerOnResults(result("Hey O.D.C.M., stop."))
        assertEquals(1, interrupted)
    }

    @Test fun aQuotedStopControlDoesNotInterrupt() {
        watch("You can say hey O D C M, st")
        listener.watch("op.")
        shadowOf(latest).triggerOnResults(result("Hey ODCM stop"))
        assertEquals(0, interrupted)
        main.idleFor(Duration.ofSeconds(1))
        shadowOf(latest).triggerOnResults(result("wait"))
        assertEquals(1, interrupted)
    }

    @Test fun aRouteChangeBeforeTheNextPollRejectsTheFinalAndDropsTheOldRecognizer() {
        watch("Your message is ready.")
        val old = shadowOf(latest)
        route = 8
        old.triggerOnResults(result("wait"))
        assertEquals(0, interrupted)
        assertTrue(old.isDestroyed)
        main.idleFor(Duration.ofSeconds(1))
        old.triggerOnResults(result("wait"))
        assertEquals(0, interrupted)
        shadowOf(latest).triggerOnResults(result("wait"))
        assertEquals(1, interrupted)
    }

    @Test fun losingPrivatePlaybackReleasesTheMicAndStoppingDropsLateResults() {
        watch("Here is the answer.")
        val old = shadowOf(latest)
        route = null
        main.idleFor(Duration.ofMillis(200))
        assertTrue(old.isDestroyed)
        old.triggerOnResults(result("wait"))
        assertEquals(0, interrupted)
        route = 7
        main.idleFor(Duration.ofMillis(200))
        val current = shadowOf(latest)
        assertNotSame(old, current)
        listener.stop()
        current.triggerOnResults(result("Wait!"))
        assertEquals(0, interrupted)
    }

    @Test fun missingLocalRecognitionHasNoNetworkFallback() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        listener.watch("Here's the answer.")
        main.idleFor(Duration.ofSeconds(1))
        assertNull(latest)
    }

    @Test fun fatalCaptureErrorsLeaveTheControlInertUntilTheNextReply() {
        watch("Here's the answer.")
        val mic = shadowOf(latest)
        mic.triggerOnError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        listener.watch("There is more.")
        main.idleFor(Duration.ofSeconds(2))
        assertSame(mic, shadowOf(latest))
        assertTrue(mic.isDestroyed)
        assertEquals(0, interrupted)
    }
}
