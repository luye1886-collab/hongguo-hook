# Phase 2 · 第一小阶段报告：Hook 幂等保护 + 统一总开关

- 分支：`phase2-stability`
- 提交：`182dede`，标签 `phase2a-hooks-gating`
- 改动范围：**仅 `MainHook.java` 一个文件**（+49 / -14）
- 未改动：所有 Hooks 实现、`Cfg`、`AndroidManifest.xml`、`TabHooks`（商城隐藏）
- 构建产物：`versionCode 17 / versionName 2.6`，证书与基线一致
- 设备验证：**尚未安装**（设备策略禁止 `pm install`，需你手动点装）

---

## 一、本阶段做了什么

### 1.1 问题来源（Phase 1 审计 P1-1 / P1-2）

| 编号 | 问题 | 现象 |
|---|---|---|
| P1-2 | 无幂等保护 | `handleLoadPackage` 若被框架多次回调，所有 `hookAllMethods` 会重复注册，导致同一方法被挂多个回调（日志翻倍、行为叠加） |
| P1-1 | 总开关覆盖不全 | `PageProbe.install()` 与 `LynxHooks.install()` 在 `MainHook` 中**无条件调用**，`master=false` 时仍然安装 |

### 1.2 具体改动

**① 进程级幂等（AtomicBoolean）**

```java
private static final AtomicBoolean INSTALL_BEGUN = new AtomicBoolean(false);
...
if (!INSTALL_BEGUN.compareAndSet(false, true)) {
    Log.w("重复回调，跳过二次安装 | 进程=" + lp.processName);
    return;
}
```

设计说明：
- 标记在**开始安装前**置位（不是安装成功后），语义是"宁可少装，也不重复装"
- 静态字段作用域 = 单个进程的模块 ClassLoader，天然按进程隔离
- 跳过时打 `⚠ 重复回调` 日志，便于事后确认是否真的发生过重复回调

**② 统一总开关**

```java
Cfg.load();
if (!Cfg.master()) {
    Log.i("总开关关闭（master=false），本进程不安装任何 Hook | 进程=" + lp.processName);
    return;
}
```

改动前后差异：

| 组 | 改前 | 改后 |
|---|---|---|
| VipHooks | 受 `Cfg.vip()` 控制 | 同（不变） |
| AdHooks / Splash | 受 `Cfg.ad()` / `Cfg.splash()` 控制 | 同（不变） |
| **PageProbe** | **无条件安装** | 受 `master` 控制 |
| **LynxHooks** | **无条件安装** | 受 `master` 控制 |
| TabHooks | 受 `Cfg.tab()` 控制 | 同（**行为保持不变**） |
| AdLabelHooks / AdSdkHooks | 受各自开关控制（默认关） | 同（不变） |

**③ 可观测性增强（顺手，不改变行为）**

安装结束时输出实际安装成功的组：
```
[红果净化] 安装结束 | com.phoenix.read | 已装组: vip ad splash pageProbe lynx tab
```
每个组只在 `install()` 未抛异常时追加，便于区分"配置开启"与"真的装上"。

---

## 二、修改前后对比（完整 diff 摘要）

```diff
+import java.util.concurrent.atomic.AtomicBoolean;
...
+    /** 进程级幂等标记：本进程已经走过一次安装流程就不再重复 */
+    private static final AtomicBoolean INSTALL_BEGUN = new AtomicBoolean(false);
+
     public void handleLoadPackage(...) {
         ...
+        // ---- 幂等保护 ----
+        if (!INSTALL_BEGUN.compareAndSet(false, true)) {
+            Log.w("重复回调，跳过二次安装 | 进程=" + lp.processName);
+            return;
+        }
+
         Cfg.load();
+
+        // ---- 统一总开关 ----
+        if (!Cfg.master()) {
+            Log.i("总开关关闭（master=false），本进程不安装任何 Hook | 进程=" + lp.processName);
+            return;
+        }
+
         Log.i("命中 ...");
-        Log.i("master=" + Cfg.master() + " vip=" + Cfg.vip() + " ad=" + Cfg.ad() + " splash=" + Cfg.splash());
+        Log.i("master=true vip=... ad=... splash=... tab=... adLabel=... adSdk=...");
...
+        StringBuilder groups = new StringBuilder();
...
-            try { VipHooks.install(cl); } catch ...
+            try { VipHooks.install(cl); groups.append("vip "); } catch ...
...
+        Log.i("安装结束 | " + lp.packageName + " | 已装组: " + groups.toString().trim());
```

完整 diff 可通过以下命令复现：
```bash
cd /root/破甲版
git diff 3f91a45 182dede -- hongguo-hook/app/src/main/java/com/fujiang/hongguo/MainHook.java
```

---

## 三、构建结果

```
[0/6] 版本: versionCode=17 versionName=2.6
      工具链: toolchain/*.jar（工程内）
      keystore: keystore/redguo-debug.keystore
[6/6] 证书 SHA-256 : ed1ad4d4…462f4c03   ✅ 与基线一致
      versionCode  : 17                    ✅
      dex sha256   : 037204ff…d871d6e8
      apk sha256   : 6af2eb74…e2ec29540
```

产物位置：

| 路径 | 说明 |
|---|---|
| `hongguo-hook/build/out/hongguo-hook.apk` | 构建输出（gitignore） |
| `hongguo-hook/artifacts/hongguo-hook-v2.6-phase2a.apk` | 本阶段归档（57,755 B） |
| `/sdcard/Download/hongguo-hook-v2.6-phase2a.apk` | 设备侧，可直接点装 |

**v2.5 归档 APK 未被覆盖**：`hongguo-hook/hongguo-hook.apk` 仍是 `9faa1edc…3849378`（构建只写 `build/out`）。

---

## 四、验证状态（严格区分"已实现"与"已验证"）

### 4.1 静态可确认（已完成）

| 项 | 证据 |
|---|---|
| 只改了一个文件 | `git show --stat`：`MainHook.java +49/-14` |
| 幂等标记语义正确 | `compareAndSet(false,true)` 在安装前执行；`AtomicBoolean` 静态字段按进程隔离 |
| 总开关覆盖全部组 | 逐行核对：`PageProbe` / `LynxHooks` 已移到 `master` 判断之后 |
| 商城隐藏逻辑未动 | `TabHooks.java` 无 diff；`Cfg.tab()` 调用位置与条件不变 |
| 证书与基线一致 | 构建输出 `ed1ad4d4…462f4c03` |
| 版本号递增 | 16 → 17（可覆盖安装） |

### 4.2 需要设备验证（**尚未验证，不能算成功**）

| 待验证项 | 验证方法 | 预期 |
|---|---|---|
| 幂等：重复回调不会二次安装 | 正常启动后看日志，`重复回调` 行出现 0 次（说明框架本来只回调一次）；若出现则证明保护生效 | 无重复安装 |
| 总开关：master 关闭时不安装 | 模块 App 关掉总开关 → 强停红果 → 启动 → 日志应为 `总开关关闭（master=false）`，且**没有**任何 `✓ ... 已接` 行 | 一个 Hook 都不装 |
| 总开关：master 打开后恢复 | 重新开启 → 强停 → 启动 → 日志出现 `已装组: vip ad splash pageProbe lynx tab` | 恢复正常 |
| 回归：商城 Tab 仍隐藏 | 打开红果首页看底部栏 | 仍只有「首页/剧场/我的」，且**可正常点击** |
| 回归：无崩溃/无 ANR | 启动 + 浏览 1 分钟 | 不崩 |

> 注：设备策略禁止我用 `pm install` 装包，所以上述 4 项必须由你点装后我读日志核对。
> **在拿到日志之前，本阶段只算"实现完成"，不算"验证通过"。**

---

## 五、风险与回滚

| 风险 | 说明 | 缓解 |
|---|---|---|
| 幂等标记过早置位 | 若 `Cfg.load()` 或后续安装抛异常，本进程不会再重试 | 安装各组本来就有 try/catch，单组失败不影响其它组；真要重试需重启进程（与 hook 框架语义一致） |
| master 关闭后需重启 | 开关改变不会热生效（标记已置位） | 日志会提示；文档写明"改开关需强停重开" |
| 之前 PageProbe/LynxHooks 无条件安装的行为被改变 | 关闭 master 时这两组不再工作 | 这正是本阶段要修的 P1-1，属预期行为变化 |

回滚（任一）：

```bash
cd /root/破甲版
git checkout main                    # 回到 Phase 1 归档状态
# 或
git reset --hard phase1-build-env
```

---

## 六、本阶段明确没做的事

按你的要求，一次只处理一类问题，以下留到后续小阶段：

1. 探针独立开关 + 默认关闭 + 采样限流（P1-3）
2. `Cfg` 配置缓存，去掉每条日志一次 `reload()`（P1-4）
3. `TabHooks` 延迟任务取消与去重（P1-6）
4. 失效 Hook 标记废弃、不默认安装（P1-10）
5. 发布路径剔除伪造会员/绕过付费校验的实现（P0-3，等你给口径）

---

## 七、下一步（等确认）

确认后进入 **第二小阶段：探针开关化（默认关闭）+ 配置缓存**。
该阶段预计改动 `Cfg.java`、`MainHook.java`、`PageProbe.java`、`VipHooks.java`（仅探针段），仍不动 `TabHooks` 与广告逻辑。

**当前等你两件事：**
1. 是否同意本阶段的实现口径（幂等标记放在安装前）
2. 是否现在点装 v2.6 做设备验证（我给日志判读结论）
