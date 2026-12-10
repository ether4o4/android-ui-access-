package com.ether4o4.odcm.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong

internal data class VoicePcm(val samples: FloatArray, val sampleRate: Int)
internal interface VoiceSynthesizer {
    fun prepare()
    fun generate(text: String): VoicePcm
    fun close()
}
internal interface VoicePlayer {
    val headsetOutputId: Int? get() = null
    /** Enqueue PCM on the playback worker, keeping the stream open for the next chunk. */
    fun write(pcm: VoicePcm, current: () -> Boolean, onFirstFrame: (Long) -> Unit)
    /** Release the stream after its last frame plays. A newer chunk may interrupt this wait. */
    fun drain(current: () -> Boolean)
    fun stop()
}

/** Main-thread controller with one synthesis worker and one FIFO playback worker. */
internal class BundledVoiceOutput(
    context: Context,
    private val onIdle: () -> Unit,
    private val onFailure: (String) -> Unit,
    private val synth: VoiceSynthesizer = KokoroVoice(context),
    private val player: VoicePlayer = PcmVoicePlayer(),
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
    private val playback: ExecutorService = Executors.newSingleThreadExecutor(),
    private val onFirstFrame: (Long) -> Unit = {},
) : SpeechOutput {
    private val handler = Handler(Looper.getMainLooper())
    private val generation = AtomicLong()
    private val failedGeneration = AtomicLong(-1)
    private val latestUtterance = AtomicLong()
    // Bound decoded audio to the playing chunk and one chunk of lookahead.
    private val pcmSlots = Semaphore(2)
    private var closed = false
    private var pending = 0
    private var prepared = false // worker only
    private val audio = context.getSystemService(AudioManager::class.java)
    private var hasFocus = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(voiceAttributes()).setOnAudioFocusChangeListener { change ->
            if (change < 0 && isBusy) fail("Voice interrupted by another audio app. Tap the mic to reconnect.")
        }.build()
    private val timeout = Runnable { fail("Offline voice took too long. Tap the mic to retry, or select Android voice in ODCM settings.") }
    override val isBusy get() = pending > 0
    override val headsetOutputId: Int?
        get() = if (isBusy && isCurrent(generation.get())) player.headsetOutputId else null

    override fun prepare(callback: () -> Unit) {
        if (closed) return
        val token = generation.get()
        armTimeout()
        worker.execute {
            if (!isCurrent(token)) return@execute
            try {
                ensurePrepared()
                handler.post {
                    if (!closed && isCurrent(token)) {
                        if (!isBusy) handler.removeCallbacks(timeout)
                        callback()
                    }
                }
            } catch (e: Throwable) { reportFailure(token, e) }
        }
    }

    override fun speak(text: String) {
        if (closed || text.isBlank()) return
        if (!hasFocus) {
            hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!hasFocus) { fail("Another app is using audio. Finish that audio session, then tap the mic."); return }
        }
        pending++
        val utterance = latestUtterance.incrementAndGet()
        val token = generation.get()
        armTimeout()
        val queuedAt = SystemClock.elapsedRealtime()
        worker.execute {
            val current = { isCurrent(token) }
            if (!current()) return@execute
            try {
                ensurePrepared()
                val chunks = chunks(text)
                for ((index, chunk) in chunks.withIndex()) {
                    if (!current()) break
                    pcmSlots.acquire()
                    var handedOff = false
                    try {
                        if (!current()) break
                        val start = SystemClock.elapsedRealtime()
                        handler.post { if (!closed && current()) armTimeout() }
                        val pcm = synth.generate(chunk)
                        if (!current()) break
                        val ready = SystemClock.elapsedRealtime()
                        Log.d("ODCMVoice", "queue_to_synthesis_ms=${start - queuedAt} synthesis_ms=${ready - start}")
                        playback.execute {
                            try {
                                if (current()) {
                                    val playing = SystemClock.elapsedRealtime()
                                    Log.d("ODCMVoice", "queue_to_playback_ms=${playing - queuedAt} pcm_wait_ms=${playing - ready}")
                                    player.write(pcm, current) { elapsed ->
                                        handler.post { if (!closed && current()) onFirstFrame(elapsed) }
                                    }
                                    if (current() && index == chunks.lastIndex) {
                                        if (latestUtterance.get() == utterance) {
                                            player.drain { current() && latestUtterance.get() == utterance }
                                        }
                                        reportCompletion(token)
                                    }
                                }
                            } catch (e: Throwable) {
                                reportFailure(token, e)
                            } finally {
                                pcmSlots.release()
                            }
                        }
                        handedOff = true
                    } finally {
                        if (!handedOff) pcmSlots.release()
                    }
                }
            } catch (e: Throwable) { reportFailure(token, e) }
        }
    }

    private fun reportCompletion(token: Long) {
        handler.post {
            if (!closed && isCurrent(token)) {
                pending--
                if (!isBusy) { handler.removeCallbacks(timeout); releaseFocus(); onIdle() }
            }
        }
    }

    private fun ensurePrepared() {
        if (prepared) return
        val started = SystemClock.elapsedRealtime()
        synth.prepare()
        prepared = true
        Log.d("ODCMVoice", "prepare_ms=${SystemClock.elapsedRealtime() - started}")
    }
    private fun isCurrent(token: Long) = generation.get() == token && failedGeneration.get() != token

    private fun reportFailure(token: Long, error: Throwable) {
        failedGeneration.accumulateAndGet(token, ::maxOf)
        handler.post {
            if (!closed && generation.get() == token)
                fail("Offline voice failed (${error.javaClass.simpleName}). Try Android voice in ODCM settings.")
        }
    }
    private fun armTimeout() { handler.removeCallbacks(timeout); handler.postDelayed(timeout, 120_000) }
    private fun releaseFocus() { if (hasFocus) { hasFocus = false; audio.abandonAudioFocusRequest(focus) } }
    private fun fail(message: String) { if (!closed) { close(); onFailure(message) } }
    override fun stop() {
        generation.incrementAndGet()
        pending = 0
        handler.removeCallbacks(timeout)
        player.stop()
        releaseFocus()
    }
    override fun close() {
        if (closed) return
        closed = true
        stop()
        // Never free JNI state while synthesis is still using it.
        worker.execute {
            try { synth.close() } finally { playback.shutdown() }
        }
        worker.shutdown()
        handler.removeCallbacksAndMessages(null)
    }

    companion object {
        internal fun chunks(text: String): List<String> {
            val result = mutableListOf<String>()
            var remaining = text.trim()
            while (remaining.isNotEmpty()) {
                val limit = minOf(240, remaining.length)
                val end = if (limit == remaining.length) limit else {
                    val sentence = remaining.take(limit).lastIndexOfAny(charArrayOf('.', '!', '?', '\n'))
                    if (sentence >= 40) sentence + 1
                    else remaining.lastIndexOf(' ', limit - 1).takeIf { it > 0 } ?: limit
                }
                result.add(remaining.take(end))
                remaining = remaining.drop(end).trimStart()
            }
            return result
        }
    }
}

internal fun voiceAttributes(): AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
