package com.fujiang.hongguo;

import android.app.Application;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 目标进程侧配置读取（v2.8c 诊断版）。
 *
 * 本版只做诊断，不改行为：
 *   - 关键日志统一用 Log.w（不受配置项 log 控制，配置失败时也必须打出来）
 *   - 结果分类：PROVIDER_SUCCESS / PROVIDER_TIMEOUT / PROVIDER_EMPTY /
 *              PROVIDER_REJECTED / PROVIDER_EXCEPTION / CONFIG_PARSE_ERROR
 *   - 统一行格式：CONFIG: process=... source=... result=... elapsed=... hookAllowed=...
 *   - 不打印配置内容（只打印是否成功、耗时、异常类型）
 *   - 超时保持 800ms；超时后取消任务，避免迟到回调
 *
 * fail-closed 语义不变：任何非 SUCCESS 都返回 false，调用方不得安装任何 Hook。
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

    /** 读取超时（毫秒）——v2.8c 保持 800ms 不变 */
    private static final long TIMEOUT_MS = 800;

    /** 诊断结果码 */
    public static final String R_SUCCESS = "PROVIDER_SUCCESS";
    public static final String R_TIMEOUT = "PROVIDER_TIMEOUT";
    public static final String R_EMPTY = "PROVIDER_EMPTY";
    public static final String R_REJECTED = "PROVIDER_REJECTED";
    public static final String R_EXCEPTION = "PROVIDER_EXCEPTION";
    public static final String R_PARSE_ERROR = "CONFIG_PARSE_ERROR";
    public static final String R_NOT_STARTED = "NOT_STARTED";
    public static final String R_LOCAL = "LOCAL_SUCCESS";

    private static final Map<String, Boolean> VALS = new LinkedHashMap<>();
    private static volatile boolean loaded = false;
    private static volatile String source = "unavailable";
    private static volatile String lastResult = R_NOT_STARTED;
    private static volatile long lastElapsed = -1;
    private static volatile String lastDetail = "";

    private static final ExecutorService IO =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "hg-cfg-read");
                t.setDaemon(true);
                return t;
            });

    private Cfg() {}

    /* ---------------- 加载（带诊断） ---------------- */

    public static boolean load(Context ctx) {
        return load(ctx, safeProcessName());
    }

    public static boolean load(Context ctx, String procName) {
        long t0 = SystemClock.elapsedRealtime();
        String result = R_NOT_STARTED;
        String src = "unavailable";
        String detail = "";
        boolean allowed = false;
        String json = null;

        reset("unavailable", R_NOT_STARTED, "");

        if (ctx == null) {
            src = "unavailable";
            result = R_REJECTED;
            detail = "context=null";
        } else {
            // 1) 优先读目标私有目录里的副本（root 推送，目标自己读 → 不依赖模块 App 存活）
            json = readLocalFile();
            if (json != null && !json.trim().isEmpty()) {
                src = "localfile";
                result = R_LOCAL;
                detail = "len=" + json.length();
            } else {
                json = null;
                detail = "localfile-miss";
            }
        }

        // 2) 没有本地副本时退回 Provider
        if (ctx != null && json == null) {
            final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            Future<String> f = null;
            try {
                f = IO.submit(new Callable<String>() {
                    @Override
                    public String call() {
                        return queryProvider(app);
                    }
                });
                json = f.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
                src = "provider";
                if (json == null) {
                    result = R_REJECTED;
                    detail = "cursor=null";
                } else if (json.trim().isEmpty()) {
                    result = R_EMPTY;
                    detail = "body=empty";
                } else {
                    result = R_SUCCESS;
                    detail = "len=" + json.length();
                }
            } catch (java.util.concurrent.TimeoutException te) {
                if (f != null) f.cancel(true);
                src = "timeout";
                result = R_TIMEOUT;
                detail = "timeout=" + TIMEOUT_MS + "ms";
            } catch (java.lang.InterruptedException ie) {
                Thread.currentThread().interrupt();
                src = "error";
                result = R_EXCEPTION;
                detail = "interrupted";
            } catch (Throwable t) {
                src = "error";
                result = R_EXCEPTION;
                Throwable cause = (t.getCause() != null) ? t.getCause() : t;
                detail = cause.getClass().getSimpleName() + ":" + brief(cause.getMessage());
            }
        }

        // 3) 解析
        if ((R_LOCAL.equals(result) || R_SUCCESS.equals(result)) && json != null) {
            try {
                Map<String, Boolean> parsed = ConfigStore.parse(json);
                VALS.clear();
                VALS.putAll(parsed);
                loaded = true;
                allowed = true;
            } catch (Throwable t) {
                src = "error";
                result = R_PARSE_ERROR;
                detail = t.getClass().getSimpleName() + ":" + brief(t.getMessage());
                loaded = false;
                allowed = false;
            }
        } else {
            loaded = false;
            allowed = false;
        }

        long elapsed = SystemClock.elapsedRealtime() - t0;
        source = src;
        lastResult = result;
        lastElapsed = elapsed;
        lastDetail = detail;
        if (!allowed) {
            VALS.clear();
            for (String k : ConfigStore.KEYS) VALS.put(k, Boolean.FALSE);
        }

        Log.w("CONFIG: process=" + procName
                + " source=" + source
                + " result=" + lastResult
                + " elapsed=" + elapsed + "ms"
                + " hookAllowed=" + allowed
                + (detail.isEmpty() ? "" : " detail=" + detail));

        if (allowed) {
            Log.w("CONFIG_STATE: process=" + procName + " master=" + get(K_MASTER)
                    + " tab=" + get(K_TAB) + " vip=" + get(K_VIP));
        }
        return allowed;
    }

    /** 读目标 App 私有目录里的配置副本（同进程权限，读自己文件） */
    private static String readLocalFile() {
        File f = new File("/data/data/" + ConfigStore.TARGET_PKG + "/files/hg_cfg.json");
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 64 * 1024)];
            int n = in.read(buf);
            if (n <= 0) return null;
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void reset(String src, String result, String detail) {
        VALS.clear();
        for (String k : ConfigStore.KEYS) VALS.put(k, Boolean.FALSE);
        loaded = false;
        source = src;
        lastResult = result;
        lastDetail = detail;
    }

    private static String safeProcessName() {
        try {
            String p = Application.getProcessName();
            return p == null ? "unknown" : p;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private static String brief(String s) {
        if (s == null) return "";
        s = s.replace('\n', ' ');
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }

    private static String queryProvider(Context ctx) {
        Cursor c = null;
        try {
            Uri uri = Uri.parse("content://" + ConfigProvider.AUTHORITY + "/config");
            c = ctx.getContentResolver().query(uri, new String[]{ConfigProvider.COL_JSON},
                    null, null, null);
            if (c == null) return null;                 // → PROVIDER_REJECTED
            if (!c.moveToFirst()) return "";            // → PROVIDER_EMPTY
            int idx = c.getColumnIndex(ConfigProvider.COL_JSON);
            if (idx < 0) return "";
            String v = c.getString(idx);
            return (v == null) ? "" : v;                // "" → PROVIDER_EMPTY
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

    /* ---------------- 状态 ---------------- */

    public static boolean isLoaded() { return loaded; }

    public static String source() { return source; }

    public static String lastResult() { return lastResult; }

    public static long lastElapsed() { return lastElapsed; }

    public static String lastDetail() { return lastDetail; }

    public static String statusLine() {
        return "source=" + source + " result=" + lastResult
                + " elapsed=" + lastElapsed + "ms loaded=" + loaded
                + (lastDetail.isEmpty() ? "" : " detail=" + lastDetail);
    }

    public static String valuesLine() {
        StringBuilder sb = new StringBuilder();
        for (String k : ConfigStore.KEYS) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(k).append('=').append(get(k));
        }
        return sb.toString();
    }
}
