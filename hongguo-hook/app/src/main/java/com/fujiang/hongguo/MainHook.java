package com.fujiang.hongguo;

import com.fujiang.hongguo.hooks.AdHooks;
import com.fujiang.hongguo.hooks.AdLabelHooks;
import com.fujiang.hongguo.hooks.AdSdkHooks;
import com.fujiang.hongguo.hooks.LynxHooks;
import com.fujiang.hongguo.hooks.PageProbe;
import com.fujiang.hongguo.hooks.TabHooks;
import com.fujiang.hongguo.hooks.VipHooks;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 入口。红果免费短剧包名：com.phoenix.read
 * 内部类名全部是 com.dragon.read.*（字节番茄系同一套代码），所以 hook 目标写的是 dragon.read。
 *
 * 版本基线：红果 7.45.32（versionCode 74532，base.apk 156MB，26 个 dex）
 */
public class MainHook implements IXposedHookLoadPackage {

    /** 要 hook 的包名，海外版可以自己加 */
    private static final String[] TARGETS = {
            "com.phoenix.read",
    };

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (lp == null || lp.packageName == null) return;
        boolean hit = false;
        for (String p : TARGETS) {
            if (p.equals(lp.packageName)) { hit = true; break; }
        }
        if (!hit) return;

        Cfg.load();
        Log.i("========================================");
        Log.i("命中 " + lp.packageName + " | 进程=" + lp.processName);
        Log.i("master=" + Cfg.master() + " vip=" + Cfg.vip()
                + " ad=" + Cfg.ad() + " splash=" + Cfg.splash());

        final ClassLoader cl = lp.classLoader;
        if (cl == null) { Log.w("classLoader 为空，放弃"); return; }

        // 1) 会员 / 锁集 / 免广告特权
        if (Cfg.vip()) {
            try { VipHooks.install(cl); } catch (Throwable t) { Log.e("VipHooks 失败", t); }
        }
        // 2) App 层广告闸门（暂停广告、片尾广告、贴片图标层…）
        if (Cfg.ad()) {
            try { AdHooks.install(cl); } catch (Throwable t) { Log.e("AdHooks 失败", t); }
        }
        // 3) 开屏广告
        if (Cfg.splash()) {
            try { AdHooks.installSplash(cl); } catch (Throwable t) { Log.e("Splash 失败", t); }
        }
        // 3.5) 页面探针：把 VIP 相关 Activity/Fragment 名字打出来（日志用）
        try { PageProbe.install(cl); } catch (Throwable t) { Log.e("PageProbe 失败", t); }

        // 3.6) Lynx(AnnieX) 页面：会员页就是 BulletActivity 这个 Lynx 容器
        try { LynxHooks.install(cl); } catch (Throwable t) { Log.e("LynxHooks 失败", t); }

        // 4) 底部 tab 净化（商城 / 福利）
        if (Cfg.tab()) {
            try { TabHooks.install(cl); } catch (Throwable t) { Log.e("TabHooks 失败", t); }
        }
        // 5) 广告角标折叠（认文字+字号，通用兜底）
        if (Cfg.adLabel()) {
            try { AdLabelHooks.install(); } catch (Throwable t) { Log.e("AdLabelHooks 失败", t); }
        }
        // 6) 广告 SDK 兜底（穿山甲 load* 直接吞掉），默认关，需要时在 UI 里开
        if (Cfg.adSdk()) {
            try { AdSdkHooks.install(cl); } catch (Throwable t) { Log.e("AdSdkHooks 失败", t); }
        }

        Log.i("安装结束 | " + lp.packageName);
        Log.i("========================================");
    }
}
