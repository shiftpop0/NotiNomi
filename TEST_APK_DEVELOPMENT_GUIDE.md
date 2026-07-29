# NotiNomi 蓝牙音频最小测试 APK 开发指南

> **文档状态：历史基线。** 本文记录测试 APK 0.1 的原始开发要求，其中“虚拟通话”等旧称不代表当前术语。0.1 实车测试已经完成；当前实现、双向通信定义及后续状态以 [README.md](README.md) 和 [docs/TEST_APK_0_2_PLAN.md](docs/TEST_APK_0_2_PLAN.md) 为准。

## 1. 文档目的

本指南用于实现一个只在手机端安装的最小 Android 测试 APK，验证以下设备组合中，哪一种手机音频路径能够可靠打断车机自带音乐、播放提示语，并在结束后恢复车机音乐：

- 手机：小米 15
- 系统：Android 16 / Xiaomi HyperOS
- 车辆：2025 款蔚来 ES6
- 车机限制：不能安装 APK
- 日常音源：车机自带音乐应用，不使用手机蓝牙音乐

本阶段只验证音频路由，不实现通知监听、消息过滤或动态 TTS。不要提前扩展成完整产品。

### 1.1 正式名称与品牌约定

第一版软件的正式名称确定为 **NotiNomi**，不再使用 `DingConnect`、`CabinRelay` 或其他临时代号。

- 应用显示名：`NotiNomi`
- 测试版页面标题：`NotiNomi 音频路由测试`
- 建议仓库名：`notinomi`
- 建议 Kotlin 根包路径：`.../notinomi/`
- 中文宣传语：`手机有事，NOMI 来说。`
- 英文简介：`Bring Android notifications, AI summaries and voice replies to NOMI over Bluetooth.`

README、应用“关于”页面及未来公开发布页面应注明：

> NotiNomi is an unofficial community project and is not affiliated with or endorsed by NIO.

未来功能可沿用以下命名，但本测试版不实现这些功能：

- `NomiBrief`：AI 消息聚合与摘要。
- `NomiReply`：通过语音生成或发送回复。
- `Naughty Mode`：使用通信音频、虚拟通话等方式强制打断车机媒体的实验模式。

## 2. 重要调研结论

蔚来官方手册对两种手机声音接收模式的说明如下：

- 传统模式：播放手机媒体、语音、消息提醒时，需要先把车机媒体切换为蓝牙音源。
- RTI 实时信息模式：可以即时播放手机媒体、语音、消息提醒等声音。

参考：

- [蔚来官方用户手册中的 RTI 实时信息模式](https://cdn-public.nio.com/www-nio-cn/user-instructions/ES7/index.html)

因此测试顺序必须优先验证：

1. RTI 开启时，普通 `USAGE_MEDIA` 音频能否打断车机自带音乐。
2. 如果普通媒体音频不可靠，再验证直接 HFP/SCO 通信音频。
3. 最后验证 Android Core-Telecom 虚拟 VoIP 呼出通话。

最终方案应选择能工作的最简单路径，不应默认使用虚拟电话。

## 3. 项目范围

### 3.1 必须实现

单 Activity 测试应用，包含三个主测试按钮：

1. `测试 1：普通媒体 / RTI`
2. `测试 2：蓝牙通信音频`
3. `测试 3：Core-Telecom 虚拟通话`

另外提供：

- 当前蓝牙通信设备选择器；只有一个蓝牙通信端点时自动选中。
- `立即停止并恢复音频`安全按钮。
- 实时日志区域。
- `复制日志`按钮。
- 当前系统、音频模式和可用通信设备状态。
- 一个只用于记录测试条件的“车机当前为 RTI 模式”开关；该开关不控制车辆。

### 3.2 明确不实现

- 不实现 `NotificationListenerService`。
- 不读取微信、短信或其他应用通知。
- 不请求联系人、短信、通话记录、麦克风权限。
- 不拨打任何真实电话号码。
- 不接入服务器，不需要网络权限。
- 不使用 Root、Shizuku、ADB 常驻服务或非 SDK 接口。
- 不使用已弃用的 `startBluetoothSco()`、`stopBluetoothSco()`、`setBluetoothScoOn()`。

## 4. 推荐技术栈

- Kotlin
- 单 Activity，XML View 布局；不使用 Compose，减少依赖和构建变量。
- `minSdk = 31`
- `compileSdk = 36`
- `targetSdk = 36`
- Java 17
- AndroidX Lifecycle
- AndroidX Core-Telecom `1.0.0`
- 协程和 `StateFlow`

Core-Telecom 参考：

- [Android Core-Telecom 官方指南](https://developer.android.com/develop/connectivity/telecom/voip-app/telecom)
- [Android 官方 Telecom 示例项目](https://github.com/android/platform-samples/tree/main/samples/connectivity/telecom)
- [AndroidX Core-Telecom 参考应用](https://github.com/androidx/androidx/tree/androidx-main/core/core-telecom/integration-tests/referenceapp/src/main/java/androidx/core/telecom/reference)

官方示例本身就是“没有真实远端、模拟通话并把音频送往当前端点”的测试程序，按钮 3 应优先裁剪官方示例，而不是重新猜测 Telecom 生命周期。

## 5. 建议项目结构

```text
app/
  src/main/
    AndroidManifest.xml
    java/.../notinomi/
      MainActivity.kt
      TestCoordinator.kt
      TestAudioPlayer.kt
      CommunicationAudioController.kt
      TelecomTestController.kt
      DeviceSnapshot.kt
      TestLog.kt
    res/
      layout/activity_main.xml
      raw/test_prompt.wav
      values/strings.xml
```

职责：

- `MainActivity`：权限、UI、设备选择、按钮事件。
- `TestCoordinator`：互斥状态机、超时和统一清理。
- `TestAudioPlayer`：以媒体或通话属性播放同一测试音频。
- `CommunicationAudioController`：`AudioManager` 通信设备选择和释放。
- `TelecomTestController`：Core-Telecom 注册、呼出会话、端点选择和结束。
- `DeviceSnapshot`：采集当前音频模式及设备信息。
- `TestLog`：带时间戳的内存日志、UI 展示和复制。

## 6. 测试音频

在 `res/raw/test_prompt.wav` 放置一个本地、无网络依赖的 WAV：

- 16-bit PCM
- 单声道
- 16 kHz 或 48 kHz
- 开头包含 800 ms 静音
- 正文约 3～4 秒
- 结尾包含 500 ms 静音

建议正文：

> NotiNomi 蓝牙通道测试。听到此声音表示当前模式成功。

所有按钮必须播放同一个文件，避免把 TTS 引擎差异误判为路由差异。

如仓库不便提交录音，可以在开发机生成 WAV，但 APK 运行时不得依赖联网 TTS。不要在本阶段用 `TextToSpeech.speak()` 直接替代固定文件。

## 7. Manifest 与权限

建议声明：

```xml
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.MANAGE_OWN_CALLS" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_PHONE_CALL" />
```

不要声明：

```text
CALL_PHONE
READ_PHONE_STATE
READ_CALL_LOG
WRITE_CALL_LOG
READ_CONTACTS
RECORD_AUDIO
INTERNET
BLUETOOTH_SCAN
```

说明：

- `BLUETOOTH_CONNECT` 在 Android 12 以上需要运行时授权，用于查看已连接通信设备。
- `MODIFY_AUDIO_SETTINGS` 用于设置通信模式和通信设备。
- `MANAGE_OWN_CALLS` 用于 Core-Telecom 自管理 VoIP 会话。
- 按钮 3 需要前台通话通知；Android 14 以上应正确声明 `phoneCall` 前台服务类型及权限。
- 本测试不录音，因此绝不能请求麦克风权限。

## 8. UI 规格

从上到下：

1. 标题：`NotiNomi 音频路由测试`
2. 环境摘要：
   - Android 版本
   - Build fingerprint
   - `AudioManager.mode`
   - `isBluetoothScoAvailableOffCall`
   - 当前 `communicationDevice`
3. 蓝牙通信端点选择器：
   - 显示产品名、类型和设备 ID。
   - 优先列出 `TYPE_BLUETOOTH_SCO`。
   - 兼容列出 `TYPE_BLE_HEADSET`。
   - 不要自动选择听筒、扬声器或有线耳机。
4. 测试条件开关：
   - `车机当前已开启 RTI`
   - 仅写入日志。
5. 三个主按钮。
6. 红色或醒目的 `立即停止并恢复音频`。
7. 状态文本：`空闲 / 请求路由 / 等待车机 / 播放中 / 清理中 / 失败`。
8. 可滚动日志框。
9. `复制日志`。

运行测试期间禁用其他主按钮，避免路由操作重入。

## 9. 统一状态机

```text
IDLE
  -> PREPARING
  -> REQUESTING_ROUTE
  -> WAITING_ROUTE
  -> PLAYING
  -> CLEANING
  -> IDLE
```

要求：

- 三个测试共享一个 `Mutex`，同一时间只能运行一个。
- 所有路径必须由 `try/finally` 进入统一清理。
- 单次测试设置 20 秒总超时。
- 通信设备切换在测试版中等待最多 8 秒；超时后记录失败并清理。
- 播放完成后保留约 500 ms，再释放通信路由。
- Activity 销毁、用户按停止按钮、播放异常、协程取消时都必须清理。
- App 启动时若发现自己遗留的测试状态，应执行一次防御性清理。

## 10. 测试 1：普通媒体 / RTI

### 10.1 目的

验证蔚来 RTI 是否能让普通手机媒体音频覆盖或打断车机自带音乐。这是最简单且最期望成功的方案。

### 10.2 实现

1. 确认 Activity 可见。
2. 请求短暂音频焦点：
   - `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` 或 `AUDIOFOCUS_GAIN_TRANSIENT`。
3. 使用以下 `AudioAttributes` 播放 `test_prompt.wav`：

```text
usage = USAGE_MEDIA
contentType = CONTENT_TYPE_SPEECH
```

4. 不调用 `setMode()`。
5. 不调用 `setCommunicationDevice()`。
6. 不使用 Telecom。
7. 播放结束后释放音频焦点。

### 10.3 预期

- 传统模式：车机继续播放自带音乐，手机媒体声音可能听不到。
- RTI 模式：车机应即时播放手机测试语音，可能压低、暂停或覆盖当前音乐。
- 测试语音结束后，车机自带音乐应自动恢复。

### 10.4 必须记录

- 请求焦点结果。
- 播放开始/结束时间。
- 从点击到车内可听见的人工观察延迟。
- 车机音乐是暂停、压低还是混音。
- 播放结束是否恢复。

## 11. 测试 2：蓝牙通信音频

### 11.1 目的

模拟微信“接听后”的音频路由，不创建 Telecom 通话。

参考：

- [Android AudioManager 自管理通信音频指南](https://developer.android.com/develop/connectivity/bluetooth/ble-audio/audio-manager)
- [小米澎湃 OS 音频接口使用规范](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1640)

### 11.2 前置检查

- 用户已选择一个蓝牙通信端点。
- 端点类型为 `TYPE_BLUETOOTH_SCO` 或 `TYPE_BLE_HEADSET`。
- 当前 `AudioManager.mode` 应为 `MODE_NORMAL`。
- 如果当前已处于 `MODE_IN_CALL` 或 `MODE_IN_COMMUNICATION`，拒绝测试并提示用户先结束真实/微信通话。

### 11.3 实现顺序

1. 保存测试前 `AudioManager.mode`。
2. 设置：

```kotlin
audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
```

3. 注册 `OnCommunicationDeviceChangedListener`。
4. 调用：

```kotlin
audioManager.setCommunicationDevice(selectedDevice)
```

5. 如果立即返回 `false`，记录失败并清理。
6. 等待 `communicationDevice.id == selectedDevice.id`。
7. 路由确认后再播放音频。
8. 播放使用：

```text
usage = USAGE_VOICE_COMMUNICATION
contentType = CONTENT_TYPE_SPEECH
legacy stream / volume group = STREAM_VOICE_CALL
```

9. 播放结束后等待 500 ms。
10. 清理顺序：

```text
停止播放器
clearCommunicationDevice()
注销 listener
恢复测试前的 AudioManager.mode，通常为 MODE_NORMAL
释放音频焦点
```

### 11.4 禁止事项

- 不要同时调用 Core-Telecom。
- 不要调用 `startBluetoothSco()`。
- 不要调用 `setBluetoothScoOn(true)`。
- 不要请求或打开麦克风。
- 不要在路由回调前开始播放。

### 11.5 预期

- ES6 可能像微信接通后一样停止车机音乐。
- 车机可能显示通话音量或通话界面，也可能只切换音频。
- 测试结束后应恢复车机音乐。

## 12. 测试 3：Core-Telecom 虚拟通话

### 12.1 目的

验证当直接通信音频不足以稳定触发车机时，Android 正式通话状态能否可靠触发 HFP 和车机音频切换。

### 12.2 实现基础

优先裁剪 Android 官方 Telecom 示例中的：

- `TelecomCallService`
- `TelecomCallRepository`
- `CallNotificationManager`
- 呼出会话与音频端点控制逻辑

官方示例没有真实远端，适合作为本测试的基础。

### 12.3 注册

使用：

```kotlin
val callsManager = CallsManager(context)
callsManager.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
```

依赖：

```kotlin
implementation("androidx.core:core-telecom:1.0.0")
```

### 12.4 通话属性

创建音频、呼出方向的 `CallAttributesCompat`：

```text
displayName = "NotiNomi 通知播报"
address = "notinomi:test"
direction = DIRECTION_OUTGOING
callType = CALL_TYPE_AUDIO_CALL
```

地址必须使用自定义 scheme。严禁使用 `tel:`，防止任何真实电话风险。

### 12.5 会话流程

1. 调用 `CallsManager.addCall()`。
2. 正确实现：
   - `onAnswerCall`
   - `onSetCallDisconnected`
   - `onSetCallActive`
   - `onSetCallInactive`
3. 这些远程控制回调必须在 5 秒内完成，不能执行长任务。
4. 获得 `CallControlScope` 后，对呼出会话调用 `setActive()`。
5. 观察 `availableEndpoints`。
6. 找到 Bluetooth 类型端点后调用 `requestEndpointChange()`。
7. 等待 `currentCallEndpoint` 确认切到 Bluetooth。
8. 通过 `STREAM_VOICE_CALL` / `USAGE_VOICE_COMMUNICATION` 播放固定测试音频。
9. 播放完成后等待 500 ms。
10. 调用 `disconnect(DisconnectCause.LOCAL)`。
11. 移除前台通话通知并清理会话。

### 12.6 前台通知

- 加入通话后 5 秒内必须发布用户可见的持续通知。
- 通知标题：`NotiNomi 正在测试虚拟通话`
- 提供 `停止测试`动作。
- 正确使用 `phoneCall` 前台服务类型。
- 首次运行按钮 3 前请求 `POST_NOTIFICATIONS`。

### 12.7 关键规则

使用 Core-Telecom 时：

- 不要调用 `AudioManager.setCommunicationDevice()`。
- 不要调用 `startBluetoothSco()`。
- 音频端点完全通过 `CallControlScope.requestEndpointChange()` 管理。

Android 官方明确警告，在 Telecom 会话中混用 AudioManager 的通信设备 API 会造成音频问题。

### 12.8 通话记录与真实电话

- 不实现统一通话记录写入。
- 不请求 `CALL_PHONE` 或通话记录权限。
- 不使用 `TelecomManager.placeCall(tel:...)`。
- 测试会话没有网络对端，不产生运营商费用。

## 13. 日志规格

每行格式：

```text
HH:mm:ss.SSS [TEST-2] ROUTE_CONFIRMED device=NIO type=BLUETOOTH_SCO id=12
```

必须记录：

- Android SDK 与 Build fingerprint。
- App 版本。
- 用户记录的 RTI 开关状态。
- 测试编号和唯一 session ID。
- 测试前后 `AudioManager.mode`。
- 所有 `availableCommunicationDevices`：
  - productName
  - type
  - id
- 当前 `communicationDevice`。
- `setCommunicationDevice()` 返回值。
- 通信设备变更回调。
- Core-Telecom 注册、addCall、setActive 及 disconnect 结果。
- Core-Telecom 的可用端点和当前端点。
- 播放开始、结束、取消。
- 超时和完整异常堆栈。
- 每一步清理结果。

日志中不得包含联系人、电话号码或其他个人数据。

## 14. 手工测试流程

只能在安全停车状态下测试。

### 14.1 准备

1. 手机与 ES6 完成蓝牙电话和媒体配对。
2. 手机端允许 NotiNomi 使用“附近设备”。
3. 车机播放蔚来自带音乐。
4. 将车机通话音量调到中等。
5. 确保没有真实电话或微信通话。
6. 打开测试 App 并选择 ES6 对应蓝牙通信端点。

### 14.2 矩阵 A：传统模式

在车机选择“传统模式”，App 的 RTI 记录开关关闭，依次测试：

1. 普通媒体
2. 蓝牙通信音频
3. Core-Telecom 虚拟通话

每项至少重复 3 次。

### 14.3 矩阵 B：RTI 实时信息模式

在车机开启 RTI，App 的 RTI 记录开关开启，再依次测试三个按钮，每项至少重复 3 次。

### 14.4 每次人工记录

```text
是否在车内听见：是/否
是否打断自带音乐：无/压低/暂停/完全切换
是否出现电话界面：无/短暂/持续
语音开头是否完整：是/否
结束后是否自动恢复音乐：是/否
恢复延迟：约多少秒
连续三次是否稳定：是/否
异常现象：
```

## 15. 预期结果和技术决策

| 结果 | 后续正式方案 |
|---|---|
| RTI 下测试 1 稳定成功 | 使用通知监听 + TTS + 普通媒体流；不使用 SCO 和 Telecom |
| 测试 1 失败，但测试 2 稳定成功 | 使用 `MODE_IN_COMMUNICATION + setCommunicationDevice()` |
| 测试 2 不稳定，测试 3 稳定成功 | 使用 Core-Telecom 短暂呼出式虚拟 VoIP 会话 |
| 三者均失败 | 当前手机/车机组合无法仅靠公开手机 API 达成，需要调整车机设置或放弃自动打断 |

优先级固定为：

```text
普通媒体 / RTI > 直接通信音频 > Core-Telecom
```

不要因为按钮 3 技术上更复杂而优先选择它。

## 16. RTI 成功后的产品注意事项

如果 RTI 下测试 1 成功，正式版本仍需处理：

- RTI 可能同时转发手机其他媒体和系统提示音。
- 原应用自己的通知提示音可能与 TTS 重复。
- 可以建议用户把需要播报的应用通知声设为静音，只保留通知内容。
- 正式 App 应设置应用白名单、去重、合并和敏感内容过滤。
- 后台播放需要前台服务和明确通知，尤其要适配 HyperOS 的后台和通知权限。

这些内容不属于本测试 APK。

## 17. 安全和故障恢复

必须实现一个幂等的统一 `forceCleanup()`：

```text
取消当前协程
停止并释放播放器
结束 Core-Telecom 测试会话
清除本进程请求的 communication device
注销所有 listener
恢复 AudioManager.mode
释放 audio focus
取消前台测试通知
恢复按钮可用状态
```

要求：

- 多次调用不会崩溃。
- 任一步失败不能阻止后续清理。
- 用户点击安全停止按钮后 1 秒内停止声音并开始释放路由。
- App 崩溃或进程被结束后，系统不应继续保持虚拟通话。

## 18. 验收标准

交付前必须满足：

- `./gradlew assembleDebug` 成功。
- 生成可安装的 debug APK。
- APK 安装后的应用名称、启动页标题和前台通知统一使用 `NotiNomi`。
- 在 Android 16 上完成权限申请，无权限崩溃。
- 三个测试按钮都能独立运行。
- 不连接汽车时能明确提示“无可用蓝牙通信端点”。
- 所有失败路径都能回到 `IDLE`。
- 安全停止按钮有效。
- 按钮 3 不会拨出真实电话，也不会写通话记录。
- App 不请求本指南禁止的权限。
- 日志可以一键复制。
- README 以 `NotiNomi` 为项目标题，并包含第 1.1 节规定的非官方项目声明。
- README 写明安装、车机 RTI 设置、测试矩阵和 APK 输出路径：

```text
app/build/outputs/apk/debug/app-debug.apk
```

## 19. 编码智能体交付物

编码智能体应交付：

1. 完整 Android Studio/Gradle 项目。
2. 可安装 debug APK。
3. README。
4. 权限和安全说明。
5. 已执行的构建/单元测试结果。
6. 未经真车验证的项目必须明确标注“待小米 15 + ES6 实车测试”。

不要声称已经验证车机行为，除非获得用户回传的实车测试日志。
