package android.media;

/** Linux stand-in: just the playback speed. */
public final class PlaybackParams {
    private float speed = 1f;

    public float getSpeed() {
        return speed;
    }

    public PlaybackParams setSpeed(float speed) {
        this.speed = speed;
        return this;
    }
}
