# v2.8c 诊断结果报告（设备实测）

- 被测：`hongguo-hook-v2.8c-phaseBdiag.apk`（versionCode **20**，设备已确认安装）
- 时间：2026-11-30 02:2x（设备本地 CST）
- 结论：**Provider 根本没有被调用**；根因是 **Android 11+ 包可见性（package visibility）**，
  与 JSON、UID 校验、超时都无关。

---

## 一、实测日志（三进程）

```
CONFIG: process=com.phoenix.read            source=provider result=PROVIDER_REJECTED elapsed=2ms  hookAllowed=false detail=cursor=null
CONFIG: process=com.phoenix.read:push       source=provider result=PROVIDER_REJECTED elapsed=89ms hookAllowed=false detail=cursor=null
CONFIG: process=com.phoenix.read            source=provider result=PROVIDER_REJECTED elapsed=3ms  hookAllowed=false detail=cursor=null

MAINHOOK: ... 同上（二次确认行）
```

## 二、逐项排除

| 假设 | 证据 | 结论 |
|---|---|---|
| 超时（冷启动慢） | elapsed 只有 **2ms / 89ms / 3ms**，远小于 800ms | ❌ 排除 |
| JSON 未生成 | 不是 `PROVIDER_EMPTY`，且未走到文件读取 | ❌ 排除 |
| JSON 解析失败 | 不是 `CONFIG_PARSE_ERROR` | ❌ 排除 |
| 查询抛异常 | 不是 `PROVIDER_EXCEPTION`，无异常类名 | ❌ 排除 |
| UID/包名校验拒绝 | **Provider 侧 0 条日志**（连 `PROVIDER_CALL` 都没有） | ❌ 排除（根本没进来） |
| Provider 未注册 | `dumpsys package` 显示已注册：`com.fujiang.hongguo/.ConfigProvider`、authority `[com.fujiang.hongguo.hgconfig]` | ❌ 排除 |

## 三、根因

**Provider 侧一条日志都没有**（`PROVIDER_CREATE/CALL/AUTH/FILE/PARSE/CURSOR` 全部 0 条），
说明 `ContentResolver.query()` 在系统层就返回了 `null`，**我们的代码从未被执行**。

这与 Android 11（API 30）引入的**包可见性**行为完全一致：

> 当调用方 App 对目标 App 不可见（没有 `<queries>` / `QUERY_ALL_PACKAGES`）时，
> 查询对方 ContentProvider 会直接返回 `null`，且不会触发 Provider 进程。

- 红果（`com.phoenix.read`）是**未修改的第三方 App**，它的清单里没有指向我们模块的 `<queries>`；
- 我们无法修改红果的清单；
- 之前我们给**模块**加的 `<queries><package com.phoenix.read/></queries>` 只解决"Provider 看调用方"，
  不解决"调用方看 Provider"。

因此：**Provider 方案在当前约束下不可达**（不是代码 bug，是平台限制）。

---

## 四、修复方向（待批准，未实施）

| 方案 | 是否受包可见性限制 | 说明 |
|---|---|---|
| **A. 显式组件绑定 Service（Messenger/AIDL）** | 否 | `bindService(Intent.setComponent("com.fujiang.hongguo/.ConfigService"))`；显式组件不经可见性过滤。模块 App 进程被拉起后通过 `Message.replyTo` 返回 JSON。**推荐** |
| B. 显式有序广播 + `ResultReceiver` | 否（显式组件） | 与 A 类似，但广播语义更松、时序难控，次选 |
| C. 保留 Provider，要求调用方可见 | 是 | 需改红果清单，不可行 |
| D. 走 libxposed Remote Preferences | 否 | 需把入口迁移到 `XposedModule`（大重构），与本阶段约束冲突 |
| E. 共享文件（/data/local/tmp 等） | 否 | 你已明确排除作为最终方案 |

**建议：v2.8d 改为"显式 bindService + Messenger"通道；Provider 保留为 adb/调试用途（不影响目标链路）。**

---

## 五、当前设备状态（重要）

- 模块 v2.8c 已安装且 **fail-closed 生效** → 红果三进程均不安装任何 Hook；
- 表现为：**VIP 标识消失、商城 Tab 回来**（与 v2.8b 时观察一致）；
- 若你现在想恢复使用：装回 **v2.7a**（`/sdcard/Download/hongguo-hook-v2.7a-phaseA.apk`）即可恢复旧行为
  （注意：v2.7a 的配置读取仍是坏的，会回退默认全开）。

---

## 六、下一步（等你批准）

1. 是否同意 **A 方案（显式 Service + Messenger）** 作为 v2.8d；
2. 是否保留 Provider（仅调试用，不参与目标链路）；
3. 是否需要我先补一份"显式组件不受可见性限制"的静态论证 + 最小验证代码（仍属诊断，不改 Hook）。
