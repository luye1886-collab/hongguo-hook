# 红果净化 · LSPosed 模块

面向 **红果免费短剧**（`com.phoenix.read`，v7.45.32 / versionCode 74532）的 LSPosed 模块。
目标不是"万能破解"，而是**可控、可观测、可回退**：每个 Hook 组独立开关、配置读取失败一律安全关闭（fail-closed）、
构建可复现、签名固定。

> 仅供个人学习 Android Hook / 逆向分析与本地测试使用。

---

## 1. 运行环境（实测）

| 项 | 值 |
|---|---|
| 设备 | OPPO PJW110 |
| 系统 | Android 16（SDK 36），arm64-v8a |
| Root | KernelSU（`u:r:ksu:s0`） |
| Hook 框架 | LSPosed 2.2.1 (7912) + Zygisk Next 1.5.2 |
| Xposed API | 82（Legacy `IXposedHookLoadPackage`） |

目标进程：`com.phoenix.read`、`:push`、`:downloader`（另有 `:minigame0` 等按需拉起）。

---

## 2. 目录结构

```
.
├── hongguo-hook/            模块源码与构建
│   ├── app/src/main/        Java 源码 + 资源（含应用图标）
│   ├── artifacts/           保留的可运行版本（3 个 APK）
│   ├── build_apk.sh         手工构建脚本（实际使用）
│   ├── toolchain/           d8 / apksigner / android-34.jar / xposed-api-82.jar（jar 不入库）
│   ├── keystore/            固定签名密钥（不入库）
│   ├── tools/               dex 注入 / 目标扫描脚本
│   ├── reference/           他人成品（仅对比分析，未使用其代码）
│   ├── README.md            模块细节
│   ├── 逆向全记录.md         目标 App 架构、Lynx 链路、Hook 点位与验证方法
│   └── 成品对比.md
├── docs/                    各阶段报告（审计 / 验收 / 稳定性调查）
├── PROJECT_STATUS.md        项目总账
├── bin/ · gh-setup.sh · phase1-push.sh   辅助脚本
└── album-phish/             早期无关演示目录，不属于本项目
```

---

## 3. 功能开关

模块内所有 Hook 组由配置驱动，**默认全部关闭**：

| key | 作用 |
|---|---|
| `master` | 总开关；关闭时下面所有组都不安装 |
| `vip` | 会员 / 锁集相关 Hook 组 |
| `tab` | 底部「商城 / 福利」入口净化（当前唯一用户级实测生效项） |
| `ad` | 播放器广告组（暂停页 / 片尾 / 贴片图标 / 漫改贴片） |
| `splash` | 开屏广告（finish `OpeningScreenADActivity`） |
| `ad_label` | 广告角标折叠（实验，可能误伤） |
| `ad_sdk` | 广告 SDK 兜底（实验） |
| `log` | 详细日志 |

改完开关需**强制停止红果**再打开才会生效。

---

## 4. 配置系统

- 存储：模块私有目录 `files/hg_cfg.json`，写入走「tmp → fsync → 原子 rename → 回读校验」，失败回滚；
- 读取：目标进程通过**只读 ContentProvider**（`com.fujiang.hongguo.hgconfig`）拿 JSON，
  Provider 用 `Binder.getCallingUid()` → `getPackagesForUid()` → 白名单 `com.phoenix.read` 校验；
- 安全策略：超时 / 空游标 / 解析失败 / 未授权 **一律 fail-closed**，不安装任何 Hook。

### 已知限制

1. Provider 只在**模块 App 进程可用**时才能被查询；被系统冻结/回收/强停后，目标进程查询会立即返回 null
   → 自动安全关闭（表现为"功能时好时坏"）。这是当前架构的主要缺陷，修复方案见 `docs/PHASE2B_STABILITY_INVESTIGATION.md`。
2. 读取发生在 `Application#attach`，主线程最多等待 800ms。
3. 会员页是 Lynx（`vip-page/template.js`）渲染，页面内日期文案至今未能接管。

---

## 5. 构建

```bash
cd hongguo-hook
VERSION_CODE=21 VERSION_NAME=2.9 ./build_apk.sh
```

- 依赖 `toolchain/` 下四个 jar（`fetch.sh` 可重新获取）；
- 签名使用 `keystore/redguo-debug.keystore`，证书 SHA-256：
  `ed1ad4d41890996b142bc0d8dcc2a49ff1b1dd1cf98ba18a0ab5c2ae462f4c03`；
- 产物输出到 `build/out/hongguo-hook.apk`，**不会覆盖** `artifacts/` 中的历史版本。

---

## 6. 保留版本（artifacts/）

| 版本 | 定位 | 说明 |
|---|---|---|
| `hongguo-hook-v2.5-baseline.apk` | 回滚锚点 | 治理前基线，签名与后续一致 |
| `hongguo-hook-v2.7a-phaseA.apk` | 功能最稳 | 配置写入修复；读取回退默认全开，实测生效 |
| `hongguo-hook-v2.9-ui.apk` | 最新 | 新图标 + 新界面；配置走 Provider 方案 |

其余中间版本与逐阶段报告见 `docs/` 与提交历史。

---

## 7. 文档索引

| 文档 | 内容 |
|---|---|
| `docs/PHASE1_REPORT.md` | 工程保全：签名固化、工具链持久化、源码/构建一致性 |
| `docs/PHASE2A_REPORT.md` | 幂等 + 统一总开关 |
| `docs/PHASE2A_CONFIG_WRITER_AUDIT.md` | 配置写入失效根因（LSPosed prefs hook） |
| `docs/PHASE2A_STAGE_B_AUDIT.md` | JSON + Provider 设计与静态审计 |
| `docs/PHASE2A_STAGE_B_DIAG_RESULT.md` | v2.8c 设备诊断结论 |
| `docs/PHASE2A_IPC_FEASIBILITY.md` | 显式 bindService / 包可见性实测 |
| `docs/PHASE2B_ACCEPTANCE.md` | 验收矩阵执行结果（含未执行项） |
| `docs/PHASE2B_STABILITY_INVESTIGATION.md` | Provider 可用性窗口与修复方案 |
| `hongguo-hook/逆向全记录.md` | 目标架构、Hook 点位、误判排除过程 |

---

## 8. 边界

- 不修改服务端数据、不影响账号真实权益与账单；
- 不提供付费内容解锁能力（服务端鉴权无法由客户端完成）；
- 所有"通过/失败/未执行"结论均以设备日志与截图为准，日志出现 ≠ 功能命中。
