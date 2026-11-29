package com.fujiang.hongguo;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 目标进程侧的配置读取（阶段B）。
 *
 * 与阶段A 之前的本质区别：
 *   旧：new XSharedPreferences(...) 直接读模块私有 prefs（跨 uid 不可读 → 永远拿到默认值 true）
 *   新：通过 ConfigProvider（只读）拿 JSON，解析后使用；任何失败一律 fail-closed
 *
 * fail-closed 语义：
 *   - 未成功加载过配置 → 所有键返回 false
 *   - Provider 超时 / 返回空 / JSON 损坏 / 权限拒绝 → 所有键 false
 *   - 不存在任何 "默认 true" 的回退路径
 */
public final class Cfg {

    public static final String K_MASTER = "master";
    public static final String K_VIP = "vip";
    public static final String K_AD = "ad";
    public static final String K_SPLASH = "splash";
    public static final String K_COMMENT_AD = "comment_ad";
    public static final String K_SDK = "ad_sdk";
    public static final String K_TAB = "tab";
    public static final String K_LABEL = "ad_label";
    public static final String K_LOG = "log";

    /** 读取超时（毫秒）：Provider 冷启动也在这个预算内，超时即 fail-closed */
    private static final long TIMEOUT_MS = 800;

    private static final Map<String, Boolean> VALS = new LinkedHashMap<>();
    private static volatile boolean loaded = false;
    private static volatile String source = "unavailable";
    private static volatile String detail = "";

    private static final ExecutorService IO =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "hg-cfg-read");
                t.setDaemon(true);
                return t;
            });

    private Cfg() {}

    /* ---------------- 加载 ---------------- */

    /**
     * 读取配置。返回 true 表示成功从 Provider 拿到并解析；false 表示 fail-closed。
     * 调用方（MainHook）必须在安装任何 Hook 之前调用。
     */
    public static boolean load(Context ctx) {
        reset("unavailable", "未开始");
        if (ctx == null) {
            reset("unavailable", "context=null");
            return false;
        }

        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        String json;
        try {
            Future<String> f = IO.submit(new Callable<String>() {
                @Override
                public String call() {
                    return queryProvider(app);
                }
            });
            json = f.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException te) {
            reset("timeout", "provider 超时 " + TIMEOUT_MS + "ms");
            return false;
        } catch (Throwable t) {
            reset("error", String.valueOf(t));
            return false;
        }

        if (json == null || json.trim().isEmpty()) {
            reset("unavailable", "provider 返回空");
            return false;
        }

        Map<String, Boolean> parsed;
        try {
            parsed = ConfigStore.parse(json);
        } catch (Throwable t) {
            reset("error", "JSON 解析失败:" + t);
            return false;
        }

        VALS.clear();
        VALS.putAll(parsed);
        loaded = true;
        source = "provider";
        detail = "len=" + json.length();
        return true;
    }

    private static void reset(String src, String why) {
        VALS.clear();
        for (String k : ConfigStore.KEYS) VALS.put(k, Boolean.FALSE);
        loaded = false;
        source = src;
        detail = why;
    }

    private static String queryProvider(Context ctx) {
        Cursor c = null;
        try {
            Uri uri = Uri.parse("content://" + ConfigProvider.AUTHORITY + "/config");
            c = ctx.getContentResolver().query(uri, new String[]{ConfigProvider.COL_JSON},
                    null, null, null);
            if (c == null) return null;
            if (!c.moveToFirst()) return null;
            int idx = c.getColumnIndex(ConfigProvider.COL_JSON);
            if (idx < 0) return null;
            return c.getString(idx);
        } catch (Throwable t) {
            detail = "query 异常:" + t;
            return null;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /* ---------------- 读取（fail-closed） ---------------- */

    public static boolean get(String key) {
        if (!loaded) return false;
        Boolean v = VALS.get(key);
        return v != null && v;
    }

    public static boolean master() { return get(K_MASTER); }
    public static boolean vip() { return get(K_VIP); }
    public static boolean ad() { return get(K_AD); }
    public static boolean splash() { return get(K_SPLASH); }
    public static boolean commentAd() { return get(K_COMMENT_AD); }
    public static boolean adSdk() { return get(K_SDK); }
    public static boolean tab() { return get(K_TAB); }
    public static boolean adLabel() { return get(K_LABEL); }
    public static boolean log() { return get(K_LOG); }

    /* ---------------- 状态（用于日志取证） ---------------- */

    public static boolean isLoaded() { return loaded; }

    public static String source() { return source; }

    public static String detail() { return detail; }

    /** 一行式状态，便于三进程日志对比 */
    public static String statusLine() {
        return "source=" + source + " loaded=" + loaded
                + (detail.isEmpty() ? "" : " (" + detail + ")");
    }

    /** 全部键的当前值（仅用于日志） */
    public static String valuesLine() {
        StringBuilder sb = new StringBuilder();
        for (String k : ConfigStore.KEYS) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(k).append('=').append(get(k));
        }
        return sb.toString();
    }
}
