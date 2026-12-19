package jonathanfinerty.once;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Lightweight SharedPreferences-backed replacement for the defunct JCenter once:1.0.3 library.
 */
public final class Once {

    private static final String PREFS_NAME = "jonathanfinerty_once_prefs";
    private static SharedPreferences sPrefs;

    private Once() {
    }

    public static void initialise(Context context) {
        if (context == null) {
            return;
        }
        sPrefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean beenDone(String tag) {
        if (tag == null || sPrefs == null) {
            return false;
        }
        return sPrefs.getBoolean(tag, false);
    }

    public static void markDone(String tag) {
        if (tag == null || sPrefs == null) {
            return;
        }
        sPrefs.edit().putBoolean(tag, true).apply();
    }
}
