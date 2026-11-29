# v2.6 设备验证报告（Phase 2A）

- 验证对象：`hongguo-hook-v2.6-phase2a.apk`（versionCode 17 / versionName 2.6）
- 设备：OPPO PJW110 / Android 16 (SDK 36) / KernelSU + Zygisk Next 1.5.2 + LSPosed 2.2.1
- 目标：红果 7.45.32（`com.phoenix.read` versionCode 74532）
- 验证时间：2026-11-30 01:23 ~ 01:27（设备本地时间 CST）
- 结论速览：**通过 4 项 / 失败 2 项 / 未验证 2 项**

> 判定口径：日志里出现 `✓ … 已接` 只代表钩子安装调用返回成功，**不作为功能成功证据**；
> 界面变化以截图与控件树为准；失败项写明证据，不缩小也不修饰。

---

## 一、验证前条件核对（第 4 条要求）

| 项 | 已装（v2.5 / v16） | 待装（v2.6 / v17） | 结果 |
|---|---|---|---|
| 包名 | com.fujiang.hongguo | 同 | 一致 |
| versionCode | 16 | 17 | 可覆盖升级 |
| 证书 SHA-256 | `ed1ad4d4…462f4c03` | `ed1ad4d4…462f4c03` | **相同** |
| 签名方案 | v2 + v3 | v2 + v3 | 一致 |

覆盖安装已完成：`pm list packages --show-versioncode` → `com.fujiang.hongguo versionCode:17`。

---

## 二、逐项验证结果

### ✅ 通过 1：覆盖安装与版本一致性

```
设备：package:com.fujiang.hongguo versionCode:17
日志：2026-11-30T01:23:19 起，模块以新版本运行
```

### ✅ 通过 2：master=true 时，六组 Hook 全部进入安装流程

设备日志（主进程，新格式带「已装组」）：

```
2026-11-30T01:23:19.286 | com.phoenix.read | master=true vip=true ad=true splash=true tab=true adLabel=false adSdk=false
2026-11-30T01:23:19.365 | com.phoenix.read | 安装结束 | com.phoenix.read | 已装组: vip ad splash pageProbe lynx tab
```

子进程同样出现（`:push` / `:downloader` 各一次）。

### ✅ 通过 3：每进程仅一次安装（无重复注册）

| 进程 | 「已装组」安装块次数 | 说明 |
|---|---|---|
| com.phoenix.read | 1 | 单次启动内只装一次 |
| com.phoenix.read:push | 1 | 同上 |
| com.phoenix.read:downloader | 1 | 同上 |

`重复回调` 日志计数：**0**。

> 说明：0 次重复回调意味着**保护分支没有被执行过**，只能证明"本次没有发生重复安装"，
> 不能证明幂等代码在异常路径下有效（见"未验证 1"）。

### ✅ 通过 4：商城 Tab 仍隐藏，其余 Tab 正常可用（界面证据）

控件树（`/app/ui/dump`，窗口 `com.phoenix.read`）：

```
[54] "首页" 中心=(196,2289)
[56] "剧场" 中心=(540,2289)
[58] "我的" 中心=(884,2289)
（无「商城」节点）
```

点击验证：
- 点「剧场」→ 页面切换为剧场页（出现 `病娇系列 / 识剧 / 找剧 / 真人剧 / 漫剧 / 电影 / 听书 / 小说` 等），**可正常点击**
- 点「首页」→ 回到推荐信息流，底部栏恢复「首页 / 剧场 / 我的」
- 截图：`/tmp/hg_final.png`（1080×2412），可见底部仅三个 Tab

### ❌ 失败 1：master=false 完全不生效（目标进程仍 master=true）

操作序列：
1. 打开模块 App，点「总开关」关闭 → 控件树确认该开关不再 `已选中`
2. 强停红果 → 重新启动
3. 读日志

实测结果：

```
2026-11-30T01:26:01.102 | com.phoenix.read | master=true vip=true ad=true splash=true tab=true adLabel=false adSdk=false
```

**预期**：应只出现 `总开关关闭（master=false），本进程不安装任何 Hook`，且无任何 `✓ … 已接` 行。
**实际**：master 仍为 true，六组 Hook 照常安装。

→ 该场景**未达成**，判定失败。

### ❌ 失败 2：所有开关均不传播（对照实验）

为排除"只有 master 键有问题"，另做对照：
1. 把「广告角标折叠（实验）」开关打开（默认 false）
2. 强停红果重启
3. 期望日志出现 `adLabel=true`

实测：

```
2026-11-30T01:26:01.102 | ... | adLabel=false adSdk=false
```

`adLabel` 仍为 false。

→ 说明不是单个键的问题，而是**模块 App 的配置根本无法被目标进程读到**（预存在缺陷，非本次改动引入）。

### ⚠️ 未验证 1：幂等保护的实际有效性

- 触发条件（重复回调）在本次测试中**一次未出现**，保护分支未执行；
- 只能确认"当前没有重复安装"，不能确认"真发生重复回调时会被拦住"。

### ⚠️ 未验证 2：依赖开关的功能组

- `adLabel`（角标折叠）、`adSdk`（SDK 兜底）默认关闭，且开关不生效 → 无法用设备打开，相关行为未验证；
- 会员/广告/开屏/探针/Lynx 组虽已安装，但**功能有效性**不在本阶段验证范围（且 LSPosed 日志的 `✓` 不作为生效证据）。

---

## 三、失败项根因分析（未改代码，仅定位）

### 3.1 现象链

```
模块 App 写入开关  →  文件确实持久化（强停模块 App 后重开，总开关仍为关）
                     ↓
目标进程 XSharedPreferences 读取 → 读到的全是默认值（master=true、adLabel=false）
```

### 3.2 已排除

| 假设 | 排除依据 |
|---|---|
| `Cfg.load()` 抛异常导致 sp=null | 日志中 `读取设置失败` **0 条**（该分支会打日志） |
| 模块 App 没写盘 | 强停模块进程后重开，开关状态保持为修改后的值 |
| 只有 master 键异常 | 对照实验 adLabel 同样未生效 |

### 3.3 主要嫌疑（按可能性排序）

1. **LSPosed `xposedsharedprefs` 的跨进程读取未生效**
   目标进程按默认值读取，典型表现就是"文件存在但读不到"。
   可能原因：模块 App 安装/更新后 LSPosed 未重新登记其 prefs（需要重启 LSPosed 服务或重启设备）。
2. **模块 prefs 文件对目标进程不可读**
   `Cfg.load()` 里调用了 `makeWorldReadable()`，但 Android 16 上该方法通常无效；
   若 LSPosed 的预置可读机制未接管，目标进程只能拿到默认值。
3. **设备侧数据目录隔离**（待确认）
   通过 `/proc/1/root/data/data/com.fujiang.hongguo/` 查看，仅见 `cache/`、`code_cache/`，
   **看不到 `shared_prefs/`**，但 App 的开关确实持久化 —— 说明该视图可能被设备 shell 策略过滤，
   暂不能据此下结论，需要在目标进程内用 `File` API 直接探测路径与权限（需改代码，留待下一阶段）。

### 3.4 影响面

- 本缺陷**不是 Phase 2A 引入的**：v1.x 起 `Cfg` 就是这套 XSharedPreferences 逻辑，只是此前所有开关都取默认值，问题被掩盖。
- 只要开关不生效：
  - `master=false` 永远测不出来；
  - `adLabel` / `adSdk` 两个默认关闭的组永远打不开；
  - 任何"改开关再重启"的验证都无效。

---

## 四、结论与建议

### 4.1 本阶段结论

| 项 | 判定 |
|---|---|
| 覆盖安装 / 签名一致性 | ✅ 通过 |
| 每进程一次安装、无重复 | ✅ 通过（仅"未发生"层面） |
| 商城 Tab 隐藏 + 其它 Tab 可用 | ✅ 通过（界面证据） |
| master=false 零安装 | ❌ **失败**（配置不传播，非 MainHook 逻辑错误） |
| 开关传播本身 | ❌ **失败**（对照实验确认） |
| 幂等异常路径 | ⚠️ 未验证 |
| 依赖开关的功能组 | ⚠️ 未验证 |

### 4.2 下一阶段（Phase 2B）建议追加一项前置修复

在"探针开关化 + 配置缓存"之前，先修**配置传递链路**，否则任何开关都无意义：

1. 在目标进程内探测 prefs 真实路径与可读性（`File.exists/canRead/length`，只读探测）；
2. 若确认不可读，改用 LSPosed 官方跨进程方案（RemotePreferences / Provider），或改为目标进程直接读取 `/data/local/tmp/hg_cfg.json`（root 环境可行）；
3. 修复后再重跑本报告的"失败 1 / 失败 2"两个场景。

### 4.3 环境侧待确认动作（不改代码即可试）

- 在 LSPosed 管理器中把本模块**关闭再开启**（触发模块重新登记）；
- 或重启设备后重跑 master=false 场景；
- 若仍不生效，则确认为实现层缺陷，按 4.2 处理。

---

## 五、证据文件

| 文件 | 内容 |
|---|---|
| `/sdcard/Download/verify_A.log` | 场景 A（master=true）日志快照 |
| `/sdcard/Download/verify_B.log` | 场景 B（关总开关后重启）日志快照 |
| `/sdcard/Download/verify_prop.log` | 对照实验（adLabel）日志快照 |
| `/tmp/hg_final.png`、`/tmp/hg_home.png` | 红果首页截图（底部三 Tab） |
| `/sdcard/Download/hongguo-hook-v2.6-phase2a.apk` | 被测 APK |

---

## 六、边界声明

- 本轮**未修改任何源码**，未开始 Phase 2B；
- 未安装除 v2.6 之外的任何包，未改动设备系统设置（仅临时开启无障碍用于界面观察）；
- 未把任何 `✓ 已接` 日志当作功能成功证据。
