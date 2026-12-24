package com.faradaymicrosystems.nobodygenerator.audio;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.JavaLayerException;
import javazoom.jl.decoder.SampleBuffer;

/**
 * A Layer III MP3 (what LAME makes for us) that can be played from any point. It only indexes where
 * the frames are; sound is decoded as it's needed, so long recordings don't fill up memory.
 */
public final class Mp3File {
    private static final int[] MPEG1_KBPS = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    private static final int[] MPEG2_KBPS = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
    private static final int[] RATES = {44100, 48000, 32000};
    /** Frames can lean on data from the few before them, so decoding starts this much early. */
    private static final int WARM_UP = 10;

    private final ByteBuffer data;
    /** Where each frame starts, plus the end of the last one. */
    private final int[] starts;
    private final int frames;
    public final int sampleRate;
    public final int samplesPerFrame;

    public static Mp3File open(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            return open(in.getFD(), 0, file.length());
        }
    }

    /** The mapping outlives the descriptor, and carries on working if the file is renamed. */
    public static Mp3File open(FileDescriptor fd, long offset, long length) throws IOException {
        // Closing this stream would close the caller's descriptor, which is theirs to close.
        FileChannel channel = new FileInputStream(fd).getChannel();
        long available = Math.min(length, channel.size() - offset);
        if (available <= 0) throw new IOException("Empty MP3");
        return new Mp3File(channel.map(FileChannel.MapMode.READ_ONLY, offset, available));
    }

    private Mp3File(ByteBuffer data) throws IOException {
        this.data = data;
        int size = data.capacity();
        int pos = 0;
        if (size > 10 && data.get(0) == 'I' && data.get(1) == 'D' && data.get(2) == '3') {
            pos = 10 + ((data.get(6) & 0x7F) << 21 | (data.get(7) & 0x7F) << 14 | (data.get(8) & 0x7F) << 7 | data.get(9) & 0x7F);
        }
        int[] found = new int[1024];
        int n = 0;
        int rate = 0;
        int perFrame = 0;
        while (pos + 4 <= size) {
            int h = data.getInt(pos);
            int length = frameLength(h);
            if (length == 0 || (rate != 0 && rateOf(h) != rate)) {
                pos++;
                continue;
            }
            if (pos + length > size) break; // cut-off last frame
            if (rate == 0) {
                rate = rateOf(h);
                perFrame = (h >>> 19 & 3) == 3 ? 1152 : 576;
            }
            if (n + 1 >= found.length) found = Arrays.copyOf(found, found.length * 2);
            found[n++] = pos;
            pos += length;
            found[n] = pos;
        }
        if (n == 0) throw new IOException("Not an MP3");
        frames = n;
        starts = Arrays.copyOf(found, n + 1);
        sampleRate = rate;
        samplesPerFrame = perFrame;
    }

    private static int rateOf(int h) {
        int version = h >>> 19 & 3;
        int rate = RATES[h >>> 10 & 3];
        return version == 3 ? rate : version == 2 ? rate / 2 : rate / 4;
    }

    /** 0 if [h] isn't a Layer III frame header. */
    private static int frameLength(int h) {
        if (h >>> 21 != 0x7FF || (h >>> 19 & 3) == 1 || (h >>> 17 & 3) != 1) return 0;
        int bitrate = h >>> 12 & 15;
        if (bitrate == 0 || bitrate == 15 || (h >>> 10 & 3) == 3) return 0;
        boolean v1 = (h >>> 19 & 3) == 3;
        return (v1 ? 144 : 72) * (v1 ? MPEG1_KBPS : MPEG2_KBPS)[bitrate] * 1000 / rateOf(h) + (h >>> 9 & 1);
    }

    public long samples() {
        return (long) frames * samplesPerFrame;
    }

    public int durationMs() {
        return (int) (samples() * 1000 / sampleRate);
    }

    /** Decodes in order from a given sample, as mono. */
    public Reader readFrom(long sample) {
        return new Reader(Math.max(0, Math.min(sample, samples())));
    }

    public final class Reader {
        private final Bitstream bits;
        private final Decoder decoder = new Decoder();
        private int frame;
        private long toDrop;

        private Reader(long sample) {
            int target = (int) (sample / samplesPerFrame);
            frame = Math.max(0, target - WARM_UP);
            toDrop = sample - (long) frame * samplesPerFrame;
            bits = new Bitstream(new Bytes(starts[frame], starts[frames]));
        }

        /** The next stretch of sound, or null at the end. */
        public short[] next() {
            while (frame < frames) {
                short[] mono = decode();
                frame++;
                if (toDrop >= mono.length) {
                    toDrop -= mono.length;
                    continue;
                }
                if (toDrop > 0) {
                    mono = Arrays.copyOfRange(mono, (int) toDrop, mono.length);
                    toDrop = 0;
                }
                return mono;
            }
            return null;
        }

        /** One frame, or silence if it's damaged. */
        private short[] decode() {
            short[] mono = new short[samplesPerFrame];
            try {
                Header header = bits.readFrame();
                if (header == null) return mono;
                SampleBuffer out = (SampleBuffer) decoder.decodeFrame(header, bits);
                int channels = out.getChannelCount();
                int n = Math.min(mono.length, out.getBufferLength() / channels);
                for (int i = 0; i < n; i++) mono[i] = out.getBuffer()[i * channels];
            } catch (JavaLayerException | RuntimeException e) {
                // Leave a gap rather than stopping the whole recording.
            } finally {
                bits.closeFrame();
            }
            return mono;
        }
    }

    private final class Bytes extends InputStream {
        private int pos;
        private final int end;

        Bytes(int pos, int end) {
            this.pos = pos;
            this.end = end;
        }

        @Override
        public int read() {
            return pos < end ? data.get(pos++) & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (len == 0) return 0;
            int n = Math.min(len, end - pos);
            if (n <= 0) return -1;
            data.get(pos, b, off, n);
            pos += n;
            return n;
        }
    }
}
