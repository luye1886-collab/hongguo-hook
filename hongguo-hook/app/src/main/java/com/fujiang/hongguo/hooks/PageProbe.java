package com.fujiang.hongguo.hooks;

import android.app.Activity;
import android.app.Dialog;
import android.webkit.WebView;

import com.fujiang.hongguo.Log;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 页面探针 v2：把用户点开的页面全都报出来。
 *
 * 上一版只报名字里带 vip/member/pay 的，结果 0 命中 —— 说明会员页不是独立 Activity，
 * 大概率是：主界面里的一个 Fragment / Dialog / BottomSheet,或者干脆是 H5。
 * 这一版四路都探：
 *   1. Activity#onResume        （所有 com.dragon 开头或名字带 vip 的）
 *   2. Fragment#onResume        （所有 com.dragon 开头的都报，页面少，噪音可控）
 *   3. Dialog#show              （弹窗类页面）
 *   4. WebView#loadUrl          （如果是 H5，直接把 URL 抓出来）
 */
public final class PageProbe {

    private PageProbe() {}

    public static void install(ClassLoader cl) {
        // 1) Activity
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    report(p.thisObject, "Activity");
                }
            });
        } catch (Throwable t) {
            Log.w("Activity 探针失败: " + t);
        }

        // 2) Fragment
        for (String f : new String[]{"androidx.fragment.app.Fragment", "android.support.v4.app.Fragment"}) {
            try {
                Class<?> c = XposedHelpers.findClass(f, cl);
                XposedBridge.hookAllMethods(c, "onResume", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        report(p.thisObject, "Fragment");
                    }
                });
                Log.i("✓ 探针: " + f);
            } catch (Throwable ignored) {
            }
        }

        // 3) Dialog
        try {
            XposedBridge.hookAllMethods(Dialog.class, "show", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    report(p.thisObject, "Dialog");
                }
            });
            Log.i("✓ 探针: Dialog#show");
        } catch (Throwable t) {
            Log.w("Dialog 探针失败: " + t);
        }

        // 4) WebView
        try {
            XposedBridge.hookAllMethods(WebView.class, "loadUrl", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        Object u = p.args != null && p.args.length > 0 ? p.args[0] : null;
                        if (u == null) return;
                        String url = String.valueOf(u);
                        String low = url.toLowerCase();
                        if (low.contains("vip") || low.contains("member") || low.contains("pay")
                                || low.contains("privilege") || low.contains("right")) {
                            Log.i("WebView 命中: " + url);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            Log.i("✓ 探针: WebView#loadUrl");
        } catch (Throwable t) {
            Log.w("WebView 探针失败: " + t);
        }
    }

    private static void report(Object obj, String kind) {
        try {
            if (obj == null) return;
            String name = obj.getClass().getName();
            if (!name.startsWith("com.dragon") && !name.startsWith("com.phoenix")
                    && !name.startsWith("readersaas")) return;
            Log.i("页面[" + kind + "]: " + name);
        } catch (Throwable ignored) {
        }
    }
}
