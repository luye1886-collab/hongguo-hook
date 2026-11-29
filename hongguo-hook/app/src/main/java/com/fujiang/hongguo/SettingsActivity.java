package com.fujiang.hongguo;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * 设置界面：全部代码手搓，不依赖任何 layout 资源，避免资源编译出错。
 *
 * Phase 2A · 阶段A（本次改动）：
 *   1. 写入从 apply() 改为 commit()，并检查返回值
 *   2. 写入后立即回读（readback），与期望值比对
 *   3. 保存结果写进 logcat（TAG=HGCFG）+ 界面状态栏，失败弹 Toast
 *   4. seed() 同样改 commit，并打印结果
 *   5. 界面顶部显示配置文件真实状态（路径 / 是否存在 / 字节数）
 *
 * 明确未改动：Cfg.java 的跨进程读取逻辑、任何 Hook 组、VIP 相关代码、默认值。
 * 说明：默认值仍是 master=1（阶段B 才会改成 fail-closed 的全 false）。
 */
public class SettingsActivity extends Activity {

    private static final String TAG = "HGCFG";

    private SharedPreferences sp;
    private TextView statusView;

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
        Log.i(TAG, "onCreate: prefs 文件=" + prefsFilePath() + " 初始状态=" + prefsFileInfo());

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
        sub.setPadding(0, dp(6), 0, dp(6));
        root.addView(sub);

        // 写入状态栏（阶段A 专用：保存结果 + 配置文件真实状态）
        statusView = new TextView(this);
        statusView.setTextSize(11.5f);
        statusView.setTextColor(Color.parseColor("#0B7A3B"));
        statusView.setPadding(dp(8), dp(8), dp(8), dp(8));
        statusView.setBackgroundColor(Color.parseColor("#F0F7F2"));
        statusView.setText("配置状态：\n  文件：" + prefsFileInfo() + "\n  上次保存：暂无");
        root.addView(statusView);

        for (String[] it : ITEMS) {
            root.addView(row(it[0], it[1], it[2]));
        }

        TextView tip = new TextView(this);
        tip.setText("阶段A 验证用：每次拨动都会 commit + 回读，结果写进上面状态栏与 logcat(HGCFG)。\n基线：红果 7.45.32（versionCode 74532）。");
        tip.setTextSize(11);
        tip.setTextColor(Color.parseColor("#B0B6C6"));
        tip.setPadding(0, dp(18), 0, 0);
        root.addView(tip);

        setContentView(sv);
    }

    /** 首次进入写入默认值：commit + 回读校验 */
    private void seed() {
        SharedPreferences.Editor e = sp.edit();
        for (String[] it : ITEMS) e.putBoolean(it[0], "1".equals(it[3]));
        boolean ok = e.commit();
        boolean expected = "1".equals(defaultOf(Cfg.K_MASTER));
        boolean readBack = sp.getBoolean(Cfg.K_MASTER, !expected);
        String msg = "seed commit=" + ok + " 期望=" + expected + " readback=" + readBack
                + " 一致=" + (readBack == expected) + " 文件=" + prefsFileInfo();
        Log.i(TAG, msg);
        if (statusView != null) {
            statusView.setText("配置状态：\n  文件：" + prefsFileInfo() + "\n  上次保存：" + msg);
        }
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
                // ---- 阶段A 核心：commit + 回读 + 日志 + 界面反馈 ----
                Log.i(TAG, "回调触发 key=" + key + " checked=" + checked);
                boolean commitOk;
                try {
                    commitOk = sp.edit().putBoolean(key, checked).commit();
                } catch (Throwable t) {
                    commitOk = false;
                    Log.e(TAG, "commit 抛异常 key=" + key, t);
                }
                boolean readBack = sp.getBoolean(key, !checked);
                boolean persistOk = (readBack == checked);
                String msg = key + "=" + checked
                        + " commit=" + commitOk
                        + " readback=" + readBack
                        + " 一致=" + persistOk
                        + " 文件=" + prefsFileInfo();
                Log.i(TAG, "保存结果: " + msg);

                if (statusView != null) {
                    statusView.setText("配置状态：\n  文件：" + prefsFileInfo() + "\n  上次保存：" + msg);
                    statusView.setTextColor(commitOk && persistOk
                            ? Color.parseColor("#0B7A3B") : Color.parseColor("#B00020"));
                }
                if (!commitOk || !persistOk) {
                    Toast.makeText(SettingsActivity.this,
                            "保存失败：" + (commitOk ? "回读不一致" : "commit=false"),
                            Toast.LENGTH_LONG).show();
                }
            }
        });

        line.addView(texts);
        line.addView(sw);
        box.addView(line);
        return box;
    }

    /* ---------------- 配置文件真实状态（只读） ---------------- */

    private String prefsFilePath() {
        return getApplicationInfo().dataDir + "/shared_prefs/" + Cfg.PREFS + ".xml";
    }

    private String prefsFileInfo() {
        try {
            File f = new File(prefsFilePath());
            return (f.exists() ? "存在 " + f.length() + "B" : "不存在");
        } catch (Throwable t) {
            return "探测失败:" + t.getClass().getSimpleName();
        }
    }

    private String defaultOf(String key) {
        for (String[] it : ITEMS) if (it[0].equals(key)) return it[3];
        return "0";
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
