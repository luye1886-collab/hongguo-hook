package com.fujiang.hongguo;

import com.fujiang.hongguo.hooks.AdHooks;
import com.fujiang.hongguo.hooks.AdLabelHooks;
import com.fujiang.hongguo.hooks.AdSdkHooks;
import com.fujiang.hongguo.hooks.LynxHooks;
import com.fujiang.hongguo.hooks.PageProbe;
import com.fujiang.hongguo.hooks.TabHooks;
import com.fujiang.hongguo.hooks.VipHooks;

import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 入口。红果免费短剧包名：com.phoenix.read
 * 内部类名全部是 com.dragon.read.*（字节番茄系同一套代码），所以 hook 目标写的是 dragon.read。
 *
 * 版本基线：红果 7.45.32（versionCode 74532，base.apk 156MB，26 个 dex）
 *
 * Phase 2 · 第一小阶段（本次改动）：
 *   1. 幂等保护：每个进程只允许安装一次，重复回调直接跳过并记录
 *   2. 统一总开关：master=false 时所有 Hook（含 PageProbe / LynxHooks）一律不安装
 *
 * 设计约束：
 *   - 幂等标记在"开始安装前"置位，宁可少装也不重复装（重复 hook 会导致行为叠加）
 *   - 总开关读取失败时默认 true，保持与 Cfg 的既有语义一致
 */
public class MainHook implements IXposedHookLoadPackage {

    /** 要 hook 的包名，海外版可以自己加 */
    private static final String[] TARGETS = {
            "com.phoenix.read",
    };

    /** 进程级幂等标记：本进程已经走过一次安装流程就不再重复 */
    private static final AtomicBoolean INSTALL_BEGUN = new AtomicBoolean(false);

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (lp == null || lp.packageName == null) return;
        boolean hit = false;
        for (String p : TARGETS) {
            if (p.equals(lp.packageName)) { hit = true; break; }
        }
        if (!hit) return;

        // ---- 幂等保护 ----
        if (!INSTALL_BEGUN.compareAndSet(false, true)) {
            try {
                Log.w("重复回调，跳过二次安装 | 进程=" + lp.processName);
            } catch (Throwable ignored) {
            }
            return;
        }

        Cfg.load();

        // ---- 统一总开关 ----
        if (!Cfg.master()) {
            try {
                Log.i("总开关关闭（master=false），本进程不安装任何 Hook | 进程=" + lp.processName);
            } catch (Throwable ignored) {
            }
            return;
        }

        Log.i("========================================");
        Log.i("命中 " + lp.packageName + " | 进程=" + lp.processName);
        Log.i("master=true vip=" + Cfg.vip() + " ad=" + Cfg.ad()
                + " splash=" + Cfg.splash() + " tab=" + Cfg.tab()
                + " adLabel=" + Cfg.adLabel() + " adSdk=" + Cfg.adSdk());

        final ClassLoader cl = lp.classLoader;
        if (cl == null) { Log.w("classLoader 为空，放弃"); return; }

        StringBuilder groups = new StringBuilder();

        // 1) 会员 / 锁集 / 免广告特权
        if (Cfg.vip()) {
            try { VipHooks.install(cl); groups.append("vip "); } catch (Throwable t) { Log.e("VipHooks 失败", t); }
        }
        // 2) App 层广告闸门（暂停广告、片尾广告、贴片图标层…）
        if (Cfg.ad()) {
            try { AdHooks.install(cl); groups.append("ad "); } catch (Throwable t) { Log.e("AdHooks 失败", t); }
        }
        // 3) 开屏广告
        if (Cfg.splash()) {
            try { AdHooks.installSplash(cl); groups.append("splash "); } catch (Throwable t) { Log.e("Splash 失败", t); }
        }
        // 3.5) 页面探针（观测用；受总开关约束，独立开关见下一小阶段）
        try { PageProbe.install(cl); groups.append("pageProbe "); } catch (Throwable t) { Log.e("PageProbe 失败", t); }

        // 3.6) Lynx(AnnieX) 页面观测与改写
        try { LynxHooks.install(cl); groups.append("lynx "); } catch (Throwable t) { Log.e("LynxHooks 失败", t); }

        // 4) 底部 tab 净化（商城 / 福利）—— 已验证功能，行为保持不变
        if (Cfg.tab()) {
            try { TabHooks.install(cl); groups.append("tab "); } catch (Throwable t) { Log.e("TabHooks 失败", t); }
        }
        // 5) 广告角标折叠（认文字+字号，通用兜底）
        if (Cfg.adLabel()) {
            try { AdLabelHooks.install(); groups.append("adLabel "); } catch (Throwable t) { Log.e("AdLabelHooks 失败", t); }
        }
        // 6) 广告 SDK 兜底（穿山甲 load* 直接吞掉），默认关，需要时在 UI 里开
        if (Cfg.adSdk()) {
            try { AdSdkHooks.install(cl); groups.append("adSdk "); } catch (Throwable t) { Log.e("AdSdkHooks 失败", t); }
        }

        Log.i("安装结束 | " + lp.packageName + " | 已装组: " + groups.toString().trim());
        Log.i("========================================");
    }
}
