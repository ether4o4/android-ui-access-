package com.ether4o4.odcm.agent

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import com.ether4o4.odcm.control.ControlService
import com.ether4o4.odcm.core.AutonomyLevel
import com.ether4o4.odcm.data.ModelProvider
import com.ether4o4.odcm.data.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppLaunchFlowTest {
    @Test fun openGmailUsesLocalLauncherAfterSupervisedApprovalWithoutAnApiKey() {
        val app = RuntimeEnvironment.getApplication()
        val gmail = ComponentName("com.google.android.gm", "com.google.android.gm.GmailActivity")
        val packages = shadowOf(app.packageManager)
        packages.addActivityIfNotPresent(gmail).apply {
            exported = true
            applicationInfo.nonLocalizedLabel = "Gmail"
        }
        packages.addIntentFilterForActivity(gmail, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        })
        Settings(app).apply {
            autonomy = AutonomyLevel.SUPERVISED
            provider = ModelProvider.ANTHROPIC // Requires a key for any model request.
        }
        val control = Robolectric.buildService(ControlService::class.java).create()
        ReflectionHelpers.callInstanceMethod<Void>(control.get(), "onServiceConnected")
        val request = Intent(app, AgentService::class.java).putExtra(AgentService.EXTRA_TASK, "Open Gmail")
        val agent = Robolectric.buildService(AgentService::class.java, request).create()
        try {
            agent.startCommand(0, 1)
            val main = shadowOf(Looper.getMainLooper())
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (Conversation.state.value.status != "Needs approval" && System.nanoTime() < deadline) {
                main.idle()
                Thread.sleep(10) // Let the TaskRunner's IO screen/guide reads finish.
            }
            assertEquals("Needs approval", Conversation.state.value.status)
            assertNull(shadowOf(app).nextStartedActivity)

            agent.get().onApproval(true)
            main.idle()
            val launched = shadowOf(app).nextStartedActivity
            assertNotNull("Expected Android to receive the Gmail launcher intent", launched)
            assertEquals(gmail, launched.component)
            assertEquals(Intent.ACTION_MAIN, launched.action)
            assertTrue(launched.hasCategory(Intent.CATEGORY_LAUNCHER))
        } finally {
            agent.destroy()
            control.destroy()
        }
    }
}
