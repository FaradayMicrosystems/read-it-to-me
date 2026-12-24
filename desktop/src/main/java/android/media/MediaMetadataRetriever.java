package android.media;

import com.faradaymicrosystems.nobodygenerator.audio.Mp3File;
import java.io.File;
import java.io.IOException;

/** Linux stand-in: reads how long an MP3 is. */
public final class MediaMetadataRetriever {
    public static final int METADATA_KEY_DURATION = 9;
    private Mp3File mp3;

    public void setDataSource(String path) throws IOException {
        mp3 = Mp3File.open(new File(path));
    }

    public String extractMetadata(int key) {
        return key == METADATA_KEY_DURATION && mp3 != null ? String.valueOf(mp3.durationMs()) : null;
    }

    public void release() {
        mp3 = null;
    }
}
