package com.fujiang.hongguo;

import android.content.SharedPreferences;

import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;

/**
 * 开关读取：
 * 模块 UI 写自己的 SharedPreferences("hg_cfg")，被 hook 的进程通过 XSharedPreferences 读。
 * 需要 AndroidManifest 里的 xposedsharedprefs=true（已配）。
 */
public final class Cfg {

    public static final String PREFS = "hg_cfg";
    public static final String PKG = "com.fujiang.hongguo";

    public static final String K_MASTER = "master";
    public static final String K_VIP = "vip";
    public static final String K_AD = "ad";
    public static final String K_SPLASH = "splash";
    public static final String K_COMMENT_AD = "comment_ad";
    public static final String K_SDK = "ad_sdk";
    public static final String K_TAB = "tab";
    public static final String K_LABEL = "ad_label";
    public static final String K_LOG = "log";

    private static XSharedPreferences sp;

    private Cfg() {}

    public static void load() {
        try {
            sp = new XSharedPreferences(PKG, PREFS);
            sp.makeWorldReadable();
            sp.reload();
        } catch (Throwable t) {
            XposedBridge.log("[红果净化] 读取设置失败: " + t);
            sp = null;
        }
    }

    public static boolean get(String key, boolean def) {
        if (sp == null) return def;
        try {
            sp.reload();
            return sp.getBoolean(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    public static boolean master() { return get(K_MASTER, true); }
    public static boolean vip() { return master() && get(K_VIP, true); }
    public static boolean ad() { return master() && get(K_AD, true); }
    public static boolean splash() { return master() && get(K_SPLASH, true); }
    public static boolean commentAd() { return master() && get(K_COMMENT_AD, true); }
    public static boolean adSdk() { return master() && get(K_SDK, false); }
    public static boolean tab() { return master() && get(K_TAB, true); }
    public static boolean adLabel() { return master() && get(K_LABEL, false); }
    public static boolean log() { return get(K_LOG, true); }
}
