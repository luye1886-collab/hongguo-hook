package com.fujiang.hongguo.hooks;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.fujiang.hongguo.Log;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 底部 tab 净化：干掉「商城 / 福利」。
 *
 * 逆向结论（红果 7.45.32）：
 *   1. 底部栏由 com.dragon.read.pages.main.MainFragmentActivity#P1(BottomTabBarLayout, boolean) 装配
 *   2. tab 的显示配置来自 Polaris（字节配置中心），有回调 onWelfareTabSettingChanged(PolarisConfigCenter$a)
 *      —— 这就是为什么在数据层（getBottomTabBarItemDataList）过滤没用：UI 直接吃配置。
 *   3. 枚举 com.dragon.read.rpc.model.BottomTabBarItemType 的常量：
 *      Novel / VideoSeriesFeedTab / ShopMall / LuckyBenefit / MyProfile / UgcTab / UnknownTabBar
 *
 * 所以 v3 改成两层：
 *   A. 数据层过滤（无害兜底，列表里少两项）
 *   B. 视图层隐藏（关键）：P1 装配完底部栏后，遍历控件树，把文字是「商城 / 福利」的那个 tab
 *      连容器一起 GONE 掉。不动点击逻辑，不会出现"看得见点不开"的鬼按钮。
 */
public final class TabHooks {

    private static final String[] BANNED = {"ShopMall", "LuckyBenefit", "LUCKY_BENEFIT", "SHOP_MALL"};
    private static final String[] BANNED_LABELS = {"商城", "福利", "福利中心"};

    private TabHooks() {}

    public static void install(ClassLoader cl) {
        // A. 数据层兜底
        Class<?> ns = find(cl, "com.dragon.read.component.NsCommonDependImpl");
        if (ns != null) {
            hookListFilter(ns, "getBottomTabBarItemDataList");
            Log.i("✓ tab 数据源过滤已接 (NsCommonDependImpl)");
        }
        Class<?> tab = find(cl, "com.dragon.read.pages.main.b5");
        if (tab != null) {
            try {
                XposedBridge.hookAllMethods(tab, "r", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        Object arg = p.args != null && p.args.length > 0 ? p.args[0] : null;
                        if (arg instanceof List) filterInPlace((List<?>) arg);
                    }
                });
                Log.i("✓ tab 列表过滤已接 (b5#r)");
            } catch (Throwable t) {
                Log.w("b5#r hook 失败: " + t);
            }
        }

        // B. 视图层隐藏（真正见效的那层）
        hookBarLayout(cl);
    }

    /* ---------------- 视图层：等底部栏装配完，按文字把 tab 扣掉 ---------------- */

    private static void hookBarLayout(ClassLoader cl) {
        Class<?> act = find(cl, "com.dragon.read.pages.main.MainFragmentActivity");
        if (act == null) {
            Log.w("MainFragmentActivity 未找到，tab 视图层放弃");
            return;
        }
        try {
            XposedBridge.hookAllMethods(act, "P1", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object a0 = (p.args != null && p.args.length > 0) ? p.args[0] : null;
                    if (!(a0 instanceof View)) return;
                    final View bar = (View) a0;
                    final Handler h = new Handler(Looper.getMainLooper());
                    // 配置回填是异步的，扫 6 次、每次间隔 700ms
                    for (int i = 0; i < 6; i++) {
                        h.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                hideBannedTabs(bar);
                            }
                        }, 300 + i * 700L);
                    }
                    Log.i("✓ 底部栏装配钩子已接 (MainFragmentActivity#P1)");
                }
            });
        } catch (Throwable t) {
            Log.w("P1 hook 失败: " + t);
        }
    }

    /** 递归找文字是「商城/福利」的 TextView，把它到 bar 之间的这层容器 GONE 掉 */
    private static void hideBannedTabs(View bar) {
        try {
            if (!(bar instanceof ViewGroup)) return;
            List<View> hits = new ArrayList<>();
            collect(bar, hits, 0);
            for (View tv : hits) {
                View item = tv;
                // 往上爬到 bar 的直接子 View，就是整个 tab 按钮容器
                while (item.getParent() instanceof View && item.getParent() != bar) {
                    item = (View) item.getParent();
                    if (item.getParent() == bar) break;
                }
                if (item == bar) continue;
                item.setVisibility(View.GONE);
                ViewGroup.LayoutParams lp = item.getLayoutParams();
                if (lp != null) {
                    lp.width = 0;
                    lp.height = 0;
                    item.setLayoutParams(lp);
                }
                Log.i("已隐藏底部 tab: " + ((TextView) tv).getText());
            }
        } catch (Throwable t) {
            Log.w("隐藏 tab 失败: " + t);
        }
    }

    private static void collect(View v, List<View> out, int depth) {
        if (depth > 12) return;
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            String s = cs == null ? "" : cs.toString().trim();
            for (String b : BANNED_LABELS) {
                if (s.equals(b)) {
                    out.add(v);
                    return;
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collect(g.getChildAt(i), out, depth + 1);
            }
        }
    }

    /* ---------------- 数据层工具 ---------------- */

    private static void hookListFilter(Class<?> c, final String name) {
        try {
            XposedBridge.hookAllMethods(c, name, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult();
                    if (!(r instanceof List)) return;
                    List<?> src = (List<?>) r;
                    if (src.size() <= 2) return;
                    List<Object> out = new ArrayList<>(src.size());
                    for (Object o : src) {
                        if (o != null && isBanned(String.valueOf(o))) continue;
                        out.add(o);
                    }
                    if (out.size() != src.size()) p.setResult(out);
                }
            });
        } catch (Throwable t) {
            Log.w("hookListFilter " + name + " 失败: " + t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void filterInPlace(List list) {
        try {
            if (list.size() <= 2) return;
            Iterator it = list.iterator();
            while (it.hasNext()) {
                Object item = it.next();
                if (item != null && isBanned(String.valueOf(item))) it.remove();
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isBanned(String s) {
        if (s == null) return false;
        for (String b : BANNED) {
            if (s.contains(b)) return true;
        }
        return false;
    }

    private static Class<?> find(ClassLoader cl, String name) {
        try {
            return XposedHelpers.findClass(name, cl);
        } catch (Throwable t) {
            Log.w("类不存在: " + name);
            return null;
        }
    }
}
