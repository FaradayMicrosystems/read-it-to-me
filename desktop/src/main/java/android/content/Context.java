package android.content;

import java.io.File;

/**
 * Linux stand-in for the few parts of Android's Context that the shared code uses:
 * where to keep files and settings (the usual XDG folders).
 */
public class Context {
    public static final int MODE_PRIVATE = 0;
    private static final String APP = "read-it-to-me";

    private static File dir(String variable, String fallback) {
        String base = System.getenv(variable);
        File root = base != null && base.startsWith("/") ? new File(base) : new File(System.getProperty("user.home"), fallback);
        File dir = new File(root, APP);
        dir.mkdirs();
        return dir;
    }

    /** Recordings and voices: ~/.local/share/read-it-to-me */
    public File getFilesDir() {
        return dir("XDG_DATA_HOME", ".local/share");
    }

    /** Throwaway files: ~/.cache/read-it-to-me */
    public File getCacheDir() {
        return dir("XDG_CACHE_HOME", ".cache");
    }

    public Context getApplicationContext() {
        return this;
    }

    /** Settings: ~/.config/read-it-to-me/NAME.properties */
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return SharedPreferences.open(new File(dir("XDG_CONFIG_HOME", ".config"), name + ".properties"));
    }
}
