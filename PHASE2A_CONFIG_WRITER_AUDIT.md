# Phase 2A 配置写入故障 · 只读审计报告（写入端）

- 分支：`phase2a-config-fix`
- 性质：**只读审计 + 修复设计**。未修改任何源码、未改权限、未关闭 SELinux、未制作探针 APK
- 时间：2026-11-30 01:23 ~ 01:40（设备本地 CST）
- 设备/框架：OPPO PJW110 / Android 16 (SDK 36) / KernelSU + Zygisk Next 1.5.2 / LSPosed 2.2.1 (7912) / Xposed API 102
- 模块：v2.6（versionCode 17），目标：红果 7.45.32

---

## 一、结论先行

> **配置从未写入磁盘。** 原因不在读取端，而在"模块 App 的 SharedPreferences 通道被 LSPosed 接管后失效"。
> 直接证据：LSPosed 日志对模块 App 打印 `New modules detected, hook preferences`，
> 而模块 App 数据目录里**始终没有生成 `shared_prefs/hg_cfg.xml`**。

因此：`master`/`adLabel` 等开关在界面上拨动只改变内存控件状态；进程一死即回默认值；
目标三个进程读到的永远是默认值（`master=true` → **fail-open**）。

---

## 二、逐项回答你要求的 6 个问题

### Q1：用户拨动开关时，事件回调是否执行？

**不能断言已执行**（严格遵守"调用≠成功"）。可确认的事实：

| 检查 | 结果 |
|---|---|
| APK 的 dex 中是否有 `setOnCheckedChangeListener` | 有（dex 计数 1） |
| 拨动后控件状态是否变化 | 变化（`已选中` → 无 `已选中`） |
| 是否有崩溃 / FC / 主线程异常日志 | 无 |
| 是否有任何"回调已执行"的可观测副作用 | **无**（没有日志、没有落盘、没有 Toast/通知） |

结论：**回调执行与否无法从外部证实**；唯一能确定的是
"控件状态变了，但没有任何持久化副作用"。这就是为什么不能把"界面变了"当成"保存了"。

### Q2：保存函数是否执行？

**同样不能断言**。事实：

| 检查 | 结果 |
|---|---|
| dex 中是否存在 `SharedPreferences.Editor#putBoolean` | 有（计数 1） |
| dex 中是否存在 `apply()` | 有（计数 1）；`commit()` **0 处** |
| 是否产生任何文件写入 | **无**（目录 mtime 从安装时间 00:37 到 01:39 未变） |

结论：代码里**有**保存调用，但**没有任何落盘证据**。`apply()` 本身不返回结果，
所以"调用了 apply"永远不能推出"写成功了"。

### Q3：保存操作是否成功？

**否。** 三条独立证据：

1. 强停模块 App（pid 30918 → 进程消失 → 重启 pid 11033）后，`总开关` 回到 **已选中（默认 true）**；
2. `/data/user/0/com.fujiang.hongguo/` 目录内容始终只有 `cache/`、`code_cache/`，**没有 `shared_prefs/`**；
3. 目录 mtime 自安装后未变化（无新条目）。

### Q4：保存前后实际配置值是什么？

| 时点 | `master`（内存/界面） | `master`（磁盘） | 观测方式 |
|---|---|---|---|
| 安装后首次启动 | true（默认，`seed()` 意图写入 8 个默认值） | **不存在** | 控件状态 + 目录检查 |
| 拨动关闭后（App 存活） | false | **不存在** | 控件状态 + 目录检查 |
| 强停并重启后 | **true** | **不存在** | 控件状态 |

即：**内存值变化 → 磁盘值始终不存在 → 重启回默认**。

### Q5：为什么强停后恢复默认值？

因为配置只存在于进程内存（甚至可能只存在于 `Switch` 控件自身状态里，回调是否真正写内存都无法证实）。
进程被强停后内存释放，重启动时 `getSharedPreferences(...).getBoolean(key, 默认值)` 读不到任何文件，
于是返回代码里的默认值（`master=true`）。

### Q6：为什么模块 App 数据目录没有预期配置文件？

**这是本次审计的关键新证据**：LSPosed 在模块 App 进程里装了 "preferences hook"：

```
[2026-11-30T01:23:48.369 10473:25753 I/LSPosedFramework]
(com.fujiang.hongguo)[framework,Hookers,...] New modules detected, hook preferences: pkg=com.fujiang.hongguo,
[2026-11-30T01:25:22.715 10473:30918 I/LSPosedFramework]
(com.fujiang.hongguo)[framework,Hookers,...] New modules detected, hook preferences: pkg=com.fujiang.hongguo,
```

也就是说：因为我们声明了 `xposedsharedprefs=true`，LSPosed 会挂钩模块 App 的 SharedPreferences
（目的是把 prefs 变成对目标进程可读）。在这个组合下（LSPosed 2.2.1 + Android 16）：

- prefs 文件**没有被创建**；
- 也没有任何异常/AVC 拒绝日志；
- 强停后数据丢失。

→ 结论：**该 hook 在该环境下把 prefs 写入通道弄挂了**（写入被静默丢弃），
而不是我们的代码少写了什么。

### 对照实验（排除"目录被策略过滤"）

同一命令、同一路径：

```
红果 com.phoenix.read/shared_prefs/  → 可列出，含真实文件（mtime 01:26）
模块 com.fujiang.hongguo/shared_prefs → No such file or directory
```

→ 不是设备 shell 的过滤问题，是模块 App 真的没生成。

---

## 三、写入链路逐项审计（你列的重点）

| 检查点 | 实现 | 结论 |
|---|---|---|
| 开关控件事件回调 | `sw.setOnCheckedChangeListener((btn,checked) -> sp.edit().putBoolean(key,checked).apply())` | 代码存在；副作用不可观测 |
| 配置保存函数 | 无独立封装，直接内联 `sp.edit().putBoolean(...).apply()` | 无返回值校验 |
| 实际存储实现 | **SharedPreferences**（无 MMKV / DataStore / 自管理文件） | 依赖系统实现 + LSPosed hook |
| Context 获取方式 | `SettingsActivity` 的 `this`（Activity Context） | 正常 |
| 配置文件名 | `hg_cfg` | 预期路径 `/data/user/0/com.fujiang.hongguo/shared_prefs/hg_cfg.xml` |
| 持久化调用 | `apply()`（异步） | **无 `commit()`，无失败检测** |
| 保存异常处理 | **无**（没有 try/catch、没有判断返回值） | 静默失败无法感知 |
| 强停后恢复逻辑 | `getBoolean(key, 默认true)` | 读不到即默认 → **fail-open** |

### 代码位置

```
app/src/main/java/com/fujiang/hongguo/SettingsActivity.java
    sp = getSharedPreferences(Cfg.PREFS, MODE_PRIVATE);     // "hg_cfg"
    if (!sp.contains(Cfg.K_MASTER)) seed();                  // 首次写默认
    sw.setChecked(sp.getBoolean(key, default));
    sw.setOnCheckedChangeListener(... sp.edit().putBoolean(...).apply());

app/src/main/java/com/fujiang/hongguo/Cfg.java
    sp = new XSharedPreferences(PKG, PREFS);
    sp.makeWorldReadable(); sp.reload();
    get(): if (sp == null) return def;                       // def 多为 true
```

---

## 四、根因归纳

```
[模块 App 进程]
  清单 xposedsharedprefs=true
        ↓
  LSPosed 注入并 hook preferences（日志已证实）
        ↓
  SharedPreferences 写入未产生任何文件（目录无 shared_prefs、mtime 不变）
        ↓
  强停 → 数据丢失 → 界面回默认 true
        ↓
[目标进程]
  XSharedPreferences 找不到文件 → 返回默认值 → master=true → 六组 Hook 全装（fail-open）
```

**责任链判定**：
- 触发条件：`xposedsharedprefs` 声明；
- 失效环节：LSPosed 的 prefs hook 在 Android 16 上不产出文件；
- 放大因素：我们的代码无 `commit()`、无失败检测、默认值为 true。

---

## 五、修复方案对比（暂不实施）

### 方案 A：先尝试"关掉 prefs hook，修复原链路"（最小验证）

- 动作：从清单移除 `xposedsharedprefs`；`SettingsActivity` 改用 `commit()` 并检查返回值；
  加一条只读校验（`File.exists/length`）写进日志。
- 预期：LSPosed 不再 hook 模块 App 的 prefs → `hg_cfg.xml` 正常生成。
- 但：**目标进程（不同 uid）读不到别的应用私有 prefs** —— 除非再依赖"世界可读"（Android 16 基本不可用）。
  → A 只能修复"写入端"，**解决不了跨进程读取**。

### 方案 B：ContentProvider（**推荐**，按你的要求重新设计身份验证）

- 组成：
  - 模块 App 声明 `provider`（authority `com.fujiang.hongguo.hgconfig`，`exported=true`，**不使用 signature 权限**）；
  - 存储改为 **自管理 JSON 文件**（`files/hg_cfg.json`），写入用 `FileOutputStream` + `getFD().sync()`，写入后回读校验；
  - Provider 的 `query()` 内做**调用方校验**：
    ```
    int caller = Binder.getCallingUid();
    int redguoUid = getContext().getPackageManager().getPackageUid("com.phoenix.read", 0);
    if (caller != redguoUid) return null;   // 不依赖签名，双方不同签名也能用
    ```
    可选叠加：`getCallingPackage()` 交叉校验。
  - 目标进程：在 `Application#attach(Context)` 钩子里拿到 Context，之后 `ContentResolver.query()` 读 JSON；
    首次读取有冷启动延迟 → 加超时（如 500ms）+ 失败即 **fail-closed**。
- 优点：不依赖 LSPosed 私有实现；不依赖签名权限；uid 校验足够严格；读写都可验证；
  天然 fail-closed；对现有 Hook 代码零改动（只改 `Cfg` 的取值来源）。
- 风险：Provider 首次调用会拉起模块 App 进程（几毫秒~百毫秒级）；需要处理超时与降级。

### 方案 C：迁移到 Modern Remote Preferences（libxposed）

- 需要把入口从 `IXposedHookLoadPackage` 迁到 `XposedModule`，所有 Hook 从 `XC_MethodHook` 改为 `Hooker/Chain`。
- 与"不大规模重构"冲突，**本阶段不做**，列为后续方向。

### 对比表

| 维度 | A（修原链路） | **B（Provider）** | C（libxposed 迁移） |
|---|---|---|---|
| 解决写入端 | ✅ | ✅ | ✅ |
| 解决跨进程读取 | ❌（仍受世界可读限制） | ✅ | ✅ |
| 需要改 Hook 代码 | 否 | 否（只改 Cfg + 新增类） | **是（全量）** |
| 依赖 LSPosed 私有行为 | 是 | 否 | 否（官方 API） |
| 身份验证可行 | — | ✅ uid 校验（不需签名） | — |
| 本阶段可落地 | 部分 | ✅ | ❌ |

**建议：先做 A 的最小验证（确认移除 xposedsharedprefs 后写入恢复），随即落 B 作为最终方案。**

---

## 六、修复预期修改文件清单（待批准后执行）

| 文件 | 变更 |
|---|---|
| `app/src/main/AndroidManifest.xml` | 移除 `xposedsharedprefs`；新增 `<provider>`（exported=true，无 signature 权限） |
| `app/src/main/java/com/fujiang/hongguo/ConfigStore.java`（新增） | JSON 读写 + 落盘校验（`sync()` + 回读） |
| `app/src/main/java/com/fujiang/hongguo/ConfigProvider.java`（新增） | ContentProvider + `Binder.getCallingUid()` 白名单校验 |
| `app/src/main/java/com/fujiang/hongguo/SettingsActivity.java` | 改用 ConfigStore 读写（含写入结果校验与提示） |
| `app/src/main/java/com/fujiang/hongguo/Cfg.java` | 改为 Provider 读取 + 解析 + **fail-closed**（默认全 false） |
| `app/src/main/java/com/fujiang/hongguo/MainHook.java` | hook `Application#attach` 取 Context；读配置失败时记录 source 并直接返回 |
| 其余 Hook 文件 | **不改**（TabHooks 商城隐藏逻辑保持原样） |

> 构建侧不变：仍用 `build_apk.sh` + 固定 keystore，证书指纹 `ed1ad4d4…462f4c03`。

---

## 七、风险分析

| 风险 | 说明 | 缓解 |
|---|---|---|
| Provider 冷启动延迟 | 目标进程首次查询可能拉起模块 App | 500ms 超时 + 缓存 + 失败 fail-closed |
| 移除 xposedsharedprefs 后旧值丢失 | 首次运行读不到配置 → 全关 | 明确告知：需在模块 App 内重新开启 |
| `master` 默认 false 改变体验 | 安装后默认不生效 | 属你要求的 fail-closed，可接受 |
| Context 获取时机 | `Application#attach` 早于包加载完成 | 在钩子内保存 Context，延迟到首次读取时使用 |
| Provider 被其他应用调用 | 配置泄露（不含敏感信息） | uid 白名单校验 + 返回 null |
| 商城隐藏回归 | 开关链路改变后 tab 是否仍生效 | 纳入验收（见第八节） |

---

## 八、验收测试计划（修复后执行）

| # | 用例 | 判定 |
|---|---|---|
| 1 | master=true | 三进程日志均 `source=provider master=true` |
| 2 | master=false | 三进程均 `master=false`，且**零** Hook 组 `✓` 日志 |
| 3 | adLabel false→true | 被挂进程读到 `adLabel=true` |
| 4 | 连续切换 3 次 + 强停重启 | 每次读取值一致 |
| 5 | 断开 Provider（临时禁用） | 全关（fail-closed），日志 `source=unavailable` |
| 6 | 三进程分别记录 | 每条含来源、值、时间戳 |
| 7 | 商城隐藏回归 | 底部仍为「首页/剧场/我的」，且均可点击 |
| 8 | 持久化真实性 | 强停模块 App → 重开，开关状态保留（这一条现在必失败，修好后必须通过） |

---

## 九、本轮边界

- 未修改任何源码；未新增探针 APK；未改权限、未关闭 SELinux；
- 未进入 Phase 2B，未触碰 VIP / 会员权益逻辑；
- 未覆盖 v2.5、v2.6 任何产物；
- 所有结论均标注证据来源；"函数被调用"与"写入成功"严格区分。

**等待你确认：**
1. 是否同意"先做 A 的最小验证，再落 B（Provider + uid 校验）"；
2. 是否同意修改文件清单（第 6 节）；
3. 是否接受 `master` 默认 false 带来的"安装后默认不生效"体验变化。
