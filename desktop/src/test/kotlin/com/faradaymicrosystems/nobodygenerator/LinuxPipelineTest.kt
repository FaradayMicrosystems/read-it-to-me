package com.faradaymicrosystems.nobodygenerator

import android.content.Context
import com.faradaymicrosystems.nobodygenerator.audio.Mp3Encoder
import com.faradaymicrosystems.nobodygenerator.audio.Mp3File
import com.faradaymicrosystems.nobodygenerator.audio.TimeStretch
import com.faradaymicrosystems.nobodygenerator.data.Bookmarks
import com.faradaymicrosystems.nobodygenerator.data.PositionStore
import com.faradaymicrosystems.nobodygenerator.service.LiveAudio
import com.faradaymicrosystems.nobodygenerator.text.DocumentLoader
import com.faradaymicrosystems.nobodygenerator.text.Source
import com.faradaymicrosystems.nobodygenerator.ui.Player
import com.faradaymicrosystems.nobodygenerator.ui.PlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** The Linux-only pieces: MP3 encoder, player, speed control and PDF reader. Needs a sound server. */
class LinuxPipelineTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun tone(seconds: Int) = ShortArray(24000 * seconds) { (8000 * sin(it * 2 * PI * 440 / 24000)).toInt().toShort() }

    /** Rough pitch, from how often the wave crosses zero. */
    private fun hz(s: List<Short>) = (1 until s.size).count { s[it - 1] < 0 && s[it] >= 0 } * 24000.0 / s.size

    @Test fun mp3sDecodeAndSeekExactly() {
        val file = tmp.newFile("t.mp3")
        file.writeBytes(Mp3Encoder(24000, 64, "Test").use { it.encode(tone(10)) + it.flush() })
        val mp3 = Mp3File.open(file)
        assertTrue("${mp3.durationMs()} ms", mp3.durationMs() in 9_900..10_200)
        fun readFrom(sample: Long) = generateSequence(mp3.readFrom(sample)::next).flatMap { it.asSequence() }.toList()
        val all = readFrom(0)
        assertEquals(440.0, hz(all.subList(24000, 48000)), 3.0)
        assertEquals(all.subList(120_000, all.size), readFrom(120_000))
    }

    @Test fun speedChangesLengthButNotPitch() {
        for (speed in listOf(0.5f, 1.25f, 3f)) {
            val out = TimeStretch(24000).process(tone(10), speed).toList()
            assertTrue("$speed: ${out.size}", abs(out.size / 24000f - 10 / speed) < 0.3f)
            assertEquals("$speed", 440.0, hz(out.subList(24000, 48000)), 5.0)
        }
    }

    /** Same as the on-device Android test: runs dry, carries on, keeps its place, finishes. */
    @Test fun playsWhileTheRestIsStillBeingMade() = runBlocking {
        val partial = File(tmp.root, ".partial-live.mp3")
        val target = File(tmp.root, "live.mp3")
        val saved = mutableMapOf<String, Int>()
        val bookmarks = Bookmarks(object : PositionStore {
            override fun load() = saved.toMap()
            override fun save(key: String, ms: Int) { saved[key] = ms }
            override fun remove(key: String) { saved.remove(key) }
        })
        val scope = MainScope()
        val encoder = Mp3Encoder(24000, LiveAudio.KBPS, "Live")
        val player = Player(Context(), scope, 1f, bookmarks)
        suspend fun waitFor(what: String, test: (PlayerState) -> Boolean) = withTimeout(30_000) {
            player.state.first(test).also { println("Live: $what at ${it.positionMs}/${it.durationMs} ms") }
        }
        try {
            partial.writeBytes(encoder.encode(tone(4)))
            withContext(Dispatchers.Main) { player.playLive(LiveAudio("Live", target, partial, partial.length())) }
            waitFor("playing") { !it.buffering && it.positionMs > 500 }
            val dry = waitFor("ran dry") { it.buffering && it.positionMs > 0 }
            assertTrue("lost its place: ${dry.positionMs}", dry.positionMs in 3_300..4_300)
            withContext(Dispatchers.Main) { player.bookmark() }
            assertEquals(dry.positionMs, saved["live.mp3"])

            partial.appendBytes(encoder.encode(tone(4)) + encoder.flush())
            assertTrue(partial.renameTo(target))
            withContext(Dispatchers.Main) { player.onLive(LiveAudio("Live", target, partial, target.length(), done = true)) }
            waitFor("carried on") { !it.live && it.positionMs > dry.positionMs + 500 }
            val end = waitFor("finished") { !it.playing }
            assertEquals(target, end.file)
            assertEquals(0, end.positionMs)
            assertTrue("bookmark should clear at the end", saved.isEmpty())
        } finally {
            withContext(Dispatchers.Main) { player.release() }
            scope.cancel()
            encoder.close()
        }
    }

    @Test fun pdfTextIsExtractedAndReflowed() {
        val file = tmp.newFile("test.pdf")
        PDDocument().use { pdf ->
            for (n in 1..2) {
                val page = PDPage().also(pdf::addPage)
                PDPageContentStream(pdf, page).use { c ->
                    c.beginText()
                    c.setFont(PDType1Font.HELVETICA, 12f)
                    c.newLineAtOffset(40f, 700f)
                    c.showText("The quick brown fox jumps over the lazy dog on page $n and")
                    c.newLineAtOffset(0f, -16f)
                    c.showText("keeps running until it reaches the river.")
                    c.endText()
                }
            }
            pdf.save(file)
        }
        val doc = DocumentLoader.load(Context(), Source.LocalFile(file.absolutePath, "test.pdf"))
        val all = doc.segments.joinToString(" ") { it.text }
        assertTrue(all, all.contains("lazy dog on page 1 and keeps running"))
    }
}
