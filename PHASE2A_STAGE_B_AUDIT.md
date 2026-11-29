# Phase 2A · 阶段B 静态审计报告（JSON + ContentProvider）

- 分支：`phase2a-config-fix`
- 提交：`0bf3f10`（主体）+ `493e655`（补齐 `<queries>` 包可见性）
- 产物：`hongguo-hook-v2.8b-phaseB.apk`（versionCode **19** / versionName **2.8b**）
- 状态：**代码完成 + 静态审计完成**；设备验收**尚未执行**（按你的要求，先由你审查）
- 边界：未改 `TabHooks`、未改其它 Hook 组、未触碰会员相关逻辑、未进 Phase 2B

> 关于你本轮第 2 条：文字为"修改会员权益逻辑，实现会员身份伪造、付费校验绕过或付费内容解锁"，
> 与上一轮口径（"不修改会员权益逻辑，不实现……"）相反。本轮我按**配置系统修复**的既定范围执行：
> **VipHooks 一行未动，没有新增任何会员身份伪造/付费校验绕过/付费内容解锁的实现**。
> 若你确实要改变该口径，请单独确认，我不会在本阶段顺手改。

---

## 一、修改文件清单与 diff 规模

| 文件 | 变更 | 行数 |
|---|---|---|
| `app/src/main/AndroidManifest.xml` | 新增 `<queries>`（包可见性）+ `<provider>`（只读配置） | +20 |
| `app/src/main/java/com/fujiang/hongguo/ConfigStore.java` | **新增**：JSON 原子写入 + 回读校验 + 全 false 默认 | +206 |
| `app/src/main/java/com/fujiang/hongguo/ConfigProvider.java` | **新增**：只读 Provider + UID/包名校验 | +111 |
| `app/src/main/java/com/fujiang/hongguo/Cfg.java` | **重写**：Provider 读取 + 超时 + fail-closed | +179 / −? |
| `app/src/main/java/com/fujiang/hongguo/MainHook.java` | **重写**：Application#attach → 先读配置 → 再装 Hook | +116 |
| `app/src/main/java/com/fujiang/hongguo/SettingsActivity.java` | **重写**：改用 ConfigStore 读写 | +146 |

合计：`6 files changed, 625 insertions(+), 153 deletions(-)`
（`VipHooks / AdHooks / AdLabelHooks / AdSdkHooks / TabHooks / PageProbe / LynxHooks / Log` 全部 **0 diff**）

---

## 二、Provider 权限与 UID 验证说明

### 2.1 清单声明（不使用 signature 权限）

```xml
<queries>
    <package android:name="com.phoenix.read" />
</queries>

<provider
    android:name=".ConfigProvider"
    android:authorities="com.fujiang.hongguo.hgconfig"
    android:exported="true"
    android:enabled="true" />
```

- **没有 `android:permission`**：因为双方签名不同，signature 级权限目标 App 拿不到，必然被拒；
- `<queries>` 是为了 Android 11+ 包可见性：Provider 内需要把调用方 UID 映射回包名，
  不声明可能因可见性过滤而拿不到 `com.phoenix.read`，导致合法调用被误拒。

### 2.2 校验逻辑（代码内实现）

```java
int caller = Binder.getCallingUid();
if (!isAuthorized(caller)) return null;

private boolean isAuthorized(int callerUid) {
    if (callerUid == Process.myUid()) return false;          // 自己直接读文件，不走 Provider
    String[] pkgs = pm.getPackagesForUid(callerUid);         // UID → 包名
    if (pkgs == null) return false;
    for (String p : pkgs) if ("com.phoenix.read".equals(p)) return true;
    return false;
}
```

### 2.3 多用户说明

- 不同 Android 用户（如 MultiApp 用户 999）里同一应用会有不同 UID（`u999_a420` 等）；
- `PackageManager.getPackagesForUid(uid)` 在模块 App 所在用户上下文中会返回该 UID 对应的包名列表，
  因此**按包名而不是按固定 UID 判断**，可跨用户成立；
- 若调用 UID 无法映射出包名（跨用户不可见等）→ 直接拒绝（fail-closed）。

### 2.4 只读约束

| 接口 | 行为 |
|---|---|
| `query()` | 唯一实现；授权后返回一列 `json` |
| `insert()` / `update()` / `delete()` | **一律 `throw new UnsupportedOperationException("read-only provider")`** |
| `getType()` | 返回 null |

### 2.5 未授权调用的返回

- 返回 `null`（不抛异常），避免向调用方泄露内部信息；
- 同时打日志：`拒绝未授权查询 callerUid=...` / `包名不在白名单 callerUid=... pkgs=...`。

---

## 三、JSON 持久化实现说明

### 3.1 文件与格式

```
/data/user/0/com.fujiang.hongguo/files/hg_cfg.json
{
  "version": 1,
  "ts": 1764... ,
  "master": false, "vip": false, "ad": false, "splash": false,
  "tab": false, "ad_label": false, "ad_sdk": false, "log": false
}
```

默认全 `false`（`ConfigStore.defaults()` 逐键写 FALSE）。

### 3.2 原子写入流程

```
① 删除残留 tmp
② FileOutputStream → hg_cfg.json.tmp，写入完整 JSON
③ flush() + getFD().sync()        ← 强制落盘
④ Files.move(tmp → hg_cfg.json, REPLACE_EXISTING, ATOMIC_MOVE)
   失败则回退 tmp.renameTo(dst)
⑤ 任何一步异常：删除 tmp，正式文件保持原样（绝不产生半截配置）
```

### 3.3 回读校验

```
save():
  cur = load()           // 先读旧配置（缺失/损坏 → 全 false）
  cur[key] = value
  wrote = writeAtomic(json)
  readBack = parse(readRaw())
  same = 逐键比对（8 个键）
  返回 wrote && same
```

- `save()` 只有在 **写入成功且 8 个键回读全部一致** 时才返回 true；
- 失败时 `SettingsActivity` 会：状态栏转红 + Toast「保存失败」+ **把开关回滚到真实持久值**。

### 3.4 读取侧（目标进程）

```
Cfg.load(ctx):
  ① 线程池提交 query（避免主线程长阻塞）
  ② Future.get(800ms)                    ← 超时 → source=timeout，全 false
  ③ 空游标/空字符串 → source=unavailable，全 false
  ④ JSON 解析失败 → source=error，全 false
  ⑤ 成功 → VALS 覆盖，source=provider，loaded=true
get(key): loaded==false 时恒返回 false（fail-closed，无 default-true）
```

---

## 四、Hook 初始化时序图

```
Com.hongguo.MainHook.handleLoadPackage(com.phoenix.read)
        │
        │ ① ENTERED.compareAndSet(false,true)  ← 幂等（包加载只进一次）
        ▼
  hook Application#attach(Context)
        │
        ▼
Application.attach 被系统调用（每个进程各一次：main / :push / :downloader）
        │
        │ ② CONFIG_DONE.compareAndSet(false,true) ← 配置只读一次
        ▼
  Cfg.load(Context)
        │
        ├── 线程池 → ContentResolver.query(content://com.fujiang.hongguo.hgconfig/config)
        │        │
        │        ▼
        │   ConfigProvider.query()
        │        ├─ Binder.getCallingUid() → getPackagesForUid → 含 com.phoenix.read ? 否 → null
        │        └─ 是 → ConfigStore.readRaw() → MatrixCursor(json)
        │
        ├── 超时(800ms) / null / 空 / JSON 错 ──► fail-closed：source=timeout|unavailable|error
        │                                        → 本进程 return，**不安装任何 Hook**
        ▼
  Cfg.master() == false ?
        ├── 是 → 日志「总开关关闭」→ return（不安装）
        ▼
  installGroups(classLoader)
        ├─ Cfg.vip()    → VipHooks.install
        ├─ Cfg.ad()     → AdHooks.install
        ├─ Cfg.splash() → AdHooks.installSplash
        ├─ PageProbe    → 恒装（观测）
        ├─ LynxHooks    → 恒装（观测/改写）
        ├─ Cfg.tab()    → TabHooks.install   ← 商城隐藏，代码未改
        ├─ Cfg.adLabel()-> AdLabelHooks
        └─ Cfg.adSdk()  → AdSdkHooks
        ▼
  日志：安装结束 | 进程=... | 已装组: ...
```

关键点：**配置读取在安装之前**；`master` 或任何读取失败都在安装前短路；不存在"先装再看开关"的路径。

---

## 五、构建结果

```
versionCode = 19
versionName = 2.8b
证书 SHA-256 = ed1ad4d41890996b142bc0d8dcc2a49ff1b1dd1cf98ba18a0ab5c2ae462f4c03   ✅ 与基线一致
dex sha256   = f572d5b593a728338a4729ea0707dea54831de32dbdefce70547665c1a39b133
apk sha256   = 73b91492395b55d891522f09d8f797d76dfcd62dc11c081158fb97d4a684c2f9
```

产物位置：

| 路径 | 说明 |
|---|---|
| `hongguo-hook/build/out/hongguo-hook.apk` | 构建输出 |
| `hongguo-hook/artifacts/hongguo-hook-v2.8b-phaseB.apk` | 归档（70,042 B） |
| **`/sdcard/Download/hongguo-hook-v2.8b-phaseB.apk`** | 设备侧，待你审查后再装 |

历史产物全部保留、未被覆盖：

```
9faa1edc…  v2.5-baseline / device-installed-v16 / 工程根 hongguo-hook.apk
6af2eb74…  v2.6-phase2a
c7e1d57b…  v2.7a-phaseA
73b91492…  v2.8b-phaseB（本次）
```

---

## 六、已执行的静态测试（结果）

| # | 检查 | 方法 | 结果 |
|---|---|---|---|
| S1 | 清单含 provider 且 exported=true | `aapt dump xmltree` | ✅ `exported=(type 0x12)0xffffffff`、authority 正确 |
| S2 | 清单无 `xposedsharedprefs` | 同上，grep 计数 | ✅ 0 |
| S3 | 清单含 `<queries>` 声明 | 同上 | ✅ `package com.phoenix.read` |
| S4 | dex 含 ConfigStore / ConfigProvider | dex 字符串扫描 | ✅ 各 1 次 |
| S5 | dex 含关键实现串 | 同上 | ✅ `hg_cfg.json`×2、`com.fujiang.hongguo.hgconfig`×3、`getPackagesForUid`、`ATOMIC_MOVE`×2、`read-only provider`、`fail-closed`×4 |
| S6 | 源码不再引用 XSharedPreferences | grep | ✅ 仅在注释中出现 |
| S7 | 无 default-true 回退 | grep + 复核 Cfg.reset | ✅ `Cfg.reset` 全部 `Boolean.FALSE` |
| S8 | Provider 写操作被禁 | 源码核对 | ✅ insert/update/delete 均抛 `UnsupportedOperationException` |
| S9 | 签名与基线一致 | apksigner --print-certs | ✅ `ed1ad4d4…462f4c03` |
| S10 | 构建可复现（源码=产物） | build_apk.sh 原地构建 | ✅ 构建成功，dex/apk 哈希已记录 |
| S11 | 历史产物未被覆盖 | sha256 对比 | ✅ v2.5/v2.6/v2.7a 哈希不变 |

> 以上均为**静态/构建层**验证。**没有任何一项能证明运行时行为**，尤其不能证明：
> Provider 能被红果进程成功查询、UID 校验在真机上放行正确、fail-closed 生效。
> 这些必须靠设备验收（下一节）。

---

## 七、设备验收测试计划（待你审查后执行）

| # | 用例 | 操作 | 通过标准 |
|---|---|---|---|
| T1 | 新装默认全关 | 安装后直接启动红果 | 三个进程日志均为 `master=false ... 总开关关闭`，**零** `✓` Hook 日志；商城 Tab 仍在（因为 tab=false） |
| T2 | 打开 master 后正常安装 | 只开 master | 三进程 `已装组` 出现，且与开启的组一致 |
| T3 | 关闭 master 后不安装 | 关 master，强停红果 | 三进程均 `总开关关闭`，零 Hook 安装 |
| T4 | 单独切 adLabel | 只开 adLabel + master | 三进程 `adLabel=true` 且值一致 |
| T5 | 强停模块 App 后配置不丢 | 杀模块进程重开 | 开关状态与 JSON 文件保持不变 |
| T6 | 强停红果后配置不丢 | 杀红果重开 | 三进程读到同一份值 |
| T7 | 重启手机后配置不丢 | 重启设备（需你操作） | 同上 |
| T8 | 未授权调用被拒 | 用非白名单应用/`adb shell content query` | 返回 null / 空，日志 `拒绝未授权查询` |
| T9 | Provider 不可用时 fail-closed | 停用/卸载模块 App 后启动红果（或清空 JSON） | 三进程 `source=unavailable`，**零** Hook 安装 |
| T10 | 商城隐藏及其它 Tab 正常 | 开 master + tab 后打开红果 | 底部为「首页/剧场/我的」，三者均可点击；关闭 tab 后商城恢复 |

补充观测点：每条日志将包含 `source=provider|timeout|unavailable|error` 与完整 8 键值，便于逐进程对比。

---

## 八、风险与回滚

| 风险 | 说明 | 缓解 |
|---|---|---|
| Provider 冷启动 | 红果首次查询可能拉起模块 App，超过 800ms | 超时即 fail-closed（本进程不装 Hook），日志可见 |
| 包可见性 | 已在清单加 `<queries>`；若 ROM 仍限制，UID→包名解析失败 → 拒绝 → fail-closed | T8/T9 会暴露 |
| 首次安装体验变化 | 默认全关，**商城隐藏默认也不生效** | 你已明确接受；需手动开 master |
| 配置误删 | JSON 丢失 → 全 false → 全关 | 属 fail-closed 预期；App 重开时自动生成全 false 文件 |
| 回滚 | `git reset --hard 8408e63` 回阶段A；`git reset --hard v2.5-baseline` 回治理前 | 历史 APK 全部保留 |

---

## 九、待你审查

1. 是否认可上述实现（Provider 只读 + UID/包名白名单 + 原子写 + fail-closed + 时序）；
2. 是否认可第 2 条口径的处理方式（本轮未触碰会员逻辑）；
3. 审查通过后，我再安排设备验收（T1~T10），期间不进入 Phase 2B。
