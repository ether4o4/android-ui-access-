package com.ether4o4.odcm.voice

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale

/** Main-thread listener for two spoken controls during private headset playback. Android owns mic routing. */
internal class HeadsetInterruptionListener(
    private val context: Context,
    private val headsetOutputId: () -> Int?,
    private val onInterrupt: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var watching = false
    private var unavailable = false
    private var recognizer: SpeechRecognizer? = null
    private var recordingRoute: Int? = null
    private var retryAt = 0L
    private var echoTail = ""
    private var replySaysWait = false
    private var replySaysStop = false

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (removed.any { it.id == recordingRoute }) releaseRecognizer()
        }
    }
    private val checkRoute = object : Runnable {
        override fun run() {
            if (!watching || unavailable) return
            val route = headsetOutputId()
            if (recordingRoute != route) releaseRecognizer()
            if (route != null && recognizer == null && SystemClock.uptimeMillis() >= retryAt) start(route)
            if (watching && !unavailable) main.postDelayed(this, 150)
        }
    }

    fun watch(text: String) {
        if (unavailable) return
        // The voice may queue a word or a spelled-out name across two streamed chunks.
        val normalized = echoTail + compact(text)
        replySaysWait = replySaysWait || "wait" in normalized || "weight" in normalized
        replySaysStop = replySaysStop || "stop" in normalized
        echoTail = normalized.takeLast(12)
        if (watching) return
        if (Build.VERSION.SDK_INT < 31 || !runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)) {
            unavailable = true
            return
        }
        try {
            audio.registerAudioDeviceCallback(devices, main)
            watching = true
            checkRoute.run()
        } catch (_: Exception) { disable() }
    }

    fun stop() {
        disable()
        unavailable = false
        retryAt = 0L
        echoTail = ""
        replySaysWait = false
        replySaysStop = false
    }

    private fun disable() {
        unavailable = true
        if (watching) audio.unregisterAudioDeviceCallback(devices)
        watching = false
        main.removeCallbacks(checkRoute)
        releaseRecognizer()
    }

    private fun releaseRecognizer() {
        val old = recognizer
        recognizer = null
        recordingRoute = null
        if (old != null) {
            runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
    }

    private fun start(route: Int) {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            val attempt = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer = attempt
            recordingRoute = route
            attempt.setRecognitionListener(object : RecognitionListener {
                private var speechBeganAt: Long? = null

                override fun onResults(results: Bundle?) {
                    if (unavailable || recognizer !== attempt) return
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    val control = when (compact(text)) {
                        "wait" -> !replySaysWait
                        "heyodcmstop" -> !replySaysStop
                        else -> false
                    }
                    if (control && headsetOutputId() == route) {
                        speechBeganAt?.let {
                            Log.d("ODCMVoice", "headset_speech_start_to_interrupt_ms=${SystemClock.elapsedRealtime() - it}")
                        }
                        unavailable = true
                        try { onInterrupt() } finally { disable() }
                    } else retry()
                }
                override fun onError(error: Int) {
                    if (recognizer !== attempt) return
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> retry()
                        else -> disable()
                    }
                }
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() { speechBeganAt = SystemClock.elapsedRealtime() }
                override fun onEndOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            attempt.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                // Both commands are short. Engines may ignore this end-of-speech hint.
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 450L)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1))
        } catch (_: Exception) { disable() }
    }

    private fun retry() {
        releaseRecognizer()
        retryAt = SystemClock.uptimeMillis() + 500
    }

    private fun compact(text: String) = text.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}
