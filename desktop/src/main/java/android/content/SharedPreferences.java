package android.content;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/** Linux stand-in for Android's SharedPreferences: a small text file, replaced whole on every save. */
public final class SharedPreferences {
    private static final Map<File, SharedPreferences> OPEN = new HashMap<>();

    private final File file;
    /** Strings, Integers and Floats, as on Android. */
    private final Map<String, Object> values = new HashMap<>();

    static synchronized SharedPreferences open(File file) {
        return OPEN.computeIfAbsent(file, SharedPreferences::new);
    }

    private SharedPreferences(File file) {
        this.file = file;
        if (!file.isFile()) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file.toPath())) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            android.util.Log.w("Settings", "Couldn't read " + file, e);
            return;
        }
        for (String key : p.stringPropertyNames()) {
            Object v = decode(p.getProperty(key));
            if (v != null) values.put(key, v);
        }
    }

    private static Object decode(String s) {
        if (s.length() < 2) return null;
        String v = s.substring(2);
        try {
            switch (s.substring(0, 2)) {
                case "s:": return v;
                case "i:": return Integer.valueOf(v);
                case "f:": return Float.valueOf(v);
                default: return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public synchronized Map<String, ?> getAll() {
        return new HashMap<>(values);
    }

    public synchronized String getString(String key, String fallback) {
        return values.get(key) instanceof String s ? s : fallback;
    }

    public synchronized float getFloat(String key, float fallback) {
        return values.get(key) instanceof Float f ? f : fallback;
    }

    public Editor edit() {
        return new Editor();
    }

    private synchronized void save(Map<String, Object> changes) {
        changes.forEach((k, v) -> {
            if (v == null) values.remove(k); else values.put(k, v);
        });
        Properties p = new Properties();
        values.forEach((k, v) -> p.setProperty(k, (v instanceof Integer ? "i:" : v instanceof Float ? "f:" : "s:") + v));
        Path target = file.toPath();
        Path tmp = target.resolveSibling(file.getName() + ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(tmp)) {
                p.store(out, "Read It To Me");
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            android.util.Log.w("Settings", "Couldn't save " + file, e);
        }
    }

    public final class Editor {
        private final Map<String, Object> changes = new HashMap<>();

        public Editor putString(String key, String value) {
            changes.put(key, value);
            return this;
        }

        public Editor putInt(String key, int value) {
            changes.put(key, value);
            return this;
        }

        public Editor putFloat(String key, float value) {
            changes.put(key, value);
            return this;
        }

        public Editor remove(String key) {
            changes.put(key, null);
            return this;
        }

        public void apply() {
            save(changes);
        }
    }
}
