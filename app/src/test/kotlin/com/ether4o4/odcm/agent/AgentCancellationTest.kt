package com.ether4o4.odcm.agent

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import com.ether4o4.odcm.control.ControlService
import com.ether4o4.odcm.core.AutonomyLevel
import com.ether4o4.odcm.data.ModelProvider
import com.ether4o4.odcm.data.Settings
import com.ether4o4.odcm.voice.LiveVoiceService
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentCancellationTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())

    @Test fun stopBeforeServiceDeliveryInvalidatesQueuedTasksAndLearningButAllowsNewRequests() {
        AgentService.start(app, "Open Gmail")
        val oldTask = shadowOf(app).nextStartedService
        AgentService.learn(app)
        val oldLearn = shadowOf(app).nextStartedService
        AgentService.stopCurrent(app)

        AgentService.start(app, "Open Settings")
        val newTask = shadowOf(app).nextStartedService
        // Check the persisted fence independently of the in-memory SharedPreferences cache.
        val file = File(app.applicationInfo.dataDir, "shared_prefs/agent_dispatch.xml")
        val stored = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("long").item(0)
        assertEquals(newTask.getLongExtra("stop_revision", -1), stored.attributes.getNamedItem("value").nodeValue.toLong())
        assertNotEquals(oldTask.getLongExtra("stop_revision", 0), newTask.getLongExtra("stop_revision", -1))

        val controller = Robolectric.buildService(AgentService::class.java).create()
        try {
            val service = controller.get()
            val snapshot = Conversation.state.value
            val log = TaskLog.snapshot()
            service.onStartCommand(oldTask, 0, 1)
            assertNotNull(shadowOf(service).lastForegroundNotification)
            assertEquals(1, shadowOf(service).stopSelfResultId)
            service.onStartCommand(oldLearn, 0, 2)
            assertEquals(2, shadowOf(service).stopSelfResultId)
            assertEquals(snapshot, Conversation.state.value)
            assertEquals(log, TaskLog.snapshot())

            service.onStartCommand(newTask, 0, 3)
            assertEquals("Open Settings", Conversation.state.value.messages.last { it.role == "user" }.text)
        } finally { controller.destroy() }
    }

    @Test fun canceledApprovalCannotLaunchGmailOrConsumeTheNextTasksApproval() {
        val gmail = ComponentName("com.google.android.gm", "com.google.android.gm.GmailActivity")
        val calendar = ComponentName("com.google.android.calendar", "com.google.android.calendar.CalendarActivity")
        val packages = shadowOf(app.packageManager)
        for ((component, label) in listOf(gmail to "Gmail", calendar to "Calendar")) {
            packages.addActivityIfNotPresent(component).apply {
                exported = true
                applicationInfo.nonLocalizedLabel = label
            }
            packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            })
        }
        Settings(app).autonomy = AutonomyLevel.SUPERVISED
        val control = Robolectric.buildService(ControlService::class.java).create()
        ReflectionHelpers.callInstanceMethod<Void>(control.get(), "onServiceConnected")
        val agent = Robolectric.buildService(AgentService::class.java).create()
        try {
            AgentService.start(app, "Open Gmail")
            agent.get().onStartCommand(shadowOf(app).nextStartedService, 0, 1)
            awaitApproval()
            AgentService.stopCurrent(app)
            agent.get().onApproval(true)
            AgentService.start(app, "Open Calendar")
            agent.get().onStartCommand(shadowOf(app).nextStartedService, 0, 2)
            awaitApproval()
            assertNull(shadowOf(app).nextStartedActivity)
            agent.get().onApproval(true)
            main.idle()
            assertEquals(calendar, shadowOf(app).nextStartedActivity?.component)
            assertNull(shadowOf(app).nextStartedActivity)
        } finally {
            agent.destroy()
            control.destroy()
        }
    }

    private fun awaitApproval() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (Conversation.state.value.status != "Needs approval" && System.nanoTime() < deadline) {
            main.idle()
            Thread.sleep(10)
        }
        assertEquals("Needs approval", Conversation.state.value.status)
    }

    @Test fun voiceCancellationRequiresItsOwnTokenAndPreservesAnIndependentQueuedTask() {
        MockWebServer().use { server ->
            Settings(app).apply {
                provider = ModelProvider.CUSTOM
                model = "test-model"
                endpoint = server.url("/v1/chat/completions").toString()
                bundledVoice = false
            }
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            AgentService.start(app, "Open Settings")
            val stale = shadowOf(app).nextStartedService
            AgentService.stopCurrent(app)
            shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
            ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
            val voice = Robolectric.buildService(LiveVoiceService::class.java).create().startCommand(0, 1)
            val agent = Robolectric.buildService(AgentService::class.java).create()
            try {
                val mic = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
                mic.triggerOnResults(Bundle().apply {
                    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("Let's talk"))
                })
                main.idle()
                val spoken = shadowOf(app).nextStartedService
                val token = spoken.getStringExtra(AgentService.EXTRA_VOICE_TURN)!!
                agent.get().onStartCommand(spoken, 0, 1)
                assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                val activeNotification = shadowOf(agent.get()).lastForegroundNotification
                agent.get().onStartCommand(stale, 0, 2)
                assertSame(activeNotification, shadowOf(agent.get()).lastForegroundNotification)
                assertFalse(shadowOf(agent.get()).isStoppedBySelf)
                val independent = Intent(spoken)
                    .putExtra(AgentService.EXTRA_TASK, "Open Gmail")
                    .putExtra(AgentService.EXTRA_SPEAK_REPLY, false)
                    .apply { removeExtra(AgentService.EXTRA_VOICE_TURN) }
                agent.get().onStartCommand(independent, 0, 3)

                AgentService.cancelVoiceTurn("another-turn")
                assertTrue(Conversation.state.value.busy)
                assertNull(shadowOf(app).nextStartedService)

                AgentService.cancelVoiceTurn(token)
                main.idle()
                assertFalse(Conversation.state.value.busy)
                val deferred = shadowOf(app).nextStartedService
                assertEquals("Open Gmail", deferred.getStringExtra(AgentService.EXTRA_TASK))
                assertNull(deferred.getStringExtra(AgentService.EXTRA_VOICE_TURN))
            } finally {
                agent.destroy()
                voice.destroy()
                main.idle()
            }
        }
    }
}
