# 原声·本地版（yssound-local-lite）

基于对 `air.apk`（原声 v2.0.0，`com.yscoco.yssound`）的逆向分析重建的**纯本地、无远控、无权限申请弹窗**的耳机连接与按键修改工程。

> 完整逆向证据、冲突点与替代方案见 [ANALYSIS.md](ANALYSIS.md)；REA 证据台账（Evidence ID 与关键观测）见 [evidence/rea-evidence-summary.json](evidence/rea-evidence-summary.json)。

## 包含什么

- 耳机连接：已配对经典蓝牙 SPP 连接 + 附近 BLE GATT 扫描/连接
- 耳机按键修改：左/右耳 × 单击/双击/三击/长按 → 本地动作映射，持久化到本机并写入耳机
- 本地媒体按键监听（无任何权限）
- **不包含**：INTERNET 及任何网络权限、远端服务器地址、远端指令、推送/统计/AI 云服务、Service/Provider、第三方 SDK、权限申请弹窗与 `requestPermissions` 调用

## 两种构建风味

| 风味 | 权限声明 | 耳机连接/按键写入 | 适用场景 |
|---|---|---|---|
| `local`（推荐） | 仅 6 项最小蓝牙相关权限 | 完整支持 | 真正可用；Android 12+ 系统蓝牙授权弹窗不可避免 |
| `zeroPermission` | 0 项 | 不支持（仅本地媒体按键监听） | 严格零权限验证 / 冲突边界演示 |

## 本地构建

```bash
./gradlew assembleDebug
# 产物：
# app/build/outputs/apk/local/debug/app-local-debug.apk
# app/build/outputs/apk/zeroPermission/debug/app-zeroPermission-debug.apk
```

## GitHub Actions 构建

将该目录作为独立仓库推送到 GitHub 即可（已包含 `gradlew`、`gradle-wrapper.jar`、`.github/workflows/build-apk.yml`）。在 Actions 页面下载 `yssound-local-apks` 产物即可安装。

CI 会自动执行 `scripts/verify_manifest.py`，检查合并后的 Manifest 与源码中不存在禁止权限、网络/远控依赖和后台服务组件。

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

## 适配真实耳机（伍奇 Wuqi CLI 协议已实现）

协议常量与帧结构来自 `air.apk` 内未加密的 `org.wuqi.android.sdk.cli.*`（详见 [ANALYSIS.md 第 6 节](ANALYSIS.md)）：

- 默认通道：SPP `00007033-…`；BLE Service `00007033-…`、写 `00001001-…`、通知 `00001002-…`
- 协议模式：伍奇 CLI（`23 23 … 40 40`）/ 伍奇 Pack（`D0 D2 C5 C2 …`）/ QCY 帧（`FF len cmd plen …`）/ 直写特征（`[keyId, funcId]`）
- 按键表：左耳 单击=1 双击=3 三击=5 长按=7；右耳 单击=2 双击=4 三击=6 长按=8；动作 funcId 0/1/2/3/4/5/6/7/8/9/11
- **msgID 未知**：SDK 的 `AppCLIMsgID` 只有枚举名无数值，实际命令号在加密业务代码里。界面提供 moduleID / msgID / QCY cmd / 自定义负载输入，以及**「探测 msgID」**（按范围逐个发送空负载 CLI 帧并解析耳机响应），用于在真机上确定正确的命令号。

使用建议：先「选择已配对耳机」→「读取 BLE 服务」确认 UUID → 「探测 msgID」观察哪些 msgID 有响应 → 填写正确的 msgID 后「写入耳机按键配置」。

## 说明

本工程不覆盖原始 `air.apk`；重建原因是原 APK 业务代码被百度加固加密，无法在保持原功能的前提下对原包做精确裁剪。
