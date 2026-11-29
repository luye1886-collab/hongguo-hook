package com.fujiang.hongguo.hooks;

import android.app.Activity;
import android.os.Bundle;

import com.fujiang.hongguo.Log;

import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * App 层广告闸门。全部按红果 7.45.32 反编译出来的真实签名写：
 *
 *  SeriesPauseAdImpl（阅读/短剧暂停页广告）
 *    canShowPauseAd(Lwt4/h;)Z  enablePauseAd()Z  enableCoinBox()Z
 *    isDownloadAd(OneStopAdModel)Z
 *    requestAd(Lwt4/h;,Lba3/a;)V  onPauseAdShow(Lwt4/h;,Lba3/a;)V  onPauseAdShowIntercepted(String)V
 *
 *  AdVideoEndLayer  / AdIconLayer（播放器片尾广告层、贴片图标层）
 *    handleVideoEvent(Lqj8/l;)Z   onCreateView(...)Ljava/util/List;
 *
 *  PatchExperimentImpl（广告实验开关）
 *    enableCloseAd()Z  enablePatchAdShowOpt()Z  enablePatchAdUseAiStrategy()Z
 *    enableSkipRequestStrategy()Z  enableMusicPatchAd(String,String)Z
 *
 *  NsVideoCommentAdDependImpl#isVideoCommentAdEnable()Z
 *  MotionComicPatchAdImpl#enableMotionComicPatchAd()Z / canShowMotionComicPatchAd(X)Z
 *  OpeningScreenADActivity（开屏广告 Activity，直接 finish）
 */
public final class AdHooks {

    private AdHooks() {}

    public static void install(ClassLoader cl) {
        // ---- 暂停页广告 ----
        Class<?> pause = find(cl, "com.dragon.read.ad.onestop.seriespause.impl.SeriesPauseAdImpl");
        if (pause != null) {
            boolConst(pause, "canShowPauseAd", false);
            boolConst(pause, "enablePauseAd", false);
            boolConst(pause, "enableCoinBox", false);
            boolConst(pause, "isDownloadAd", false);
            skipVoid(pause, "requestAd");
            skipVoid(pause, "onPauseAdShow");
            skipVoid(pause, "onPauseAdShowIntercepted");
            Log.i("✓ SeriesPauseAdImpl 暂停广告已断");
        }

        // ---- 播放器广告层 ----
        Class<?> endLayer = find(cl, "com.dragon.read.pages.video.layers.advideoendlayer.AdVideoEndLayer");
        if (endLayer != null) {
            boolConst(endLayer, "handleVideoEvent", false);
            emptyList(endLayer, "onCreateView");
            Log.i("✓ AdVideoEndLayer 片尾广告层已断");
        }
        Class<?> iconLayer = find(cl, "com.dragon.read.pages.video.layers.adiconlayer.AdIconLayer");
        if (iconLayer != null) {
            boolConst(iconLayer, "handleVideoEvent", false);
            emptyList(iconLayer, "onCreateView");
            Log.i("✓ AdIconLayer 贴片图标层已断");
        }

        // ---- 广告实验开关 ----
        Class<?> patch = find(cl, "com.dragon.read.ad.onestop.impl.PatchExperimentImpl");
        if (patch != null) {
            boolConst(patch, "enableCloseAd", true);          // 让"关闭广告"按钮可用
            boolConst(patch, "enablePatchAdShowOpt", false);
            boolConst(patch, "enablePatchAdUseAiStrategy", false);
            boolConst(patch, "enableSkipRequestStrategy", false);
            boolConst(patch, "enableMusicPatchAd", false);
            Log.i("✓ PatchExperimentImpl 实验开关已改");
        }

        // ---- 评论广告 ----
        Class<?> comment = find(cl, "com.dragon.read.ad.onestop.comment.NsVideoCommentAdDependImpl");
        if (comment != null) {
            boolConst(comment, "isVideoCommentAdEnable", false);
            Log.i("✓ 评论广告已关");
        }

        // ---- 漫改/漫画贴片 ----
        Class<?> comic = find(cl, "com.dragon.read.ad.onestop.motioncomicpatch.impl.MotionComicPatchAdImpl");
        if (comic != null) {
            boolConst(comic, "enableMotionComicPatchAd", false);
            boolConst(comic, "canShowMotionComicPatchAd", false);
            Log.i("✓ 漫改贴片广告已关");
        }
    }

    /* ---------------- 开屏广告 ---------------- */

    public static void installSplash(ClassLoader cl) {
        try {
            Class<?> splash = XposedHelpers.findClass(
                    "com.dragon.read.ad.openingscreenad.OpeningScreenADActivity", cl);
            XposedBridge.hookAllMethods(splash, "onCreate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object act = p.thisObject;
                        if (act instanceof Activity) ((Activity) act).finish();
                        Log.i("开屏广告 Activity 已 finish");
                    } catch (Throwable ignored) {
                    }
                }
            });
            Log.i("✓ OpeningScreenADActivity 已接");
        } catch (Throwable t) {
            Log.w("开屏广告类未找到: " + t);
        }
    }

    /* ---------------- 工具 ---------------- */

    private static Class<?> find(ClassLoader cl, String name) {
        try {
            return XposedHelpers.findClass(name, cl);
        } catch (Throwable t) {
            Log.w("类不存在: " + name);
            return null;
        }
    }

    private static void boolConst(Class<?> c, final String name, final boolean value) {
        try {
            XposedBridge.hookAllMethods(c, name, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (p.getResult() instanceof Boolean) p.setResult(value);
                }
            });
        } catch (Throwable t) {
            Log.w("boolConst " + name + " : " + t);
        }
    }

    private static void skipVoid(Class<?> c, final String name) {
        try {
            XposedBridge.hookAllMethods(c, name, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    p.setResult(null);
                }
            });
        } catch (Throwable t) {
            Log.w("skipVoid " + name + " : " + t);
        }
    }

    private static void emptyList(Class<?> c, final String name) {
        try {
            XposedBridge.hookAllMethods(c, name, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (p.getResult() instanceof List) p.setResult(new ArrayList<>());
                }
            });
        } catch (Throwable t) {
            Log.w("emptyList " + name + " : " + t);
        }
    }
}
