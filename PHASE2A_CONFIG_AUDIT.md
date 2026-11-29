# Phase 2A 配置读取故障 · 只读审计报告

- 分支：`phase2a-config-audit`
- 性质：**只读审计**。未修改任何源码、未改文件权限、未关闭 SELinux、未绕过 Android 权限
- 时间：2026-11-30 01:23 ~ 01:35（设备本地 CST）
- 设备/框架：OPPO PJW110 / Android 16 (SDK 36) / KernelSU + Zygisk Next 1.5.2 + LSPosed 2.2.1 (7912) / Xposed API 102
- 模块：v2.6（versionCode 17），红果 7.45.32

---

## 一、零代码实验执行状态（第一部分）

| 步骤 | 要求 | 执行结果 |
|---|---|---|
| 1 | 关闭红果所有进程 | ✅ 已执行（`am force-stop com.phoenix.read`，随后日志出现新进程安装块，证明确已重启） |
| 2 | LSPosed 中关闭再启用模块 | ⛔ **无法执行**：本机未安装 LSPosed 管理器 APK（`pm list packages lsp` 仅返回无关的 `xyz.melodylsp.codec`）；管理器以"寄生"形式只能通过开机通知进入，而通知栏无法通过 DSHA 桥打开（`/app/ui/key?name=notifications` 与下滑均无效，dump 仍停在 `com.dsh.client`） |
| 3 | 重启手机 | ⏸ **未执行**：重启会中断当前 DSHA 会话；且实验前提已不成立（见下） |
| 4 | 确认 master=false 已保存 | ❌ **无法保存**：模块 App 强停后开关回到默认 true（下节有证据） |
| 5 | 强停并重启红果 | 已完成多次（每次均为新进程） |
| 6 | 检查三进程配置日志 | ✅ 已完成，见第四节 |
| 7 | 若仍 master=true 则结束实验 | ✅ **结束**，未反复尝试 |

### 1.1 实验终止的直接原因

在准备阶段先做了一次"写入是否落盘"的前置检查，结果是**否**：

```
模块 App 进程 pid 30918 → 强停 → pid 消失 → 重新启动 pid 11033
重启后「总开关」控件状态：已选中（= 默认 true）
```

即：**界面上拨动开关可以改变控件状态，但强停后不保留** → 写入端根本没落盘。
在这种情况下，"关闭 LSPosed 模块 + 重启手机"对配置读取没有任何意义，实验终止是正确的。

---

## 二、写入端审计（模块 App）

### 2.1 代码

`SettingsActivity.java`（唯一写配置的地方）：

```java
private SharedPreferences sp;
protected void onCreate(Bundle b) {
    sp = getSharedPreferences(Cfg.PREFS, MODE_PRIVATE);   // "hg_cfg"
    if (!sp.contains(Cfg.K_MASTER)) seed();               // 首次写入 8 个默认值
    ...
    sw.setChecked(sp.getBoolean(key, "1".equals(defaultOf(key))));
    sw.setOnCheckedChangeListener((btn, checked) -> sp.edit().putBoolean(key, checked).apply());
}
```

`Cfg.java`：

```java
public static final String PREFS = "hg_cfg";
public static final String PKG   = "com.fujiang.hongguo";
```

理论上文件应位于：`/data/user/0/com.fujiang.hongguo/shared_prefs/hg_cfg.xml`

### 2.2 只读探测（外部）

| 探测项 | 结果 |
|---|---|
| 包 dataDir（`dumpsys package`） | `/data/user/0/com.fujiang.hongguo` |
| 目录属主 / 进程 UID | `u0_a473` / `u0_a473`（**一致**，appId 10473） |
| 目录内容（`/proc/1/root` 视角） | **仅 `cache/`、`code_cache/`**，无 `shared_prefs/`、无 `files/` |
| 拨动开关后再看目录 | 目录 mtime 仍为 **00:37（安装时间）**，未新增条目 |
| `shared_prefs` 目录 | `No such file or directory` |
| 硬真相机 logcat（拨开关后） | **无** EACCES / Permission denied / SharedPreferences 异常；也无崩溃记录 |

### 2.3 对照实验（排除"目录列表被策略过滤"的可能）

同一台机器、同一路径、同一命令：

```
红果 com.phoenix.read/shared_prefs/  → 可见，且含 7,495 字节级
                                       BDLocationCache.xml 等真实文件（mtime 01:26）
模块 com.fujiang.hongguo/shared_prefs → No such file or directory
```

结论：**不是设备 shell 的目录过滤**，而是模块 App 确实没有生成 `shared_prefs`。

### 2.4 写入端结论

> **配置从来没有落盘。** 界面上拨动只改变内存里的 `Switch` 状态，
> 无论 `seed()` 还是用户拨动的 `apply()`，都没有产生 `hg_cfg.xml`。

可能原因（按可能性排序，均需进程内探测才能定论）：

1. LSPosed 在模块 App 进程里接管了 `ContextImpl.getSharedPreferences`（因为清单声明了 `xposedsharedprefs`），写入被重定向到一个当前版本未落盘的路径；
2. 该重定向路径写入失败但被 `apply()` 静默吞掉（`apply()` 本身不抛异常）；
3. 模块 App 数据目录在本 ROM 上被重定向（ColorOS 应用数据隔离），与 `dumpsys` 报告的 dataDir 不一致。

---

## 三、读取端审计（三个目标进程）

### 3.1 代码

```java
// Cfg.load() —— 进程启动时调用一次
sp = new XSharedPreferences(PKG, PREFS);   // 直接按"模块包名 + 文件名"读
sp.makeWorldReadable();                     // Android 16 上通常无效
sp.reload();

// Cfg.get() —— 每次读取都 reload（P1-4 已知问题）
if (sp == null) return def;                 // ⚠ 失败时返回默认值，而默认值是"开"
sp.reload(); return sp.getBoolean(key, def);
```

调用点：`MainHook.handleLoadPackage()` 中 `Cfg.load()` → `Cfg.master()` 等 7 个开关。

### 3.2 实测读取结果（进程内真实读取，来自模块自身日志）

| 时间 | 进程 | 读取到 | 与默认值 |
|---|---|---|---|
| 01:23:19.286 | com.phoenix.read | master=true vip=true ad=true splash=true tab=true adLabel=false adSdk=false | 全部等于默认值 |
| 01:23:55.981 | com.phoenix.read:push | 同上 | 全部等于默认值 |
| 01:24:05.695 | com.phoenix.read | 同上 | 全部等于默认值 |
| 01:25:07.164 | com.phoenix.read:push | 同上 | 全部等于默认值 |
| 01:25:23.820 | com.phoenix.read:downloader | 同上 | 全部等于默认值 |
| 01:26:01.102 | com.phoenix.read（adLabel 已在 App 内打开后重启） | adLabel 仍 false | **未反映 App 内设置** |

**分类判定**：

| 项 | 判定 |
|---|---|
| 读取 API 是否可用 | 可用（无异常，`读取设置失败` 日志 0 条） |
| 配置来源 | **default（默认值）** —— 非 disk、非 remote、非 unavailable（无异常分支） |
| disk 是否存在 | 写入端未落盘（见第二节），因此 disk 不可用 |
| remote | 本模块为 Legacy API，**没有** Remote Preferences 通道 |

### 3.3 读取端结论

> 目标进程"成功地"读到了默认值 —— 这恰恰是最危险的结果：
> **读取失败时默认开启 Hook（fail-open）**，用户关掉总开关也不会生效。

---

## 四、清单与 API 核查

| 项 | 实测 | 结论 |
|---|---|---|
| 模块入口 | `assets/xposed_init` = `com.fujiang.hongguo.MainHook` | 经典入口 |
| 主类接口 | `implements de.robv.android.xposed.IXposedHookLoadPackage` | **Legacy XposedBridge API** |
| Hook 写法 | `XC_MethodHook`、`XposedBridge.hookAllMethods`、`XposedHelpers` | Legacy |
| 编译依赖 | `toolchain/xposed-api-82.jar`（`de.robv.android.xposed:api:82`） | Legacy |
| libxposed 引用 | 源码中 **0 处** `io.github.libxposed` / `XposedInterface` | 确认未使用 Modern API |
| 清单 `xposedmodule` | 二进制清单实测为 boolean **true** | 正确 |
| 清单 `xposedsharedprefs` | 二进制清单实测为 boolean **true** | 已声明 |
| 清单 `xposedminversion` | 0x52 = **82** | 与编译版本一致 |
| 框架版本 | LSPosed 2.2.1 (7912)，Xposed API 102 | 兼容 Legacy 模块 |

> 关键结论：**当前工程是纯 Legacy 模块**。LSPosed 的 Modern Remote Preferences 属于
> libxposed API（`XposedInterface#getRemotePreferences`），与 Legacy `IXposedHookLoadPackage`
> 不是同一套运行时入口，**不能假定可直接混用**；要用必须先迁移入口与全部 Hook 写法（属于大改）。
>
> 另：工程内虽然存在 `toolchain/xposed-api-82.jar`，但没有 libxposed 的 API jar，
> 也印证当前没有 Modern API 能力。

---

## 五、故障定位小结

```
[写入端] 模块 App 拨开关 → Switch 状态变化 → SharedPreferences.apply()
                              ↓
                      ❌ 未生成 shared_prefs/hg_cfg.xml（目录 mtime 未变，强停即丢）
                              ↓
[读取端] 目标进程 XSharedPreferences 找不到文件 → 返回默认值
                              ↓
              master=true（默认值）→ 六组 Hook 全装（fail-open）
```

故障点在**写入端**；读取端只是忠实地返回了默认值。
因此"在 LSPosed 里关掉再启用模块 + 重启手机"不可能修复本问题。

---

## 六、修复方案比较（暂不实施）

### 方案 A：修复现有 XSharedPreferences 链路

- 思路：让 `hg_cfg.xml` 真正生成且对目标进程可读（例如显式 `commit()` 后确认落盘；检查 LSPosed `xposedsharedprefs` 是否接管了模块 App 的 prefs 写入）。
- 优点：改动最小，保持 Legacy API，不用迁移。
- 缺点：依赖 LSPosed 对 prefs 的私有实现；Android 16 上"世界可读"本身受限，跨 ROM 稳定性差；本机已证明该链路当前不可用。
- 风险：即使修好，也只是"再赌一次 LSPosed 的兼容性"。

### 方案 B：迁移到 Modern Remote Preferences

- 思路：把入口迁移到 `io.github.libxposed` 的 `XposedModule`（API 101+），用 `getRemotePreferences` 读写。
- 优点：官方推荐通道，LSPosed 2.2.1（API 102）原生支持，跨进程语义最干净。
- 缺点：**需要迁移入口 + 全部 Hook 写法**（`XC_MethodHook` → `Hooker/Chain`），是**大规模重构**，与本阶段"不重构"的约束冲突；且要引入 libxposed API jar、重做构建链验证。
- 结论：**不建议在本阶段做**，可作为后续长期方向（Phase 3+）。

### 方案 C：受控 ContentProvider 跨进程配置通信

- 思路：模块 App 声明一个**仅本应用签名/自定义权限保护**的 ContentProvider（如 `com.fujiang.hongguo.config`），目标进程通过 `ContentResolver` 查询配置 JSON。
- 目标进程获取 Context 的方式（Legacy API 下可行）：hook `Application#attach` 或 `android.app.ActivityThread.currentApplication()` 反射拿到 Application。
- 优点：
  - 完全走 Android 官方 IPC，不依赖 LSPosed prefs 实现；
  - 不需要 root、不需要改权限、不需要 SELinux；
  - 读取失败可以明确捕获 → 天然支持 **fail-closed**（读不到就全关）；
  - 改动范围可控（新增 1 个 Provider + 1 个配置客户端类，Hook 代码不动）。
- 缺点：
  - 需要一次"目标进程取 Context"的引导（可在 Application#attach 钩子内完成，只做一次）；
  - Provider 导出需自定义 signature 级权限，避免其他应用读取（配置本身不含敏感信息，但仍按最小暴露原则处理）。
- 结论：**推荐方案**。

### 方案对比表

| 维度 | A 修 XSharedPreferences | B Modern Remote Prefs | C ContentProvider |
|---|---|---|---|
| 是否大改 | 否 | **是（入口+hook 全改）** | 否（新增 2 个类） |
| 依赖 LSPosed 私有实现 | 是 | 是（但官方 API） | 否 |
| Android 16 稳定性 | 未知/差 | 好 | 好 |
| fail-closed 能力 | 弱（file 不存在静默回默认） | 中 | **强（异常可捕获）** |
| 与现有 Legacy 代码兼容 | 完全 | 不兼容 | 完全 |
| 本机可验证性 | 需再试 | 需大改后试 | 可逐步验证 |

**推荐顺序：C 为主方案；A 仅作为"写入端已落盘后的兜底验证"；B 留作 Phase 3 长期迁移。**

---

## 七、修复验收标准（对应你的第四部分，写进方案约束）

修复后必须全部满足，缺一不算通过：

1. `master=true` → 三个进程均读到 **true**；
2. `master=false` → 三个进程均读到 **false**，且日志中**不出现任何 Hook 组的 `✓ … 已接`**；
3. App 内 `adLabel` false → true，重启后目标进程读到 **true**；
4. 连续切换 + 强停重启 3 次，读取结果每次一致；
5. 配置读取失败时 **fail-closed**（读不到 = 全部不装 Hook），不允许默认开启；
6. 三个进程各自记录：配置来源（provider/disk/default）、读取值、时间戳；
7. 商城 Tab 仍隐藏，且「首页/剧场/我的」点击正常。

---

## 八、待你决策

1. 是否同意**方案 C（ContentProvider）**作为本阶段修复路线；
2. 是否需要我先补一个**只读探针版本**（不改 Hook 逻辑，仅新增"配置来源 + 读取值"日志）来最终确认写入端失败点；
3. 若同意，我会在独立分支 `phase2a-config-fix` 实施，构建后先在本地核对签名，再由你安装做 7 项验收。

> 本阶段不进入 Phase 2B，不扩展 VIP Hook，不改会员权益逻辑。
