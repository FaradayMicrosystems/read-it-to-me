package android.util;

/** Linux stand-in for Android's log: writes to the terminal. */
public final class Log {
    private Log() {}

    private static int print(String level, String tag, String message, Throwable t) {
        System.err.println(level + "/" + tag + ": " + message);
        if (t != null) t.printStackTrace();
        return 0;
    }

    public static int i(String tag, String message) {
        return print("I", tag, message, null);
    }

    public static int w(String tag, String message) {
        return print("W", tag, message, null);
    }

    public static int w(String tag, String message, Throwable t) {
        return print("W", tag, message, t);
    }

    public static int e(String tag, String message, Throwable t) {
        return print("E", tag, message, t);
    }
}
