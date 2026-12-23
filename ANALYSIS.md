# air.apk 逆向分析与权限/远控移除冲突说明

## 0. REA（reverse-engineer-anything）证据台账

本次分析使用 REA CLI（`rea@6.5.0`）执行，目标为 `air.apk`，SHA-256 `56f127b5a9b4d101d538ec1f452a55485ada7f48bedc98a2099f4530c606f0f0`。

| REA 操作 | Evidence ID | 结论（observed / inferred） |
|---|---|---|
| `identify-flutter-build` | `ev_1b1e129e72ad7f3039269003740c0cfb4c264ed0913af7b44c49850404dc97ae` | `flutter_detected=false`，coverage=complete（纯原生 Android 应用） |
| `inspect-artifact` | `ev_6aee2028a0945c856e4b501996341e64bd92bca2cb47a6fb41a552d60568db72` | 归档清单完整、完整性校验通过（`hash_status=verified`，无 integrity_contradictions） |
| `inventory_artifact`（子步骤） | `ev_cc26ca36fe3707fa5209e8c4422339d174c1e2a3f1c098d000d3d6940c6f2c82` | 5391 节点 / 5668 出现 / 5667 边 |
| `project-android-application-graph` | `ev_9f547d361f7748c6b2b3eb563816743d45606898052859acc6c858cb69c3c7b4` | 1 个 Manifest、1 个 `resources.arsc`、**17 个 DEX**（8 个 `classes*.dex` + 9 个 `assets/baiduprotect*.dex`）、**187 个原生库**、20 个 JS 资源、签名 `META-INF/YS.RSA`；运行族 `dalvik-art / javascript / native`；3179 个 JNI 桥接候选（路径推断，非解码声明） |

REA 明确给出的限制（与本报告结论一致）：**Manifest、资源、签名与字节码语义需要专用 Android provider（JADX）**，当前本机缺少 JDK，`REA_JADX_MCP_JAR` 无法启用，因此 `inspect_android_package` / `search_android_classes` 返回 `capability_unavailable`；第 1–3 节的 Manifest 与 DEX 结论来自本机 AXML/DEX 只读解析，并标注了「加密业务 DEX 不可见」的边界。

## 1. 目标 APK 身份

| 项目 | 观测值 | 来源 |
|---|---|---|
| 应用名称 | 原声（Original Sound） | 小米应用商店 / Google Play |
| 包名 | `com.yscoco.yssound` | `AndroidManifest.xml`（AXML 解析） |
| 版本 | `2.0.0`（versionName），AGP `8.13.0` | Manifest + `META-INF/com/android/build/gradle/app-metadata.properties` |
| 开发商 | 深圳市原上科技技术有限公司 | 应用商店页面 |
| 构建 Git 修订 | `37c1c6a199a4e5dbc1a4e7c79f9dc2c049bc2163` | `META-INF/version-control-info.textproto` |
| 加固 | 百度加固（Baidu AppProtect） | `com.sagittarius.v6.StubApplication`、`libbaiduprotect.so`、`assets/baiduprotect1..8.jar` |
| 大小 | 337 MB，8 个 `classes*.dex`，arm64 + armeabi-v7a | APK 条目清单 |

**关键事实：可获取的项目代码范围有限。** 本 APK 的业务代码（Activity / Service / 远控与权限逻辑）被百度加固加密存放在 `assets/baiduprotect1..8.jar`（文件头 `32 0A ...`，非标准 ZIP/DEX），运行时由 `libbaiduprotect.so` 解密加载；公开代码仓库中未检索到 `com.yscoco.yssound` 的源码。因此本次分析基于可直接读取的：Manifest、未加固的壳与第三方 SDK DEX、资源表、assets 配置、原生库符号及公开应用描述。

## 2. 权限声明与校验/弹窗相关证据

Manifest 共声明 **47 项 `uses-permission`**，其中与本次目标冲突或属于过度申请的有：

- 蓝牙类：`BLUETOOTH`、`BLUETOOTH_ADMIN`、`BLUETOOTH_SCAN`、`BLUETOOTH_CONNECT`
- 网络类：`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`CHANGE_NETWORK_STATE`、`CHANGE_WIFI_STATE`
- 隐私/系统类：`ACCESS_FINE_LOCATION`、`ACCESS_COARSE_LOCATION`、`CAMERA`、`RECORD_AUDIO`、`READ_PHONE_STATE`、`POST_NOTIFICATIONS`、`REQUEST_INSTALL_PACKAGES`、`SYSTEM_ALERT_WINDOW`、`GET_TASKS`、`RECEIVE_BOOT_COMPLETED`、`FOREGROUND_SERVICE*`、`READ/WRITE_EXTERNAL_STORAGE`
- 厂商推送与统计类：小米 / 华为 / OPPO / vivo / 荣耀 / Firebase / Umeng / Bugly 相关权限

可见 DEX 中还存在 `Lorg/wuqi/android/core/bluetooth/BluetoothUtil$BluetoothPermission;` 等蓝牙权限校验类，以及应用商店明确提示「蓝牙权限：确保 APP 已获取发现附近蓝牙设备、连接到已配对的蓝牙设备，安卓需额外开启定位权限」——说明运行时存在权限申请与校验流程（位于加密业务 DEX 中，无法直接逐行定位）。

## 3. 远控与远程服务器连接证据

### 3.1 硬编码远端地址（可见 DEX 字符串）
- `http://10.38.162.35:9085`：硬编码内网服务器地址
- `https://yumao.puata.info/cc_info`：外部配置下发端点
- 170+ 第三方网络端点：Umeng（`msg.umengcloud.com`、`ulogs.umeng.com`…）、Bugly（`android.bugly.qq.com`）、百度地图（`api.map.baidu.com`）、讯飞星火（`SparkChain`）、Azure Speech（`cognitiveservices.azure.com`）、Agora RTC、Firebase、各厂商推送服务

### 3.2 未加密 H5 资源中的实时远端通道（可读源码级证据）
`assets/ui/aidemo/assets/index-BhQYyNAs.js`（未加密，44 KB）内置多套环境切换的服务器地址与鉴权逻辑：

- 语音代理 WebSocket：`wss://voice-proxy-online.derror.com/xiaozhi/v1/`、`wss://voice-proxy-sandbox.derror.com/xiaozhi/v1/`、`wss://voice-proxy-dev.derror.com/xiaozhi/v1/`、`ws://dev1.derror.com:8109/xiaozhi/v1/`、`ws://127.0.0.1:8109/xiaozhi/v1/`
- 设备 REST API：`https://device-api-online.derror.com/api`、`https://device-api-sandbox.derror.com/api`
- 鉴权与远端接口：`/api/translator/auth/token`、`/api/translator/audio/speak`、`/api/translator/language/options`、`/api/translator/scenario/generate`、`/api/translator/scenario/sentence/evaluate`、`/api/translator/word/detail`，请求头使用 `Authorization: Bearer`，本地持久化 `access_token`
- 华为 GRS 路由服务（`assets/grs_sdk_server_config.json`）：`https://grs.dbankcloud.com`、`.cn`、`.asia`、`.eu`、`grs.platform.dbankcloud.ru`

这属于典型的**远端指令 / 服务器通信链路**（语音实时通道 + 设备云 API + token 鉴权），在修改版中需整体移除。

### 3.3 Manifest 中的远端/后台组件（节选）
- 推送与下发：`com.umeng.message.component.*`、`com.xiaomi.push.service.XMPushService`、`com.huawei.hms.support.api.push.service.HmsMsgService`、`com.vivo.push.sdk.service.CommandClientService`、`com.google.firebase.messaging.FirebaseMessagingService`、`org.android.agoo.*`
- 远端 AI/音频服务：`com.yscoco.ai.service.AIChatBgService`、`AiCallRecordService`、`DeviceRecordLiveService`、`MultimodalAIChatBgService`、`FreeTalkBgService`、`CallTransFloatWindowService`、`FloatingWindowService`
- 其他：`com.baidu.location.f`（`:remote` 进程）、`io.agora.rtc2.extensions.MediaProjectionMgr$LocalScreenSharingService`

### 3.4 对应原生库（lib/arm64-v8a）
`libagora-rtc-sdk.so`（28 MB）、`libBaiduMapSDK_map_v9_0_0.so`（18 MB）、`libMicrosoft.CognitiveServices.Speech.core.so`（8.3 MB）、`libSparkChain.so`（6.2 MB）、`libAIKIT.so`（3.5 MB）、`libBugly_Native.so`、`libkey_jni.so`（`com.yscoco.ai.constant.Key`：AppId / AppSecret / ServiceKey）、`libbaiduprotect.so`。

### 3.5 耳机连接与按键修改证据（必须保留）
- `org.wuqi.android.core.bluetooth.*`：BLE / SPP 扫描、连接、通信框架（`BLEManager`、`SPPManager`、`BluetoothModeBle`、`BluetoothModeSpp`、`ProtocolUtils`）
- `libjl_bluetooth.so`、`libjl_auth.so`、`libjl_ota_auth.so`（`com.jieli.jl_bt_ota`）：杰理蓝牙/OTA 协议栈
- Manifest Activity：`KeySettingActivity`、`SleepKeySettingActivity`、`DeviceActivity`、`SearchActivity`、`TypeCEarbudsDeviceActivity`、`HomeActivity`
- 应用公开说明：单击/双击/三击/长按 → 暂停播放、关闭、上一首等按键自定义；需通过手机与耳机间的蓝牙链路把配置写入耳机。

## 4. 冲突点、影响范围与最小可行替代方案

### 冲突 1（硬冲突）：移除全部蓝牙权限 vs 保留耳机连接与按键写入
- **冲突点**：Android 12（API 31）起，`BluetoothAdapter.getBondedDevices()`、`BluetoothDevice.createRfcommSocketToServiceRecord()`、`connectGatt()`、BLE 扫描均强制要求 `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` 运行时权限；Android 6–11 的 BLE 扫描还需要 `ACCESS_FINE_LOCATION`。Manifest 中删除这些权限后，连接 API 直接抛出 `SecurityException`，无法发现、配对或连接耳机，更无法向耳机写入按键配置。
- **影响范围**：`local` 风味下耳机搜索、连接、电量/降噪/EQ/按键写入全部失效；仅系统媒体按键广播（如 `KEYCODE_HEADSETHOOK`）可在无任何蓝牙权限时接收，但**它只能感知按键事件，不能改写耳机内部按键映射**。
- **最小可行替代方案**：
  1. 移除全部非蓝牙权限（网络、定位长期、相机、麦克风、电话、存储、通知、安装、悬浮窗、开机自启、厂商推送等），并删除所有 `requestPermissions` / 自定义权限弹窗 / 权限提示校验逻辑；
  2. 仅保留 6 项最小蓝牙权限（`BLUETOOTH`、`BLUETOOTH_ADMIN`、`BLUETOOTH_SCAN`、`BLUETOOTH_CONNECT`，以及 `maxSdkVersion=30` 的 `ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION`）；
  3. Android 12+ 的蓝牙授权弹窗由**操作系统在调用蓝牙 API 时弹出**，任何第三方应用都无法绕过且不弹窗——这是平台安全边界，不是代码可移除项；
  4. 若必须「0 项权限声明」，使用 `zeroPermission` 风味：完全无权限、无蓝牙连接、无耳机按键写入，仅保留本地媒体按键监听与本地映射偏好，不能替代原功能。

### 冲突 2：移除 `INTERNET` 与网络依赖 vs 原应用的云/AI 功能
- **冲突点**：原应用的 AI 录音转写、会议纪要、全场景翻译、AI 智能体、OTA 远端升级、账号登录均依赖网络与远端服务。
- **影响范围**：按本次目标，这些功能必须整体移除，不影响耳机本地连接与按键修改。
- **替代方案**：仅保留离线本地能力（SharedPreferences 保存按键映射、本地媒体按键监听、本地蓝牙写入），UI 与代码无任何网络调用。

### 冲突 3：加固业务 DEX 无法做「精确外科手术式」裁剪
- **冲突点**：真实业务代码加密于 `assets/baiduprotect*.jar`，无法在不解固的前提下逐行删除权限弹窗/远控指令并重新签名原 APK；仅删 Manifest 权限会同时破坏蓝牙与启动流程，且远控代码仍留在加密包内。
- **影响范围**：无法基于原 APK 产出「仅删除权限和远控」的可用修改版。
- **最小可行替代方案**：本目录提供**干净重建的本地版工程**（`yssound-local-lite`）：
  - 零网络/零远控/零第三方 SDK/零 Service/Provider；
  - 保留耳机连接（SPP + BLE GATT）与按键配置写入主流程；
  - 提供通用按键配置帧与可配置 UUID（杰理/伍奇私有协议字节需按具体耳机固件替换 `KeyMapping.buildPacket()`）；
  - 通过 GitHub Actions 直接构建出可安装 APK。

## 5. 交付物与构建

- 目录：`yssound-local-lite/`（不覆盖原 `air.apk`）
- 风味：
  - `local`：仅最小蓝牙权限 + 完整耳机连接/按键写入流程（**推荐**）
  - `zeroPermission`：严格零权限，仅本地媒体按键监听（用于验证冲突边界）
- CI：`.github/workflows/build-apk.yml` 在 push 时构建两个 APK 并运行 `scripts/verify_manifest.py` 守卫，确保无禁止权限、无网络/远控代码与组件。

## 6. 耳机通信协议逆向（伍奇 Wuqi CLI，本工程已实现）

### 6.1 证据来源与方法
- REA `inspect-artifact` / `project-android-application-graph` 定位到 `classes8.dex` 内含 **224 个未加密的 `org.wuqi.android.*` 类**（伍奇芯片 SDK）。
- 使用 androguard（纯 Python DEX 解析 + DAD 反编译）读取 `UUIDValue`、`UUIDDefines`、`CLIConsts`、`CLIPackConsts`、`CLIHeader`、`CLIPacketHeader`、`CLIProcessor`、`CommonFuns`、`ByteUtil`、`CliUtils`，还原出完整帧结构与 CRC 算法。
- REA 的 JADX provider 因本机无 JDK 未能启用；该部分结论为 **静态反编译观测**，未做运行时验证。

### 6.2 通道 UUID（`org.wuqi.android.core.base.UUIDValue`）
| 用途 | UUID |
|---|---|
| BLE CLI Service | `00007033-0000-1000-8000-00805F9B34FB` |
| BLE CLI 写（Wuqi） | `00001001-…`（备选 `00002001-…`） |
| BLE CLI 通知/指示 | `00001002-…`（备选 `00002002-…`） |
| SPP CLI | `00007033-0000-1000-8000-00805F9B34FB`（2093 方案为 `00001101-…`） |
| SPP OTA / Dump / Record | `00007034` / `00007035` / `00002024` |
| CCCD | `00002902-…` |

> 之前实测「SPP 1101 能连上但无 ACK」正是因为使用了通用 SPP UUID；伍奇 CLI 通道应为 `00007033-…`。

### 6.3 帧结构（`CLIProcessor`）
**CLI 帧**（`createSendMsg`，多字节字段均为小端）：
```
23 23 | moduleID(2) | crc16(2) | msgID(2) | control(1) | reserved(1) | len(2) | sn(2) | payload | 40 40
```
- `crc16 = CRC32(payload) >> 16`（`CommonFuns.ffGetCrc16`）
- `len = payload.size`，默认 `control=1`、`reserved=0`
- `startByte=0x23`×2、`endByte=0x40`×2（`CLIConsts`）

**Pack 帧**（`createPackSendMsg`）：
```
D0 D2 C5 C2 | version(1) | packLen(2) | type(1) | frameControl(1) | sn(2) | hec(1) | payload | FCS(4)
```
- `syncWords = D0 D2 C5 C2`；`hec = Crc8([version, packLen(2), type, frameControl, sn(2)])`（多项式 0x5E，初值 0xFF，结果异或 0xFF）
- `FCS = CRC32(packHeader + payload)`，4 字节小端

**CRC**：`ffGetCrc32` 为标准 CRC-32（表为 0xEDB88320 反射表，初值 0xFFFFFFFF，结果取反），已与 zlib 交叉验证一致。

### 6.4 按键（触控）映射表
来源：公开逆向项目 QCYbutMOD（面向伍奇 WQ7033/WQ7034 芯片），与本 APK 的伍奇 SDK 同源。

- keyId：左耳 单击=1、双击=3、三击=5、长按=7；右耳 单击=2、双击=4、三击=6、长按=8
- funcId：0 无动作、1 播放/暂停、2 上一曲、3 下一曲、4 语音助手、5 音量+、6 音量-、7 游戏模式、8 接听、9 拒接、11 ANC/通透切换
- 负载：`[keyId, funcId]`（2 字节）；亦可使用 QCY 帧 `FF 04 2B 02 keyId funcId`（cmdId 0x2B）

### 6.5 仍未知项与工程内解决方式
- `AppCLIMsgID`（含 `APP_CLI_MSGID_SET_CUSTOMIZED_KEY`、`APP_CLI_MSGID_GET_CUSTOMIZED_KEY`、`APP_CLI_MSG_ID_GET_TOUCH_KEY_INFO`）在 SDK 中**只有枚举名、没有数值**，实际 msgID/moduleID 由加密业务代码传入，静态不可见。
- 因此本工程实现了 4 种协议模式（伍奇 CLI / 伍奇 Pack / QCY 帧 / 直写特征）、可编辑的 moduleID、msgID、QCY cmd、自定义十六进制负载，以及**「探测 msgID」**功能：按范围逐个发送空负载 CLI 帧并解析/展示耳机响应，用于在真机上确定正确的命令号。
- 响应解析支持 CLI（`23 23 …`）、Pack（`D0 D2 C5 C2 …`）、QCY（`FF len cmd plen …`）三种帧，并在界面「耳机响应」区域显示解析结果。

## 7. 真机抓到的「原声」SPP 私有协议（本工程已按此实现）

来源：在设备 2308CPXD0C 上运行原版 `air.apk`，连接 `Double Tune-C1 Air`，进入「按键设置」修改并保存一次按键映射，
同时用 `adb logcat` 抓取 `SDKUtils`（`com.yscoco.yssound.other.sdk.SDKUtils$11.onWriteData / onReceiveData`）打印的原始帧。
共捕获 36 条事件、25 条数据帧，**全部帧长度自洽**。

### 7.1 帧结构
```
[seq(1)] [cmd(1)] [dir(1)] [flags=0x00(1)] [len(1)] [payload(len)]
```
- `dir`：`0x01` = App→耳机，`0x02` = 耳机→App，`0x03` = 耳机主动通知
- `seq`：按方向递增的序号（观测到 0x00–0x0F 循环）
- `cmd`：`0x27` 查询/数据、`0x22` 设置按键、`0x28` 通知（电量）

### 7.2 关键命令（实测字节）
| 作用 | 方向 | 帧（示例） |
|---|---|---|
| 读取按键表 | TX | `07 27 01 00 02 05 00` |
| 按键表响应 | RX | `09 27 02 00 1A 05 18 (keyId 01 funcId)×8` |
| 设置按键 | TX | `0D 22 01 00 03 01 01 00`（keyId=1, funcId=0） |
| 设置回显 | RX | `0F 22 02 00 03 01 01 00` |
| 电量通知 | RX | `08 28 03 00 04 01 02 5B 5B`（左 91% / 右 91%） |
| 请求全量数据 | TX | `00 27 01 00 02 FF 00` |

### 7.3 按键表与语义（已完整标定，2026-12-23 修正）

**keyId（左右耳交错排列）**：

| 手势 | 左耳 keyId | 右耳 keyId |
|---|---|---|
| 单击 | 1 | 2 |
| 双击 | 3 | 4 |
| 三击 | 5 | 6 |
| 长按 | 7 | 8 |

> **2026-12-23 更正**：早期版本误以为「左耳 1-4、右耳 5-8」。三组独立证据证明是**交错**布局：
> ① 原版 App 左耳页显示 + 按键表原始值 8/8 吻合；
> ② 原版 App 右耳页显示 + 按键表原始值 8/8 吻合；
> ③ 标定 7 个手势时的写入帧顺序为 `1,3,5,7,2,4,6`，
>    按交错映射解读正好是「左单击→左双击→左三击→左长按→右单击→右双击→右三击」。
>
> 同时更正另一处误判：早期认为「原版 App 按键设置页显示的是本地缓存值、未保存的行会显示陈旧值」，
> 该结论**不成立**——原版 App 的显示是准确的，之前对不上是因为我们的 keyId 映射错了。

**funcId 全局统一**（8 个手势共用同一张表），取值与原版 App 滚轮顺序如下：

| 滚轮顺序 | 动作 | funcId |
|---|---|---|
| 1 | 无作用 | 0 |
| 2 | 播放/暂停 | 7 |
| 3 | 上一曲 | 3 |
| 4 | 下一曲 | 4 |
| 5 | 音量加 | 5 |
| 6 | 音量减 | 6 |
| 7 | 语音助手 | 2 |
| 8 | 游戏模式 | 8 |

**标定方法**：在原版 App 中对 8 个手势逐一「滚轮拉到最顶 → 从上到下逐项选中并确定保存」，
同时用 `adb logcat` 抓 `xx 22 01 00 03 keyId 01 funcId` 写入帧，
并用 `uiautomator dump` 每 1.2 秒轮询界面（记录滚轮可见项与各行回显值），按时间戳对齐。
8 个手势得到的 funcId 序列**完全一致**（均为 `0, 7, 3, 4, 5, 6, 2, 8`），故 funcId 为全局枚举。

**本机型可选动作只有 8 项**（滚轮顺序与 `string/function_*` 资源顺序的前 8 项一致）；
接听、挂断、ANC切换、拍照、功能锁定、回拨在滚轮中不出现。

> **重要更正**：早期版本曾根据「原版 App 界面显示 + 按键表」推断出 `2=上一曲、3=音量减、4=游戏模式`，
> 该结论**是错误的**。原因是原版 App 的按键设置页各行显示的是**本地缓存值**，
> 只有刚保存过的那一行才会与耳机实际值同步；未保存过的行显示的是陈旧/默认值，
> 因此会与按键表读数不一致。写入路径（TX `0x22`）与耳机实际语义始终一致，
> 以本节标定结果为准。

### 7.4 与伍奇协议的关系
本机实测该耳机对伍奇 CLI（`23 23 … 40 40`）、伍奇 Pack（`D0 D2 C5 C2 …`）、QCY 帧（`FF len cmd plen …`）**全部无响应**，
且 SDP 只声明 `00001101`(SPP)/`0000110b`/`0000110e`(AVRCP)/`0000111e`(HFP)，未声明 `00007033`。
结论：该耳机使用「原声」自研 SPP 协议（本节），而非伍奇 CLI；伍奇实现保留为其它机型的兼容模式。

## 8. 原版 App 的完整按键动作列表与权限模型调整

### 8.1 完整动作列表（取自 air.apk 资源表）
用自写 ARSC 解析器导出 `resources.arsc`（全局字符串池 90095 条、package `com.yscoco.yssound`、
22 种类型 / 17499 个资源键），定位到原版 App 的按键动作资源 `string/function_*`，
其简体中文取值共 **14 项**：

| 资源名 | 简体中文 |
|---|---|
| `function_none` | 无作用 |
| `function_play_pause` | 播放/暂停 |
| `function_previous` | 上一曲 |
| `function_next` | 下一曲 |
| `function_volume_up` | 音量加 |
| `function_volume_down` | 音量减 |
| `function_assistant` | 语音助手 |
| `function_game_mode` | 游戏模式 |
| `function_answer` | 接听 |
| `function_hang_up` | 挂断 |
| `function_anc_mode` | ANC切换 |
| `function_photo` | 拍照 |
| `function_lock` | 功能锁定 |
| `function_recall` | 回拨 |

另有 `string/key_*`（`key_play_pause` / `key_previous` / `key_next` / `key_volume_increase` /
`key_volume_reduce` / `key_settings`）为按键设置页的标题文案。

### 8.2 funcId 标定结果（已完成）
14 项动作中，本机型（Double Tune-C1 Air）只开放前 8 项，且 **funcId 全局统一**：

| 动作 | funcId | 动作 | funcId |
|---|---|---|---|
| 无作用 | 0 | 音量加 | 5 |
| 播放/暂停 | 7 | 音量减 | 6 |
| 上一曲 | 3 | 语音助手 | 2 |
| 下一曲 | 4 | 游戏模式 | 8 |

后 6 项（接听、挂断、ANC切换、拍照、功能锁定、回拨）滚轮中不出现，本机型不支持。
完整标定方法与更正说明见 [7.3 节](#73-按键表与语义已完整标定2026-12-23-修正)。

### 8.3 权限模型调整（应用户要求）
早期版本为「零权限申请、零权限弹窗」；现改为**按需申请蓝牙 / 附近设备权限**：

- 新增 `BluetoothPermissions.kt`：按系统版本计算所需运行时权限
  （Android 12+ 为 `BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT`；Android 6~11 为 `ACCESS_FINE/COARSE_LOCATION`），
  并**只申请当前 APK 实际声明过的权限**——因此 `zeroPermission` 风味仍不会弹任何授权框。
- `MainActivity` 启动时先弹自定义用途说明框，再调用系统授权框；所有蓝牙动作都经
  `ensureReadyThen {}` 前置检查，授权成功后自动继续原动作。
- 拒绝授权不崩溃，只提示影响范围；被永久拒绝时引导到系统应用设置页。
- 蓝牙未开启时提示并提供「开启蓝牙」入口。
- **仍然不申请**：网络、后台定位、相机、麦克风、通讯录、电话、通知、开机自启、悬浮窗、安装 APK。
- CI 守卫 `scripts/verify_manifest.py` 同步放宽：允许 `requestPermissions`，但源码中出现的
  权限常量必须落在蓝牙白名单内，且 Manifest 不得出现任何禁止权限、Service/Provider 或网络依赖。

### 8.4 自动化入口新增
`auto_action` 增加 `query`（配合 `--es sub_id N` 发送 `0x27` 查询帧），用于继续探索耳机支持的子命令。
