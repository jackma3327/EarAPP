# 原声·本地版（yssound-local-lite）

基于对 `air.apk`（原声 v2.0.0，`com.yscoco.yssound`）的逆向分析重建的**纯本地、无远控、无网络**的耳机连接与按键修改工程。

> 完整逆向证据、冲突点与替代方案见 [ANALYSIS.md](ANALYSIS.md)；REA 证据台账（Evidence ID 与关键观测）见 [evidence/rea-evidence-summary.json](evidence/rea-evidence-summary.json)。

## 包含什么

- 耳机连接：已配对经典蓝牙 SPP 连接 + 附近 BLE GATT 扫描/连接
- 耳机按键修改：左/右耳 × 单击/双击/三击/长按 → 本地动作映射，持久化到本机并写入耳机
- 本地媒体按键监听
- **不包含**：INTERNET 及任何网络权限、远端服务器地址、远端指令、推送/统计/AI 云服务、Service/Provider、第三方 SDK

## 权限模型

`local` 风味只声明 6 项蓝牙相关权限，并在启动时用**自定义说明框 + 系统授权框**申请运行时权限
（实现见 `BluetoothPermissions.kt` 与 `MainActivity.requestBluetoothPermissions()`）：

| 系统版本 | 申请的运行时权限 | 系统弹窗 |
|---|---|---|
| Android 12+（API 31+） | `BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT` | 「附近的设备」 |
| Android 6~11（API 23~30） | `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION` | 「位置信息」（BLE 扫描必需） |

- 只会申请**当前 APK 实际声明过**的权限，因此 `zeroPermission` 风味永远不弹任何授权框。
- 拒绝授权时应用不会崩溃，只在状态栏提示「无法连接耳机 / 无法写入按键配置」；
  若被永久拒绝，会引导用户到系统应用设置页手动开启。
- 蓝牙未开启时会提示并提供「开启蓝牙」入口。
- **始终不申请**：网络、后台定位、相机、麦克风、通讯录、电话、通知、开机自启、悬浮窗、安装 APK。

## 两种构建风味

| 风味 | 权限声明 | 运行时授权弹窗 | 耳机连接/按键写入 | 适用场景 |
|---|---|---|---|---|
| `local`（推荐） | 仅 6 项最小蓝牙相关权限 | 有（附近的设备 / 位置信息） | 完整支持 | 真正可用 |
| `zeroPermission` | 0 项 | 无（未声明任何权限，不会申请） | 不支持（仅本地媒体按键监听） | 严格零权限验证 / 冲突边界演示 |

## 本地构建

```bash
./gradlew assembleDebug
# 产物：
# app/build/outputs/apk/local/debug/app-local-debug.apk
# app/build/outputs/apk/zeroPermission/debug/app-zeroPermission-debug.apk
```

## GitHub Actions 构建

将该目录作为独立仓库推送到 GitHub 即可（已包含 `gradlew`、`gradle-wrapper.jar`、`.github/workflows/build-apk.yml`）。在 Actions 页面下载 `yssound-local-apks` 产物即可安装。

CI 会自动执行 `scripts/verify_manifest.py`，检查合并后的 Manifest 与源码：只允许蓝牙/附近设备白名单权限（`BLUETOOTH*`、`ACCESS_FINE/COARSE_LOCATION`），禁止任何网络、远控、后台 Service/Provider 与第三方推送依赖。

## 签名与覆盖安装（重要）

默认情况下，GitHub Actions 每次运行都会生成**新的 debug 密钥**，因此新 APK 与设备上已安装版本的签名不同，会报：

```
[INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package com.yscoco.yssound.local signatures do not match newer version]
```

两种处理方式：

1. **临时**：先卸载设备上的旧版本再安装（`adb uninstall com.yscoco.yssound.local`），本地保存的按键映射会丢失。
2. **推荐**：在仓库配置固定签名密钥，之后每次构建都可直接覆盖升级。
   ```bash
   keytool -genkeypair -v -keystore earapp.jks -keyalg RSA -keysize 2048 -validity 10000 \
     -alias earapp -storepass <STORE_PASS> -keypass <KEY_PASS> \
     -dname "CN=EarAPP, OU=Local, O=Local, L=NA, S=NA, C=CN"
   base64 -i earapp.jks | pbcopy   # 复制为 KEYSTORE_BASE64
   ```
   在 GitHub 仓库 `Settings → Secrets and variables → Actions` 添加四个 Secret：
   `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`。
   工作流会自动解码并注入 `ORG_GRADLE_PROJECT_keystorePath` 等属性，`app/build.gradle.kts` 检测到后 debug/release 均使用该密钥签名。

## 适配真实耳机

默认协议为**「原声 SPP 帧」**，帧结构与命令字节取自真机 logcat 抓包（详见 [ANALYSIS.md 第 7 节](ANALYSIS.md)），
已在 `Double Tune-C1 Air` 上完成「写入 → 读回校验 → 还原」闭环验证：

```
帧结构：[seq(1)] [cmd(1)] [dir(1)] [0x00(1)] [len(1)] [payload(len)]
dir：01=App→耳机  02=耳机→App  03=耳机主动通知

读取按键表  TX  xx 27 01 00 02 05 00
按键表响应  RX  xx 27 02 00 1A 05 18 (keyId 01 funcId) × 8
设置按键    TX  xx 22 01 00 03 keyId 01 funcId
设置回显    RX  xx 22 02 00 03 keyId 01 funcId
电量通知    RX  xx 28 03 00 04 01 02 LL RR
```

- 通道：SPP `00001101-0000-1000-8000-00805F9B34FB`
- keyId（左右耳交错）：左耳 单击=1 双击=3 三击=5 长按=7；右耳 单击=2 双击=4 三击=6 长按=8
- funcId（已对 8 个手势全部真机标定，**全局统一**）：
  `0=无作用`、`7=播放/暂停`、`3=上一曲`、`4=下一曲`、`5=音量加`、`6=音量减`、`2=语音助手`、`8=游戏模式`
- 本机型每个手势只开放上述 8 项动作；接听、挂断、ANC切换、拍照、功能锁定、回拨不支持
- 另保留伍奇 CLI（`23 23 … 40 40`）/ 伍奇 Pack（`D0 D2 C5 C2 …`）/ QCY 帧 / 直写特征四种兼容模式，
  以及 moduleID / msgID / QCY cmd / 自定义十六进制负载输入和「探测 msgID」，用于其它机型。

使用建议：先「选择已配对耳机」→「读取耳机按键表」确认当前配置 → 选耳机侧 + 手势 + 动作 → 「写入耳机按键配置」。

## 说明

本工程不覆盖原始 `air.apk`；重建原因是原 APK 业务代码被百度加固加密，无法在保持原功能的前提下对原包做精确裁剪。
