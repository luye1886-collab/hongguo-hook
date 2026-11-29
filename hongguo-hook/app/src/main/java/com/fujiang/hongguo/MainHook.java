package com.fujiang.hongguo;

import android.app.Application;
import android.content.Context;

import com.fujiang.hongguo.hooks.AdHooks;
import com.fujiang.hongguo.hooks.AdLabelHooks;
import com.fujiang.hongguo.hooks.AdSdkHooks;
import com.fujiang.hongguo.hooks.LynxHooks;
import com.fujiang.hongguo.hooks.PageProbe;
import com.fujiang.hongguo.hooks.TabHooks;
import com.fujiang.hongguo.hooks.VipHooks;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 入口。
 *
 * Phase 2A · 阶段B（本次改动）：
 *   1. 配置读取时序：包加载 → hook Application#attach → 拿到 Context → 通过 Provider 读 JSON
 *      → 解析成功才继续；失败/超时/空/JSON 错误 → 本进程一个 Hook 都不装（fail-closed）
 *   2. 配置默认全 false（Cfg 内部无任何 default-true 回退）
 *   3. 幂等：包加载一次、配置读取一次、安装一次
 *
 * 未改动：所有 Hook 组实现（TabHooks 商城隐藏逻辑原样保留）、VIP 相关代码。
 */
public class MainHook implements IXposedHookLoadPackage {

    private static final String[] TARGETS = {
            "com.phoenix.read",
    };

    /** 包加载阶段只允许进入一次 */
    private static final AtomicBoolean ENTERED = new AtomicBoolean(false);
    /** 配置只读取一次（Application#attach 可能被多次调用） */
    private static final AtomicBoolean CONFIG_DONE = new AtomicBoolean(false);

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (lp == null || lp.packageName == null) return;
        boolean hit = false;
        for (String p : TARGETS) {
            if (p.equals(lp.packageName)) { hit = true; break; }
        }
        if (!hit) return;

        if (!ENTERED.compareAndSet(false, true)) {
            Log.w("重复回调，跳过二次进入 | 进程=" + lp.processName);
            return;
        }

        final String proc = lp.processName;
        final ClassLoader cl = lp.classLoader;

        // Application#attach 是"拿到 Context"的最早可靠时机
        try {
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            Context ctx = (p.args != null && p.args.length > 0)
                                    ? (Context) p.args[0] : null;
                            onContextReady(ctx, proc, cl);
                        }
                    });
            Log.i("已挂 Application#attach，等待读取配置 | 进程=" + proc);
        } catch (Throwable t) {
            Log.e("hook Application#attach 失败，尝试反射兜底", t);
            try {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Method m = at.getMethod("currentApplication");
                Object app = m.invoke(null);
                if (app instanceof Context) {
                    onContextReady((Context) app, proc, cl);
                } else {
                    Log.w("兜底也拿不到 Context，本进程 fail-closed | 进程=" + proc);
                }
            } catch (Throwable t2) {
                Log.e("兜底获取 Context 失败，本进程 fail-closed", t2);
            }
        }
    }

    /** Context 就绪：先读配置，再决定装不装 Hook */
    private void onContextReady(Context ctx, String proc, ClassLoader cl) {
        if (!CONFIG_DONE.compareAndSet(false, true)) {
            Log.w("配置已读过，跳过重复初始化 | 进程=" + proc);
            return;
        }

        boolean ok;
        try {
            ok = Cfg.load(ctx, proc);
        } catch (Throwable t) {
            Log.e("读取配置抛异常", t);
            ok = false;
        }

        // v2.8c：诊断行不受 log 开关控制（Log.w 恒输出）
        Log.w("MAINHOOK: process=" + proc
                + " result=" + Cfg.lastResult()
                + " elapsed=" + Cfg.lastElapsed() + "ms"
                + " hookAllowed=" + ok
                + " detail=" + Cfg.lastDetail());

        // 详细值仅在配置可读时输出（Log.i 仍受 log 开关控制）
        Log.i("配置读取结果: " + Cfg.statusLine() + " | 进程=" + proc);
        Log.i("配置值: " + Cfg.valuesLine() + " | 进程=" + proc);

        if (!ok) {
            // fail-closed：读不到就全都不装
            Log.w("✗ 配置不可用（fail-closed）：本进程不安装任何 Hook | 进程=" + proc);
            return;
        }
        if (!Cfg.master()) {
            Log.w("总开关关闭（master=false）：本进程不安装任何 Hook | 进程=" + proc);
            return;
        }

        installGroups(cl, proc);
    }

    private void installGroups(ClassLoader cl, String proc) {
        if (cl == null) { Log.w("classLoader 为空，放弃"); return; }

        StringBuilder groups = new StringBuilder();

        if (Cfg.vip()) {
            try { VipHooks.install(cl); groups.append("vip "); } catch (Throwable t) { Log.e("VipHooks 失败", t); }
        }
        if (Cfg.ad()) {
            try { AdHooks.install(cl); groups.append("ad "); } catch (Throwable t) { Log.e("AdHooks 失败", t); }
        }
        if (Cfg.splash()) {
            try { AdHooks.installSplash(cl); groups.append("splash "); } catch (Throwable t) { Log.e("Splash 失败", t); }
        }
        try { PageProbe.install(cl); groups.append("pageProbe "); } catch (Throwable t) { Log.e("PageProbe 失败", t); }
        try { LynxHooks.install(cl); groups.append("lynx "); } catch (Throwable t) { Log.e("LynxHooks 失败", t); }

        if (Cfg.tab()) {
            try { TabHooks.install(cl); groups.append("tab "); } catch (Throwable t) { Log.e("TabHooks 失败", t); }
        }
        if (Cfg.adLabel()) {
            try { AdLabelHooks.install(); groups.append("adLabel "); } catch (Throwable t) { Log.e("AdLabelHooks 失败", t); }
        }
        if (Cfg.adSdk()) {
            try { AdSdkHooks.install(cl); groups.append("adSdk "); } catch (Throwable t) { Log.e("AdSdkHooks 失败", t); }
        }

        Log.i("安装结束 | 进程=" + proc + " | 已装组: " + groups.toString().trim());
    }
}
