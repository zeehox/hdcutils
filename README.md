# 鸿蒙HDC助手（hdcutils）

装在 Android 手机上的 hdc 工具：通过无线调试连接 HarmonyOS 手机，查 UDID、给 `.hap` / `.hsp` 做调试签名并安装，不需要电脑。

下载与完整教程（安卓手机获取鸿蒙 UDID、签名安装、常见问题）：<https://zeehox.github.io/hdcutils/>

## 功能

- 获取 UDID：用于在 AppGallery Connect「设备管理」中登记设备。
- 签名并安装：登录自己的华为开发者账号，自动申请调试证书和 Profile，签名后通过 `hdc install` 安装。
- 直接安装：已签名的包不重新签名，直接安装。未签名的包会被系统拒绝。

## 构建

依赖：Android SDK、NDK、CMake、Ninja、Perl（编译 OpenSSL 用）。

```bash
git clone --recursive git@github.com:zeehox/hdcutils.git
cd hdcutils

# 交叉编译 hdc 和 hap-sign-tool，输出到 app/src/main/jniLibs/<abi>/
# 首次运行会自动下载 OpenSSL 3.0.15 源码到 third_party/openssl
native/build_android.sh            # 默认 arm64-v8a armeabi-v7a

./gradlew assembleDebug
```

Release 签名：在仓库根目录放 `keystore.properties`（`storeFile`、`storePassword`、`keyAlias`、`keyPassword`），再执行 `./gradlew assembleRelease`。没有这个文件时 release 包不签名。

## 目录

| 路径 | 说明 |
|---|---|
| `app/` | Android App（Kotlin + Jetpack Compose） |
| `native/` | hdc / hap-sign-tool 的 CMake 构建脚本 |
| `third_party/` | OpenHarmony hdc、hapsigner 及其依赖（submodule） |
| `tools/` | 调试华为开发者接口用的 Python 脚本 |
| `docs/` | GitHub Pages 下载页 |

## 致谢

- [OpenHarmony developtools_hdc](https://gitee.com/openharmony/developtools_hdc)
- [OpenHarmony developtools_hapsigner](https://gitee.com/openharmony/developtools_hapsigner)
- [likuai2010/auto-installer](https://github.com/likuai2010/auto-installer)、[guantw/HapSign](https://github.com/guantw/HapSign)：自动签名流程参考

开发者：arter · arterforyou1206@gmail.com
