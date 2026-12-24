package android.media;

import android.content.Context;
import android.util.Log;
import com.faradaymicrosystems.nobodygenerator.audio.Mp3File;
import com.faradaymicrosystems.nobodygenerator.audio.Speaker;
import com.faradaymicrosystems.nobodygenerator.audio.TimeStretch;
import java.io.FileDescriptor;
import java.io.IOException;
import javax.swing.SwingUtilities;

/**
 * Linux stand-in for Android's MediaPlayer, so the shared player works the same on both. Plays an
 * MP3, or part of one, at any speed without changing the pitch. Callbacks arrive on the UI thread.
 */
public final class MediaPlayer {
    public interface OnCompletionListener {
        void onCompletion(MediaPlayer player);
    }

    private final Object lock = new Object();
    private Mp3File mp3;
    private volatile float speed = 1f;
    private OnCompletionListener onCompletion;
    /** Where to start from next, in samples. */
    private long startAt;
    private Playing playing;
    private boolean released;

    public void setWakeMode(Context context, int mode) {
        // The desktop app keeps the computer awake itself.
    }

    public void setDataSource(FileDescriptor fd, long offset, long length) throws IOException {
        mp3 = Mp3File.open(fd, offset, length);
    }

    public void prepare() throws IOException {
        if (mp3 == null) throw new IOException("Nothing to play");
    }

    public void setOnCompletionListener(OnCompletionListener listener) {
        onCompletion = listener;
    }

    public PlaybackParams getPlaybackParams() {
        return new PlaybackParams().setSpeed(speed);
    }

    public void setPlaybackParams(PlaybackParams params) {
        speed = Math.max(0.25f, Math.min(4f, params.getSpeed()));
    }

    public int getDuration() {
        return mp3.durationMs();
    }

    public int getCurrentPosition() {
        synchronized (lock) {
            long at = playing != null ? playing.position() : startAt;
            return (int) (at * 1000 / mp3.sampleRate);
        }
    }

    public boolean isPlaying() {
        synchronized (lock) {
            return playing != null;
        }
    }

    public void start() {
        synchronized (lock) {
            if (released || playing != null) return;
            playing = new Playing(startAt);
            playing.start();
        }
    }

    public void pause() {
        synchronized (lock) {
            if (playing == null) return;
            startAt = playing.position();
            playing.halt();
            playing = null;
        }
    }

    public void seekTo(int ms) {
        synchronized (lock) {
            boolean wasPlaying = playing != null;
            if (wasPlaying) {
                playing.halt();
                playing = null;
            }
            startAt = Math.max(0, Math.min((long) ms * mp3.sampleRate / 1000, mp3.samples()));
            if (wasPlaying) start();
        }
    }

    public void release() {
        synchronized (lock) {
            pause();
            released = true;
        }
    }

    private final class Playing extends Thread {
        private final long from;
        private volatile boolean halted;
        private Speaker speaker;
        /** Input handed to the speaker so far, and the speed it was last handed over at. */
        private volatile long sent;
        private volatile float sentSpeed = 1f;
        private long lastPosition;

        Playing(long from) {
            super("player");
            setDaemon(true);
            this.from = from;
            lastPosition = from;
        }

        long position() {
            Speaker s;
            synchronized (this) {
                s = speaker;
            }
            long pending = s == null ? 0 : (long) (s.pending() * sentSpeed);
            // Never step backwards when the speed changes.
            lastPosition = Math.max(lastPosition, Math.min(from + sent - pending, mp3.samples()));
            return lastPosition;
        }

        void halt() {
            halted = true;
            synchronized (this) {
                if (speaker != null) speaker.close();
            }
        }

        @Override
        public void run() {
            try {
                Speaker s = Speaker.open(mp3.sampleRate);
                synchronized (this) {
                    speaker = s;
                    if (halted) s.close();
                }
                play(s);
                if (!halted) s.drain();
            } catch (IOException e) {
                if (!halted) Log.w("NobodyGenerator", "Couldn't play sound", e);
                if (!halted) failed();
                return;
            }
            if (halted) return;
            synchronized (lock) {
                if (playing != this) return;
                playing = null;
                startAt = mp3.samples();
                speaker.close();
            }
            OnCompletionListener listener = onCompletion;
            if (listener != null) SwingUtilities.invokeLater(() -> listener.onCompletion(MediaPlayer.this));
        }

        /** Sound broke part-way: stop here, so pressing play tries again from the same spot. */
        private void failed() {
            synchronized (lock) {
                if (playing != this) return;
                startAt = position();
                playing = null;
            }
            halt();
        }

        private void play(Speaker s) throws IOException {
            Mp3File.Reader reader = mp3.readFrom(from);
            TimeStretch stretch = null;
            long stretchFrom = 0;
            long read = 0;
            while (!halted) {
                short[] sound = reader.next();
                float v = speed;
                if (sound == null) {
                    if (stretch != null) {
                        // Push the last few milliseconds through.
                        send(s, stretch.process(new short[mp3.sampleRate / 10], v), read, v);
                    }
                    return;
                }
                if (stretch == null && v != 1f) {
                    stretch = new TimeStretch(mp3.sampleRate);
                    stretchFrom = read;
                }
                read += sound.length;
                if (stretch == null) {
                    send(s, sound, read, v);
                } else {
                    send(s, stretch.process(sound, v), stretchFrom + stretch.consumed(), v);
                }
            }
        }

        private void send(Speaker s, short[] sound, long upTo, float v) throws IOException {
            // Small helpings, so a pause never waits long.
            for (int i = 0; i < sound.length && !halted; i += 1200) {
                s.write(sound, i, Math.min(1200, sound.length - i));
            }
            sentSpeed = v;
            sent = upTo;
        }
    }
}
