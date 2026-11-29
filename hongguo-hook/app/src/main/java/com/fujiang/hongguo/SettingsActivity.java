package com.fujiang.hongguo;

import android.app.Activity;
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

import java.util.Map;

/**
 * 设置界面（阶段B：改用自管理 JSON，不再使用 SharedPreferences）。
 *
 * 写入路径：ConfigStore.save() → tmp 文件 → fsync → 原子 rename → 回读校验
 * 反馈：logcat(TAG=HGCFG) + 界面状态栏 + 失败 Toast；失败时把开关回滚到实际持久值。
 *
 * 默认值：**全部 false**（master 默认关闭，所有 Hook 组默认关闭）
 * —— 新装或配置不可用时，模块在红果里不产生任何行为。
 */
public class SettingsActivity extends Activity {

    private static final String TAG = "HGCFG";

    private Map<String, Boolean> current;
    private TextView statusView;
    /** 回滚开关状态时避免递归触发监听 */
    private boolean rollingBack = false;

    private static final String[][] ITEMS = {
            // key, 标题, 说明
            {Cfg.K_MASTER, "总开关", "默认关闭；关闭时下面所有组都不生效"},
            {Cfg.K_VIP, "会员 / 锁集相关组", "仅安装 Hook 组，具体行为见各 Hook 实现"},
            {Cfg.K_AD, "播放器广告组", "暂停页广告、片尾广告层、贴片图标层、漫改贴片"},
            {Cfg.K_SPLASH, "开屏广告组", "finish OpeningScreenADActivity"},
            {Cfg.K_TAB, "底部 Tab 净化", "移除「商城 / 福利」入口（当前唯一实测生效项）"},
            {Cfg.K_LABEL, "广告角标折叠（实验）", "按文字+字号认角标并折叠卡片，可能误伤"},
            {Cfg.K_SDK, "广告 SDK 兜底（实验）", "吞掉 load*/show*；本版本无内嵌 SDK 时无效果"},
            {Cfg.K_LOG, "详细日志", "XposedBridge 日志里打印每一步结果"},
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        current = ConfigStore.load(this);
        // 首次使用：写入全 false 的初始配置（让 Provider 有可读数据）
        if (!ConfigStore.file(this).exists()) {
            boolean ok = ConfigStore.saveAll(this, ConfigStore.defaults());
            Log.i(TAG, "初始化默认配置（全 false） 结果=" + ok + " 文件=" + ConfigStore.fileInfo(this));
            current = ConfigStore.load(this);
        }
        Log.i(TAG, "onCreate 文件=" + ConfigStore.fileInfo(this));
        Log.i(TAG, "onCreate 当前值=" + valuesLine());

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
        sub.setText("目标：com.phoenix.read（红果免费短剧）\n配置为 JSON + Provider；改完开关请强制停止红果再打开");
        sub.setTextSize(12);
        sub.setTextColor(Color.parseColor("#8A90A0"));
        sub.setPadding(0, dp(6), 0, dp(6));
        root.addView(sub);

        statusView = new TextView(this);
        statusView.setTextSize(11.5f);
        statusView.setTextColor(Color.parseColor("#B00020"));
        statusView.setPadding(dp(8), dp(8), dp(8), dp(8));
        statusView.setBackgroundColor(Color.parseColor("#FFF4F4"));
        statusView.setText("配置状态：\n  文件：" + ConfigStore.fileInfo(this) + "\n  当前值：" + valuesLine());
        root.addView(statusView);

        for (String[] it : ITEMS) {
            root.addView(row(it[0], it[1], it[2]));
        }

        TextView tip = new TextView(this);
        tip.setText("阶段B：写入=原子写+回读校验；读取=Provider(只读, UID 校验)；任何读取失败都 fail-closed（全关）。");
        tip.setTextSize(11);
        tip.setTextColor(Color.parseColor("#B0B6C6"));
        tip.setPadding(0, dp(18), 0, 0);
        root.addView(tip);

        setContentView(sv);
    }

    private View row(final String key, String name, String desc) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(10), 0, dp(10));

        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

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

        final Switch sw = new Switch(this);
        sw.setChecked(Boolean.TRUE.equals(current.get(key)));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton btn, boolean checked) {
                if (rollingBack) return;

                Log.i(TAG, "回调触发 key=" + key + " checked=" + checked);
                boolean ok;
                try {
                    ok = ConfigStore.save(SettingsActivity.this, key, checked);
                } catch (Throwable t) {
                    ok = false;
                    Log.e(TAG, "保存抛异常 key=" + key, t);
                }

                current = ConfigStore.load(SettingsActivity.this);
                boolean persisted = Boolean.TRUE.equals(current.get(key));
                boolean consistent = (persisted == checked);
                String msg = key + "=" + checked + " 保存=" + ok + " 持久值=" + persisted
                        + " 一致=" + consistent + " 文件=" + ConfigStore.fileInfo(SettingsActivity.this);
                Log.i(TAG, "保存结果: " + msg);

                if (statusView != null) {
                    statusView.setText("配置状态：\n  文件：" + ConfigStore.fileInfo(SettingsActivity.this)
                            + "\n  上次保存：" + msg
                            + "\n  当前值：" + valuesLine());
                    statusView.setTextColor(ok && consistent
                            ? Color.parseColor("#0B7A3B") : Color.parseColor("#B00020"));
                }

                if (!ok || !consistent) {
                    Toast.makeText(SettingsActivity.this,
                            "保存失败：" + (ok ? "回读不一致" : "写入失败，已回滚"), Toast.LENGTH_LONG).show();
                    rollingBack = true;
                    sw.setChecked(persisted);
                    rollingBack = false;
                }
            }
        });

        line.addView(texts);
        line.addView(sw);
        box.addView(line);
        return box;
    }

    private String valuesLine() {
        StringBuilder sb = new StringBuilder();
        for (String[] it : ITEMS) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(it[0]).append('=').append(Boolean.TRUE.equals(current.get(it[0])));
        }
        return sb.toString();
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
