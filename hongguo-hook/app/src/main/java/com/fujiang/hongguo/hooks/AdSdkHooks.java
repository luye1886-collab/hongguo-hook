package com.fujiang.hongguo.hooks;

import com.fujiang.hongguo.Log;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 广告 SDK 兜底层（默认关闭）。
 *
 * 实测结论：红果 7.45.32 的 base.apk 里**没有内嵌**穿山甲/优量汇/快手 SDK 的实现类
 * （全盘只有 4 个 com.bytedance.sdk.openadsdk.playable.* 的声明，优量汇、快手 0 命中），
 * 广告能力走的是字节 KMP 的 OneStop 层 + native，所以这一层只能做"尽力而为"：
 *   - 存在的 playable 类：show/load 全吞
 *   - 未来版本如果真把 SDK 塞进 dex，这里能自动接住 load* / show* 方法
 */
public final class AdSdkHooks {

    private static final String[] CANDIDATE_CLASSES = {
            "com.bytedance.sdk.openadsdk.playable.PlayablePlugin",
            "com.bytedance.sdk.openadsdk.TTAdNativeImpl",
            "com.bytedance.sdk.openadsdk.TTAdSdk",
            "com.qq.e.ads.NativeAbstractMediator",
            "com.kwad.sdk.api.KsAdSDKImpl",
    };

    private AdSdkHooks() {}

    public static void install(ClassLoader cl) {
        int hooked = 0;
        for (String name : CANDIDATE_CLASSES) {
            Class<?> c;
            try {
                c = XposedHelpers.findClass(name, cl);
            } catch (Throwable t) {
                continue;
            }
            hooked += killLoadAndShow(c);
        }
        if (hooked == 0) {
            Log.i("广告 SDK 兜底：本版本未内嵌广告 SDK（KMP/native 承载），跳过");
        } else {
            Log.i("✓ 广告 SDK 兜底：已吞 " + hooked + " 处 load/show");
        }
    }

    private static int killLoadAndShow(Class<?> c) {
        int n = 0;
        try {
            List<Method> targets = new ArrayList<>();
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isAbstract(m.getModifiers())) continue;
                String name = m.getName();
                if (name.startsWith("load") || name.equals("show") || name.startsWith("show")) {
                    targets.add(m);
                }
            }
            for (Method m : targets) {
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            p.setResult(null);
                        }
                    });
                    n++;
                } catch (Throwable ignored) {
                }
            }
            if (n > 0) Log.i("  ✓ " + c.getSimpleName() + " 吞掉 " + n + " 个方法");
        } catch (Throwable t) {
            Log.w("SDK 处理失败 " + c.getName() + " : " + t);
        }
        return n;
    }
}
