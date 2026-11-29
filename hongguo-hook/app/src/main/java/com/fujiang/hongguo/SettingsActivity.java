package com.fujiang.hongguo;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Map;

/**
 * 设置界面 v2.9（界面改版，行为不变）。
 *
 * 写入：ConfigStore.save() → tmp → fsync → 原子 rename → 回读校验
 * 读取：ConfigStore.load()
 * 失败：状态卡转红 + Toast + 开关回滚到真实持久值
 *
 * 默认全 false（master 默认关闭）。
 */
public class SettingsActivity extends Activity {

    private static final String TAG = "HGCFG";

    private static final int BG        = Color.parseColor("#F2F4F8");
    private static final int CARD      = Color.WHITE;
    private static final int BRAND     = Color.parseColor("#F2543D");
    private static final int BRAND_SOFT= Color.parseColor("#FFF0EC");
    private static final int TEXT      = Color.parseColor("#1B1D22");
    private static final int SUB       = Color.parseColor("#8B909C");
    private static final int LINE      = Color.parseColor("#EDF0F5");
    private static final int OK        = Color.parseColor("#0B8A4B");
    private static final int BAD       = Color.parseColor("#C62828");

    private Map<String, Boolean> current;
    private TextView statusBody;
    private boolean rollingBack = false;

    /** key, 标题, 说明, 所属分组 */
    private static final String[][] ITEMS = {
            {Cfg.K_MASTER, "总开关", "关闭后下面所有组都不生效", "core"},
            {Cfg.K_VIP,    "会员 / 锁集相关组", "仅安装对应 Hook 组", "core"},
            {Cfg.K_TAB,    "底部 Tab 净化", "移除「商城 / 福利」入口（当前唯一实测生效项）", "core"},
            {Cfg.K_AD,     "播放器广告组", "暂停页 / 片尾 / 贴片图标 / 漫改贴片", "ad"},
            {Cfg.K_SPLASH, "开屏广告组", "finish OpeningScreenADActivity", "ad"},
            {Cfg.K_LABEL,  "广告角标折叠（实验）", "按文字 + 字号识别角标并折叠卡片，可能误伤", "ad"},
            {Cfg.K_SDK,    "广告 SDK 兜底（实验）", "吞掉 load*/show*；本版本无内嵌 SDK 时无效果", "ad"},
            {Cfg.K_LOG,    "详细日志", "向 XposedBridge 输出每一步结果（诊断用）", "debug"},
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = ConfigStore.load(this);
        if (!ConfigStore.file(this).exists()) {
            boolean ok = ConfigStore.saveAll(this, ConfigStore.defaults());
            Log.i(TAG, "初始化默认配置（全 false）结果=" + ok + " 文件=" + ConfigStore.fileInfo(this));
            current = ConfigStore.load(this);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(28));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        root.addView(buildHeader());
        root.addView(buildStatusCard());

        root.addView(sectionLabel("核心"));
        root.addView(buildGroup("core"));

        root.addView(sectionLabel("广告拦截"));
        root.addView(buildGroup("ad"));

        root.addView(sectionLabel("调试"));
        root.addView(buildGroup("debug"));

        root.addView(buildFooter());
        setContentView(scroll);
    }

    /* ---------------- 头部 ---------------- */

    private View buildHeader() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#FF7A52"), Color.parseColor("#F2543D")});
        bg.setCornerRadius(dp(20));
        card.setBackground(bg);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));

        ImageView icon = new ImageView(this);
        try {
            Drawable d = getPackageManager().getApplicationIcon(getPackageName());
            icon.setImageDrawable(d);
        } catch (Throwable ignored) {
        }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(52), dp(52));
        ilp.setMargins(0, 0, dp(14), 0);
        card.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("红果净化");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        texts.addView(title);

        TextView sub = new TextView(this);
        sub.setText("v" + versionName() + " · com.phoenix.read");
        sub.setTextSize(12);
        sub.setTextColor(Color.parseColor("#FFE3DA"));
        sub.setPadding(0, dp(3), 0, 0);
        texts.addView(sub);

        card.addView(texts);
        return withBottomMargin(card, dp(14));
    }

    /* ---------------- 状态卡 ---------------- */

    private View buildStatusCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), LINE);
        card.setBackground(bg);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView dot = new TextView(this);
        dot.setText("●");
        dot.setTextSize(10);
        dot.setTextColor(OK);
        head.addView(dot);
        TextView t = new TextView(this);
        t.setText("  配置状态");
        t.setTextSize(13);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TEXT);
        head.addView(t);
        card.addView(head);

        statusBody = new TextView(this);
        statusBody.setTextSize(11.5f);
        statusBody.setTextColor(SUB);
        statusBody.setPadding(0, dp(6), 0, 0);
        statusBody.setLineSpacing(dp(2), 1f);
        card.addView(statusBody);

        refreshStatus(null);
        return withBottomMargin(card, dp(8));
    }

    private void refreshStatus(String lastSave) {
        if (statusBody == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("文件：").append(ConfigStore.fileInfo(SettingsActivity.this)).append('\n');
        if (lastSave != null) sb.append("上次保存：").append(lastSave).append('\n');
        sb.append("当前值：").append(valuesLine());
        statusBody.setText(sb.toString());
    }

    /* ---------------- 分组 ---------------- */

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(SUB);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(4), dp(18), 0, dp(8));
        return tv;
    }

    private View buildGroup(String group) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), LINE);
        card.setBackground(bg);

        boolean first = true;
        for (String[] it : ITEMS) {
            if (!group.equals(it[3])) continue;
            if (!first) card.addView(divider());
            card.addView(buildRow(it[0], it[1], it[2]));
            first = false;
        }
        return withBottomMargin(card, dp(2));
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.6f)));
        lp.setMargins(dp(16), 0, dp(16), 0);
        v.setLayoutParams(lp);
        return v;
    }

    private View buildRow(final String key, String name, String desc) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(14), dp(13));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(15);
        t.setTextColor(TEXT);
        texts.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(11.5f);
        d.setTextColor(SUB);
        d.setPadding(0, dp(2), dp(8), 0);
        texts.addView(d);

        final Switch sw = new Switch(this);
        sw.setChecked(Boolean.TRUE.equals(current.get(key)));
        tintSwitch(sw);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton btn, boolean checked) {
                if (rollingBack) return;

                Log.i(TAG, "回调触发 key=" + key + " checked=" + checked);
                boolean ok;
                try {
                    ok = ConfigStore.save(SettingsActivity.this, key, checked);
                } catch (Throwable th) {
                    ok = false;
                    Log.e(TAG, "保存抛异常 key=" + key, th);
                }

                current = ConfigStore.load(SettingsActivity.this);
                boolean persisted = Boolean.TRUE.equals(current.get(key));
                boolean consistent = (persisted == checked);
                String msg = key + "=" + checked + " 保存=" + ok
                        + " 持久值=" + persisted + " 一致=" + consistent;

                refreshStatus(msg);
                if (statusBody != null) statusBody.setTextColor(ok && consistent ? OK : BAD);

                if (!ok || !consistent) {
                    Toast.makeText(SettingsActivity.this,
                            "保存失败：" + (ok ? "回读不一致" : "写入失败，已回滚"),
                            Toast.LENGTH_LONG).show();
                    rollingBack = true;
                    sw.setChecked(persisted);
                    rollingBack = false;
                }
            }
        });

        row.addView(texts);
        row.addView(sw);
        return row;
    }

    private void tintSwitch(Switch sw) {
        try {
            sw.setThumbTintList(ColorStateList.valueOf(BRAND));
            int track = Color.argb(90, 242, 84, 61);
            int trackOff = Color.parseColor("#DCDFE6");
            sw.setTrackTintList(new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                    new int[]{track, trackOff}));
        } catch (Throwable ignored) {
        }
    }

    /* ---------------- 底部 ---------------- */

    private View buildFooter() {
        TextView tip = new TextView(this);
        tip.setText("修改开关后，请强制停止红果并重新打开才会生效。\n"
                + "配置不可用时模块自动进入安全模式（不安装任何 Hook）。");
        tip.setTextSize(11);
        tip.setTextColor(SUB);
        tip.setLineSpacing(dp(2), 1f);
        tip.setPadding(dp(4), dp(18), dp(4), 0);
        return tip;
    }

    /* ---------------- 工具 ---------------- */

    private LinearLayout withBottomMargin(View v, int m) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(v, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        wrap.setPadding(0, 0, 0, m);
        return wrap;
    }

    private String valuesLine() {
        StringBuilder sb = new StringBuilder();
        for (String[] it : ITEMS) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(it[0]).append('=').append(Boolean.TRUE.equals(current.get(it[0])));
        }
        return sb.toString();
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
