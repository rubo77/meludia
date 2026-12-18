package org.screenlite.webkiosk;

import android.content.Context;
import android.content.SharedPreferences;

public final class MeludiaSettings {
    public static final String DEFAULT_URL = "https://web.meludia.com/de/game/Target/M1T1";
    public static final String DEFAULT_USERNAME = "meludia-beginner@r.z11.de";
    public static final String DEFAULT_PASSWORD = "aaaaaaaa";

    private static final String PREFS_NAME = "meludia_settings";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_PASSWORD = "password";

    private MeludiaSettings() {}

    public static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String username(Context context) {
        return preferences(context).getString(KEY_USERNAME, DEFAULT_USERNAME);
    }

    public static String password(Context context) {
        return preferences(context).getString(KEY_PASSWORD, DEFAULT_PASSWORD);
    }

    public static void save(Context context, String username, String password) {
        preferences(context)
            .edit()
            .putString(KEY_USERNAME, username.trim())
            .putString(KEY_PASSWORD, password)
            .apply();
    }

    public static String credentialsSignature(Context context) {
        return username(context) + "\n" + password(context);
    }
}
