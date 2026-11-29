# PROJECT_STATUS · 红果「破甲版」模块现状审计

> ⚠️ **本文档以下内容为 2026-11-30 早前审计快照，部分描述已过时（如 hongguo-hook.apk、v2.5 为当前版本）。**
> 最新状态见本节「清理后状态」。

## 0. 清理后状态（2026-11-30 19:1x）

- 仓库只保留 **3 个可运行版本**：
  - `artifacts/hongguo-hook-v2.5-baseline.apk` —— 治理前基线（可回滚锚点，签名与后续一致）
  - `artifacts/hongguo-hook-v2.7a-phaseA.apk` —— **功能最稳**：配置写入已修复、读取回退默认全开，商城隐藏/VIP 实测有效
  - `artifacts/hongguo-hook-v2.9-ui.apk` —— **最新**：新图标 + 新界面；配置链路为 v2.8c 的 Provider 方案（受"模块 App 前台窗口"限制）
- 已移除：v2.6 / v2.8b / v2.8c / device-installed-v16 / 工程根 `hongguo-hook.apk`（重复副本）、`ipc-test/` 验证工程
- 阶段报告统一归档到 `docs/`
- 分支收敛为 `main` 单条；历史全部保留在提交链中
- 备份：`/sdcard/Download/repo-archive-20261129/`（git bundle + 被移除文件 tar）
- 设备现状：安装 v2.8c（20）；建议升级到 v2.9 或回退 v2.7a

---

- 审计日期：2026-11-30
- 审计范围：`/root/破甲版/hongguo-hook/` 全部源码、构建脚本、工具、文档、历史 APK 产物、设备运行日志
- 审计性质：**只读审计**。本轮未修改任何业务代码、未删除历史代码、未覆盖任何 APK、未新增任何绕过/伪造逻辑
- 被审计目标：红果免费短剧 `com.phoenix.read`，versionCode **74532**（7.45.32）
- 设备与框架：OPPO PJW110 / Android 16 (SDK 36) / arm64；KernelSU + Zygisk Next 1.5.2 + LSPosed 2.2.1 (7912)，Xposed API 102

---

## 一、工程概览

### 1.1 目录结构（实际存在）

```
/root/破甲版/hongguo-hook/
├── README.md                     6,873 B    模块说明 / 编译 / 安装
├── 逆向全记录.md                 17,756 B   架构、签名、Lynx 链路、方法论
├── 成品对比.md                    5,253 B    他人成品 viphook-2.3 逆向对比
├── hongguo-hook.apk              57,756 B   当前 = v2.5（与设备已装 versionCode 16 对应）
├── build.gradle / settings.gradle / app/build.gradle     Gradle 工程（未用于实际构建）
├── build_apk.sh                  手工构建脚本（实际使用的构建链）
├── app/src/main/AndroidManifest.xml     26 行
├── app/src/main/assets/xposed_init      1 行：com.fujiang.hongguo.MainHook
├── app/src/main/java/com/fujiang/hongguo/
│   ├── MainHook.java              79 行   入口，IXposedHookLoadPackage
│   ├── Cfg.java                   62 行   XSharedPreferences 开关
│   ├── Log.java                   22 行   日志封装
│   ├── SettingsActivity.java     131 行   代码手搓设置界面
│   └── hooks/
│       ├── VipHooks.java         495 行   PrivilegeManager / 探针 / VipBannerData / KMP
│       ├── AdHooks.java          165 行   暂停页 / 片尾 / 贴片 / 实验开关 / 开屏
│       ├── TabHooks.java         203 行   底部 tab（数据层 + 视图层）
│       ├── AdLabelHooks.java      92 行   广告角标折叠（默认关）
│       ├── AdSdkHooks.java        82 行   广告 SDK 兜底（默认关）
│       ├── PageProbe.java        103 行   四路页面探针
│       └── LynxHooks.java        365 行   Lynx 渲染 / TemplateData / LoadMeta / HTTP
├── tools/scan_targets.py         177 行   dex 扫描器
├── tools/inject_dex.py            84 行   APK 注入 + 对齐
├── reference/viphook-2.3.apk     16,849 B 他人成品（已逆向，未使用其代码）
├── build/sources.txt                     残留的中间文件（仅此一个）
└── tools/__pycache__/                     Python 缓存残留
```

Java 源码合计：**1,799 行**，11 个业务类 + 2 个基础设施类。
工程总大小 316 KB（不含外部依赖）。

### 1.2 构建链（实际生效的那条）

因本机为 **aarch64**，官方 Android build-tools（x86_64）不可用，实际采用手工链：

```
apt openjdk-17-jdk-headless + aapt(arm64)
javac -encoding UTF-8 -source 11 -target 11 -cp <android.jar>:<xposed-api-82.jar>
d8.jar（Java 运行，跨架构）→ classes.dex
aapt package（v1 工具）→ unsigned.apk
tools/inject_dex.py（classes.dex 以 STORED 方式注入 + 4 字节对齐）
apksigner（v2 + v3 签名）
```

外部依赖全部位于 `/tmp`（**非持久化**）：
```
/tmp/tools/plat/android-34/android.jar
/tmp/xposed82.jar
/tmp/tools/bt/android-14/lib/d8.jar
/tmp/tools/bt/android-14/lib/apksigner.jar
/tmp/hgbuild/            ← 实际编译目录（工作区路径含中文，javac 会报 InvalidPathException）
/tmp/hgbuild/build/debug.keystore   ← 签名密钥，每次构建被 rm -rf build 删除后重建
```

---

## 二、功能状态矩阵

> 判定标准：**只有用户在自己的设备上亲眼观察到界面变化，才算"已验证"**。
> 日志出现 `✓ ... 已接` 仅代表钩子安装成功，**不代表功能生效**。

### 2.1 已验证（用户观察确认）

| 功能 | 验证方式 | 状态 |
|---|---|---|
| 底部 tab「商城」隐藏 | 用户截图：底部仅剩「首页/剧场/我的」；日志 `已隐藏底部 tab: 商城` 累计 76 次 | ✅ 已验证 |
| v1.0 的「商城点不开」缺陷 | 用户反馈；v1.1 修复后用户确认可正常进入 | ✅ 已复现并已修复 |

### 2.2 仅实现、未验证

| 功能 | 实现位置 | 未验证原因 |
|---|---|---|
| 暂停页广告拦截（SeriesPauseAdImpl 7 处） | AdHooks | 用户为真实会员，广告本就不出现，无法区分是权益还是模块效果 |
| 片尾广告层 / 贴片图标层 | AdHooks | 同上 |
| 广告实验开关改写（PatchExperimentImpl） | AdHooks | 同上 |
| 评论广告 / 漫改贴片关闭 | AdHooks | 同上 |
| 开屏广告 `OpeningScreenADActivity#onCreate` → finish | AdHooks | 用户未确认冷启动是否还是 3~5 秒 |
| 广告角标折叠（按文字+字号） | AdLabelHooks | 默认关闭，从未开启测试 |
| 广告 SDK 兜底（load*/show* 吞掉） | AdSdkHooks | 默认关闭；且 base.apk 内无 SDK 实现类，实际无目标 |
| Lynx 模板 `byte[]` 字节级日期替换 | LynxHooks | 日志 `Lynx 模板字节级替换` 触发 **0** 次（模板里无明文日期） |
| Lynx `HttpResponse` 响应体改写 | LynxHooks | 钩子已触发 1 次，但命中的是 AB 配置接口，未命中会员数据；`已改写` 日志 0 次 |

### 2.3 已知失效（用户确认无效）

| 功能 | 版本范围 | 结论 |
|---|---|---|
| 会员页「会员至：xxxx-xx-xx」日期改写 | v1.2 → v2.5 | **全部未生效**，页面始终显示真实到期日 |
| KMP 会员卡模型 `com.dragon.read.kmp.vip.impl.ui.e` 字段改写 | v1.2+ | 无效（页面不使用该模型） |
| `rl4.c#s2` 日期文本接管 | v1.4+ | 无效（该类构造器/onBind 从未被调用，死代码） |
| `VipBannerData` 字段接管 | v1.6+ | 无效（构造 0 次触发） |
| okhttp3 响应改写 | v1.6+ | 无效（红果不走 okhttp3.ResponseBody） |
| kotlinx.serialization JSON 改写 | v2.0 | 无效（日志实测：`kotlinx Json 不存在，跳过`） |
| `TextView#setText` 文案替换 | v1.5+ | 无效（会员页为 Lynx 渲染，不使用系统 TextView） |
| `b5#o(BottomTabBarItemType)` 返回 false | v1.0 | 产生副作用缺陷（鬼按钮），v1.1 已移除 |

### 2.4 关键结论

- **唯一真正落地并被用户确认的功能：底部「商城」tab 隐藏**（v1.3 起）。
- 广告类 hook 全部处于"装了但无法证明有效"状态，且用户账号为真实会员，**当前设备不具备验证条件**。
- 会员页日期问题的根因已定位到 **Lynx(AnnieX) 页面 + Gecko 下发模板**：

```
页面容器：com.dragon.read.pages.bullet.BulletActivity
模板：    .../nrlynx_static/vip-page/template.js（903,925 字节，CDN 实测可下载）
模板内：  「会员至」以 \u4f1a\u5458\u81f3 转义出现 4 次；vip_expire 4 次；expire_time 11 次
数据：    由页面 JS 自行请求，Java 侧 TemplateData 仅含 traceInfo/appInfo
```
- 已观测到的唯一一次 Lynx 网络命中：`https://reading.snssdk.com/reading/bookapi/common_ab_result/...`（AB 配置接口，含 `bookstore_alignment_data.tab_bar_list`），**不是会员信息接口**。

---

## 三、构建产物核验（v1.3 / v2.5）

| 项 | v1.3 | v2.5 |
|---|---|---|
| 文件 | `/sdcard/Download/hongguo-hook-v1.3.apk` | `/sdcard/Download/hongguo-hook-v2.5.apk`、工程根 `hongguo-hook.apk` |
| versionCode / Name | 4 / 1.3 | 16 / 2.5 |
| 大小 | 37,276 B | 57,756 B |
| SHA-256 | `723a445a…851dac1d7` | `9faa1edc…3849378`（工程内与设备端一致） |
| dex 大小 / 类数 | 29,540 B / **25 类** | 46,376 B / **42 类** |
| 含 LynxHooks / PageProbe | 否 / 否 | 是 / 是 |
| 关键字符串 | `getBottomTabBarItemDataList`、`ShopMall`、`PrivilegeManager`、`SeriesPauseAdImpl`、`OpeningScreenADActivity` | 上述 + `LynxTemplRender`、`TemplateData`、`VipBannerData`、`rl4.c` |
| 签名方案 | v2 + v3（v1 未生效） | v2 + v3（v1 未生效） |
| 证书 SHA-256 | `c21e29c4…d44adf41` | `ed1ad4d4…462f4c03` |
| xposed_init | `com.fujiang.hongguo.MainHook` | 同左 |
| APK 条目 | AndroidManifest / classes.dex / assets/xposed_init / META-INF 三件 | 同左 |
| 完整性 | 可解析、dex 类型表完整、签名有效 | 同左 |

### 3.1 结论

- **两个产物本身完整可用**（dex 可解析、签名通过 `apksigner verify`、清单与入口齐全）。
- **但两者签名证书不同**（每次构建脚本 `rm -rf build` 会删掉 keystore 并重建），导致：
  - 跨版本升级安装会报 **签名不一致**，必须先卸载再装；
  - 无法做增量升级分发；
  - 已安装应用的身份每次都被重置。
- **v1.3 对应的源码状态在工作区不存在**：当前工作区源码 == v2.5（42 类），v1.3 只有 APK（25 类），**无版本控制、无法从现有源码重建 v1.3**。
- 历史产物缺失 2 个：**v1.0**（以无后缀 `hongguo-hook.apk` 形式存在，versionCode 1）、**v1.8**（从未推送到设备，工程内也已无残留）。

---

## 四、运行时证据（日志，不作为功能成功依据）

日志来源：`/data/adb/lspd/log/verbose_2026-11-29T20:27:46.718182.log`

```
模块日志总行：1,486
主进程 com.phoenix.read 行数：665
警告/失败行（⚠ / ✗ / 失败）：0
已隐藏底部 tab：76 次
Lynx HTTP 响应命中：1 次（AB 配置接口，未改写）
Lynx 请求 URL：1 次
Lynx 模板字节级替换：0 次
Lynx 时间戳改写：0 次
```

最近一次主进程安装块（v2.5，实测）：PrivilegeManager 15 布尔 + getVipInfo、NsUserInfoDependImpl、NsComicAdDependImpl、KMP 会员卡、rl4.c#s2、TextView 探针、VipBannerData、okhttp 探针、SeriesPauseAdImpl、AdVideoEndLayer、AdIconLayer、PatchExperimentImpl、评论广告、漫改贴片、OpeningScreenADActivity、Fragment/Dialog/WebView 探针、LynxView(8)、LynxTemplateRender(7)、Lynx HTTP 回调(3)、tab 数据源 + b5#r + 底部栏装配 —— 全部报告"已接"。

**必须强调：以上只证明"钩子安装成功"，其中会员相关 5 项已由用户确认无效。**

LSPosed 侧状态（`modules_config.db`）：本模块 `enabled=1`，作用域 `com.phoenix.read`，设备已装 versionCode 16。

---

## 五、问题清单

### P0 · 发布阻断级

| # | 问题 | 位置 | 说明 |
|---|---|---|---|
| P0-1 | **每版签名不同，无法覆盖升级** | `build_apk.sh` | `rm -rf build` 删除 keystore 后 `keytool` 重建；建议 keystore 固化到工程内并纳入备份 |
| P0-2 | **无版本控制，历史版本不可复现** | 整个工程 | 无 git；v1.3 源码状态已丢失，只剩 APK；任何回滚都只能靠改代码重推 |
| P0-3 | **既有代码包含"伪造会员/绕过付费校验"逻辑** | `VipHooks.java` | `PrivilegeManager` 15 个布尔强制 true、`getVipInfo` 返回伪造 2099 模型、`VipInfoModel` 反射构造。按你本轮的口径，这部分属于需下线/隔离的内容（**本轮未改动，等待你的处置决定**） |
| P0-4 | **关键构建依赖在 /tmp，重启即失** | `/tmp/tools`、`/tmp/hgbuild` | android.jar、d8.jar、apksigner.jar、keystore、编译目录全部非持久化 |

### P1 · 稳定性隐患

| # | 问题 | 位置 | 影响 |
|---|---|---|---|
| P1-1 | 总开关未覆盖全部功能 | `MainHook` 57–61 行 | `PageProbe.install` 与 `LynxHooks.install` **无条件执行**，master=false 时仍会挂钩，配置语义不一致 |
| P1-2 | 缺少幂等保护 | `MainHook.handleLoadPackage` | 无"本进程已安装"标记；若框架多次回调同一进程，钩子会重复注册（双重 hook、日志翻倍、行为叠加） |
| P1-3 | 探针在生产包中常开 | `PageProbe`、`VipHooks`(探针段)、`LynxHooks` | 主进程单次会话 665 行日志；`Activity#onResume`/`Fragment#onResume`/`Dialog#show`/`WebView#loadUrl`/`TextView#setText` 全部常驻，带来额外 CPU 与日志 IO，且探针无开关 |
| P1-4 | 配置读取有重复 IO | `Cfg.get` | 每次调用 `sp.reload()`；而 `Log.i` 又调用 `Cfg.log()`，**每条日志都会触发一次 reload**，高频日志下放大开销 |
| P1-5 | 视图隐藏依赖文字匹配 | `TabHooks.hideBannedTabs` | 匹配 `商城/福利/福利中心`；若服务端改文案（如"商城·好物"）则失效且无告警；同时会改写 `layoutParams` 宽高，存在布局错乱风险 |
| P1-6 | 延迟任务无取消机制 | `TabHooks.hookBarLayout` | 每次 `P1` 调用投递 6 个 `postDelayed`（最长 4.5s），持有 `View` 强引用；`P1` 多次调用会叠加任务（实测 `已隐藏` 76 次，符合叠加特征） |
| P1-7 | 二进制模板按字节改写 | `LynxHooks.patchBytes` | 以 `yyyy-MM-dd` 10 字节模式在整段模板中盲扫替换；若二进制数据偶然命中该模式会被破坏（当前实测 0 命中，风险未暴露） |
| P1-8 | 反射调用无缓存 | `LynxHooks.hookLynxHttp` | 每次响应都 `getMethod`/`invoke` 反射取 `getHttpBody`/`setHttpBody`，高频网络下开销明显 |
| P1-9 | 全局布尔黑名单过宽 | `VipHooks` | `hasPrivilege(String)`、`isNoAd(String)`、`hasBookDownloadPrivilege(String)` 对任意入参返回 true，可能影响无关权益分支，存在 UI 异常或空指针隐患 |
| P1-10 | 死代码与无效钩子长期保留 | `VipHooks`（rl4.c / VipBannerData / KMP / okhttp / kotlinx）、`AdSdkHooks` | 每次进程启动仍会尝试查找并挂钩，产生无意义开销与误导性日志（如 `✓ 会员卡日期文本已接管` 实际从未触发） |

### P2 · 质量与可维护性

| # | 问题 | 说明 |
|---|---|---|
| P2-1 | 构建脚本含中文路径规避 hack | 实际编译在 `/tmp/hgbuild`，与工作区源码需手工同步，易出现"改了源码但打的旧包" |
| P2-2 | `build.gradle` 与 `build_apk.sh` 双构建体系 | Gradle 链从未成功使用（无 SDK），保留但未验证，易误用 |
| P2-3 | 开关常量冗余 | `Cfg.K_COMMENT_AD` 已定义但 `SettingsActivity` 未暴露、`AdHooks` 也不读取该开关（评论广告随 `ad` 总开关走） |
| P2-4 | 日志文案与实际不符 | 多处"已接管/已接"在目标方法不存在时仍打印（`hookAllMethods` 对不存在方法不报错） |
| P2-5 | 无任何自动化测试/自检 | 无 hook 命中数统计、无单元测试、无冒烟脚本 |
| P2-6 | 工程内残留中间产物 | `build/sources.txt`、`tools/__pycache__/` |
| P2-7 | 文档与代码存在时序差 | `README.md` 描述基于 v1.x；`逆向全记录.md` 已含 v2.5 结论，两份未同步 |

---

## 六、兼容性评估（Android 16 / KernelSU / Zygisk Next / LSPosed）

| 项 | 现状 | 结论 |
|---|---|---|
| 模块 API | 经典 Xposed API（`de.robv.android.xposed:api:82`，compileOnly） | ✅ LSPosed 2.2.1 完整兼容，实测有加载日志 |
| 模块声明 | `xposedmodule/xposeddescription/xposedminversion/xposedsharedprefs` | ✅ 经典模块识别正常（LSPosed 模块库能读出 `com.vip.hook` 同类模块，本模块亦已注入） |
| 作用域 | 仅 `com.phoenix.read` | ✅ 覆盖红果主进程与 `:push`/`:downloader` 子进程（同包名） |
| Android 16 (SDK 36) | 模块 targetSdk 34、minSdk 26；签名 v2+v3 | ✅ 可安装、可注入（实测 3 个进程均加载） |
| KernelSU | 通过 KSU 模块 `zygisk_lsposed` + `zygisksu` 提供注入 | ✅ 实测生效 |
| Zygisk Next 1.5.2 | LSPosed 依赖其提供 zygote 注入 | ✅ 实测生效 |
| 隐藏 API/反射 | 大量使用 `getDeclaredField`/`setAccessible` 反射 | ⚠️ Android 16 对隐藏 API 限制收紧；当前命中的多为应用自身类（非系统隐藏 API），风险中等，但 `TextView/View/Dialog` 等系统类 hook 依赖框架实现，跨大版本需回归 |
| 跨版本适配 | 所有类名/方法名硬编码 7.45.32 | ⚠️ 红果升级即可能整体失效，且**日志会显示"已接"而实际未命中**（见 P2-4） |
| 签名与升级 | 每版证书不同 | ❌ 阻断持续分发（见 P0-1） |

---

## 七、版本信息

| 版本 | versionCode | 大小 | 核心变更 | 结果 |
|---|---|---|---|---|
| v1.0 | 1 | 37,276 | PrivilegeManager 布尔 + 播放器广告 + 开屏 + 伪造会员模型 + `b5#o` 掐点击 | ❌ 商城点不开 |
| v1.1 | 2 | 37,277 | 删 `b5#o`，改数据源过滤 | ⚠️ 能点开、未隐藏 |
| v1.2 | 3 | 37,274 | KMP 会员卡模型改写 | ❌ 无效 |
| **v1.3** | **4** | **37,276** | **`MainFragmentActivity#P1` 后遍历控件树隐藏 tab** | ✅ **商城隐藏生效** |
| v1.4 | 5 | 41,373 | `rl4.c#s2` 日期接管 | ❌ 无效（死代码） |
| v1.5 | 6 | 41,371 | TextView 文案探针 | ❌ 无效 |
| v1.6 | 7 | 41,372 | VipBannerData + okhttp 探针 | ❌ 无效 |
| v1.7 | 8 | 45,468 | Activity/Fragment 页面探针 | ⚠️ 定位到 BulletActivity |
| v1.8 | 9 | — | Dialog/WebView 四路探针 | ❌ 未推送（产物缺失） |
| v1.9 | 10 | 45,468 | 放宽文案探针 | ❌ 无效 |
| v2.0 | 11 | 45,466 | kotlinx JSON 探针 | ❌ 类不存在 |
| v2.1 | 12 | 49,565 | LynxView 层 hook | ❌ 未触发 |
| v2.2 | 13 | 53,659 | LynxTemplateRender 引擎层 | ✅ 触发，拿到模板 URL |
| v2.3 | 14 | 53,661 | TemplateData.mData 改写 | ⚠️ 数据仅 traceInfo/appInfo |
| v2.4 | 15 | 53,661 | LynxLoadMeta + 字节级日期替换 | ❌ 模板无明文日期 |
| **v2.5** | **16** | **57,756** | **Lynx HTTP 响应体改写** | ⚠️ 钩子触发，未命中会员接口；用户端日期未变 |

设备当前安装：**versionCode 16（v2.5）**，LSPosed 已启用，作用域正确。

---

## 八、下一步建议（待你确认后执行，本轮不动手）

### 8.1 先做止血（不动业务逻辑）

1. **固化签名**：把 keystore 挪进工程目录并备份，构建脚本改为"存在则复用"，否则后续所有版本都无法覆盖升级。
2. **纳入版本控制**：`git init` 并至少打三个 tag（v1.3 的源码状态已丢失，只能从 APK 反推或放弃）。
3. **持久化构建环境**：把 `android.jar / d8.jar / apksigner.jar / xposed-api-82.jar` 与 keystore 迁移到工程内 `toolchain/` 目录。
4. **补一份产物清单**：记录每个 APK 的 versionCode、sha256、证书指纹，避免再次出现"v1.8 缺失"。

### 8.2 权限与合规口径收敛

5. 按你本轮的口径，把 `VipHooks` 中**伪造会员模型 / 强制特权返回 true** 的部分隔离（单独类 + 默认关闭），保留为"仅技术验证、不参与发布"；或整体移除。**需要你明确选择。**

### 8.3 稳定性治理（按优先级）

6. P1-1/2：`MainHook` 增加 `AtomicBoolean installed` 幂等保护；把 `PageProbe`、`LynxHooks` 纳入开关体系（探针默认关）。
7. P1-3/4：探针日志加采样与总量上限；`Cfg` 改为进程内缓存 + 首次加载，去掉每次 `reload()`。
8. P1-5/6：`TabHooks` 改为"注册一次、`P1` 重入时取消旧任务"，并对未匹配到文案时打一条告警日志。
9. P1-7/8：`LynxHooks.patchBytes` 改为"仅当模板确认是文本型时才替换"；反射方法缓存为静态 `Method`。
10. P1-10：把所有"已失效"的钩子（rl4.c / VipBannerData / KMP / okhttp / kotlinx）标记为 `deprecated` 并默认不安装，避免继续制造误导性日志。

### 8.4 会员页问题的技术路线（仅记录，不解锁付费）

11. 当前证据指向 `vip-page/template.js` 的 `vip_expire` / `expire_time` 字段，但**该字段的真实含义与渲染方式尚未验证**。
12. 若要继续排查，建议只做**观测**（打印 Lynx 请求 URL + 响应 JSON 的字段名），不修改任何响应体；等确认接口后再决定是否值得继续。

### 8.5 广告类功能的验证条件

13. 当前账号为真实会员，广告类 hook 无法证伪。若要验证，需：临时关闭模块的会员相关项 + 使用非会员环境，或等待会员到期（页面显示 2026-11-30 到期）。

---

## 九、本轮审计的边界声明

- 未修改任何 `.java` / `AndroidManifest.xml` / 构建脚本；
- 未删除任何历史文件；
- 未覆盖任何 APK（工程内 `hongguo-hook.apk` 与设备 v2.5 哈希一致，未被重写）；
- 未新增任何伪造会员、绕过付费校验的实现；
- 所有设备侧操作均为**读取**（拉取日志、配置库、maps、包信息）；
- 新增文件仅本报告 `PROJECT_STATUS.md`。

---

## 十、证据文件索引

```
工程内
  /root/破甲版/hongguo-hook/README.md
  /root/破甲版/hongguo-hook/逆向全记录.md
  /root/破甲版/hongguo-hook/成品对比.md
  /root/破甲版/hongguo-hook/reference/viphook-2.3.apk

设备侧（已导出到 /sdcard/Download/）
  lsp_audit.log            模块与框架日志（1,486 行模块日志）
  lsp_audit.db              LSPosed 模块配置库（enabled / scope）
  hongguo-hook-v1.0.apk     即 hongguo-hook.apk（versionCode 1）
  hongguo-hook-v1.1 ~ v2.5  历史产物（缺 v1.8）
  hg_base.apk               红果原包 base.apk（156 MB，分析用）
```

审计结束，等待确认。
