# WiFiProxyToggle（WiFi代理设置）

<img src="docs/icon.png" alt="WiFiProxyToggle 图标" width="96" height="96">

一个在已 Root 的 Android 设备上切换手动 HTTP 代理的小工具。源码版本 **2.1.2**（`versionCode=5`，包名 `com.eta.wifiproxy`）；最低 Android 13 / API 33，目标 API 35。构建和单元测试均不需要手机或 Root。

## 使用与适用范围

在应用内选择「仅当前 Wi-Fi」或「系统全局」，填写代理主机及端口，再选择开启或关闭。切换范围本身不写设置。主机支持 IPv4、IPv6 和 DNS 名称，端口范围 1–65535。此工具修改代理设置，不提供代理服务器或 VPN。

- **仅当前 Wi-Fi**：针对当前机主用户连接的、已保存的普通 Wi-Fi，按网络记录及恢复原代理；没有恢复记录时只清除手动代理，不清 PAC。该模式依赖系统 Wi-Fi 的非公开接口；ROM、Android 版本或网络类型不兼容时可能无法使用，不会自动改用全局模式。
- **系统全局**：保存并修改系统全局代理设置，关闭时优先恢复原快照。全局代理可能优先于单网络设置。
- 界面按配置读回结果报告状态，不验证上游代理是否可达，也不保证所有应用遵守代理。代理开启并读回确认后会显示常驻通知，注明作用范围与代理详情；关闭并确认后撤下。Android 13+ 需要通知权限，拒绝权限不影响代理操作。输入和恢复所需的状态保存在应用私有数据中；源码不包含任何设备的设置导出。

## 快速上手

1. 在已 Root 的 Android 13 或更新的设备上安装签名 APK，首次操作时在 Root 管理器中确认授权。
2. 只想改目前使用的无线网络，就选「仅当前 Wi-Fi」；想改整台设备，就选「系统全局」。输入自己的代理地址和端口，点「开启代理」。
3. 在同一作用范围点「关闭并恢复」。如果全局代理开启后又由别的工具改过，应用仍会尝试恢复最初快照，请先核对设置。

更多变更见 [更新记录](CHANGELOG.md)，提交问题或补丁前请阅读 [贡献指南](CONTRIBUTING.md)。

## 本地单元测试

在 Linux 上用 **JDK 17 或更高版本**（`java` 和 `javac` 在 `PATH` 中）运行：

```sh
sh tools/test.sh
```

测试在临时目录中运行，退出时自动清理，不使用手机或 Android SDK。全局状态读取测试用本地 `settings` 替身覆盖首尾空值、单项失败、行数不符和输出截断，验证读取失败时不写设置、不保存快照。

2.1.2 的离线验证结果：`ProxyCoreTest` 17/17、`WifiScopeTest` 24/24、`SnapshotReadTest` 28/28。

## 构建 APK

准备 Linux、POSIX `sh`、`mktemp` 等常用命令、JDK 17+、Python 3，以及已安装的 Android SDK。建议使用 **Platform 35 + Build Tools 35.0.0**。源码树不包含 SDK、第三方 JAR、签名材料或编译好的 APK；构建脚本不会下载依赖。

如果使用标准 SDK 布局，将 `ANDROID_HOME` 指向本机 SDK（也接受 `ANDROID_SDK_ROOT`）。没有签名材料也可先构建检查：

```sh
# 假设 ANDROID_HOME 已经设置
sh build.sh --unsigned
python3 tools/verify_apk.py build/WifiProxyToggle-unsigned.apk
```

默认用 `$ANDROID_HOME/platforms/android-35/android.jar`、`$ANDROID_HOME/build-tools/35.0.0/lib/d8.jar` 和同一 `lib` 下的 `apksigner.jar`。可用 `ANDROID_BUILD_TOOLS_VERSION` 更换已安装的版本，或用 `ANDROID_BUILD_TOOLS_DIR` 指定工具目录。非标准布局可逐一覆盖：

| 变量 | 指向 |
| --- | --- |
| `ANDROID_JAR` | Android 平台 API 的 `android.jar` |
| `R8_JAR` | 含 `com.android.tools.r8.D8` 的 D8/R8 JAR |
| `APKSIG_JAR` | 含 `com.android.apksig.ApkSigner` 和 `ApkVerifier` 的 JAR；仅签名时必需 |
| `WPT_OUTPUT_DIR` | 可选输出目录，默认项目内的 `build/` |

无参数运行 `sh build.sh` 会生成已签名包。需要在仓库外自行准备 **JKS 或 PKCS#12** 签名库及带 X.509 证书的私钥条目。示例（在项目目录内的 **Bash** 中执行）：

```bash
(
  set +x
  read -r -p '签名库绝对路径：' WPT_KEYSTORE
  read -r -p '条目别名：' WPT_KEY_ALIAS
  read -rs -p '签名库口令：' WPT_STORE_PASSWORD; printf '\n'
  read -rs -p '条目口令（与库相同则留空）：' WPT_KEY_PASSWORD; printf '\n'
  export WPT_KEYSTORE WPT_KEY_ALIAS WPT_STORE_PASSWORD WPT_KEY_PASSWORD
  sh build.sh
)
```

也可由 CI 的秘密变量注入以上配置。不要把值写进源码、命令行参数或仓库。脚本仅把签名环境变量传给签名器；其命令行只有输入、输出 APK 路径。`WPT_KEY_PASSWORD` 未设置或为空时使用库口令。覆盖更新既有安装须使用兼容的签名身份；临时签名不等于正式发布签名。

构建会运行单元测试，执行 D8，生成二进制清单与资源表，并检查 APK 内部结构和对齐。签名模式还会用 apksig 验证 APK。所有检查通过后才替换对应目标：`build/WifiProxyToggle.apk`（已签名）或 `build/WifiProxyToggle-unsigned.apk`（未签名，不可直接安装）。构建不安装或启动应用。

### 不安装 SDK 的离线构建

只需三个 JAR（Android 35 平台 `android.jar`、含 `com.android.tools.r8.D8` 的 D8/R8 JAR、含 `com.android.apksig.ApkSigner` 的 apksig JAR）、JDK 17+ 与 Python 3，不需要 SDK 平台目录、build-tools 可执行文件、AAPT 或 Gradle。把三个 JAR 放在任意目录，用 `ANDROID_JAR`、`R8_JAR`、`APKSIG_JAR` 指向它们即可；构建脚本不会下载任何依赖。三个文件的 SHA-256、依赖版本对可复现性的影响，以及发布包签名指纹见 [docs/build-deps.md](docs/build-deps.md)。

## 源码导览

- `src/com/eta/wifiproxy/`：界面、输入与状态模型、全局/单 Wi-Fi 设置仓库、Wi-Fi 系统桥及 Root 命令封装。
- `tests/` 与 `tools/test.sh`：纯 JVM 测试及入口。
- `gen_apk.py`：生成实际写入 APK 的二进制 AndroidManifest 并组包。根目录 `AndroidManifest.xml` 是可读对照，并非由脚本自动编译；变更包名、版本或组件时请同步两者。
- `gen_icon_arsc.py` 与 `res/drawable/`：构建图标资源表及实际入包的 mdpi、xxxhdpi 两档图标；其他密度由 Android 缩放。
- `build.sh`、`tools/Sign.java`、`tools/verify_apk.py`：串联构建、可选签名及结构检查；不依赖 Gradle 或 AAPT。

## 许可证

源码与文档使用 [MIT 许可证](LICENSE)。随项目展示的应用图标不单独授予 MIT 许可。
