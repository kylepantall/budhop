package io.github.kylepantall.budhop;

import android.util.Log;

/**
 * Logging with a constant message and the changing values kept apart from
 * it, so a message can be searched for as written.
 *
 *   Logx.i("connect requested", "trigger", trigger, "status", status);
 */
public final class Logx {

    public static final String TAG = "BudHop";

    private Logx() {}

    public static void i(String message, Object... context) {
        Log.i(TAG, format(message, context));
    }

    public static void w(String message, Object... context) {
        Log.w(TAG, format(message, context));
    }

    public static void w(String message, Throwable error, Object... context) {
        Log.w(TAG, format(message, context), error);
    }

    private static String format(String message, Object[] context) {
        if (context.length == 0) {
            return message;
        }
        StringBuilder out = new StringBuilder(message).append(" {");
        for (int i = 0; i + 1 < context.length; i += 2) {
            if (i > 0) {
                out.append(", ");
            }
            out.append(context[i]).append('=').append(context[i + 1]);
        }
        return out.append('}').toString();
    }
}
