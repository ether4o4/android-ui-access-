package com.ether4o4.odcm.ui

import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.View
import android.widget.Button
import com.ether4o4.odcm.data.Settings
import com.ether4o4.odcm.voice.BundledSpeaker
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceSettingsTest {
    @Test fun pickingAVoiceUpdatesThePreviewAndSurvivesSwitchingToAndroidAndBack() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            val picker = activity.buttonNamed("Choose voice · ${BundledSpeaker.HEART.displayName}")
            picker.performClick()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            val speakers = BundledSpeaker.entries
            assertEquals(speakers.map { it.displayName }, shadowOf(dialog).items.toList())
            shadowOf(dialog).clickOnItem(speakers.indexOf(BundledSpeaker.BELLA))
            assertEquals(BundledSpeaker.BELLA, Settings(activity).bundledSpeaker)
            val preview = activity.buttonNamed("Preview ${BundledSpeaker.BELLA.displayName}")
            val toggle = activity.buttonNamed("Use built-in offline voice")
            toggle.performClick()
            assertFalse(Settings(activity).bundledVoice)
            assertEquals(View.GONE, picker.visibility)
            assertEquals("Preview Android voice", preview.text.toString())
            toggle.performClick()
            assertTrue(Settings(activity).bundledVoice)
            assertEquals(View.VISIBLE, picker.visibility)
            assertEquals("Preview ${BundledSpeaker.BELLA.displayName}", preview.text.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun openingPacePickerPreservesCustomRateAndSelectingPresetPersistsIt() {
        val settings = Settings(RuntimeEnvironment.getApplication())
        settings.bundledVoiceSpeed = 1.17f
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            val pace = activity.buttonNamed("Speaking pace · 1.17×")
            pace.performClick()
            val first = ShadowAlertDialog.getLatestAlertDialog()
            assertEquals(-1, first.listView.checkedItemPosition)
            first.dismiss()
            assertEquals(1.17f, settings.bundledVoiceSpeed, 0f)
            pace.performClick()
            shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(2)
            assertEquals(1.06f, Settings(activity).bundledVoiceSpeed, 0f)
            val toggle = activity.buttonNamed("Use built-in offline voice")
            toggle.performClick()
            assertEquals(View.GONE, pace.visibility)
            toggle.performClick()
            assertEquals(View.VISIBLE, pace.visibility)
            assertEquals("Speaking pace · Brisk · 1.06×", pace.text.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun androidPreviewPlaysTheSampleAndReturnsToReady() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            activity.buttonNamed("Use built-in offline voice").performClick()
            val preview = activity.buttonNamed("Preview Android voice")
            preview.performClick()
            val tts = ShadowTextToSpeech.getLastTextToSpeechInstance()
            tts.voice = Voice("test-offline", Locale.US, 400, 100, false, emptySet())
            shadowOf(tts).onInitListener.onInit(TextToSpeech.SUCCESS)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("Hey, what do you want to do next?", shadowOf(tts).lastSpokenText)
            assertTrue(shadowOf(tts).isShutdown)
            assertEquals("Preview Android voice", preview.text.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun previewCanBeStoppedWhilePreparingAndClosesOnPause() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        activity.buttonNamed("Use built-in offline voice").performClick()
        val preview = activity.buttonNamed("Preview Android voice")
        preview.performClick()
        val first = ShadowTextToSpeech.getLastTextToSpeechInstance()
        assertEquals("Stop preview", preview.text.toString())
        preview.performClick()
        assertTrue(shadowOf(first).isShutdown)
        assertEquals("Preview Android voice", preview.text.toString())
        preview.performClick()
        val second = ShadowTextToSpeech.getLastTextToSpeechInstance()
        assertNotSame(first, second)
        controller.pause().stop().destroy()
        assertTrue(shadowOf(second).isShutdown)
    }

    private fun MainActivity.buttonNamed(text: String): Button {
        val matches = ArrayList<View>()
        window.decorView.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
        return matches.filterIsInstance<Button>().single { it.text.toString() == text }
    }
}
