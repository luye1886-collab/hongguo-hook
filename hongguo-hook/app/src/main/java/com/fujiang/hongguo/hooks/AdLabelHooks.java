package com.fujiang.hongguo.hooks;

import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.fujiang.hongguo.Log;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 通用「广告角标」折叠：不认类名，只认文字和字号。
 *
 * 思路（跟成品模块同一个思路）：TextView 设置文字时拦一下，
 * 文字命中广告词、且字号很小（角标通常 ≤ 11sp）→ 把它的卡片容器高度压成 0。
 *
 * 好处：换版本、换广告位、换 SDK 都不用改代码；
 * 坏处：可能误伤，所以单独一个开关，默认关。
 */
public final class AdLabelHooks {

    private static final String[] AD_WORDS = {
            "广告", "广告推广", "赞助", "推广", "合作", "AD", "Ad", "ad",
    };
    private static final float MAX_SP = 11.5f;

    private AdLabelHooks() {}

    public static void install() {
        try {
            XposedHelpers.findAndHookMethod(TextView.class, "setText", CharSequence.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object tvObj = p.thisObject;
                        if (!(tvObj instanceof TextView)) return;
                        TextView tv = (TextView) tvObj;
                        CharSequence cs = (CharSequence) p.args[0];
                        if (cs == null) return;
                        String text = cs.toString().trim();
                        if (!isAdWord(text)) return;
                        if (!isSmall(tv)) return;
                        hideCard(tv);
                    } catch (Throwable ignored) {
                    }
                }
            });
            Log.i("✓ 广告角标折叠已接（TextView#setText）");
        } catch (Throwable t) {
            Log.w("广告角标 hook 失败: " + t);
        }
    }

    private static boolean isAdWord(String text) {
        if (text.isEmpty() || text.length() > 8) return false;
        for (String w : AD_WORDS) {
            if (text.equalsIgnoreCase(w)) return true;
        }
        return false;
    }

    private static boolean isSmall(TextView tv) {
        float sp = tv.getTextSize(); // px
        float scaled = tv.getResources().getDisplayMetrics().scaledDensity;
        if (scaled <= 0) scaled = 1f;
        return (sp / scaled) <= MAX_SP;
    }

    /** 从 TextView 往上找两层容器，把高度压 0（保留布局结构，不炸 measure） */
    private static void hideCard(View v) {
        View target = v;
        for (int i = 0; i < 2; i++) {
            if (target.getParent() instanceof ViewGroup) {
                target = (View) target.getParent();
            } else {
                break;
            }
        }
        try {
            ViewGroup.LayoutParams lp = target.getLayoutParams();
            if (lp != null) {
                lp.height = 0;
                target.setLayoutParams(lp);
            }
            target.setVisibility(View.GONE);
        } catch (Throwable ignored) {
        }
    }
}
