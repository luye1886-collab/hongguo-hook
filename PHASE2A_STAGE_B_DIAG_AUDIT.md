# v2.8c 诊断版 · 静态审计报告

- 分支：`phase2a-config-fix`
- 提交：`487f1da`
- 产物：`hongguo-hook-v2.8c-phaseBdiag.apk`（versionCode **20** / versionName **2.8c**）
- 范围：**只加诊断日志 + 超时清理**；未改任何 Hook、未改会员逻辑、未改超时值
- 状态：代码 + 静态审计完成；**未安装、未重启设备**

---

## 一、修改文件清单（3 个，与授权范围一致）

| 文件 | 变更 |
|---|---|
| `Cfg.java` | 结果码分类 + 统一 CONFIG 诊断行（`Log.w`）+ 耗时/进程/detail 记录 + 超时后 `cancel(true)` |
| `ConfigProvider.java` | PROVIDER_CALL / AUTH_OK / AUTH_DENY / FILE / PARSE / CURSOR 诊断（`android.util.Log`），校验逻辑**未放宽** |
| `MainHook.java` | 增加 `MAINHOOK` 诊断行（`Log.w`），失败仍 fail-closed 不装 Hook；`Cfg.load(ctx, proc)` 传进程名 |

```
git diff --stat HEAD~1 -- hongguo-hook/app
 Cfg.java            | 215 ++++++++++++++-------
 ConfigProvider.java |  93 +++++----
 MainHook.java       |  12 +-
 3 files changed, 219 insertions(+), 101 deletions(-)
```

**禁止修改的文件全部 0 diff（已用 `git diff` 核对）**：
`VipHooks / AdHooks / AdLabelHooks / AdSdkHooks / TabHooks / PageProbe / LynxHooks`

---

## 二、诊断结果码（Cfg）

| 结果码 | 触发条件 | source 取值 |
|---|---|---|
| `PROVIDER_SUCCESS` | Provider 返回非空 JSON 且解析成功 | `provider` |
| `PROVIDER_TIMEOUT` | `Future.get(800ms)` 超时 | `timeout` |
| `PROVIDER_EMPTY` | Cursor 有行但内容为空 / 无行 | `provider` |
| `PROVIDER_REJECTED` | Cursor 为 null（未授权 / provider 不存在 / 查询返回 null）、或 context 为空 | `provider` / `unavailable` |
| `PROVIDER_EXCEPTION` | 查询抛异常（含 SecurityException、DeadObjectException 等） | `error` |
| `CONFIG_PARSE_ERROR` | JSON 解析抛异常 | `error` |

**关键点**：以上全部经 `Log.w` 输出 —— `Log.w` 在 `Log.java` 中不经过 `Cfg.log()` 判断，
**即使配置读取失败、log 开关取不到，诊断行也一定打印**（修复了 v2.8b "配置失败连日志都被门控"的问题）。

---

## 三、统一日志格式（三进程一致）

```
CONFIG: process=<进程名> source=<provider|timeout|unavailable|error> result=<结果码> elapsed=<N>ms hookAllowed=<true|false> [detail=...]
```

示例：

```
CONFIG: process=com.phoenix.read source=provider result=PROVIDER_SUCCESS elapsed=42ms hookAllowed=true
CONFIG_STATE: process=com.phoenix.read master=true tab=true vip=true
CONFIG: process=com.phoenix.read:push source=timeout result=PROVIDER_TIMEOUT elapsed=800ms hookAllowed=false detail=timeout=800ms
CONFIG: process=com.phoenix.read:downloader source=provider result=PROVIDER_REJECTED elapsed=3ms hookAllowed=false detail=cursor=null
```

- **不打印配置内容**（只打印 `len=N` 与 `master/tab/vip` 三个布尔位）
- `MAINHOOK: process=... result=... elapsed=...ms hookAllowed=... detail=...` 作为二次确认行

---

## 四、Provider 诊断字段

| 日志 | 内容 |
|---|---|
| `PROVIDER_CREATE` | authority（确认 Provider 被系统创建） |
| `PROVIDER_CALL` | `callerUid` + `pkgs`（getPackagesForUid 返回值，null 时明确标注） |
| `PROVIDER_AUTH_OK` / `PROVIDER_AUTH_DENY` | 身份校验结果（含 UID + 包名列表） |
| `PROVIDER_FILE` | JSON 文件 `exists` / `length` |
| `PROVIDER_PARSE` | JSON 可解析：`ok length=N`；不可解析：`FAIL <异常类名>` |
| `PROVIDER_CURSOR` | `OK length=N` / `EMPTY(reason=no_file)` / `EXCEPTION <类名>` |

**未放宽任何校验**（逐行核对）：

```java
if (callerUid == Process.myUid()) return false;
if (pkgList == null || "null".equals(pkgList)) return false;
for (String p : pkgList.split(",")) if ("com.phoenix.read".equals(p)) return true;
return false;
```
`insert/update/delete` 仍抛 `UnsupportedOperationException("read-only provider")`。
非授权仍返回 `null`。

---

## 五、超时与线程分析（未修改超时）

### 5.1 调用线程

```
Application#attach 回调（主线程）
   └── Cfg.load(ctx, proc)
         └── Future.get(800ms)   ← 主线程最多阻塞 800ms
```

- `Application#attach` 由系统在主线程调用，因此 `Cfg.load()` **是在主线程等待的**；
- 800ms 内正常返回 → 无问题；
- 若 Provider 冷启动超过 800ms → 主线程阻塞 800ms 后 fail-closed 返回（不会 ANR，但会有可感知卡顿）。

### 5.2 迟到回调风险

- v2.8c 在超时分支执行 `f.cancel(true)`，**取消未完成的查询任务**；
- 安装 Hook 只发生在 `Cfg.load()` 同步返回 true 之后；超时路径直接 `return false`，**不存在"迟到回调再装 Hook"的路径**；
- 结论：**无迟到安装风险**；被取消的线程最多完成当前 IO，不再影响后续逻辑。

### 5.3 是否需要测试 1500ms

**建议单独批准，本轮未改。** 依据：
- 若诊断结果显示 `PROVIDER_TIMEOUT` 且 `elapsed≈800ms`，说明就是冷启动超时，延长到 1500ms 有价值；
- 代价：主线程阻塞上限从 800ms 提升到 1500ms，弱机上有卡顿风险；
- 更优方案（属后续设计）：把首次读取改为"先 fail-closed 不装 + 异步读成功后提示用户重启红果"，避免主线程等待。

**本轮保持 800ms，符合你的要求。**

---

## 六、构建结果

```
versionCode = 20
versionName = 2.8c
证书 SHA-256 = ed1ad4d41890996b142bc0d8dcc2a49ff1b1dd1cf98ba18a0ab5c2ae462f4c03   ✅ 与基线一致
dex sha256   = 38cbcad20bb919c49ab10f6d4829bd1fa0f6cede1aa5fc3c78247e0e0cd39f17
apk sha256   = 47461f840a45f8de3ab83ccf06c05612a910a01001e29e11947251dfb501c051
```

产物：

| 路径 | 说明 |
|---|---|
| `build/out/hongguo-hook.apk` | 构建输出 |
| `artifacts/hongguo-hook-v2.8c-phaseBdiag.apk` | 归档 |
| `/sdcard/Download/hongguo-hook-v2.8c-phaseBdiag.apk` | 设备侧（**未安装**） |

历史产物全部保留：

```
9faa1edc… v2.5（及工程根归档 / 设备已装 v16 副本）
6af2eb74… v2.6
c7e1d57b… v2.7a（设备当前安装版本）
73b91492… v2.8b
47461f84… v2.8c（本次）
```

---

## 七、静态审计结果

| # | 检查 | 结果 |
|---|---|---|
| D1 | 仅 3 个授权文件被改 | ✅ git diff 核对 |
| D2 | 禁止修改的 7 个 Hook 文件 0 diff | ✅ |
| D3 | dex 含 6 个结果码 | ✅ 各 1 次 |
| D4 | dex 含统一 CONFIG 行与 MAINHOOK 行 | ✅ |
| D5 | dex 含 Provider 诊断串（CALL/AUTH/FILE/PARSE/CURSOR） | ✅ |
| D6 | 诊断走 `Log.w`（不受 log 开关控制） | ✅ 源码核对（`Log.w` 直接 `XposedBridge.log`） |
| D7 | Provider 运行在模块 App 进程 → 用 `android.util.Log` 避免 XposedBridge 缺失 | ✅ |
| D8 | UID/包名校验未放宽 | ✅ 逐行比对 v2.8b |
| D9 | 超时仍 800ms | ✅ `TIMEOUT_MS = 800` |
| D10 | 失败路径不安装 Hook（fail-closed） | ✅ `if (!ok) return;` 位于 installGroups 之前 |
| D11 | 签名与基线一致 / 版本 20 | ✅ |
| D12 | 历史产物未覆盖 | ✅ 哈希比对 |

---

## 八、设备验收计划（诊断专用，待你批准后你手动安装）

| # | 操作 | 关注日志 | 判定 |
|---|---|---|---|
| C1 | 安装 v2.8c → 打开模块 App（生成/确认 JSON） | — | 文件存在 |
| C2 | 强停红果 → 启动 | `CONFIG: process=com.phoenix.read ...` | 记录 result/elapsed |
| C3 | 触发 `:push`（打开红果停留一会） | 同上 | 三进程各一条 |
| C4 | 若 result=SUCCESS 且 master=false | `总开关关闭（master=false）` | 说明配置链路已通，只是默认关 |
| C5 | 若 result=REJECTED | Provider 侧 `PROVIDER_AUTH_DENY` 或 `PROVIDER_CALL pkgs=null` | 定位为身份/可见性问题 |
| C6 | 若 result=TIMEOUT | `elapsed≈800ms` + Provider 侧是否出现 `PROVIDER_CALL` | 判定为冷启动超时 |
| C7 | 若 result=EMPTY | Provider 侧 `PROVIDER_FILE exists=false` | JSON 未生成 |
| C8 | 若 result=EXCEPTION | detail 中的异常类名 | 定位 SecurityException 等 |

**安装方式**：由你手动点装（我不自动安装）；**不重启设备**。

---

## 九、边界声明

- 未安装 APK、未重启设备、未改动任何会员权益相关逻辑；
- 未修改超时值（仍 800ms），1500ms 仅作为后续建议待你批准；
- 所有结论区分"静态检查"与"设备实测"，本报告全部为静态与构建层。
