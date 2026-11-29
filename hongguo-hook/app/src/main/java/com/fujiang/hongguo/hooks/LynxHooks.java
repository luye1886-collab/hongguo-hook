package com.fujiang.hongguo.hooks;

import com.fujiang.hongguo.Log;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Lynx（字节跨端 UI 框架 AnnieX）页面 hook —— 会员页就活在这一层。
 *
 * 实测链路（红果 7.45.32）：
 *   1. 打开会员页 -> com.dragon.read.pages.bullet.BulletActivity（Lynx 容器）
 *   2. LynxTemplateRender#loadTemplate 被调用，参数实测为
 *        LynxLoadMeta { byte[] binaryData / TemplateData initialData /
 *                       TemplateData globalProps / Map lynxViewConfig / String url }
 *      以及 (byte[136807], TemplateData, "/data/user/0/.../.geckox/...")
 *      URL 形如 https://lf-normal-gr-sourcecdn.bytegecko.com/obj/byte-g...
 *      Gecko 下发的 Lynx 模板，所以 APK 里搜不到任何会员文案。
 *   3. 数据在 TemplateData 里（private Map mData），也会走 updateData(Map/String)。
 *
 * 处理策略：
 *   byte[] 模板  -> 按字节找 yyyy-MM-dd，等长替换 2099-12-31（二进制模板也安全）
 *   LynxLoadMeta -> 反射遍历字段，binaryData 打字节补丁，initialData/globalProps 打数据补丁
 *   TemplateData -> 取 mData（拿不到就 toMap()），递归改日期/时间戳，再 updateData 回写
 *   Map          -> 递归处理，key 命中 expire/vip/member/end_time 的毫秒时间戳换成 2099
 */
public final class LynxHooks {

    private static final String DATE = "2099-12-31";
    private static final long TS_2099 = 4102444799000L;

    private LynxHooks() {}

    public static void install(ClassLoader cl) {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (p.args == null) return;
                for (int i = 0; i < p.args.length; i++) {
                    Object a = p.args[i];
                    try {
                        if (a instanceof byte[]) {
                            p.args[i] = patchBytes((byte[]) a);
                        } else if (a instanceof Map) {
                            patchMap((Map<?, ?>) a, 0);
                        } else if (a != null) {
                            String cn = a.getClass().getName();
                            if (cn.equals("com.lynx.tasm.TemplateData")) {
                                patchTemplateData(a);
                            } else if (cn.equals("com.lynx.tasm.LynxLoadMeta")) {
                                patchLoadMeta(a);
                            } else if (a instanceof String) {
                                String s = (String) a;
                                if (s.length() < 400000 && looksInteresting(s)) {
                                    Log.i("Lynx 字符串片段: " + snippet(s));
                                    p.args[i] = s.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", DATE);
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        };

        int n = 0;
        try {
            Class<?> lv = XposedHelpers.findClass("com.lynx.tasm.LynxView", cl);
            for (String m : new String[]{"renderTemplate", "updateData", "loadTemplate"}) {
                n += XposedBridge.hookAllMethods(lv, m, hook).size();
            }
            Log.i("✓ LynxView 入口已接（" + n + "）");
        } catch (Throwable t) {
            Log.i("LynxView 未找到");
        }

        try {
            Class<?> tr = XposedHelpers.findClass("com.lynx.tasm.LynxTemplateRender", cl);
            int k = 0;
            for (String m : new String[]{"renderTemplate", "loadTemplate", "updateData"}) {
                k += XposedBridge.hookAllMethods(tr, m, hook).size();
            }
            Log.i("✓ LynxTemplateRender 已接（" + k + "）");
        } catch (Throwable t) {
            Log.w("LynxTemplateRender 未找到: " + t);
        }

        hookLynxHttp(cl);

        try {
            Class<?> tp = XposedHelpers.findClass("com.lynx.tasm.provider.AbsTemplateProvider", cl);
            XposedBridge.hookAllMethods(tp, "loadTemplate", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    Object a0 = p.args != null && p.args.length > 0 ? p.args[0] : null;
                    if (a0 instanceof String) Log.i("Lynx 模板URL: " + a0);
                }
            });
        } catch (Throwable ignored) {
        }
    }


    /* ---------------- Lynx 网络层：JS 拉数据的那条线 ---------------- */

    /**
     * 实测存在：com.lynx.jsbridge.network.HttpResponse
     *   byte[] getHttpBody() / void setHttpBody(byte[])   ← 能读能写，正好
     * com.lynx.jsbridge.network.LynxHttpRunner#request(HttpRequest, Callback)
     * com.lynx.jsbridge.network.LynxHttpRunner$1#invoke(HttpResponse)   ← 回调
     * com.lynx.jsbridge.LynxFetchModule$1/$2#invoke(HttpResponse)       ← fetch
     *
     * Lynx 页面（vip-page/template.js）里的数据是 JS 自己拉的，
     * 所以 Java 侧看不见 Map/TemplateData —— 只能在这一层改 HTTP body。
     */
    private static void hookLynxHttp(ClassLoader cl) {
        XC_MethodHook bodyHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Object resp = (p.args != null && p.args.length > 0) ? p.args[0] : null;
                    if (resp == null) return;
                    java.lang.reflect.Method gb = resp.getClass().getMethod("getHttpBody");
                    Object b = gb.invoke(resp);
                    if (!(b instanceof byte[])) return;
                    byte[] body = (byte[]) b;
                    String s = new String(body, StandardCharsets.UTF_8);
                    if (!s.contains("expire") && !s.contains("vip") && !s.contains("会员至")) return;
                    Log.i("Lynx HTTP 响应: " + s.substring(0, Math.min(s.length(), 300)));
                    String out = patchJson(s);
                    if (!out.equals(s)) {
                        java.lang.reflect.Method sb = resp.getClass().getMethod("setHttpBody", byte[].class);
                        sb.invoke(resp, out.getBytes(StandardCharsets.UTF_8));
                        Log.i("Lynx HTTP 响应已改写，长度 " + body.length + " -> " + out.length());
                    }
                } catch (Throwable t) {
                    Log.w("Lynx HTTP 处理失败: " + t);
                }
            }
        };

        int n = 0;
        for (String cn : new String[]{
                "com.lynx.jsbridge.network.LynxHttpRunner$1",
                "com.lynx.jsbridge.LynxFetchModule$1",
                "com.lynx.jsbridge.LynxFetchModule$2"}) {
            try {
                Class<?> c = XposedHelpers.findClass(cn, cl);
                n += XposedBridge.hookAllMethods(c, "invoke", bodyHook).size();
            } catch (Throwable ignored) {
            }
        }
        Log.i("✓ Lynx HTTP 回调已接（" + n + "）");

        try {
            Class<?> r = XposedHelpers.findClass("com.lynx.jsbridge.network.LynxHttpRunner", cl);
            XposedBridge.hookAllMethods(r, "request", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        Object req = (p.args != null && p.args.length > 0) ? p.args[0] : null;
                        if (req == null) return;
                        java.lang.reflect.Method m = req.getClass().getMethod("getUrl");
                        Object u = m.invoke(req);
                        if (u != null) Log.i("Lynx 请求 URL: " + u);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 直接对 JSON 文本做替换：日期串、expire 系字段的时间戳（秒/毫秒都管） */
    private static String patchJson(String s) {
        String out = s.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", DATE);
        try {
            out = out.replaceAll("(\"(?:[a-zA-Z_]*expire[a-zA-Z_]*|vip_end[a-zA-Z_]*|vip_end)\"\\s*:\\s*)(\\d{13})", "$1" + TS_2099);
            out = out.replaceAll("(\"(?:[a-zA-Z_]*expire[a-zA-Z_]*|vip_end[a-zA-Z_]*|vip_end)\"\\s*:\\s*)(\\d{10})", "$1" + (TS_2099 / 1000));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /* ---------------- byte[] 模板：字节级日期替换 ---------------- */

    private static byte[] patchBytes(byte[] src) {
        try {
            byte[] out = null;
            int hits = 0;
            int i = 0;
            byte[] rep = DATE.getBytes(StandardCharsets.US_ASCII);
            while (i + 10 <= src.length) {
                if (isDateAt(src, i)) {
                    if (out == null) out = src.clone();
                    System.arraycopy(rep, 0, out, i, 10);
                    hits++;
                    i += 10;
                } else {
                    i++;
                }
            }
            if (hits > 0) {
                Log.i("Lynx 模板字节级替换: " + hits + " 处（长度 " + src.length + "）");
                return out;
            }
            String str = new String(src, StandardCharsets.UTF_8);
            if (str.contains("会员至")) Log.i("Lynx 模板命中: " + snippet(str));
            return src;
        } catch (Throwable t) {
            return src;
        }
    }

    private static boolean isDateAt(byte[] b, int i) {
        for (int k = 0; k < 10; k++) {
            byte c = b[i + k];
            if (k == 4 || k == 7) {
                if (c != '-') return false;
            } else if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /* ---------------- LynxLoadMeta ---------------- */

    private static void patchLoadMeta(Object meta) {
        try {
            Class<?> c = meta.getClass();
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                f.setAccessible(true);
                Object v;
                try {
                    v = f.get(meta);
                } catch (Throwable t) {
                    continue;
                }
                if (v == null) continue;
                String type = v.getClass().getName();
                try {
                    if (f.getType() == byte[].class) {
                        f.set(meta, patchBytes((byte[]) v));
                    } else if (type.equals("com.lynx.tasm.TemplateData")) {
                        patchTemplateData(v);
                    } else if (v instanceof Map) {
                        patchMap((Map<?, ?>) v, 0);
                    } else if (v instanceof String && ((String) v).length() < 500) {
                        Log.i("LynxLoadMeta." + f.getName() + " = " + v);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            Log.w("patchLoadMeta 失败: " + t);
        }
    }

    /* ---------------- TemplateData ---------------- */

    private static void patchTemplateData(Object td) {
        try {
            Map data = null;
            try {
                java.lang.reflect.Field f = td.getClass().getDeclaredField("mData");
                f.setAccessible(true);
                Object v = f.get(td);
                if (v instanceof Map) data = (Map) v;
            } catch (Throwable ignored) {
            }
            if (data == null) {
                try {
                    Object v = td.getClass().getMethod("toMap").invoke(td);
                    if (v instanceof Map) data = (Map) v;
                } catch (Throwable ignored) {
                }
            }
            if (data == null) return;

            int printed = 0;
            for (Object k : data.keySet()) {
                if (printed++ > 30) break;
                Object v = data.get(k);
                String vs = String.valueOf(v);
                if (vs.length() > 70) vs = vs.substring(0, 70) + "…";
                Log.i("TemplateData." + k + " = " + vs);
            }

            int before = data.size();
            patchMap(data, 0);
            Log.i("TemplateData 处理完成：" + before + " -> " + data.size());

            try {
                td.getClass().getMethod("updateData", Map.class).invoke(td, data);
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            Log.w("patchTemplateData 失败: " + t);
        }
    }

    /* ---------------- Map 递归 ---------------- */

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void patchMap(Map map, int depth) {
        if (map == null || depth > 4) return;
        try {
            for (Object k : map.keySet().toArray()) {
                Object v;
                try {
                    v = map.get(k);
                } catch (Throwable t) {
                    continue;
                }
                if (v instanceof String) {
                    String s = (String) v;
                    if (s.matches(".*\\d{4}-\\d{1,2}-\\d{1,2}.*")) {
                        String out = s.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", DATE);
                        try {
                            map.put(k, out);
                            Log.i("Lynx 数据改写 " + k + ": " + s + " -> " + out);
                        } catch (Throwable ignored) {
                        }
                    } else if (s.contains("会员至")) {
                        Log.i("Lynx 数据命中 " + k + ": " + s);
                    }
                } else if (v instanceof Map) {
                    patchMap((Map) v, depth + 1);
                } else if (v instanceof Number) {
                    String key = String.valueOf(k).toLowerCase();
                    if (key.matches(".*(expire|vip|member|end_time|endtime|deadline|due|rights).*")) {
                        long n = ((Number) v).longValue();
                        if (n > 1600000000000L && n < 2300000000000L) {
                            try {
                                map.put(k, TS_2099);
                                Log.i("Lynx 时间戳改写 " + key + ": " + n + " -> " + TS_2099);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /* ---------------- 工具 ---------------- */

    private static boolean looksInteresting(String s) {
        return s.contains("会员至") || s.contains("vipEnd") || s.contains("expireTime")
                || s.contains("vipExpire") || s.contains("会员");
    }

    private static String snippet(String s) {
        int i = s.indexOf("会员至");
        if (i < 0) i = s.indexOf("vip");
        if (i < 0) i = 0;
        return s.substring(Math.max(0, i - 50), Math.min(s.length(), i + 100));
    }
}
