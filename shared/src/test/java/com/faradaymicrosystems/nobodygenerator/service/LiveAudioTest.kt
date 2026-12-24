package com.faradaymicrosystems.nobodygenerator.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveAudioTest {
    @Test fun lengthComesFromBytesAtConstantBitrate() {
        // 64 kbit/s = 8 bytes per millisecond
        assertEquals(10_000, LiveAudio("t", File("a.mp3"), File(".p"), 80_000).availableMs)
    }

    @Test fun readsFromTheFinalFileOnceDone() {
        val a = LiveAudio("t", File("a.mp3"), File(".p"), 1)
        assertEquals(File(".p"), a.source)
        assertEquals(File("a.mp3"), a.copy(done = true).source)
    }

    @Test fun startsQuicklyThenWaitsLongerEachTimeItRunsDry() {
        val gate = LiveGate()
        assertFalse(gate.ready(1_000, false))
        assertTrue(gate.ready(2_000, false))
        gate.ranDry()
        assertFalse(gate.ready(2_000, false))
        repeat(20) { gate.ranDry() }
        assertTrue(gate.ready(60_000, false))
    }

    @Test fun neverWaitsOnceEverythingIsMade() {
        assertTrue(LiveGate().ready(0, true))
    }
}
