# 签名密钥（务必保留，禁止重新生成）

## 为什么不能重新生成

Android 只允许**证书相同**的 APK 覆盖升级。早先的构建脚本每跑一次都 `rm -rf build`，
把 keystore 一起删掉再 `keytool` 重建 —— 所以 v1.0 ~ v2.4 每个版本的证书都不一样，
跨版本升级会直接报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，必须先卸载。

**当前设备上安装的 v2.5（versionCode 16）用的就是本目录这一把密钥**，
从这个版本开始必须一直沿用它，不得替换。

## 文件

```
keystore/redguo-debug.keystore    2,666 字节
alias:     androiddebugkey
storepass: android
keypass:   android
```

## 证书指纹（与设备已装 APK、artifacts/v2.5-baseline.apk 一致）

```
DN:     CN=RedGuo Hook, O=Fujiang, C=CN
SHA-256: ED:1A:D4:D4:18:90:99:6B:14:2B:C0:D8:DC:C2:A4:9F:F1:B1:DD:1C:F9:8B:A1:8A:0A:B5:C2:AE:46:2F:4C:03
SHA-1:   A2:15:54:B1:49:C3:53:F3:9C:2A:34:21:07:8F:D5:32:8C:EE:52:20
MD5:     AB:39:93:C9:FF:18:A2:57:69:3B:89:C2:33:BB:FE:39
```

小写形式（便于脚本比对）：
`ed1ad4d41890996b142bc0d8dcc2a49ff1b1dd1cf98ba18a0ab5c2ae462f4c03`

## 校验方法

```bash
keytool -list -v -keystore keystore/redguo-debug.keystore -storepass android \
  | grep -E 'SHA256|SHA1'
```

## 备份位置（三份，缺一不可）

1. `keystore/redguo-debug.keystore`（本目录，随 Git 提交）
2. `/sdcard/Download/hongguo-keystore-backup/redguo-debug.keystore`（设备侧）
3. 构建时自动比对的指纹（见 `build_apk.sh` 的 `EXPECTED_CERT_SHA256`）

> 若本目录密钥丢失：不要生成新密钥。先从上面备份恢复；
> 只有在三份全部丢失且设备未卸载的前提下才需要评估（届时唯一可行路径是
> 让用户卸载重装，会丢失已安装版本的身份连续性）。
