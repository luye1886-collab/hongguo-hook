package com.fujiang.hongguo;

import de.robv.android.xposed.XposedBridge;

public final class Log {
    private static final String TAG = "[红果净化] ";

    private Log() {}

    public static void i(String msg) {
        if (Cfg.log()) XposedBridge.log(TAG + msg);
    }

    public static void w(String msg) {
        XposedBridge.log(TAG + "⚠ " + msg);
    }

    public static void e(String msg, Throwable t) {
        XposedBridge.log(TAG + "✗ " + msg + " : " + t);
        if (t != null) XposedBridge.log(t);
    }
}
