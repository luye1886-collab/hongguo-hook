# Phase 2A · 阶段A 报告：移除 xposedsharedprefs + 写入改 commit

- 分支：`phase2a-config-fix`
- 提交：`8408e63`
- 产物：`hongguo-hook-v2.7a-phaseA.apk`（versionCode **18** / versionName **2.7a**）
- 构建：`build_apk.sh`（固定密钥），证书 `ed1ad4d4…462f4c03` ✅ 与基线一致
- 范围：**只改 2 个文件**；`Cfg.java`、所有 Hook 组、VIP 逻辑、默认值一律未动
- 设备验证：**待你安装后执行**（`pm install` 被设备策略禁止，我不能自己装）

---

## 一、改动清单（2 个文件）

| 文件 | 变更 |
|---|---|
| `app/src/main/AndroidManifest.xml` | 删除 `<meta-data android:name="xposedsharedprefs" android:value="true" />`，并写明删除原因 |
| `app/src/main/java/com/fujiang/hongguo/SettingsActivity.java` | 写入 `apply()` → **`commit()` + 返回值检查 + 立即回读**；新增 `TAG=HGCFG` 日志；界面新增"配置状态"栏（文件路径/存在/字节数/上次保存结果）；保存失败弹 Toast |

**未改动**（逐条核对）：`Cfg.java`、`MainHook.java`、`TabHooks.java` 及全部 Hook、`AndroidManifest` 其它内容、各开关默认值。

---

## 二、修改前后对比（关键片段）

### 2.1 清单

```diff
 <!-- ===== Xposed 模块声明 ===== -->
 <meta-data android:name="xposedmodule" android:value="true" />
 <meta-data android:name="xposeddescription" android:value="..."/>
 <meta-data android:name="xposedminversion" android:value="82" />
-<!-- 让被 hook 的进程能用 XSharedPreferences 读到本模块的设置 -->
-<meta-data android:name="xposedsharedprefs" android:value="true" />
+<!-- Phase 2A·阶段A：移除 xposedsharedprefs（LSPosed prefs hook 导致写入不落盘的直接诱因） -->
```

构建后实测二进制清单只剩三条：`xposedmodule` / `xposeddescription` / `xposedminversion`，**已无 `xposedsharedprefs`**。

### 2.2 写入逻辑

```diff
-onCheckedChanged(btn, checked) {
-    sp.edit().putBoolean(key, checked).apply();      // 无返回值、无回读、静默
-}
+onCheckedChanged(btn, checked) {
+    Log.i(TAG, "回调触发 key=" + key + " checked=" + checked);      // ① 证明回调确实跑了
+    boolean commitOk;
+    try { commitOk = sp.edit().putBoolean(key, checked).commit(); }  // ② 同步落盘 + 返回值
+    catch (Throwable t) { commitOk = false; Log.e(TAG, "commit 抛异常", t); }
+    boolean readBack = sp.getBoolean(key, !checked);                 // ③ 立即回读
+    boolean persistOk = (readBack == checked);
+    Log.i(TAG, "保存结果: " + key + "=" + checked + " commit=" + commitOk
+             + " readback=" + readBack + " 一致=" + persistOk + " 文件=" + prefsFileInfo());
+    // ④ 界面状态栏显示 + 失败 Toast
+}
```

### 2.3 seed（首次写默认值）同样改造

```diff
-e.apply();
+boolean ok = e.commit();
+boolean expected = "1".equals(defaultOf(Cfg.K_MASTER));
+boolean readBack = sp.getBoolean(Cfg.K_MASTER, !expected);
+Log.i(TAG, "seed commit=" + ok + " 期望=" + expected + " readback=" + readBack
+        + " 一致=" + (readBack == expected) + " 文件=" + prefsFileInfo());
```

### 2.4 界面新增状态栏（判断真伪的最直观证据）

```
配置状态：
  文件：存在 132B          ← 或 "不存在"
  上次保存：master=false commit=true readback=false 一致=true 文件=存在 132B
```

---

## 三、构建结果

```
versionCode=18  versionName=2.7a
证书 SHA-256 : ed1ad4d4d41890996b142bc0d8dcc2a49ff1b1dd1cf98ba18a0ab5c2ae462f4c03  ✅
dex sha256   : 2309b4ffc7b47b5ea73c3ab9521dd95ac38ce6e817aa71eadf602dfdf2763607
apk sha256   : c7e1d57bf22c1ee1574787e815af3c139a1987b4028627bef0e5c89ad66a7c51
```

产物位置：

| 路径 | 说明 |
|---|---|
| `hongguo-hook/build/out/hongguo-hook.apk` | 构建输出 |
| `hongguo-hook/artifacts/hongguo-hook-v2.7a-phaseA.apk` | 阶段A 归档（57,757 B） |
| **`/sdcard/Download/hongguo-hook-v2.7a-phaseA.apk`** | 设备侧，可直接点装 |

**v2.5 / v2.6 归档未被覆盖**（哈希核对：`9faa1edc…` / `6af2eb74…` 未变）。

---

## 四、阶段A 验证步骤（需要你点一次安装）

> 安装前请注意：本次改的是**清单**，LSPosed 可能仍缓存旧的模块信息。
> 若安装后日志里仍出现 `hook preferences: pkg=com.fujiang.hongguo`，说明缓存未刷新，
> 需要在 LSPosed 里把模块关一次再开（或重启设备）——这属于实验步骤，不算失败。

### 步骤

1. 点装 `/sdcard/Download/hongguo-hook-v2.7a-phaseA.apk`（versionCode 18 > 17，证书相同，可覆盖）
2. 打开「红果净化」App，看顶部**配置状态**栏
3. 拨动「总开关」一次
4. 杀掉并重开模块 App，确认开关状态是否保持
5. 强停红果、重启红果（观察 Hook 行为是否仍按旧默认值走 —— 阶段A 不修读取，预期仍 master=true）
6. 告诉我"装好了"，我来读 logcat(`HGCFG`) 与配置文件状态，出判读

### 判定标准（我这边会用证据核对）

| # | 检查 | 通过标准 | 证据来源 |
|---|---|---|---|
| A1 | 回调是否执行 | logcat 出现 `回调触发 key=... checked=...` | logcat |
| A2 | 保存函数是否执行 | 同一次拨动出现 `保存结果: ... commit=...` | logcat |
| A3 | 保存是否成功 | `commit=true` 且 `一致=true` | logcat + 界面状态栏 |
| A4 | 配置文件是否创建 | `/data/user/0/com.fujiang.hongguo/shared_prefs/hg_cfg.xml` 存在（非 0 字节） | root 只读探测 |
| A5 | 强停模块 App 后是否保持 | 重开 App 后开关状态与拨动后一致；文件仍存在 | 界面 + 文件探测 |
| A6 | 失败必须有反馈 | 人为制造失败不可行，改为验证"失败分支存在且可触发"（代码静态 + Toast 文案） | 代码 + 截图 |

### 两种结局

- **A 成功**（A3~A5 全过）→ 说明移除 `xposedsharedprefs` 后写入链路恢复；进入阶段 B（Provider 跨进程）。
- **A 失败**（commit=false 或文件仍不存在）→ 按你的要求**停止后续开发**，重新定位写入故障（下一步会怀疑 ROM 数据隔离/存储重定向，需要另立审计）。

---

## 五、本轮边界声明

- 阶段A **不解决**跨进程读取：目标进程仍用 `XSharedPreferences` 读旧路径，预期仍读到默认值（master=true）；
  **不要把"A 写入成功"当成"B 跨进程读取成功"**。
- 未改 `master` 默认值（仍为 1）；fail-closed 与默认 false 在阶段 B 一起改。
- 未动商城 Tab 隐藏实现、未动任何 Hook、未进 Phase 2B。
