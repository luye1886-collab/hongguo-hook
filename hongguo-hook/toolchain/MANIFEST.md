# 构建工具链（持久化副本）

> 目的：解决原先依赖 `/tmp/tools/*`、重启即丢失的问题。
> 这些 jar 体积较大，**不入 Git**（`.gitignore` 已排除 `toolchain/*.jar`），
> 但保留在本目录，并附带校验值与重新获取方式。丢失时执行 `./fetch.sh` 还原。

## 文件与校验值

| 文件 | 大小 | SHA-256 |
|---|---|---|
| `android-34.jar` | 26,361,808 | `6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad` |
| `d8.jar` | 14,929,869 | `d43c8a94c9b1f1da1a7cc49c32b81e8cee1708b37ee8b530a81a0688222b42c0` |
| `apksigner.jar` | 1,034,092 | `eefdd6aed9db9fb849e4c98a50d8741e19d1b674ba6547220bcb9c3ed152123a` |
| `xposed-api-82.jar` | 25,478 | `f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25` |

## 来源

| 文件 | 来源 | 提取路径 |
|---|---|---|
| `android-34.jar` | `https://dl.google.com/android/repository/platform-34-ext7_r01.zip` | `android-34/android.jar` |
| `d8.jar` | `https://dl.google.com/android/repository/build-tools_r34-linux.zip` | `android-14/lib/d8.jar` |
| `apksigner.jar` | 同上 build-tools r34 | `android-14/lib/apksigner.jar` |
| `xposed-api-82.jar` | `https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar` | — |

> 说明：官方 build-tools 只有 x86_64 二进制；本机为 **aarch64**，
> 所以只使用其中的 **纯 Java 工具**（`d8.jar` / `apksigner.jar`），
> 二进制工具（`aapt`）改用 apt 的 arm64 版本。

## 校验

```bash
cd toolchain && sha256sum -c MANIFEST.sha256
```
