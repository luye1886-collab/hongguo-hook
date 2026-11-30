package com.fujiang.hongguo;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配置存储（模块 App 侧）。
 *
 * 设计要点（阶段B）：
 *   1. 自管理 JSON：files/hg_cfg.json，不依赖 SharedPreferences，也不依赖 LSPosed prefs 任何机制
 *   2. 原子写入：先写 hg_cfg.json.tmp → fd.sync() → 原子 rename 覆盖正式文件
 *      （任何中途失败都不会产生"半截配置"）
 *   3. 写入后回读校验：重新读文件、解析、逐键比对，全部一致才算保存成功
 *   4. 所有键默认 false（fail-closed）；文件缺失/损坏一律按全 false 处理
 *
 * 该文件只在模块 App 内使用，供 SettingsActivity 写、ConfigProvider 读。
 */
public final class ConfigStore {

    private static final String TAG = "HGCFG";
    public static final String FILE_NAME = "hg_cfg.json";
    public static final int VERSION = 1;

    /** 全部配置键；顺序固定，便于回读比对与日志 */
    public static final String[] KEYS = {
            Cfg.K_MASTER,
            Cfg.K_VIP,
            Cfg.K_AD,
            Cfg.K_SPLASH,
            Cfg.K_TAB,
            Cfg.K_LABEL,
            Cfg.K_SDK,
            Cfg.K_LOG,
    };

    private ConfigStore() {}

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    /** 全 false 的默认配置（fail-closed） */
    public static Map<String, Boolean> defaults() {
        Map<String, Boolean> m = new LinkedHashMap<>();
        for (String k : KEYS) m.put(k, Boolean.FALSE);
        return m;
    }

    /** 读取原始 JSON 文本；不存在或读失败返回 null（调用方按 fail-closed 处理） */
    public static String readRaw(Context c) {
        try {
            File f = file(c);
            if (!f.exists() || f.length() <= 0) return null;
            byte[] buf = Files.readAllBytes(f.toPath());
            return new String(buf, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            Log.w(TAG, "readRaw 失败: " + t);
            return null;
        }
    }

    /** 解析 JSON → Map；任何异常或缺键都回落到 false */
    public static Map<String, Boolean> parse(String json) {
        Map<String, Boolean> out = defaults();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONObject o = new JSONObject(json);
            for (String k : KEYS) {
                if (o.has(k)) out.put(k, o.optBoolean(k, false));
            }
        } catch (Throwable t) {
            Log.w(TAG, "JSON 解析失败，按全 false 处理: " + t);
            return defaults();
        }
        return out;
    }

    /** 读取当前配置；文件缺失/损坏 → 全 false */
    public static Map<String, Boolean> load(Context c) {
        return parse(readRaw(c));
    }

    /**
     * 保存单个键：读旧 → 改 → 原子写 → 回读校验。
     * @return true 仅当"写入成功 且 回读的每一个键都与期望一致"
     */
    public static boolean save(Context c, String key, boolean value) {
        Map<String, Boolean> cur = load(c);
        cur.put(key, value);
        String json = toJson(cur);
        boolean wrote = writeAtomic(c, json);
        Map<String, Boolean> readBack = parse(readRaw(c));
        boolean same = sameAs(cur, readBack);
        boolean ok = wrote && same;
        Log.i(TAG, "save key=" + key + " value=" + value
                + " wrote=" + wrote + " readback一致性=" + same + " 结果=" + ok
                + " 文件=" + fileInfo(c));
        return ok;
    }

    /** 批量保存（seed 用），同样是 原子写 + 回读 */
    public static boolean saveAll(Context c, Map<String, Boolean> values) {
        Map<String, Boolean> merged = load(c);
        merged.putAll(values);
        boolean wrote = writeAtomic(c, toJson(merged));
        Map<String, Boolean> readBack = parse(readRaw(c));
        boolean same = sameAs(merged, readBack);
        boolean ok = wrote && same;
        Log.i(TAG, "saveAll wrote=" + wrote + " readback一致性=" + same + " 结果=" + ok
                + " 文件=" + fileInfo(c));
        return ok;
    }

    /** 目标 App 包名（配置副本写入它的私有目录，目标进程自己读，不依赖模块 App 存活） */
    public static final String TARGET_PKG = "com.phoenix.read";

    /** 目标侧配置文件路径 */
    public static File targetFile() {
        return new File("/data/data/" + TARGET_PKG + "/files/hg_cfg.json");
    }

    /**
     * 用 root 把配置副本推送到目标 App 私有目录，并改成目标 uid 所有。
     * 需要 KernelSU/SuperSU 授权（首次会弹窗）。
     * 失败只返回 false，不影响本地配置。
     */
    public static boolean pushToTarget(Context c) {
        String json = readRaw(c);
        if (json == null || json.trim().isEmpty()) {
            Log.w(TAG, "PUSH 跳过：本地配置为空");
            return false;
        }
        int uid;
        try {
            uid = c.getPackageManager().getApplicationInfo(TARGET_PKG, 0).uid;
        } catch (Throwable t) {
            Log.w(TAG, "PUSH 失败：拿不到目标 uid " + t.getClass().getSimpleName());
            return false;
        }
        File src = file(c);
        String dst = targetFile().getAbsolutePath();
        String cmd = "mkdir -p /data/data/" + TARGET_PKG + "/files"
                + " && cat '" + src.getAbsolutePath() + "' > '" + dst + "'"
                + " && chown " + uid + ":" + uid + " '" + dst + "'"
                + " && chmod 600 '" + dst + "'";
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            int code = p.waitFor();
            boolean ok = (code == 0);
            Log.w(TAG, "PUSH 目标配置 uid=" + uid + " exit=" + code + " ok=" + ok + " dst=" + dst);
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "PUSH 异常 " + t.getClass().getSimpleName() + ":" + t.getMessage());
            return false;
        }
    }

    public static String fileInfo(Context c) {
        try {
            File f = file(c);
            return (f.exists() ? "存在 " + f.length() + "B" : "不存在") + " (" + f.getAbsolutePath() + ")";
        } catch (Throwable t) {
            return "探测失败:" + t.getClass().getSimpleName();
        }
    }

    /* ---------------- 内部实现 ---------------- */

    private static String toJson(Map<String, Boolean> m) {
        try {
            JSONObject o = new JSONObject();
            o.put("version", VERSION);
            o.put("ts", System.currentTimeMillis());
            for (String k : KEYS) {
                o.put(k, Boolean.TRUE.equals(m.get(k)));
            }
            return o.toString();
        } catch (Throwable t) {
            // 理论上不会发生；发生则返回全 false 的合法 JSON，绝不返回半截内容
            StringBuilder sb = new StringBuilder("{\"version\":").append(VERSION).append(",\"ts\":0");
            for (String k : KEYS) sb.append(",\"").append(k).append("\":false");
            return sb.append('}').toString();
        }
    }

    /**
     * 原子写入：tmp 文件 → fsync → 原子 rename。
     * 失败时删除 tmp，正式文件保持原样（不会出现半截配置）。
     */
    private static boolean writeAtomic(Context c, String json) {
        File tmp = new File(c.getFilesDir(), FILE_NAME + ".tmp");
        File dst = file(c);
        FileOutputStream fos = null;
        try {
            if (tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            fos = new FileOutputStream(tmp);
            fos.write(json.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            fos.getFD().sync();          // 落盘
            fos.close();
            fos = null;

            try {
                Files.move(tmp.toPath(), dst.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable atomicFail) {
                Log.w(TAG, "ATOMIC_MOVE 不可用，回退普通 rename: " + atomicFail);
                if (!tmp.renameTo(dst)) {
                    Log.e(TAG, "rename 失败，放弃本次写入");
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "写文件失败: " + t);
            try {
                if (fos != null) fos.close();
            } catch (Throwable ignored) {
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }
    }

    private static boolean sameAs(Map<String, Boolean> a, Map<String, Boolean> b) {
        for (String k : KEYS) {
            boolean va = Boolean.TRUE.equals(a.get(k));
            boolean vb = Boolean.TRUE.equals(b.get(k));
            if (va != vb) return false;
        }
        return true;
    }
}
