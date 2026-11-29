package com.fujiang.hongguo;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 设置界面：全部代码手搓，不依赖任何 layout 资源，避免资源编译出错。
 * 开关写进 SharedPreferences("hg_cfg")，被 hook 的进程用 XSharedPreferences 读（配合 xposedsharedprefs=true）。
 */
public class SettingsActivity extends Activity {

    private SharedPreferences sp;

    private static final String[][] ITEMS = {
            // key, 标题, 说明, 默认
            {Cfg.K_MASTER, "总开关", "关掉后所有 hook 都不生效", "1"},
            {Cfg.K_VIP, "会员 / 锁集放行", "isVip、短剧锁集、免广告特权、伪造 VipInfoModel", "1"},
            {Cfg.K_AD, "播放器广告", "暂停页广告、片尾广告层、贴片图标层、漫改贴片", "1"},
            {Cfg.K_SPLASH, "开屏广告", "直接 finish OpeningScreenADActivity", "1"},
            {Cfg.K_TAB, "底部 Tab 净化", "移除「商城 / 福利」入口", "1"},
            {Cfg.K_LABEL, "广告角标折叠（实验）", "按文字+字号认角标并折叠卡片，可能误伤", "0"},
            {Cfg.K_SDK, "广告 SDK 兜底（实验）", "吞掉 load*/show*，本版本无内嵌 SDK 时无效果", "0"},
            {Cfg.K_LOG, "详细日志", "XposedBridge 日志里打印每一步结果", "1"},
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences(Cfg.PREFS, MODE_PRIVATE);
        if (!sp.contains(Cfg.K_MASTER)) seed();

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        root.setPadding(pad, pad, pad, pad);
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("红果净化");
        title.setTextSize(22);
        title.setTypeface(null, 1);
        title.setTextColor(Color.parseColor("#1A1D24"));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("目标：com.phoenix.read（红果免费短剧）\n改完开关请强制停止红果再打开");
        sub.setTextSize(12);
        sub.setTextColor(Color.parseColor("#8A90A0"));
        sub.setPadding(0, dp(6), 0, dp(14));
        root.addView(sub);

        for (String[] it : ITEMS) {
            root.addView(row(it[0], it[1], it[2]));
        }

        TextView tip = new TextView(this);
        tip.setText("基线：红果 7.45.32（versionCode 74532）。\n升级后如果某个开关没效果，看 LSPosed 日志里带「✗ / 未找到」的行，用 tools/scan_targets.py 重新扫一遍类名。");
        tip.setTextSize(11);
        tip.setTextColor(Color.parseColor("#B0B6C6"));
        tip.setPadding(0, dp(18), 0, 0);
        root.addView(tip);

        setContentView(sv);
    }

    private void seed() {
        SharedPreferences.Editor e = sp.edit();
        for (String[] it : ITEMS) e.putBoolean(it[0], "1".equals(it[3]));
        e.apply();
    }

    private View row(final String key, String name, String desc) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(10), 0, dp(10));

        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lpText = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        texts.setLayoutParams(lpText);

        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(15);
        t.setTextColor(Color.parseColor("#1A1D24"));
        texts.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(11.5f);
        d.setTextColor(Color.parseColor("#8A90A0"));
        d.setPadding(0, dp(2), dp(12), 0);
        texts.addView(d);

        Switch sw = new Switch(this);
        sw.setChecked(sp.getBoolean(key, "1".equals(defaultOf(key))));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton btn, boolean checked) {
                sp.edit().putBoolean(key, checked).apply();
            }
        });

        line.addView(texts);
        line.addView(sw);
        box.addView(line);
        return box;
    }

    private String defaultOf(String key) {
        for (String[] it : ITEMS) if (it[0].equals(key)) return it[3];
        return "0";
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
