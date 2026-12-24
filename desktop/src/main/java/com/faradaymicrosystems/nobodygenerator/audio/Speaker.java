package com.faradaymicrosystems.nobodygenerator.audio;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/**
 * Mono 16-bit sound output. Uses ALSA, which PipeWire and PulseAudio both answer to, and falls back
 * to their own command-line players if the ALSA bridge is missing.
 */
public interface Speaker extends AutoCloseable {
    /** Blocks until there's room. */
    void write(short[] samples, int offset, int count) throws IOException;

    /** Samples written but not heard yet (roughly). */
    long pending();

    /** Waits until everything written has been heard. */
    void drain();

    /** Drops anything not heard yet. */
    @Override
    void close();

    static Speaker open(int sampleRate) throws IOException {
        IOException last = null;
        try {
            return new Alsa(sampleRate);
        } catch (LineUnavailableException | IllegalArgumentException | SecurityException | UnsatisfiedLinkError e) {
            last = new IOException("No sound output: " + e.getMessage(), e);
        }
        for (List<String> command : List.of(
                List.of("pacat", "--playback", "--raw", "--format=s16le", "--channels=1", "--rate=" + sampleRate, "--latency-msec=150"),
                List.of("pw-cat", "--playback", "--raw", "--format=s16", "--channels=1", "--rate=" + sampleRate, "--latency=150ms", "-"))) {
            try {
                return new Piped(command, sampleRate);
            } catch (IOException e) {
                last.addSuppressed(e); // not installed; try the next
            }
        }
        throw last;
    }

    private static byte[] bytes(short[] samples, int offset, int count) {
        byte[] b = new byte[count * 2];
        for (int i = 0; i < count; i++) {
            b[2 * i] = (byte) samples[offset + i];
            b[2 * i + 1] = (byte) (samples[offset + i] >> 8);
        }
        return b;
    }

    final class Alsa implements Speaker {
        private final SourceDataLine line;
        private long written;

        Alsa(int rate) throws LineUnavailableException {
            AudioFormat format = new AudioFormat(rate, 16, 1, true, false);
            line = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, format));
            line.open(format, rate * 2 / 5); // 200 ms
            line.start();
        }

        @Override
        public void write(short[] samples, int offset, int count) {
            written += line.write(bytes(samples, offset, count), 0, count * 2) / 2;
        }

        @Override
        public long pending() {
            return Math.max(0, written - line.getLongFramePosition());
        }

        @Override
        public void drain() {
            line.drain();
        }

        @Override
        public void close() {
            line.stop();
            line.flush();
            line.close();
        }
    }

    final class Piped implements Speaker {
        private final Process process;
        private final OutputStream out;
        private final int rate;
        /** When everything written so far will have been heard. */
        private long heardAt;

        Piped(List<String> command, int rate) throws IOException {
            process = new ProcessBuilder(command)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            out = process.getOutputStream();
            this.rate = rate;
        }

        @Override
        public void write(short[] samples, int offset, int count) throws IOException {
            // The pipe would swallow seconds of sound at once, so keep only about 200 ms ahead.
            long ahead = heardAt - System.nanoTime();
            if (ahead > 200_000_000L) pause(ahead - 200_000_000L);
            out.write(bytes(samples, offset, count));
            out.flush();
            heardAt = Math.max(heardAt, System.nanoTime()) + count * 1_000_000_000L / rate;
        }

        @Override
        public long pending() {
            return Math.max(0, heardAt - System.nanoTime()) * rate / 1_000_000_000L;
        }

        @Override
        public void drain() {
            pause(heardAt - System.nanoTime() + 200_000_000L);
        }

        @Override
        public void close() {
            process.destroy();
        }

        private static void pause(long nanos) {
            try {
                if (nanos > 0) Thread.sleep(nanos / 1_000_000, (int) (nanos % 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
