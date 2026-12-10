package com.ether4o4.odcm.voice

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import com.ether4o4.odcm.agent.AgentService
import com.ether4o4.odcm.agent.Conversation
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.shadows.ShadowTextToSpeech
import java.time.Duration
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveVoiceServiceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())
    private fun result(text: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
    private fun start() = Robolectric.buildService(LiveVoiceService::class.java).also {
        com.ether4o4.odcm.data.Settings(app).bundledVoice = false
        Conversation.initialize(app)
        Conversation.finish()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        it.create().startCommand(0, 1)
        val tts = ShadowTextToSpeech.getLastTextToSpeechInstance()
        tts.voice = Voice("am_michael", Locale.US, 400, 100, false, emptySet())
        shadowOf(tts).onInitListener.onInit(TextToSpeech.SUCCESS)
        main.idle()
    }
    @After fun cleanup() { LiveVoiceService.stop(); Conversation.finish() }

    @Test fun interruptDropsTheOwnedReplyAndResumesWithoutDispatchingAnotherCommand() {
        val controller = start()
        try {
            val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(first).triggerOnResults(result("Tell me a story"))
            main.idle()
            val service = controller.get()
            val old = shadowOf(service).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            LiveVoiceService.reply(old, "Once upon a time.")
            assertTrue(LiveVoiceService.interruptCurrentTurn())
            assertFalse(LiveVoiceService.interruptCurrentTurn())
            assertFalse(LiveVoiceService.ownsTurn(old))
            LiveVoiceService.reply(old, "Stale speech")
            LiveVoiceService.taskEnded(old)
            main.idleFor(Duration.ofMillis(151))
            val next = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            assertNotSame(first, next)
            assertTrue(LiveVoiceService.isRunning)
            assertNull(shadowOf(service).nextStartedService)
            shadowOf(next).triggerOnResults(result("Let's try something else"))
            main.idle()
            val replacement = shadowOf(service).nextStartedService
            assertEquals("Let's try something else", replacement.getStringExtra(AgentService.EXTRA_TASK))
            assertNotEquals(old, replacement.getStringExtra(AgentService.EXTRA_VOICE_TURN))
            assertNotEquals("Stale speech", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
        } finally { controller.destroy() }
    }

    @Test fun oldInterruptNotificationCannotStopTheNextTurn() {
        val controller = start()
        try {
            val service = controller.get()
            val manager = service.getSystemService(NotificationManager::class.java)
            shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(result("First message"))
            main.idle()
            val first = shadowOf(service).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            val action = shadowOf(manager).allNotifications.single { it.actions.any { action -> action.title == "Interrupt and listen" } }
                .actions.single { it.title == "Interrupt and listen" }
            val intent = shadowOf(action.actionIntent).savedIntent
            assertEquals(first, intent.data?.schemeSpecificPart)
            service.onStartCommand(intent, 0, 2)
            main.idleFor(Duration.ofMillis(151))
            shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(result("Second message"))
            main.idle()
            val second = shadowOf(service).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            service.onStartCommand(intent, 0, 3)
            assertTrue(LiveVoiceService.ownsTurn(second))
            assertNull(shadowOf(service).nextStartedService)
        } finally { controller.destroy() }
    }

    @Test fun oldStopNotificationCannotEndAReplacementSession() {
        fun stopIntent(service: LiveVoiceService): Intent {
            val manager = service.getSystemService(NotificationManager::class.java)
            val action = shadowOf(manager).allNotifications.flatMap { it.actions.orEmpty().toList() }
                .single { it.title == "Stop voice" }
            return shadowOf(action.actionIntent).savedIntent
        }
        val first = start()
        val oldStop = stopIntent(first.get())
        first.destroy()
        val next = start()
        try {
            next.get().onStartCommand(oldStop, 0, 2)
            assertTrue(LiveVoiceService.isRunning)
            next.get().onStartCommand(stopIntent(next.get()), 0, 3)
            assertFalse(LiveVoiceService.isRunning)
        } finally { next.destroy() }
    }

    @Test fun openGmailWithDisconnectedPhoneControlSpeaksSetupAndFinishesTheTurn() {
        val voice = start()
        try {
            val mic = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(mic).triggerOnResults(result("Open Gmail"))
            main.idle()
            val request = shadowOf(voice.get()).nextStartedService
            val agent = Robolectric.buildService(AgentService::class.java, request).create().startCommand(0, 1)
            try {
                main.idle()
                val reply = Conversation.state.value.messages.last()
                assertEquals("assistant", reply.role)
                assertTrue(reply.text.contains("Open Accessibility settings"))
                assertEquals(reply.text, shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
                assertFalse(Conversation.state.value.busy)
                main.idleFor(Duration.ofMillis(500))
                assertNotSame(mic, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            } finally { agent.destroy() }
        } finally { voice.destroy() }
    }

    @Test fun finalSpeechSendsOnceThenNextTurnWaitsForBothTaskAndPlayback() {
        val controller = start()
        try {
            val service = controller.get()
            val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            val mic = shadowOf(first)
            val intent = mic.lastRecognizerIntent
            assertEquals(700L, intent.getLongExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, -1))
            assertFalse(intent.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
            mic.triggerOnPartialResults(result("Hello")); main.idle()
            assertNull(shadowOf(service).nextStartedService)
            mic.triggerOnResults(result("Hello Capo")); main.idle()
            val request = shadowOf(service).nextStartedService
            assertEquals("Hello Capo", request.getStringExtra(AgentService.EXTRA_TASK))
            val token = request.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            assertTrue(request.getBooleanExtra(AgentService.EXTRA_SPEAK_REPLY, false))
            assertTrue(mic.isDestroyed)
            mic.triggerOnResults(result("Duplicate")); main.idle()
            assertNull(shadowOf(service).nextStartedService)
            LiveVoiceService.reply(token, "Hello back")
            main.idle() // Simulate full playback, but task is still running.
            main.idleFor(Duration.ofSeconds(1))
            assertSame(first, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            LiveVoiceService.taskEnded(token)
            main.idleFor(Duration.ofMillis(149))
            assertSame(first, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            main.idleFor(Duration.ofMillis(1))
            assertNotSame(first, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            assertFalse(shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isDestroyed)
            assertEquals("Hello back", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
        } finally { controller.destroy() }
    }

    @Test fun taskFinishingBeforeAudioCannotRestartMicUntilPlaybackCompletes() {
        val controller = start()
        try {
            val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(first).triggerOnResults(result("Hello")); main.idle()
            val token = shadowOf(controller.get()).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            LiveVoiceService.reply(token, "Response")
            LiveVoiceService.taskEnded(token)
            assertSame(first, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            assertTrue(shadowOf(first).isDestroyed)
            main.idleFor(Duration.ofMillis(500))
            assertNotSame(first, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        } finally { controller.destroy() }
    }

    @Test fun stopInvalidatesLateTranscriptsRepliesAndQueuedResume() {
        val controller = start()
        try {
            val mic = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            mic.triggerOnResults(result("First")); main.idle()
            val token = shadowOf(controller.get()).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            LiveVoiceService.stop()
            LiveVoiceService.reply(token, "Must not speak")
            LiveVoiceService.taskEnded(token)
            mic.triggerOnResults(result("Must not send"))
            main.idleFor(Duration.ofSeconds(1))
            assertFalse(LiveVoiceService.isRunning)
            assertFalse(LiveVoiceService.ownsTurn(token))
            assertNull(shadowOf(controller.get()).nextStartedService)
            assertNull(shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
            assertTrue(mic.isDestroyed)
        } finally { controller.destroy() }
    }

    @Test fun nextConversationTurnIgnoresRepliesAndCompletionFromThePreviousTurn() {
        val controller = start()
        try {
            val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(first).triggerOnResults(result("Hello")); main.idle()
            val firstToken = shadowOf(controller.get()).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            LiveVoiceService.reply(firstToken, "Hello back")
            LiveVoiceService.taskEnded(firstToken)
            main.idleFor(Duration.ofMillis(500))
            assertFalse(LiveVoiceService.ownsTurn(firstToken))

            val second = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            assertNotSame(first, second)
            shadowOf(second).triggerOnResults(result("Tell me more")); main.idle()
            val secondToken = shadowOf(controller.get()).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            assertNotEquals(firstToken, secondToken)
            LiveVoiceService.reply(firstToken, "Late first reply")
            LiveVoiceService.taskEnded(firstToken)
            main.idleFor(Duration.ofSeconds(1))
            assertEquals("Hello back", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
            assertTrue(LiveVoiceService.ownsTurn(secondToken))
            assertSame(second, ShadowSpeechRecognizer.getLatestSpeechRecognizer())

            LiveVoiceService.reply(secondToken, "Here is more")
            LiveVoiceService.taskEnded(secondToken)
            main.idleFor(Duration.ofMillis(500))
            assertEquals("Here is more", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
            assertNotSame(second, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        } finally { controller.destroy() }
    }

    @Test fun agentDeadlineExplanationCanSpeakBeforeTheWatchdogAndContinueConversation() {
        val controller = start()
        try {
            val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(first).triggerOnResults(result("Help me with this")); main.idle()
            val firstToken = shadowOf(controller.get()).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            main.idleFor(Duration.ofMinutes(10))
            assertTrue(LiveVoiceService.isRunning)
            assertTrue(LiveVoiceService.ownsTurn(firstToken))

            val explanation = "I couldn't finish this reply within the time limit. Please try again."
            LiveVoiceService.reply(firstToken, explanation)
            LiveVoiceService.taskEnded(firstToken)
            main.idleFor(Duration.ofMillis(500))
            assertEquals(explanation, shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
            val second = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            assertNotSame(first, second)
            assertFalse(shadowOf(second).isDestroyed)

            shadowOf(second).triggerOnResults(result("Let's just talk")); main.idle()
            val secondToken = shadowOf(controller.get()).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            // Pass the first turn's watchdog deadline while the second turn is pending.
            main.idleFor(Duration.ofMinutes(1))
            assertTrue(LiveVoiceService.ownsTurn(secondToken))
            LiveVoiceService.reply(secondToken, "Of course. What's on your mind?")
            LiveVoiceService.taskEnded(secondToken)
            main.idleFor(Duration.ofMillis(500))
            assertEquals("Of course. What's on your mind?", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
            assertNotSame(second, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        } finally { controller.destroy() }
    }

    @Test fun missingAgentCompletionEndsAtElevenMinutesAndRejectsLateReplies() {
        val controller = start()
        try {
            val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(first).triggerOnResults(result("Hello")); main.idle()
            val token = shadowOf(controller.get()).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            main.idleFor(Duration.ofMinutes(10).plusSeconds(59))
            assertTrue(LiveVoiceService.isRunning)
            assertTrue(LiveVoiceService.ownsTurn(token))
            main.idleFor(Duration.ofSeconds(1))
            assertFalse(LiveVoiceService.isRunning)
            assertFalse(LiveVoiceService.ownsTurn(token))
            assertTrue(shadowOf(first).isDestroyed)
            assertTrue(shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).isShutdown)

            LiveVoiceService.reply(token, "Late reply must not speak")
            LiveVoiceService.taskEnded(token)
            main.idleFor(Duration.ofSeconds(1))
            assertSame(first, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            assertNull(shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
            assertNull(shadowOf(controller.get()).nextStartedService)
        } finally { controller.destroy() }
    }

    @Test fun intermediateReplyDoesNotExtendTheAgentCompletionWatchdog() {
        val controller = start()
        try {
            val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(first).triggerOnResults(result("Check this")); main.idle()
            val token = shadowOf(controller.get()).nextStartedService.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
            main.idleFor(Duration.ofMinutes(10))
            LiveVoiceService.reply(token, "Still checking")
            main.idle()
            assertEquals("Still checking", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
            assertTrue(LiveVoiceService.ownsTurn(token))
            main.idleFor(Duration.ofMinutes(1))
            assertFalse(LiveVoiceService.isRunning)
            assertFalse(LiveVoiceService.ownsTurn(token))
            assertSame(first, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        } finally { controller.destroy() }
    }

    @Test fun emptySpeechRetriesAreBoundedAndNeverCallTheModel() {
        val controller = start()
        try {
            repeat(3) {
                shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                main.idleFor(Duration.ofSeconds(1))
            }
            assertFalse(LiveVoiceService.isRunning)
            assertNull(shadowOf(controller.get()).nextStartedService)
        } finally { controller.destroy() }
    }

    @Test fun screenOffEndsTheMicrophoneSession() {
        val controller = start()
        try {
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)); main.idle()
            assertFalse(LiveVoiceService.isRunning)
            assertTrue(shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isDestroyed)
        } finally { controller.destroy() }
    }

    @Test fun stoppedSessionCannotExecuteAnAlreadyQueuedAgentIntent() {
        val controller = start()
        try {
            shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(result("Go home")); main.idle()
            val queued = shadowOf(controller.get()).nextStartedService
            LiveVoiceService.stop()
            val before = Conversation.state.value.messages
            val agent = Robolectric.buildService(AgentService::class.java, queued).create().startCommand(0, 1)
            assertEquals(before, Conversation.state.value.messages)
            agent.destroy()
        } finally { controller.destroy() }
    }

    @Test fun revokedPermissionNeverStartsRecognition() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val controller = Robolectric.buildService(LiveVoiceService::class.java).create().startCommand(0, 1)
        try {
            assertFalse(LiveVoiceService.isRunning)
            assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        } finally { controller.destroy() }
    }
}
