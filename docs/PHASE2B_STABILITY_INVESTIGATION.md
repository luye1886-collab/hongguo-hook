# Phase 2B 后续验收 + Provider 稳定性调查报告

- 版本：v2.8c（versionCode 20，未变更）
- Git：分支 `phase2a-config-fix`，起点 `0969326`；本阶段**未改代码、未出新 APK**
- 时间：2026-11-30 02:39 ~ 02:56（设备本地 CST）
- 结论速览：**未新增通过项**；T3/T6 仍为"部分通过"；发现一条架构级缺陷（Provider 仅在模块 App 前台/刚退后台的窗口内可用）

---

## 一、IPC 测试模块清理：❌ 未完成（阻塞已记录）

| 项 | 状态 |
|---|---|
| 当前状态 | 已安装 `com.fujiang.ipctest` v1；LSPosed `enabled=1`、`scope=['com.phoenix.read']` |
| 是否仍注入红果 | 是（红果日志仍出现 `IPCTEST ...`） |
| 我尝试的路径 | ① DSHA 通知栏/快捷设置无法打开系统通知 → 进不了寄生式 LSPosed 管理器；② `lspctl` 被设备 shell 策略拦截；③ `pm uninstall` / `pm clear` 被设备策略禁止 |
| 阻塞原因 | **LSPosed 管理器无独立入口**（本机未安装 org.lsposed.manager 包），只能从开机通知进入；通知栏操作被 DSHA 桥限制 |
| 需要你操作 | LSPosed 管理器 → 模块 → 「IPC 验证」→ 关闭开关或取消作用域；或直接卸载该 App |
| 归档 | `ipc-test/build/ipc-test.apk`、sha256 `77cb0ab7bb2adf2a4063a1a2c8eed407565d717778f4c2ba0b5571dfd37ce0ee`、日志 `acc_A/B/C.log` 均保留 |

**没有伪造成完成状态。**

---

## 二、补齐验收：T1 / T3 / T6 / T7 / T8

> 判定口径：**部分通过 ≠ 通过；未执行 ≠ 通过。**

### T1 全新安装默认全关 —— **未执行（阻塞）**

- 需要"清应用数据/重装"才能构造全新状态；
- `pm clear` / `pm uninstall` 均被设备策略禁止；我无法在不破坏现有数据的前提下复现"新装"；
- 已有间接证据：`ConfigStore.defaults()` 全 false（静态），且 v2.8b 首次安装时行为为"全关"（当时用户观察 VIP 消失、商城回来）；
- **状态：未执行（阻塞原因已记录）**

### T3 三进程在 master=false 时均不安装 Hook —— **部分通过**

设置：`master=false, vip=true, tab=true`；强停红果重启；观察 240 秒。

```
02:50:13.846  com.phoenix.read            PROVIDER_SUCCESS  (master=false) → 总开关关闭，零安装
02:50:33.669  com.phoenix.read:push       PROVIDER_REJECTED → fail-closed，零安装
02:50:42.243  com.phoenix.read:downloader PROVIDER_REJECTED → fail-closed，零安装
02:51:52.570  com.phoenix.read:minigame0  PROVIDER_SUCCESS  (master=false) → 总开关关闭，零安装
```

- **行为结果**：四个进程**全部没有安装 Hook** ✔
- **但只有主进程与 minigame0 真正读到了 `master=false`**；:push / :downloader 是 fail-closed 兜住的，不是"读到 false"
- **状态：部分通过**（不安装达成，读取路径未覆盖）

### T6 三进程均能读取持久化配置 —— **部分通过**

设置：`master=true, vip=true, tab=true`；强停红果重启；观察 240 秒。

```
02:45:42.862  com.phoenix.read            PROVIDER_SUCCESS
02:46:58.595  com.phoenix.read:push       PROVIDER_REJECTED
02:47:07.498  com.phoenix.read:downloader PROVIDER_REJECTED
```

- 主进程读到正确配置；另外两进程读到的是 fail-closed
- **状态：部分通过**

### T7 设备重启后配置持久化 —— **未执行**

- 需要你重启手机；重启会中断当前 DSHA 会话，我不擅自执行
- **状态：未执行**

### T8 未授权调用方无法读取配置 —— **未执行（阻塞）**

- 尝试：`adb shell content query --uri content://com.fujiang.hongguo.hgconfig/config`
  → `[POLICY_BLOCKED] 短信授权不包含其他内容提供者或 URI 参数`
- `cmd content query …` → `[POLICY_BLOCKED] 不认识的命令`
- 现有测试模块 `ipctest` 运行在红果进程内（uid 10420，属白名单），不能作为"未授权调用方"
- **状态：未执行（缺可用的非白名单调用方）**

---

## 三、Provider 稳定性调查（重点）

### 3.1 五种状态实测

| 状态 | 模块 App PID | 红果侧结果 | 耗时 | Cursor | Provider 是否被调用 | 能否自启 |
|---|---|---|---|---|---|---|
| **S1 正常运行（前台）** | 13261 | `PROVIDER_SUCCESS` | 15ms | 有内容 | 是 | — |
| **S2 UI 退出（HOME，进程仍在）** | 13261 | `PROVIDER_SUCCESS` | 9ms | 有内容 | 是 | — |
| **S3 后台 150 秒** | 8484（`curProcState=2, cached=false`） | `PROVIDER_SUCCESS` | 未记录 | 有内容 | 是 | — |
| **S4 进程被系统回收（`am kill`）** | 空 | `PROVIDER_REJECTED` | 2–3ms | null | **否** | **否**（未自启） |
| **S5 用户强制停止（force-stop）** | 空 | `PROVIDER_REJECTED` | 2ms | null | **否** | **否**（stopped 状态） |

### 3.2 关键现象：**"进程还在"不等于"Provider 可用"**

T6 / T3 补测里出现两次"PID 存活但查询失败"：

```
T6b: 02:45:42 主进程 SUCCESS（模块 App pid 8484）
     02:46:58 :push    REJECTED（76 秒后）
     02:47:07 :downloader REJECTED
T3b: 02:50:13 主进程 SUCCESS（pid 8484）
     02:50:33 :push    REJECTED（20 秒后）
     02:50:42 :downloader REJECTED
```

结合 S1–S3（前台/刚退后台均成功）与 S4/S5（进程消失必失败），可以得出：

> **Provider 的可用窗口 ≈ 模块 App 处于前台或刚退到后台的短暂时间。**
> 一旦被系统降级为 cached / 冻结（ColorOS 常见），即使 PID 仍在，`ContentResolver.query` 也会立即返回 null，
> 且**系统不会为了一次跨应用查询而把被冻结/回收的进程重新拉起**。

**这与 force-stop 不是同一件事**，但对外表现一致（都是 null）：
- force-stop：进程不存在 + stopped 标记，任何组件都无法启动；
- 冻结/回收：进程可能仍存在，但不可调度/不可服务，查询同样失败。

### 3.3 影响面

- 三个红果进程是**分别独立读取**的，读取时刻不同 → 命中窗口的机会不同 → 会出现"主进程有 Hook、:push 没有"的**不一致状态**；
- 由于 fail-closed，后果是"部分进程不装 Hook"（功能缺失），不是安全问题；
- 但会造成用户感知的"时好时坏"（VIP 一会儿有一会儿没有、商城 Tab 忽隐忽现）。

---

## 四、架构缺陷与修复方案（**未实施，等批准**）

### 缺陷定义

> 配置通道依赖"模块 App 进程可服务"，而 Android/ColorOS 不保证这一点；
> 目标进程无法在需要时唤起模块 App，导致读取时机敏感、三进程不一致。

### 方案对比

| 方案 | 思路 | 优点 | 缺点 | 风险 |
|---|---|---|---|---|
| **A. 读取重试** | 每个目标进程读取失败后，延迟 2s/5s/10s 重试 3 次；仍失败则保持 fail-closed | 改动小、不打扰用户、能覆盖"App 刚冻结但尚未失联"的窗口 | 不根治；冷启动/强停仍失败 | 低 |
| **B. 模块 App 保活** | 前台服务常驻通知（或引导用户加电池白名单） | Provider 长期可用 | 常驻通知打扰；耗电；ROM 仍可能杀 | 中 |
| **C. LSPosed RemotePreferences** | 迁移到 libxposed API（`XposedModule` + `getRemotePreferences`） | 根治，无需目标 App 可见/无需保活 | 需迁移入口 + 全部 Hook 写法，大工程 | 高（但方向正确） |
| **D. root 共享文件** | 模块 App 写 `/data/local/tmp/hg_cfg.json`，目标进程直接读 | 简单可靠、无进程依赖 | 你已明确排除作为最终方案；且依赖 root | 低（仅过渡） |

### 建议

1. **短期（Phase 2B 收尾）**：上 **A（重试）**，并在模块 UI 明示"改完配置请强制停止红果重开"；
2. **中期**：若重试仍不够，再评估 **B**（可选开关：允许常驻通知）；
3. **长期**：**C** 作为最终架构（需你单独批准一次迁移工程）。

**本报告不含任何代码改动。**

---

## 五、交付物

### 5.1 原始日志（/sdcard/Download/）

```
st_S1.log  1,2xx,xxx B  正常运行
st_S2.log  ...          UI 退出（进程在）
st_S3.log  ...          后台 150 秒
st_S4.log  ...          am kill 后
st_S5.log  ...          force-stop 后
acc_T3b.log / acc_T6b.log  三进程补测
hg_cfg_final.json       当前配置（master=true,vip=true,tab=true）
```

### 5.2 版本与 Git

```
APK:      v2.8c  versionCode 20
sha256:   47461f840a45f8de3ab83ccf06c05612a910a01001e29e11947251dfb501c051
证书:     ed1ad4d41890996b142bc0d8dcc2a49ff1b1dd1cf98ba18a0ab5c2ae462f4c03
Git:      phase2a-config-fix @ 0969326（本报告单独 commit）
工作区:   本阶段开始时 clean
```

### 5.3 当前设备状态

- 配置：`master=true, vip=true, tab=true`（已恢复，你可正常使用）
- 红果：三个（含 minigame）进程按各自读取结果决定是否安装 Hook → **本阶段结束时存在不一致风险，属已知缺陷**

---

## 六、待你决定

1. 是否批准 **A（读取重试）** 作为下一步最小修复；
2. 是否要我先出**方案 C（libxposed 迁移）的工程量评估**（不改代码，只评估）；
3. T1/T7/T8 的阻塞是否由你安排（重装/重启/提供非白名单调用方）；
4. IPC 测试模块的关闭仍需你手动操作一次。
