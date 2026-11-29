# 红果净化 · LSPosed 模块

Hook 目标：**红果免费短剧** `com.phoenix.read`（内部类名全是 `com.dragon.read.*`，跟番茄免费小说同一套代码）。
基线版本：**红果 7.45.32 / versionCode 74532**（base.apk 156 MB，26 个 dex，245 万+ 方法）。

功能：会员/锁集本地放行 · 播放器广告断链 · 开屏广告跳过 · 底部 Tab 净化 · 广告角标折叠 · 广告 SDK 兜底。

---

## 一、这个模块 hook 了什么（全部是反编译核对过的真实签名）

### 1. 会员 / 锁集（VipHooks）

| 类 | 方法 | 手段 |
|---|---|---|
| `com.dragon.read.component.biz.impl.privilege.PrivilegeManager` | `isVip` `isAnyVip` `canReadShortStory` `hasVipShortSeriesPrivilege` `hasNoAdFollAllScene` `hasNoAdForShortSeries` `hasNoAdPrivilege` `hasNoAdReadConsumptionPrivilege` `hasReadPaidBookPrivilege` `hasOfflineReadingPrivilege` `isForeverNoAd` `adVipAvailable` | 一律返回 `true` |
| 同上 | `hasPrivilege(String)` `isNoAd(String)` `hasBookDownloadPrivilege(String)` | 返回 `true` |
| 同上 | `isBookAdFree(String)` | 返回 `1` |
| 同上 | `showPayVipEntranceInChapterEnd` | 返回 `false`（藏付费入口） |
| 同上 | `getVipInfo()` `getAllVipInfo()` | **伪造 2099 年到期的 VipInfoModel** |
| `com.dragon.read.component.NsUserInfoDependImpl` | `isVip` `getVipInfoModel` `getAllVipInfo` | 同上 |
| `com.dragon.read.component.NsComicAdDependImpl` | `isVipUser` | `true` |
| `com.dragon.read.user.model.PrivilegeInfoModel` | `available` `isForever` | `true` |

伪造模型用的构造器（实测签名）：

```
VipInfoModel(String expireTime, String type, String id,
             boolean isVip, boolean isAutoRenew, int status,
             boolean isForever, VipCommonSubType subType)
```

### 2. 播放器广告（AdHooks）

| 类 | 方法 | 手段 |
|---|---|---|
| `com.dragon.read.ad.onestop.seriespause.impl.SeriesPauseAdImpl` | `canShowPauseAd` `enablePauseAd` `enableCoinBox` `isDownloadAd` → `false`；`requestAd` `onPauseAdShow` `onPauseAdShowIntercepted` → 直接吞 | 暂停页广告彻底断链 |
| `com.dragon.read.pages.video.layers.advideoendlayer.AdVideoEndLayer` | `handleVideoEvent` → `false`，`onCreateView` → 空 List | 片尾广告层 |
| `com.dragon.read.pages.video.layers.adiconlayer.AdIconLayer` | 同上 | 贴片广告图标层 |
| `com.dragon.read.ad.onestop.impl.PatchExperimentImpl` | `enableCloseAd` → `true`；`enablePatchAdShowOpt` `enablePatchAdUseAiStrategy` `enableSkipRequestStrategy` `enableMusicPatchAd` → `false` | 广告实验开关 |
| `com.dragon.read.ad.onestop.comment.NsVideoCommentAdDependImpl` | `isVideoCommentAdEnable` → `false` | 评论广告 |
| `com.dragon.read.ad.onestop.motioncomicpatch.impl.MotionComicPatchAdImpl` | `enableMotionComicPatchAd` `canShowMotionComicPatchAd` → `false` | 漫改贴片 |

### 3. 开屏广告（AdHooks.installSplash）

`com.dragon.read.ad.openingscreenad.OpeningScreenADActivity#onCreate` → 立刻 `finish()`。

### 4. 底部 Tab 净化（TabHooks）

`com.dragon.read.pages.main.b5`：`r(List)` 灌列表时筛、`f(BookStoreAlignmentData)` 落库时筛、`o(BottomTabBarItemType)` 显示判断返回 false。
判据是枚举名字符串 `ShopMall` / `LuckyBenefit`（版本升级一般不改这两个词）。

### 5. 广告角标折叠（AdLabelHooks，实验）

hook `TextView#setText`，文字命中「广告 / 赞助 / 推广」且字号 ≤ 11.5sp 就把上两层容器高度压 0。不认类名，换版本不容易死。

---

## 二、编译

需要 JDK 17 + Android SDK（compileSdk 34）。

```bash
cd hongguo-hook
# 没有 gradle wrapper 就先生成（或用 Android Studio 直接打开这个目录）
gradle wrapper --gradle-version 8.2

./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

> 没装 Android SDK 的话，最省事的路子是在 Android Studio 里直接 Open 这个项目，改个包名也行。

---

## 三、安装与生效

1. 装上 `app-debug.apk`（debug 签名即可，LSPosed 只认 `xposedmodule` meta-data）。
2. LSPosed 管理器 → 模块 → 启用「红果净化」→ **作用域勾选 `红果免费短剧`**。
3. 打开模块 App 把开关按需要拨一下（默认全开，两个实验项默认关）。
4. 强制停止红果 → 重新打开。
5. 看日志：LSPosed → 日志 → 搜 `红果净化`，正常会看到：

```
[红果净化] 命中 com.phoenix.read | 进程=com.phoenix.read
[红果净化] ✓ PrivilegeManager 已接（15 个布尔 + getVipInfo）
[红果净化] ✓ SeriesPauseAdImpl 暂停广告已断
[红果净化] ✓ OpeningScreenADActivity 已接
```

失败的行会带 `⚠ 类不存在` / `✗ ...`，照着改类名就行。

---

## 四、换版本怎么救（逆向流程）

红果每一两个月会改混淆，类名会漂。自带的扫描器不用 jadx：

```bash
# 1. 把手机上的 APK 拉下来（root 下直接 cp）
adb shell cp /data/app/~~xxx/com.phoenix.read-xxx/base.apk /sdcard/Download/

# 2. 精确扫某个类
python3 tools/scan_targets.py base.apk --class com.dragon.read.component.biz.impl.privilege.PrivilegeManager

# 3. 不知道类名了，按关键词扫
python3 tools/scan_targets.py base.apk --vip --limit 20
python3 tools/scan_targets.py base.apk --ad  --limit 20
```

扫描器直接解析 dex（string_ids / proto_ids / method_ids / class_defs），26 个 dex 十几秒出结果，输出带完整方法签名，复制粘贴就能改成 hook。

想看得更清楚就上 jadx：

```bash
jadx -d out --show-bad-code base.apk
grep -rn "hasNoAdFollAllScene" out/sources | head
```

---

## 五、和成品模块 `reference/viphook-2.3.apk` 的关系

那个成品（16.8 KB，包名 `com.vip.hook`，入口 `com.vip.hook.HookMain`，经典 Xposed API，D8 debug 构建）的完整目标清单我已经从 dex 字符串池里还原出来了，见 [成品对比.md](成品对比.md)。

结论一句话：**它偏"界面净化"（Tab 移除、广告角标折叠），我偏"状态伪造 + 播放链路断广告"，两边合起来才完整。** 它里面有几条 target 在 7.45.32 上已经是死条目（`com.dragon.read.kmp.vip.impl.privilege.v` / `.x`、`com.phoenix.read.component.biz.impl.privilege.PrivilegeManager` 都不存在），照抄会白挂。

---

## 六、边界

- 只在本地改内存里的返回值，服务端仍然是真实账号。任何**要服务端鉴权**的动作（真正解锁付费剧集、领会员权益、扣费）不会变成真。
- App 端做校验的地方（比如播放地址里带签名）改不动，遇到"放行了但还是放不了"就是这类。
- 广告能力走的是字节 OneStop KMP + native，base.apk 里**没有**内嵌穿山甲/优量汇 SDK（全盘 4 个 playable 声明，优量汇、快手 0 命中），所以 SDK 兜底那层在本版本没有实际目标。
