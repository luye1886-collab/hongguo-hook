package com.fujiang.hongguo.hooks;

import com.fujiang.hongguo.Log;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 会员 / 锁集 / 免广告特权放行。
 *
 * 已按红果 7.45.32 反编译核对过的真实签名：
 *   PrivilegeManager#isVip()Z                       → 直接放 true
 *   PrivilegeManager#isAnyVip()Z
 *   PrivilegeManager#canReadShortStory()Z
 *   PrivilegeManager#hasVipShortSeriesPrivilege()Z  → 短剧锁集
 *   PrivilegeManager#hasNoAdFollAllScene()Z         → 全场景免广告
 *   PrivilegeManager#hasNoAdForShortSeries()Z       → 短剧免广告
 *   PrivilegeManager#getVipInfo()Lcom/dragon/read/user/model/VipInfoModel;
 *   PrivilegeManager#getAllVipInfo()Ljava/util/List;
 *   NsUserInfoDependImpl#isVip()Z
 *   NsUserInfoDependImpl#getVipInfoModel()Lcom/dragon/read/user/model/VipInfoModel;
 *   VipInfoModel(String,String,String,Z,Z,I,Z,VipCommonSubType)  ← 伪造模型用的构造器
 */
public final class VipHooks {

    private static Constructor<?> VIP_CTOR;
    private static Object VIP_SUB_TYPE;

    private static final String[] PM_BOOL = {
            "isVip",
            "isAnyVip",
            "canReadShortStory",
            "hasVipShortSeriesPrivilege",
            "hasNoAdFollAllScene",
            "hasNoAdForShortSeries",
            "hasNoAdPrivilege",
            "hasNoAdReadConsumptionPrivilege",
            "hasReadPaidBookPrivilege",
            "hasOfflineReadingPrivilege",
            "isForeverNoAd",
            "adVipAvailable",
            // 带参数的也一起放行（成品模块 viphook-2.3 也挂了这几个）
            "hasPrivilege",
            "isNoAd",
            "hasBookDownloadPrivilege",
    };

    /** 这些返回 false 更"干净"：付费入口、付费提示 */
    private static final String[] PM_FALSE = {
            "showPayVipEntranceInChapterEnd",
    };

    private VipHooks() {}

    public static void install(ClassLoader cl) {
        initFakeModel(cl);

        Class<?> pm = find(cl, "com.dragon.read.component.biz.impl.privilege.PrivilegeManager");
        if (pm != null) {
            for (String m : PM_BOOL) hookBool(pm, m, true);
            for (String m : PM_FALSE) hookBool(pm, m, false);
            hookInt(pm, "isBookAdFree", 1);   // I isBookAdFree(String) → 1 = 免广告
            hookVipInfoReturn(pm, "getVipInfo");
            hookListReturn(pm, "getAllVipInfo");
            Log.i("✓ PrivilegeManager 已接（" + PM_BOOL.length + " 个布尔 + getVipInfo）");
        } else {
            Log.w("PrivilegeManager 没找到，版本可能变了");
        }

        Class<?> ns = find(cl, "com.dragon.read.component.NsUserInfoDependImpl");
        if (ns != null) {
            hookBool(ns, "isVip", true);
            hookVipInfoReturn(ns, "getVipInfoModel");
            hookListReturn(ns, "getAllVipInfo");
            Log.i("✓ NsUserInfoDependImpl 已接");
        }

        Class<?> comic = find(cl, "com.dragon.read.component.NsComicAdDependImpl");
        if (comic != null) {
            hookBool(comic, "isVipUser", true);
            Log.i("✓ NsComicAdDependImpl.isVipUser");
        }

        // 特权模型自身 available() 也放行，防止某处绕过 hasXxx 直接读模型
        hookKmpVipCard(cl);
        hookVipCardText(cl);
        hookVipTextProbe(cl);
        hookVipBannerData(cl);
        hookNetProbe(cl);
        hookKmpJson(cl);
        hookAllWebUrls(cl);

        Class<?> pim = find(cl, "com.dragon.read.user.model.PrivilegeInfoModel");
        if (pim != null) {
            hookBool(pim, "available", true);
            hookBool(pim, "isForever", true);
        }
    }

    /* ---------------- 伪造 VipInfoModel ---------------- */

    private static void initFakeModel(ClassLoader cl) {
        try {
            Class<?> model = XposedHelpers.findClass("com.dragon.read.user.model.VipInfoModel", cl);
            Class<?> sub = XposedHelpers.findClass("com.dragon.read.rpc.model.VipCommonSubType", cl);
            Object[] consts = sub.getEnumConstants();
            VIP_SUB_TYPE = (consts != null && consts.length > 0) ? consts[0] : null;
            VIP_CTOR = model.getDeclaredConstructor(
                    String.class, String.class, String.class,
                    boolean.class, boolean.class, int.class,
                    boolean.class, sub);
            VIP_CTOR.setAccessible(true);
            Log.i("✓ VipInfoModel 构造器已就绪");
        } catch (Throwable t) {
            Log.w("伪造 VipInfoModel 失败: " + t);
        }
    }

    /** 造一个 2099 年到期、永久、无广告的假会员 */
    private static Object fakeVip() {
        if (VIP_CTOR == null) return null;
        try {
            return VIP_CTOR.newInstance(
                    "2099-12-31 23:59:59",   // 到期时间
                    "1",                     // 类型
                    "99999999",              // 天数/ID
                    Boolean.TRUE,            // isVip
                    Boolean.FALSE,           // isAutoRenew
                    Integer.valueOf(0),      // 状态
                    Boolean.TRUE,            // isForever
                    VIP_SUB_TYPE);
        } catch (Throwable t) {
            Log.w("fakeVip 构造失败: " + t);
            return null;
        }
    }

    private static void hookVipInfoReturn(Class<?> c, final String methodName) {
        try {
            XposedBridge.hookAllMethods(c, methodName, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object fake = fakeVip();
                    if (fake != null) p.setResult(fake);
                }
            });
            Log.i("  ✓ " + c.getSimpleName() + "#" + methodName);
        } catch (Throwable t) {
            Log.w("  ✗ " + methodName + " : " + t);
        }
    }

    private static void hookListReturn(Class<?> c, final String methodName) {
        try {
            XposedBridge.hookAllMethods(c, methodName, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object fake = fakeVip();
                    List<Object> one = new ArrayList<>(1);
                    if (fake != null) one.add(fake);
                    p.setResult(Collections.unmodifiableList(one));
                }
            });
            Log.i("  ✓ " + c.getSimpleName() + "#" + methodName);
        } catch (Throwable t) {
            Log.w("  ✗ " + methodName + " : " + t);
        }
    }


    /* ---------------- KMP 会员卡（Compose 页面） ---------------- */

    /**
     * 会员页那张橙色卡是 Compose 写的，读的是 KMP 模型
     * com.dragon.read.kmp.vip.impl.ui.e，字段实测：
     *   a:J   到期时间戳（毫秒）
     *   b:I   状态
     *   c:Ljava/lang/String;  显示的日期串
     * 不补这条，PrivilegeManager 全放 true 了，会员页照样显示真实到期日。
     */
    private static final long EXPIRE_2099 = 4102444799000L; // 2099-12-31 23:59:59

    private static void hookKmpVipCard(ClassLoader cl) {
        final Class<?> e;
        try {
            e = XposedHelpers.findClass("com.dragon.read.kmp.vip.impl.ui.e", cl);
        } catch (Throwable t) {
            Log.i("KMP 会员卡类不存在，跳过");
            return;
        }

        XC_MethodHook patch = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                Object obj = p.thisObject;
                if (obj == null) return;
                setField(obj, "a", Long.valueOf(EXPIRE_2099));
                setField(obj, "b", Integer.valueOf(1));
                setField(obj, "c", "2099-12-31");
            }
        };

        int n = 0;
        try {
            for (java.lang.reflect.Constructor<?> c : e.getDeclaredConstructors()) {
                try {
                    XposedBridge.hookMethod(c, patch);
                    n++;
                } catch (Throwable ignored) {
                }
            }
            XposedBridge.hookAllMethods(e, "update", patch);
            n++;
        } catch (Throwable t) {
            Log.w("KMP 会员卡 hook 失败: " + t);
        }
        if (n > 0) Log.i("✓ KMP 会员卡已改（" + n + " 处）");
    }

    /* ---------------- 会员页顶部那张橙色卡（ViewHolder 版） ---------------- */

    /**
     * 会员页真正的渲染类是 rl4.c（ViewHolder，onBind(Object,int) + s2(VipCommonSubType) 出日期串）。
     * 字符串常量 "会员至：" 就在这个类里 —— 反编译定位到的唯一命中点。
     * 这条把 s2 的返回值换掉，并打日志告诉原来的值是什么，方便对格式。
     */
    private static void hookVipCardText(ClassLoader cl) {
        final Class<?> holder;
        try {
            holder = XposedHelpers.findClass("rl4.c", cl);
        } catch (Throwable t) {
            Log.i("会员卡 ViewHolder(rl4.c) 不存在，跳过");
            return;
        }
        try {
            XposedBridge.hookAllMethods(holder, "s2", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object old = p.getResult();
                    Log.i("会员卡日期原值 = " + old);
                    String src = old == null ? "" : String.valueOf(old);
                    // 有日期就把日期换掉（保留 "会员至：" 这类前缀，避免出现两个前缀）
                    String out = src.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", "2099-12-31");
                    if (out.equals(src)) out = "2099-12-31";
                    p.setResult(out);
                }
            });
            Log.i("✓ 会员卡日期文本已接管 (rl4.c#s2)");
        } catch (Throwable t) {
            Log.w("rl4.c#s2 hook 失败: " + t);
        }
    }

    /* ---------------- 会员页文案探针（不管谁来画，只要落到 TextView 上就换） ---------------- */

    /**
     * 会员页那张卡到底谁画的？rl4.c#s2 装了但从来没被调用（日志里没有"原值"行），
     * 说明这页另有渲染路径。这一层直接拦 TextView#setText：
     *   - 命中「会员至」就打印原文，方便定位
     *   - 文本里带 20xx-xx-xx 的日期就换成 2099-12-31
     * 对原生 View 有效；如果日志里一行都没有，说明这页是 Compose 直接画布渲染，得换思路。
     */
    private static void hookVipTextProbe(ClassLoader cl) {
        // 1) rl4.c 的绑定/构造也打一笔，确认它到没到
        try {
            Class<?> holder = XposedHelpers.findClass("rl4.c", cl);
            XC_MethodHook probe = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Log.i("rl4.c 触发: " + p.method.getName());
                }
            };
            XposedBridge.hookAllConstructors(holder, probe);
            XposedBridge.hookAllMethods(holder, "onBind", probe);
        } catch (Throwable ignored) {
        }

        // 2) 全局 TextView 文案探针（放宽：只要带会员相关字眼就记一笔）
        try {
            XC_MethodHook hook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object a0 = p.args != null && p.args.length > 0 ? p.args[0] : null;
                        if (!(a0 instanceof CharSequence)) return;
                        String src = a0.toString();
                        if (src.isEmpty() || src.length() > 200) return;
                        boolean interesting = src.contains("会员") || src.contains("开通")
                                || src.contains("权益") || src.contains("兑换")
                                || src.matches(".*\\d{4}-\\d{1,2}-\\d{1,2}.*");
                        if (!interesting) return;
                        Log.i("TextView 文案: " + src);
                        if (src.contains("会员至")) {
                            String out = src.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", "2099-12-31");
                            if (!out.equals(src) && p.thisObject != null) {
                                ((android.widget.TextView) p.thisObject).setText(out);
                                Log.i("已改写为: " + out);
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            };
            XposedHelpers.findAndHookMethod(android.widget.TextView.class, "setText", CharSequence.class, hook);
            try {
                XposedHelpers.findAndHookMethod(android.widget.TextView.class, "setText",
                        CharSequence.class, android.widget.TextView.BufferType.class, hook);
            } catch (Throwable ignored) {
            }
            Log.i("✓ 会员页文案探针已挂 (TextView#setText)");
        } catch (Throwable t) {
            Log.w("TextView 探针失败: " + t);
        }
    }

    /* ---------------- 会员卡数据模型 VipBannerData ---------------- */

    /**
     * com.dragon.read.component.biz.api.data.VipBannerData 实测字段：
     *   boolean isVip; String tvVipPrivilege; String tvVipTitle;
     *   VipCommonSubType type; String vipCouponEntranceText;
     * "tvVipTitle" 这种命名一看就是直接往 TextView 里塞的文案（服务端下发），
     * 会员页顶部的「会员至：xxxx-xx-xx」极可能就是它。构造完直接改字段，源头就干净了。
     */
    private static void hookVipBannerData(ClassLoader cl) {
        final Class<?> model;
        try {
            model = XposedHelpers.findClass("com.dragon.read.component.biz.api.data.VipBannerData", cl);
        } catch (Throwable t) {
            Log.i("VipBannerData 不存在，跳过");
            return;
        }
        try {
            XposedBridge.hookAllConstructors(model, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object o = p.thisObject;
                    if (o == null) return;
                    Log.i("VipBannerData 构造: title=" + readField(o, "tvVipTitle")
                            + " priv=" + readField(o, "tvVipPrivilege"));
                    setField(o, "isVip", Boolean.TRUE);
                    setField(o, "tvVipTitle", "会员至：2099-12-31");
                    Object priv = readField(o, "tvVipPrivilege");
                    if (priv != null) {
                        String s2 = String.valueOf(priv).replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", "2099-12-31");
                        setField(o, "tvVipPrivilege", s2);
                    }
                }
            });
            Log.i("✓ VipBannerData 字段已接管");
        } catch (Throwable t) {
            Log.w("VipBannerData hook 失败: " + t);
        }
    }

    private static Object readField(Object obj, String name) {
        try {
            java.lang.reflect.Field f = obj.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable t) {
            return null;
        }
    }

    /* ---------------- 网络层探针：看服务端到底下发了什么 ---------------- */

    private static void hookNetProbe(ClassLoader cl) {
        try {
            Class<?> rb = XposedHelpers.findClass("okhttp3.ResponseBody", cl);
            XposedBridge.hookAllMethods(rb, "string", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult();
                    if (!(r instanceof String)) return;
                    String body = (String) r;
                    if (!body.contains("会员至") && !body.contains("vipEnd") && !body.contains("expireTime")) return;
                    int i = body.indexOf("会员至");
                    if (i < 0) i = body.indexOf("expireTime");
                    if (i < 0) i = body.indexOf("vipEnd");
                    Log.i("响应片段: " + body.substring(Math.max(0, i - 40), Math.min(body.length(), i + 80)));
                    if (body.contains("会员至")) {
                        p.setResult(body.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", "2099-12-31"));
                        Log.i("已改写响应体里的会员日期");
                    }
                }
            });
            Log.i("✓ 网络响应探针已挂 (okhttp3.ResponseBody)");
        } catch (Throwable t) {
            Log.i("okhttp 探针没挂上: " + t);
        }
    }

    /* ---------------- KMP JSON 层探针 ---------------- */

    /**
     * 红果 KMP 模块用 kotlinx.serialization（全包 252 处引用）。
     * 如果会员页是 Compose/KMP 写的、文案又是服务端下发的，那数据一定会经过
     * kotlinx.serialization.json.Json 的 decodeFromString / parseToJsonElement。
     * 在这两个入口拦原始 JSON 字符串，命中「会员至 / vipEnd / expireTime」就打印并改写。
     */
    private static void hookKmpJson(ClassLoader cl) {
        Class<?> json;
        try {
            json = XposedHelpers.findClass("kotlinx.serialization.json.Json", cl);
        } catch (Throwable t) {
            Log.i("kotlinx Json 不存在，跳过");
            return;
        }
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                try {
                    if (p.args == null) return;
                    for (Object a : p.args) {
                        if (!(a instanceof String)) continue;
                        String body = (String) a;
                        if (body.length() < 8 || body.length() > 200000) continue;
                        if (!body.contains("会员至") && !body.contains("vipEnd")
                                && !body.contains("expireTime") && !body.contains("vipExpire")) continue;
                        int i = body.indexOf("会员至");
                        if (i < 0) i = 0;
                        Log.i("KMP JSON 片段: " + body.substring(Math.max(0, i - 60),
                                Math.min(body.length(), i + 120)));
                        if (p.getResult() instanceof String && body.contains("会员至")) {
                            p.setResult(body.replaceAll("\\d{4}-\\d{1,2}-\\d{1,2}", "2099-12-31"));
                            Log.i("已改写 KMP JSON");
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        int n = 0;
        try {
            n += XposedBridge.hookAllMethods(json, "decodeFromString", hook).size();
        } catch (Throwable ignored) {
        }
        try {
            n += XposedBridge.hookAllMethods(json, "parseToJsonElement", hook).size();
        } catch (Throwable ignored) {
        }
        Log.i("✓ KMP JSON 探针已挂（" + n + " 个方法）");
    }

    private static int sWebCount = 0;

    /** WebView 全量 URL：如果会员页是 H5，这里一定会看到 */
    private static void hookAllWebUrls(ClassLoader cl) {
        try {
            XposedBridge.hookAllMethods(android.webkit.WebView.class, "loadUrl", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (sWebCount++ > 40) return;
                    Object a0 = p.args != null && p.args.length > 0 ? p.args[0] : null;
                    if (a0 != null) Log.i("WebView URL: " + a0);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static void setField(Object obj, String name, Object value) {
        try {
            java.lang.reflect.Field f = obj.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(obj, value);
        } catch (Throwable ignored) {
        }
    }

    /* ---------------- 小工具 ---------------- */

    private static void hookInt(Class<?> c, final String name, final int value) {
        try {
            XposedBridge.hookAllMethods(c, name, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (p.getResult() instanceof Integer) p.setResult(value);
                }
            });
        } catch (Throwable t) {
            Log.w("hookInt " + name + " 失败: " + t);
        }
    }

    private static void hookBool(Class<?> c, final String name, final boolean value) {
        try {
            XposedBridge.hookAllMethods(c, name, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (p.getResult() instanceof Boolean) p.setResult(value);
                }
            });
        } catch (Throwable t) {
            Log.w("hookBool " + name + " 失败: " + t);
        }
    }

    static Class<?> find(ClassLoader cl, String name) {
        try {
            return XposedHelpers.findClass(name, cl);
        } catch (Throwable t) {
            return null;
        }
    }
}
