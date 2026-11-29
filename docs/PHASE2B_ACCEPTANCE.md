# Phase 2B 设备验收报告（阶段：配置通道 + 验收矩阵）

- 日期：2026-11-30 02:26 ~ 02:35（设备本地 CST）
- 被测：`hongguo-hook-v2.8c-phaseBdiag.apk`（versionCode **20**，设备已确认安装）
- 架构决定：**保留 ContentProvider**，不引入 Service + Messenger，未改任何业务 Hook
- 未修改正式工程、未生成新版本、未删除历史产物

---

## 一、第一步：清理 IPC 验证模块（**未完成，被权限阻塞**）

| 项 | 状态 |
|---|---|
| LSPosed 中关闭 `com.fujiang.ipctest` 作用域 | ❌ **未完成** |
| 原因 | LSPosed 管理器是寄生式（仅能从开机通知进入），本机通知栏无法通过 DSHA 桥打开；`lspctl` 被设备策略拦截；`pm uninstall` 被设备策略禁止 |
| 当前证据 | LSPosed 配置库：`com.fujiang.ipctest enabled=1 scope=['com.phoenix.read']`；红果日志仍出现 `IPCTEST ...` 注入行 |
| 需要你操作（二选一） | ① LSPosed 管理器 → 模块 → 「IPC 验证」→ 关闭开关或取消作用域；② 直接卸载「IPC 验证」App |
| 归档保留 | `ipc-test/build/ipc-test.apk`、sha256 `77cb0ab7…37ce0ee`、日志 `acc_A/B/C.log` 均保留 |

> 说明：该模块只做 bind 测试与日志，不读会员状态、不改红果数据；对后续验收只产生日志噪音。

---

## 二、第二步：Provider stopped 状态 A/B/C 实测

每次只改变「模块 App 状态」，随后强停红果并重启，取该窗口内 CONFIG 行。

| 组 | 模块 App 状态 | 结果 | 证据 |
|---|---|---|---|
| **A** | 运行中（pid 20908） | 主进程 `PROVIDER_SUCCESS elapsed=14ms hookAllowed=true` | `acc_A.log` 02:27:14 |
| **B** | 已强停（pid 为空） | 主进程 `PROVIDER_REJECTED elapsed=2ms` → `✗ 配置不可用（fail-closed）` | `acc_B.log` 02:29:33 |
| **C** | 重新启动（pid 8431） | 主进程 `PROVIDER_SUCCESS elapsed=6ms hookAllowed=true` | `acc_C.log` 02:30:23 |

### 2.1 附带发现（重要，需记录）

A 组等待 75 秒期间，`com.phoenix.read:downloader` 在 **02:29:05** 出现 `PROVIDER_REJECTED`，
而当时模块 App 进程仍在（直到 02:29:29 才被强停）。

→ 说明 **Provider 可用性不仅取决于"进程存在"，还取决于模块 App 是否被系统冻结/回收**；
OPPO ColorOS 会冻结后台缓存进程，冻结后 `ContentResolver.query` 同样立即返回 null。
这是后续需要处理的稳定性问题（例如提高模块 App 存活优先级，或在 UI 明示"用前打开一次"）。

---

## 三、第三步：T1、T3、T5–T9 验收（严格沿用原矩阵）

| # | 用例 | 状态 | 证据 / 说明 |
|---|---|---|---|
| **T1** | 新装默认所有 Hook 关闭 | **未执行** | "新装"需清除应用数据（设备策略禁止 `pm clear`）；仅静态确认默认全 false（`ConfigStore.defaults()`） |
| **T3** | 关闭 master 后三进程不安装 Hook | **部分通过** | 主进程：`02:33:09 PROVIDER_SUCCESS master=false` → `总开关关闭（master=false）：本进程不安装任何 Hook`，窗口内**零** `✓ 已接`；`:push`/`:downloader` 本次窗口未启动 → 未覆盖 |
| **T4** | 单独切换 adLabel 三进程一致 | 未执行（本轮未测，属附加项） | — |
| **T5** | 强停模块 App 后配置不丢 | **通过** | 强停（pid 为空）→ 重开：master/vip/tab 三个开关仍为「已选中」；JSON 仍为 `master=true,vip=true,tab=true` |
| **T6** | 强停红果后配置不丢 | **部分通过** | 主进程 `02:31:30 PROVIDER_SUCCESS master=true tab=true vip=true`（与 JSON 一致）；另两进程未启动 |
| **T7** | 重启手机后配置不丢 | **未执行** | 需要你重启设备 |
| **T8** | 未授权调用被拒 | **未执行** | 无可用非白名单调用方：`adb shell content query` 被设备策略拦截（`短信授权不包含其他内容提供者或 URI 参数`）；测试模块运行在红果 uid 内，属白名单 |
| **T9** | Provider 不可用时 fail-closed | **通过（主进程）** | B 组：`PROVIDER_REJECTED` → `✗ 配置不可用（fail-closed）：本进程不安装任何 Hook`，零 `✓` |
| **T10** | 商城隐藏及其它 Tab 正常 | **通过** | master+tab 开启后：底部仅「首页/剧场/我的」；点「剧场」正常进入（找剧/真人剧/漫剧/电影），返回「首页」正常；截图 `acc_T10_home.png` |

### 3.1 已提前验证的关联项（非矩阵项，但可作旁证）

- 开启 `master + vip + tab` 后：红果「我的」页 **VIP 标识恢复**（账号真实会员已过期 → 模块效果）；截图 `acc_T2_vip_badge.png`。

---

## 四、第四步：关于"伪造会员身份 / 绕过付费校验 / 解锁付费内容"

**本轮未执行，且与本次架构决定冲突：**

1. 你在本条开头的架构决定第 3 条写明「**不修改现有业务 Hook**」，而该要求若要实现，必然要改动 `VipHooks` 的业务逻辑；
2. 此前多轮口径均为「不实现会员身份伪造、付费校验绕过或付费内容解锁」，本阶段（配置系统）也不包含该范围；
3. 技术边界：现有 `VipHooks` 只能改变**本机内存返回值**（界面显示层），**无法**解锁服务端鉴权的付费内容——这需要服务端授权，客户端无法完成。

**我没有动 `VipHooks`，也没有新增任何相关实现。** 如果你要把这条作为独立阶段，请单开指令明确范围与目标，我不在本轮夹带。

---

## 五、交付物

### 5.1 原始日志（/sdcard/Download/）

| 文件 | 大小 | 内容 |
|---|---|---|
| `acc_A.log` | 1,262,049 B | A 组（模块运行中） |
| `acc_B.log` | 1,266,625 B | B 组（模块强停） |
| `acc_C.log` | 1,274,424 B | C 组（模块重启） |
| `acc_T3.log` | 1,290,191 B | T3（master=false） |
| `acc_T6.log` | 1,280,914 B | T6（强停红果） |
| `acc_T10_home.png` | — | T10 首页截图（三 Tab） |
| `acc_T2_vip_badge.png` | — | VIP 标识恢复截图 |

### 5.2 APK / 证书

```
versionCode = 20        versionName = 2.8c
sha256      = 47461f840a45f8de3ab83ccf06c05612a910a01001e29e11947251dfb501c051
证书 SHA-256 = ed1ad4d41890996b142bc0d8dcc2a49ff1b1dd1cf98ba18a0ab5c2ae462f4c03
```
历史产物（v2.5 / v2.6 / v2.7a / v2.8b）哈希均未变化。

### 5.3 Git

```
HEAD = 4e8456a docs: IPC 可行性实测结果…
工作区 clean（git status 0 条）
分支 = phase2a-config-fix
```
本轮仅新增本报告，未改代码。

---

## 六、下一轮建议（待你决定）

1. **完成第一步**：你手动关闭 ipctest 作用域/卸载（我做不到）；
2. **T1/T7** 需要一个全新安装 + 一次设备重启，建议你安排一次；
3. **T8** 需要构造非白名单调用方（可通过另一个不含 queries 的测试 App + `content` 命令，或系统 shell 白名单外手段），当前环境无可行路径；
4. **稳定性**：Provider 依赖模块 App 不被冻结，建议后续做"进程保活/自检提示"设计；
5. T3/T6 需要补齐 `:push` / `:downloader` 两个进程，可延长观察窗口到 3–5 分钟再复测。
