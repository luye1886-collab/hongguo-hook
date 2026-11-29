# 第一阶段报告 · Git / 签名 / 构建环境保全

- 执行时间：2026-11-30
- 范围：仅 Git 基线、签名固化、工具链持久化、源码与构建同步检查
- 明确未做：未改任何 Hook 逻辑、未改功能开关、未动商城 Tab 隐藏、未新增功能、未安装/卸载任何设备侧应用
- 结果：**全部完成，构建可复现（重建产物与 v2.5 字节一致）**

---

## 一、执行结果速览

| 任务 | 状态 | 证据 |
|---|---|---|
| 保留 v2.5 原始 APK 与全部源码 | ✅ | 工程根 `hongguo-hook.apk` 哈希未变：`9faa1edc…3849378` |
| 建立 Git 并提交完整状态 | ✅ | 提交 `d017621`，标签 `v2.5-baseline`，入库 42 个文件 |
| 固化签名密钥（不生成新密钥） | ✅ | `keystore/redguo-debug.keystore` 指纹 = 设备已装 APK 指纹 `ed1ad4d4…462f4c03` |
| 工具链迁移到持久化目录 | ✅ | `toolchain/` 4 个 jar + 校验清单 + `fetch.sh`，另有设备侧备份 |
| 源码与构建目录同步检查 | ⚠️→✅ | 发现 1 处不同步（VipHooks 少 30 行），已补回并验证可复现 |
| 构建脚本改造 | ✅ | `build_apk.sh` v2：原地构建 / 密钥固定 / 双重校验 / 不覆盖归档 APK |
| 设备侧变更 | 无 | 模块仍为 versionCode 16，红果 74532，未安装任何新包 |

---

## 二、改动文件清单

### 2.1 新增（A）

| 文件 | 大小 | 作用 |
|---|---|---|
| `hongguo-hook/keystore/redguo-debug.keystore` | 2,666 B | **固化签名密钥**（与设备已装 v2.5 同证书） |
| `hongguo-hook/keystore/README.md` | — | 密钥用途、指纹、三处备份位置、"禁止重新生成"的说明 |
| `hongguo-hook/toolchain/android-34.jar` | 26,361,808 B | `aapt` 打包所需平台 jar（不入 Git，本地产物） |
| `hongguo-hook/toolchain/d8.jar` | 14,929,869 B | dex 生成（纯 Java，跨架构） |
| `hongguo-hook/toolchain/apksigner.jar` | 1,034,092 B | v2/v3 签名 |
| `hongguo-hook/toolchain/xposed-api-82.jar` | 25,478 B | 经典 Xposed API 编译依赖 |
| `hongguo-hook/toolchain/MANIFEST.md` | 1,542 B | 每个 jar 的大小、SHA-256、官方下载来源与提取路径 |
| `hongguo-hook/toolchain/MANIFEST.sha256` | 318 B | `sha256sum -c` 可直接校验 |
| `hongguo-hook/toolchain/fetch.sh` | — | 工具链丢失时按官方源重新下载并校验 |
| `hongguo-hook/build-scripts/build_apk.sh.v1` | 2,504 B | **原构建脚本留档**（未删除、未改动） |
| `hongguo-hook/artifacts/hongguo-hook-v2.5-baseline.apk` | 57,756 B | v2.5 基线副本（与工程根 APK 同哈希） |
| `hongguo-hook/artifacts/device-installed-v16.apk` | 57,756 B | 从设备 `/data/app/.../base.apk` 拉取的已装版本，用于签名比对 |
| `.gitignore` | — | 忽略 `build/`、`__pycache__`、相册站 uploads/log、`toolchain/*.jar` |

### 2.2 修改（M）

| 文件 | 修改性质 |
|---|---|
| `hongguo-hook/build_apk.sh` | 脚本 v1 → v2（详见第三节） |
| `hongguo-hook/app/src/main/java/com/fujiang/hongguo/hooks/VipHooks.java` | **补回 30 行**（`hookAllWebUrls` + `sWebCount`），使工程源码与 v2.5 实际构建源一致；该代码本就在 v2.5 APK 里，本次只是让工作区源码追平，**行为无变化** |

### 2.3 未改动（明确声明）

- 所有其它 Java 源码（`MainHook / Cfg / Log / SettingsActivity / AdHooks / AdLabelHooks / AdSdkHooks / TabHooks / PageProbe / LynxHooks`）**逐字节未变**（`git status` 干净）
- `AndroidManifest.xml`、`assets/xposed_init` 未变
- 工程根 `hongguo-hook.apk`、`/sdcard/Download/hongguo-hook-v*.apk` 全部历史产物未覆盖
- `/tmp/hgbuild` 旧构建目录保留未删（已不再是权威源，仅作对照）

---

## 三、构建脚本修改前后对比

### 3.1 v1（`build-scripts/build_apk.sh.v1`，已留档）

```bash
BUILD=build
OUT=$BUILD/out
rm -rf "$BUILD"                                  # ← 连 keystore 一起删掉
...
if [ ! -f "$BUILD/debug.keystore" ]; then
  keytool -genkeypair -keystore "$BUILD/debug.keystore" ...   # ← 每版新密钥
fi
java -jar "$BT/lib/apksigner.jar" sign --ks "$BUILD/debug.keystore" ...
```

依赖全部写死 `/tmp/tools/...`；且实际构建是在 `/tmp/hgbuild` 的**源码副本**上跑的（因中文路径问题）。

### 3.2 v2（当前 `build_apk.sh`）

| 项 | v1 | v2 |
|---|---|---|
| 工作目录 | `/tmp/hgbuild`（源码副本） | **工程目录原地**（`LANG=C.UTF-8` 解决中文路径） |
| 工具链 | `/tmp/tools/*` 写死 | `toolchain/` 优先，`/tmp` 回退 |
| 签名密钥 | 每次 `rm -rf build` 后重建 | **固定 `keystore/redguo-debug.keystore`，缺失直接中止** |
| 签名校验 | 无 | 构建后比对证书 SHA-256，不一致 `exit 2` |
| 版本校验 | 无 | 比对 `aapt badging` 的 versionCode，不一致 `exit 3` |
| 产物路径 | 写 `build/out/`，另人工拷到工程根 | 只写 `build/out/`，**不覆盖归档 APK** |
| 版号来源 | `sed` 写死 | `VERSION_CODE` / `VERSION_NAME` 环境变量，默认 16 / 2.5 |

---

## 四、签名固化验证

| 检查 | 结果 |
|---|---|
| keystore 证书 SHA-256 | `ED:1A:D4:D4:18:90:99:6B:14:2B:C0:D8:DC:C2:A4:9F:F1:B1:DD:1C:F9:8B:A1:8A:0A:B5:C2:AE:46:2F:4C:03` |
| v2.5 产物证书 | 同上 |
| **设备已装 v16 证书** | 同上（`artifacts/device-installed-v16.apk`） |
| 设备已装 APK 与 v2.5 产物 | 哈希完全相同：`9faa1edc13c651d9376fb77c9fe76bf3eed5827651e570778eb9361ae3849378` |

结论：**从 v2.5 起，密钥链连续，可直接覆盖升级。**
注意：v1.0~v2.4 用的是各自不同的旧密钥（脚本每次重建），这些版本之间**依旧无法互相覆盖**，属历史既成事实，不做追溯。

三处备份：
1. `hongguo-hook/keystore/redguo-debug.keystore`（随 Git 提交）
2. `/sdcard/Download/hongguo-build-backup/redguo-debug.keystore`
3. 指纹硬编码在 `build_apk.sh` 的 `EXPECTED_CERT_SHA256`，构建时会自动比对

---

## 五、工具链持久化

```
hongguo-hook/toolchain/
├── android-34.jar      26,361,808 B  6cea1df3…c147ad
├── d8.jar              14,929,869 B  d43c8a94…2b42c0
├── apksigner.jar        1,034,092 B  eefdd6ae…52123a
├── xposed-api-82.jar       25,478 B  f48c635f…5e8e25
├── MANIFEST.md                        来源/大小/哈希/提取路径
├── MANIFEST.sha256                    可直接 sha256sum -c
└── fetch.sh                           丢失时重新下载并校验
```

设备侧备份：`/sdcard/Download/hongguo-build-backup/`（4 个 jar + keystore + 清单）

> `toolchain/*.jar` 体积约 41 MB，已加入 `.gitignore` 不入库（避免仓库膨胀），
> 但仍保存在工程目录，重启不丢；即使整个目录丢失，`fetch.sh` 可从官方源还原。

---

## 六、源码 / 构建目录同步检查（本次发现的问题）

### 6.1 发现

`diff -r 工程app/src /tmp/hgbuild/app/src` 报出**一处差异**：

```
VipHooks.java：/tmp 版本多 30 行
  + hookAllWebUrls(cl);        // install() 里的一行调用
  + private static int sWebCount = 0;
  + private static void hookAllWebUrls(ClassLoader cl) { ... WebView#loadUrl 全量 URL 记录 ... }
```

原因：v2.2 时期的最后一次补丁只打到了 `/tmp/hgbuild` 的副本上，工作区源码没同步。
后果：**工程源码 ≠ v2.5 的构建源码**；用工作区重建会得到不同 dex。

### 6.2 处理

以"能产出 v2.5 的那份源码"为准，把该段补回工作区 `VipHooks.java`（该代码本就在已发布的 v2.5 APK 中，行为不变）。

### 6.3 复现验证（关键证据）

```
修复后原地重建（./build_apk.sh）:
  dex sha256 = 400ae169e16ba2262fdf016bea040638e119364abe4789490d82e734a56dcf07
  apk sha256 = 9faa1edc13c651d9376fb77c9fe76bf3eed5827651e570778eb9361ae3849378

对照:
  v2.5 APK 哈希         = 9faa1edc…3849378   ✅ 完全一致
  设备已装 v16 APK 哈希 = 9faa1edc…3849378   ✅ 完全一致
  旧 /tmp 构建 dex 哈希 = 400ae169…dcf07     ✅ 完全一致
```

**结论：当前工作区源码 + 当前构建脚本 + 固定密钥 = 可字节级复现 v2.5。**

---

## 七、构建结果

```
[0/6] 版本: versionCode=16 versionName=2.5
      android.jar : toolchain/android-34.jar
      d8.jar      : toolchain/d8.jar
      apksigner   : toolchain/apksigner.jar
      xposed api  : toolchain/xposed-api-82.jar
      keystore    : keystore/redguo-debug.keystore
[1/6] 编译 Java（工程源码原地）源文件 11 个
[2/6] d8 → classes.dex
[3/6] aapt 打包
[4/6] 注入 classes.dex（STORED + 对齐）
[5/6] 签名（固定密钥）
[6/6] 校验
      证书 SHA-256 : ed1ad4d4…462f4c03   （与期望一致）
      versionCode  : 16                  （与期望一致）
      dex sha256   : 400ae169…6dcf07
      apk sha256   : 9faa1edc…3849378
[OK] 产物: build/out/hongguo-hook.apk
```

产物位置：`hongguo-hook/build/out/hongguo-hook.apk`（**未覆盖**工程根归档 APK）
复现副本：`/sdcard/Download/hongguo-reproduced-v2.5.apk`（同哈希）

---

## 八、设备测试结果

| 项 | 结果 |
|---|---|
| 是否安装新包 | **否**（未执行任何 `pm install`，设备策略也不允许） |
| 模块版本 | `com.fujiang.hongguo versionCode:16`（与治理前一致） |
| 红果版本 | `com.phoenix.read versionCode:74532`（未变） |
| 红果进程 | 运行中（pid 17130） |
| LSPosed 状态 | 模块 enabled=1，作用域 `com.phoenix.read`（未改动） |
| 设备侧写入 | 仅新增备份与复现副本到 `/sdcard/Download/`，未修改任何应用数据 |

> 本阶段不涉及功能变化，因此无需功能回归测试；
> 下一阶段（稳定性治理）改完 Hook 后，再按"装包 → 强停 → 复测商城 Tab + 广告位"执行。

---

## 九、Git 状态

```
024773b (HEAD -> main, tag: phase1-build-env) phase1: 固化签名密钥与工具链、构建脚本 v2…
d017621 (tag: v2.5-baseline)                  baseline: 红果模块 v2.5 + 相册站 + 审计报告

入库文件：42 个
工作区：干净（git status --short 无输出）
.git 体积：783 KB
```

回滚方式（任选）：

```bash
# 回到治理前完整状态（含旧构建脚本、未补回的 VipHooks）
git reset --hard v2.5-baseline

# 或只回退构建脚本
cp build-scripts/build_apk.sh.v1 build_apk.sh
```

---

## 十、遗留与下一阶段（等你确认后再动）

第一阶段未处理的稳定性问题（来自 `PROJECT_STATUS.md` 第五章，按你列的顺序）：

1. **Hook 重复注册**：`MainHook` 无幂等标记（P1-2）
2. **总开关失效**：`PageProbe` / `LynxHooks` 无条件安装（P1-1）
3. **探针常驻**：Activity/Fragment/Dialog/WebView/TextView 探针无开关、无采样（P1-3）
4. **配置重复读取**：`Cfg.get()` 每次 `reload()`，日志每条触发一次（P1-4）
5. **延迟任务堆积**：`TabHooks` 每次 `P1` 投递 6 个 `postDelayed` 且不取消（P1-6）
6. **失效 Hook 默认安装**：rl4.c / VipBannerData / KMP / okhttp / kotlinx 仍会尝试挂钩（P1-10）
7. **发布路径剔除伪造会员/绕过付费**（P0-3，需你先给处置口径）

> 提醒：第 6、7 项会改变默认安装行为，属于"功能可见变化"，
> 建议单独作为一个阶段，并在改完后做一次设备回归（商城 Tab 必须仍然隐藏）。

本阶段完成，等待确认。
