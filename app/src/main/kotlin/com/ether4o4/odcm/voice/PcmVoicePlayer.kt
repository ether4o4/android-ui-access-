package com.ether4o4.odcm.voice

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.util.Log

internal interface PcmTrack {
    val headsetOutputId: Int?
    val playbackHead: Int
    /** Effective upper bound on initial fill for platforms without setStartThresholdInFrames. */
    val legacyStartupFrames: Int get() = 0
    fun write(samples: FloatArray, offset: Int, count: Int): Int
    fun release(discard: Boolean)
}

/** One writer; stop() can arrive from the main thread between any two writes. */
internal class PcmVoicePlayer(
    private val openTrack: (VoicePcm) -> PcmTrack = ::openAndroidTrack,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val waitForProgress: () -> Unit = { Thread.sleep(5) },
) : VoicePlayer {
    private val lock = Any()
    private var active: Stream? = null
    private val silence by lazy { FloatArray(4096) }

    override val headsetOutputId get() = synchronized(lock) { active?.track?.headsetOutputId }

    private class Stream(val track: PcmTrack, val rate: Int, val started: Long, val onFirstFrame: (Long) -> Unit) {
        var written = 0L
        var played = 0L

        fun readHead(now: Long): Long {
            // Android exposes an unsigned 32-bit frame counter that wraps on a long stream.
            val raw = track.playbackHead.toLong()
            val advance = (raw - played) and 0xffff_ffffL
            if (played == 0L && advance > 0) {
                Log.d("ODCMVoice", "playback_to_first_frame_ms=${now - started}")
                onFirstFrame(now)
            }
            played += advance
            return played
        }
    }

    override fun write(pcm: VoicePcm, current: () -> Boolean, onFirstFrame: (Long) -> Unit) {
        if (!current()) return
        require(pcm.sampleRate > 0 && pcm.samples.isNotEmpty())
        val stream = streamFor(pcm, current, onFirstFrame) ?: return
        var offset = 0
        var lastProgress = now()
        while (offset < pcm.samples.size) {
            val count = minOf(4096, pcm.samples.size - offset)
            val written = synchronized(lock) {
                if (!current() || active !== stream) return
                stream.track.write(pcm.samples, offset, count).also {
                    check(it in 0..count) { "Audio write failed: $it" }
                    stream.written += it
                    stream.readHead(now())
                }
            }
            if (written > 0) {
                offset += written
                lastProgress = now()
            } else {
                check(now() - lastProgress < 15_000) { "Audio write timed out" }
                waitForProgress()
            }
        }
    }

    private fun streamFor(pcm: VoicePcm, current: () -> Boolean, onFirstFrame: (Long) -> Unit): Stream? {
        synchronized(lock) { active?.takeIf { it.rate == pcm.sampleRate }?.let { return it } }
        drain(current) // A sample-rate change needs a different AudioTrack.
        if (!current()) return null
        // Track initialization can block in Android. Stop can invalidate the turn while it runs.
        val start = now()
        val track = openTrack(pcm)
        return synchronized(lock) {
            if (current()) Stream(track, pcm.sampleRate, start, onFirstFrame).also { active = it }
            else { track.release(discard = true); null }
        }
    }

    override fun drain(current: () -> Boolean) {
        val stream = synchronized(lock) { active } ?: return
        var lastProgress = now()
        while (true) {
            synchronized(lock) {
                if (!current() || active !== stream) return
                val previous = stream.played
                if (stream.readHead(now()) >= stream.written) {
                    active = null
                    stream.track.release(discard = false)
                    return
                }
                if (stream.played > previous) lastProgress = now()
                // Android 11 may hold a short initial write until its effective buffer is full.
                // Pad only at final drain; queued real chunks normally fill the stream themselves.
                if (stream.played == 0L) {
                    val missing = stream.track.legacyStartupFrames - stream.written
                    if (missing > 0) {
                        val count = minOf(missing, silence.size.toLong()).toInt()
                        val written = stream.track.write(silence, 0, count)
                        check(written in 0..count) { "Audio padding write failed: $written" }
                        stream.written += written
                        if (written > 0) lastProgress = now()
                    }
                }
            }
            check(now() - lastProgress < 15_000) { "Audio drain timed out" }
            waitForProgress()
        }
    }

    override fun stop() {
        synchronized(lock) {
            val stream = active ?: return
            active = null
            stream.track.release(discard = true)
        }
    }
}

private fun openAndroidTrack(pcm: VoicePcm): PcmTrack {
    val minimum = AudioTrack.getMinBufferSize(pcm.sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
    check(minimum > 0) { "Unsupported audio format" }
    val track = AudioTrack.Builder().setAudioAttributes(voiceAttributes())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(pcm.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(maxOf(minimum, 16384)).setTransferMode(AudioTrack.MODE_STREAM).build()
    try {
        check(track.state == AudioTrack.STATE_INITIALIZED)
        if (Build.VERSION.SDK_INT >= 31) {
            track.setStartThresholdInFrames(minOf(track.bufferSizeInFrames, pcm.samples.size, 1024))
        }
        track.play()
    } catch (e: Throwable) {
        track.release()
        throw e
    }

    return object : PcmTrack {
        override val headsetOutputId: Int?
            get() {
                val device = track.routedDevice ?: return null
                return when (device.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET -> device.id
                    else -> null
                }
            }
        override val playbackHead get() = track.playbackHeadPosition
        override val legacyStartupFrames get() = if (Build.VERSION.SDK_INT < 31) track.bufferSizeInFrames else 0
        override fun write(samples: FloatArray, offset: Int, count: Int) =
            track.write(samples, offset, count, AudioTrack.WRITE_NON_BLOCKING)

        override fun release(discard: Boolean) {
            try {
                if (discard) {
                    runCatching { track.pause() }
                    runCatching { track.flush() }
                } else runCatching { track.stop() }
            } finally { track.release() }
        }
    }
}
