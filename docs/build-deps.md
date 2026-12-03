# 离线构建依赖与可复现构建

源码树不包含 SDK、第三方 JAR 或签名材料，构建脚本也不会下载依赖。本项目不需要 Gradle，也不需要 AAPT：`gen_apk.py` 与 `gen_icon_arsc.py` 直接生成二进制 AndroidManifest、资源表与图标。因此只要有 JDK 17+、Python 3 和三个 JAR，就能在任何 Linux 上构建，包括 ARM64 设备内的 chroot。

## 需要的三个 JAR

| 变量 | 用途 | 要求 |
| --- | --- | --- |
| `ANDROID_JAR` | `javac` 的 classpath，同时作为 D8 的 `--lib` | Android 35 平台的 `platforms/android-35/android.jar` |
| `R8_JAR` | `com.android.tools.r8.D8` 生成 `classes.dex` | 含 D8/R8 的 JAR，例如 `build-tools/35.0.0/lib/d8.jar` |
| `APKSIG_JAR` | `tools/Sign.java` 签名与校验，仅签名模式需要 | 含 `com.android.apksig.ApkSigner` 与 `com.android.apksig.ApkVerifier` |

已验证可用于产出 2.1.1 的离线三件套（SHA-256）：

- `android-35.jar` — `84072541cbb711eff89f7277100ff854929a446dba7ceb1b195c340e0b4fd3cb`
- `d8-r8.jar` — `4733945987ee0a840fafc34080b135259e01678412e07212b23f706334290294`
- `apksig.jar` — `c4f6fdf2148490296f422a7eb37647ea11d1c3b02f1f2349c33ce257f3c29b1f`

三者都是纯 JVM 代码，与 CPU 架构无关，ARM64 设备可直接使用。相反，`build-tools` 里的 `aapt2` 是 x86_64 原生程序，在 ARM 设备上无法运行——本项目不经过它，因此不受影响。

## 用法

标准 SDK 布局（`ANDROID_HOME` 指向 SDK 根目录，也接受 `ANDROID_SDK_ROOT`）：

```sh
export ANDROID_HOME=/path/to/sdk
sh build.sh --unsigned
```

平铺目录（不安装 SDK，只用三个 JAR）：

```sh
L=/path/to/jars
ANDROID_JAR="$L/android-35.jar" R8_JAR="$L/d8-r8.jar" APKSIG_JAR="$L/apksig.jar" \
  WPT_OUTPUT_DIR=/tmp/wpt-build sh build.sh --unsigned
python3 tools/verify_apk.py /tmp/wpt-build/WifiProxyToggle-unsigned.apk
```

去掉 `--unsigned`，并设置 `WPT_KEYSTORE`、`WPT_KEY_ALIAS`、`WPT_STORE_PASSWORD`（`WPT_KEY_PASSWORD` 可留空）即得到已签名 APK。

`build.sh` 开头的三条 `need_file` 分别对应上表三个变量；报 `Missing or unreadable ANDROID_JAR` 时先确认 `ANDROID_HOME` 指向 SDK 根目录而不是某个子目录。

## 可复现性

`gen_apk.py` 把 ZIP 条目时间戳固定为 `2024-01-01 00:00`，不写入构建时间。同一套 JAR、同一份源码、同一签名身份下，重复构建的 APK 字节完全相同：

```
0a12f1f4ed42b63c4ab447047615e425172fbb78148c0701cf96836f4914d470  WifiProxyToggle-unsigned.apk
enc113fe617bf32b36f7d4ed166a48dd2aea58bb35a8dba78d02b3b2be59a913c  WifiProxyToggle.apk（2.1.1 签名版）
```

需要区分两件事：

- **依赖放在哪个目录不影响产物**。`build.sh` 只按变量做 `-cp` / `--lib` 引用，标准 SDK 布局与平铺目录产出一致。
- **依赖的版本会影响产物**。换成另一个版本的 D8 会改变 `classes.dex` 的字节，APK 哈希随之中断。跨机器核对构建结果时请使用同一组 JAR，不要一边用本机 `build-tools` 自带的 D8、一边用离线 JAR。

## 发布包签名

2.1.1 使用 v3 方案签名，证书为自签名：

```
subject : CN=WakeGuard, O=YG
SHA-256 : AB08DE2074DE93A1B7252BF81AE3DEBA6D99367112AEB92C36A7FFD8483EFEDD
scheme  : v1=false v2=false v3=true
```

可用 `apksigner verify --print-certs` 或 apksig 的 `ApkVerifier` 核对。签名私钥不随仓库分发；覆盖升级已有安装必须使用同一签名身份，否则只能卸载重装。

## 附：读取已安装应用的签名

`pm` 只给出 4 字节摘要前缀（例如 `signatures=PackageSignatures{… signatures:[6c83b550]}`），完整证书需从 APK 读取：

```sh
pm path com.eta.wifiproxy
cp "$(pm path com.eta.wifiproxy | sed 's/package://')" /tmp/x.apk
```

带 v1 签名的 APK 可直接 `keytool -printcert -jarfile x.apk`；v2/v3 需用 apksig 的 `ApkVerifier`。私钥无法从 APK 反推，APK 内只有公钥与签名值。
