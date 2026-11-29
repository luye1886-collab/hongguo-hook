# Service + Messenger 平台可行性验证（只读论证 + 最小验证工程）

- 目的：确认「红果（未修改的第三方 App）」能否通过**显式 Component** 绑定模块 App 的 Service
- 环境：OPPO PJW110 / Android 16 (SDK 36) / KernelSU + Zygisk Next 1.5.2 + LSPosed 2.2.1
- 范围：**不修改正式工程**、不构建 v2.8d、不删除 Provider、不动任何 Hook
- 结论（文档级）：**不可行**（显式服务交互同样受包可见性限制）；设备实测待你装测试包后补全

---

## 一、官方文档核对（原文 + 链接）

### 1.1 显式服务交互是否受限 —— **受限**

> 「有限的可见性还会影响与其他应用的**显式交互**，例如**启动另一个应用的服务**。」
>
> —— [Android 上的软件包可见性过滤](https://developer.android.com/training/package-visibility?hl=zh-cn)

这句话直接否定了"显式 Intent 可以绕过包可见性"的假设。

### 1.2 哪些交互**不受**限制 —— 只有 activity

> 「您可以使用**隐式或显式 intent 来启动另一应用的 activity**，无论该应用是否对您的应用可见。」
>
> —— [了解自动可见的软件包](https://developer.android.com/training/package-visibility/automatic?hl=zh-cn)

即：**Activity 启动豁免；Service 不豁免。**

### 1.3 自动可见的例外（反向，不适用本场景）

> 「以下类型的应用也始终对您的应用可见：您自己的应用……**启动或绑定到您应用中的某项服务的任何应用**；**访问您应用中 content provider 的任何应用**……」
>
> —— 同上

注意方向：这是"**别人来找我** → 别人对我可见"，
**不是**"我去找别人 → 别人对我可见"。红果是"去找别人"的一方，不适用。

### 1.4 ContentProvider 的 `<queries>` 规则（解释 v2.8c 实测）

> 「……请在您应用的清单文件中添加 `<queries>` 元素。在 `<queries>` 元素中，**按软件包名称**、按 intent 签名或**按提供程序授权**指定其他应用……」
>
> 「`<provider>`：指定一项或多项**内容提供程序授权**。您的应用可以发现内容提供程序使用指定授权的其他应用。」
>
> —— [声明软件包可见性需求](https://developer.android.com/training/package-visibility/declaring?hl=zh-cn)、[`<queries>` 元素](https://developer.android.com/guide/topics/manifest/queries-element?hl=zh-cn)

红果清单中既没有 `<queries><package com.fujiang.hongguo/>`，也没有 `<queries><provider android:authorities="com.fujiang.hongguo.hgconfig"/>`，
→ 这正是 v2.8c 实测 `PROVIDER_REJECTED / cursor=null` 且 Provider 侧 0 条日志的原因。

### 1.5 是否存在适用于当前场景的官方例外

| 例外类型 | 是否适用 |
|---|---|
| 自己的应用 | ❌ 模块 App 与红果不同包 |
| 某些系统包 | ❌ |
| 安装了你的应用（installer 关系） | ❌ 红果不是模块的安装器 |
| 使用 startActivityForResult 启动你 activity 的应用 | ❌ 方向相反 |
| **启动/绑定到你服务的应用** | ⚠️ 方向相反（是被调用方视角） |
| 访问你 content provider 的应用 | ⚠️ 同上 |
| Activity 显式/隐式启动 | ✅ 但只限 Activity，Service 不适用 |

**结论：官方文档不存在让"红果（无 queries）绑定外部 Service"成立的例外。**

---

## 二、最小验证工程（独立于正式工程）

目录：`/root/破甲版/ipc-test/`（全新包 `com.fujiang.ipctest`，与正式模块无关）

```
ipc-test/
├── AndroidManifest.xml          声明 xposedmodule + exported Service（无 queries）
├── assets/xposed_init           com.fujiang.ipctest.MainHook
├── src/com/fujiang/ipctest/PingService.java   收到 PING 回固定字符串
├── src/com/fujiang/ipctest/MainHook.java      注入红果进程执行绑定测试
└── build.sh                     复用正式工程 toolchain 与 keystore
```

### 2.1 测试代码做了什么（只有三件事）

```java
// 1) 可见性直查
pm.getPackageInfo("com.fujiang.ipctest", 0)   // 期望抛 NameNotFoundException（不可见）

// 2) 显式 Component 绑定
Intent i = new Intent();
i.setComponent(new ComponentName("com.fujiang.ipctest", "com.fujiang.ipctest.PingService"));
ctx.bindService(i, conn, BIND_AUTO_CREATE);   // 记录返回值/异常/耗时

// 3) 若连上，发 MSG_PING 收固定字符串
messenger.send(Message.obtain(null, MSG_PING));
```

- 不读取会员状态、不修改红果数据、不涉及任何权益逻辑
- 调用方身份 = **红果进程真实 UID/包名**（代码以 LSPosed 模块形式注入红果进程，这是在不修改红果的前提下唯一能获得真实调用方身份的方法；本报告会明确标注这一点）

### 2.2 构建结果

```
包名: com.fujiang.ipctest
版本: versionCode 1 / versionName 1.0
大小: 16,797 B
sha256: 77cb0ab7bb2adf2a4063a1a2c8eed407565d717778f4c2ba0b5571dfd37ce0ee
位置: /sdcard/Download/ipc-test.apk
签名: 与正式模块同一把 keystore（仅测试用）
```

---

## 三、测试步骤

1. 安装 `/sdcard/Download/ipc-test.apk`
2. LSPosed 管理器 → 模块 → 启用「IPC 验证」→ 作用域勾选 **com.phoenix.read**
3. 强停红果 → 重新打开
4. 取 `verbose_*.log`，过滤 `IPCTEST`

## 四、预期结果（基于官方文档）

| 检查 | 预期 |
|---|---|
| `VISIBILITY` | `NOT_VISIBLE_OR_ERROR NameNotFoundException` |
| `BIND_RESULT` | `returned=false`，或抛 `SecurityException`（以实测为准） |
| `BIND_CALLBACK` | **不会出现** `onServiceConnected` |
| Service 侧 | 无 `SERVICE_ON_BIND` 日志（进程根本不会被拉起） |

## 五、实际结果

| 状态 | 说明 |
|---|---|
| **待执行** | 需要用户安装测试 APK 并在 LSPosed 中启用（安装被设备策略禁止，我无法代装） |

> 拿到日志后本表会补上实测值，并给出最终结论（可行 / 不可行 / 证据不足）。

---

## 六、当前结论

**文档级：不可行。**
官方明确写了显式服务交互受包可见性限制，且不存在适用于"第三方 App 反向绑定外部 Service"的例外；
红果无法添加 `<queries>`，因此 Service 方案与 Provider 方案遇到的是**同一个平台级限制**。

设备实测用于确认"失败形态"（返回 false 还是抛异常），不改变可行性结论。
