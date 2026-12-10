package com.ether4o4.odcm.voice

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PcmVoicePlayerTest {
    private class Track : PcmTrack {
        override var headsetOutputId: Int? = 42
        override var playbackHead = 0
        override var legacyStartupFrames = 0
        val samples = mutableListOf<Float>()
        var maxWrite = 2
        var discarded: Boolean? = null
        override fun write(samples: FloatArray, offset: Int, count: Int): Int {
            check(discarded == null)
            val n = minOf(count, maxWrite)
            for (i in offset until offset + n) this.samples.add(samples[i])
            return n
        }

        override fun release(discard: Boolean) {
            check(discarded == null)
            discarded = discard
        }
    }

    @Test fun partialWritesUseOneTrackUntilEverySubmittedFramePlays() {
        val track = Track()
        var opens = 0
        var waits = 0L
        val heard = mutableListOf<Long>()
        val player = PcmVoicePlayer({ opens++; track }, { waits }, {
            assertNull(track.discarded)
            waits++
            track.playbackHead++
        })
        player.write(VoicePcm(floatArrayOf(.1f, .2f, .3f), 24000), { true }, heard::add)
        assertEquals(42, player.headsetOutputId)
        player.write(VoicePcm(floatArrayOf(.4f, .5f), 24000), { true }, heard::add)
        assertEquals(1, opens)
        assertEquals(0L, waits)
        assertEquals(listOf(.1f, .2f, .3f, .4f, .5f), track.samples)
        player.drain { true }
        assertEquals(5L, waits)
        assertEquals(listOf(1L), heard)
        assertEquals(false, track.discarded)
        assertNull(player.headsetOutputId)
    }

    @Test fun legacyShortStreamFillsAtFinalDrainAndWaitsForPlaybackHead() {
        val track = Track().apply { legacyStartupFrames = 5 }
        var waits = 0L
        val player = PcmVoicePlayer({ track }, { waits }, {
            assertTrue(++waits <= 8)
            if (track.samples.size >= track.legacyStartupFrames) track.playbackHead++
        })
        player.write(VoicePcm(floatArrayOf(.3f), 24000), { true }, {})
        assertEquals(listOf(.3f), track.samples)
        player.drain { true }
        assertEquals(listOf(.3f, 0f, 0f, 0f, 0f), track.samples)
        assertEquals(5, track.playbackHead)
        assertEquals(false, track.discarded)
    }

    @Test fun cancellingLegacyShortDrainDoesNotWriteMorePadding() {
        val track = Track().apply { legacyStartupFrames = 12 }
        var current = true
        lateinit var player: PcmVoicePlayer
        player = PcmVoicePlayer({ track }, { 0L }, { current = false; player.stop() })
        player.write(VoicePcm(floatArrayOf(.3f), 24000), { current }, {})
        player.drain { current }
        // The fake track accepts two padding frames per write.
        assertEquals(listOf(.3f, 0f, 0f), track.samples)
        assertEquals(true, track.discarded)
    }

    @Test fun newChunkInterruptsDrainAndContinuesOnSameTrack() {
        val track = Track()
        var opens = 0
        var last = true
        val player = PcmVoicePlayer({ opens++; track }, { 0L }, { last = false })
        player.write(VoicePcm(floatArrayOf(.2f), 24000), { true }, {})
        player.drain { last }
        assertNull(track.discarded)
        player.write(VoicePcm(floatArrayOf(.3f), 24000), { true }, {})
        track.playbackHead = 2
        player.drain { true }
        assertEquals(1, opens)
        assertEquals(listOf(.2f, .3f), track.samples)
        assertEquals(false, track.discarded)
    }

    @Test fun rateChangeDrainsPreviousTrackBeforeOpeningNext() {
        val tracks = mutableListOf<Track>()
        val rates = mutableListOf<Int>()
        val player = PcmVoicePlayer({ pcm ->
            if (tracks.isNotEmpty()) assertEquals(false, tracks.last().discarded)
            rates.add(pcm.sampleRate)
            Track().also { tracks.add(it) }
        }, { 0L }, { tracks.last().playbackHead++ })
        player.write(VoicePcm(floatArrayOf(.1f), 24000), { true }, {})
        player.write(VoicePcm(floatArrayOf(.2f), 16000), { true }, {})
        assertEquals(listOf(24000, 16000), rates)
        assertNull(tracks.last().discarded)
        player.stop()
        assertEquals(true, tracks.last().discarded)
    }

    @Test fun cancellationDuringTrackCreationReleasesItBeforeAnyAudioIsWritten() {
        val track = Track()
        var current = true
        lateinit var player: PcmVoicePlayer
        player = PcmVoicePlayer({
            current = false
            player.stop()
            track
        }, { 0L }, { fail("Cancelled turn should not block") })
        player.write(VoicePcm(floatArrayOf(.1f), 24000), { current }, {})
        assertEquals(true, track.discarded)
        assertTrue(track.samples.isEmpty())
        assertNull(player.headsetOutputId)
    }

    @Test fun stopDiscardsBackpressuredTrackAndOldWriterCannotReachReplacement() {
        val tracks = mutableListOf<Track>()
        var oldTurn = true
        lateinit var player: PcmVoicePlayer
        player = PcmVoicePlayer({ Track().also { if (tracks.isEmpty()) it.maxWrite = 0; tracks.add(it) } },
            { 0L }, {
                oldTurn = false
                player.stop()
                assertNull(player.headsetOutputId)
                player.write(VoicePcm(floatArrayOf(.9f), 24000), { true }, {})
            })
        player.write(VoicePcm(floatArrayOf(.1f), 24000), { oldTurn }, {})
        assertEquals(true, tracks.first().discarded)
        assertTrue(tracks.first().samples.isEmpty())
        assertEquals(listOf(.9f), tracks.last().samples)
        assertNull(tracks.last().discarded)
        player.stop()
    }
}
