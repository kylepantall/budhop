package io.github.kylepantall.budhop;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.kylepantall.budhop.helper.HelperProtocol;

/** The app's few settings, kept in its private storage. */
public final class Prefs {

    private static final String FILE = "budhop";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_BUDS_ADDRESS = "buds_address";
    private static final String KEY_BUDS_NAME = "buds_name";
    private static final String KEY_HELPER_KEY = "helper_key";

    private final SharedPreferences prefs;

    public Prefs(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public boolean enabled() {
        return prefs.getBoolean(KEY_ENABLED, true);
    }

    public void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /** Null until the user has chosen their buds. */
    public String budsAddress() {
        return prefs.getString(KEY_BUDS_ADDRESS, null);
    }

    public String budsName() {
        return prefs.getString(KEY_BUDS_NAME, null);
    }

    public void setBuds(String address, String name) {
        prefs.edit().putString(KEY_BUDS_ADDRESS, address).putString(KEY_BUDS_NAME, name).apply();
    }

    /**
     * The secret shared with the helper. It is handed to the helper when the
     * helper is started and is never sent over the link between them: each
     * side only proves that it holds it.
     */
    public synchronized String helperKey() {
        String key = prefs.getString(KEY_HELPER_KEY, null);
        if (HelperProtocol.isKey(key)) {
            return key;
        }
        return newHelperKey();
    }

    /** Replaces the key. Call when starting a new helper, so an old key dies with the old helper. */
    public synchronized String newHelperKey() {
        String key = HelperProtocol.newKey();
        prefs.edit().putString(KEY_HELPER_KEY, key).commit();
        return key;
    }
}
