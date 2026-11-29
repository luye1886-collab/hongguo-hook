# Phase 2A · 阶段A 测试报告（设备实测）

- 被测 APK：`hongguo-hook-v2.7a-phaseA.apk`（versionCode **18** / versionName 2.7a）
- 分支/提交：`phase2a-config-fix` / `8408e63`
- 设备：OPPO PJW110 / Android 16 (SDK 36) / LSPosed 2.2.1 / KernelSU
- 测试时间：2026-11-30 01:44 ~ 01:49（设备本地 CST）
- **结论：阶段A 的写入端修复——通过（A1~A5 全过；A6 仅静态核查）**

> 判定原则：回调执行 / 保存函数执行 / 保存成功 三件事分开取证；
> 以"强停重启后真实值"和"磁盘文件真实内容"为准，不以 log 出现即算成功。

---

## 一、测试前状态（安装后首次启动）

- 新版本已装：`pm list packages --show-versioncode` → `com.fujiang.hongguo versionCode:18`
- 模块 App 首次启动，`seed()` 执行（写入 8 个默认值）
- 界面状态栏显示：

```
配置状态：
  文件：存在 405B
  上次保存：master=true commit=true readback=true 一致=true 文件=存在 405B
```

**同时确认：LSPosed 不再 hook 模块 App 的 prefs**
（日志中 `New modules detected, hook preferences: pkg=com.fujiang.hongguo` 共 5 条，**最后一条时间 01:33:23**，
即 v2.6 时期；01:44 安装 v2.7a 之后**再无该日志**）

---

## 二、逐项判定

### A1 开关事件回调是否执行 —— ✅ 通过

```logcat
11-30 01:47:18.475 18319 18319 I HGCFG : 回调触发 key=master checked=false
```
证据类型：进程内日志，且与用户操作时间一一对应。

### A2 保存函数是否执行 —— ✅ 通过

```logcat
11-30 01:47:18.479 18319 18319 I HGCFG : 保存结果: master=false commit=true readback=false 一致=true 文件=存在 406B
```
与 A1 同一次拨动，间隔 4ms，可确认"回调 → 保存"链路真实执行。

### A3 保存是否成功 —— ✅ 通过

- `commit=true`（同步落盘返回成功）
- `readback=false` 与期望值 `false` **一致**
- 界面状态栏同步显示同一结果（红字/绿字状态色为绿）

### A4 配置文件是否实际创建 —— ✅ 通过

```
/data/user/0/com.fujiang.hongguo/shared_prefs/hg_cfg.xml
-rw-rw---- 1 u0_a473 u0_a473 406 2026-11-30 01:47
```

文件内容（真实磁盘内容，非内存值）：

```xml
<map>
    <boolean name="ad" value="true" />
    <boolean name="tab" value="true" />
    <boolean name="ad_label" value="false" />
    <boolean name="log" value="true" />
    <boolean name="ad_sdk" value="false" />
    <boolean name="vip" value="true" />
    <boolean name="splash" value="true" />
    <boolean name="master" value="false" />   ← 拨动后的真实值
</map>
```

对照安装前的状态：该目录**根本不存在**，文件从未生成。

### A5 强停模块 App 后是否保持 —— ✅ 通过

执行：`am force-stop com.fujiang.hongguo` → 进程消失（pid 查询为空）→ 重新启动

结果：

| 检查 | 结果 |
|---|---|
| 「总开关」控件状态 | **未选中（false）** —— 与强停前一致 |
| 状态栏 | `文件：存在 406B`（上次保存显示"暂无"属于新进程尚未操作，符合预期） |
| 磁盘文件 | 仍为 406B，mtime 01:47，`master=false` |

→ **持久化成立**。这与阶段A 之前的"强停即回默认 true"形成直接对比。

### A6 保存成功/失败是否都有明确反馈 —— ⚠️ 仅静态核查

- 成功路径：日志 + 界面状态栏（已实测，见 A1~A3）
- 失败路径：代码中已实现（`commit=false` 或回读不一致 → 状态栏转红 + `Toast("保存失败：...")` + `Log.e`），
  但**无法在设备上人为制造写入失败**，因此该分支**未做运行时验证**，只做代码核对。

> 按你的规矩：未验证的项如实标注，不算通过。

---

## 三、副产物：目标进程仍然读到默认值（符合阶段A 预期）

阶段A 不动 `Cfg.java`，且移除 `xposedsharedprefs` 后目标进程（不同 uid）本就无法读别的应用私有 prefs，
因此红果侧日志依旧：

```
01:47:56.863 | com.phoenix.read | master=true vip=true ad=true splash=true tab=true adLabel=false adSdk=false
01:47:56.945 | 已装组: vip ad splash pageProbe lynx tab
```

**这不是回归，是阶段划分的预期**：阶段A 只修"写入端"，跨进程读取留给阶段B。
**"A 写入成功" ≠ "B 跨进程读取成功"**，两者不能混为一谈。

---

## 四、结论

| 项 | 结果 |
|---|---|
| 写入端故障（LSPosed prefs hook 导致不落盘） | ✅ 已消除（移除 `xposedsharedprefs`） |
| 配置能否持久化 | ✅ 能（406B 文件 + 强停后仍为 false） |
| 保存可靠性（commit + 回读） | ✅ 一致 |
| 失败反馈 | ⚠️ 仅代码核查，未运行时验证 |
| 目标进程跨进程读取 | ❌ 仍为默认值（阶段B 任务，未开始） |

**阶段A 通过，具备进入阶段B 的条件。**

---

## 五、遗留与风险

1. 当前 `master=false` 已写入磁盘，但目标进程读不到 → 模块在红果里**依旧全开**（fail-open 仍未解决）；
2. 阶段B 必须完成：JSON 持久化 + Provider（uid 校验）+ fail-closed + master 默认 false；
3. 阶段B 会再次修改 `AndroidManifest.xml`（新增 provider）；届时需重新核对签名与版本，并重跑全部 10 条验收。

---

## 六、证据文件

| 文件 | 内容 |
|---|---|
| `/sdcard/Download/hg_cfg_stageA.xml` | 实测配置文件内容（406B） |
| `/sdcard/Download/verify_stageA_target.log` | 测试期间 LSPosed 日志快照 |
| `/sdcard/Download/hongguo-hook-v2.7a-phaseA.apk` | 被测 APK |
| `artifacts/hongguo-hook-v2.7a-phaseA.apk` | 工程归档 |
