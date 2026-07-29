# NotiNomi 测试 APK 0.2 优化计划

## 实施状态

- [x] 写入 0.2 计划并统一“双向通信/拨号通话”术语。
- [x] 修复 Core-Telecom Flow 多消费者竞争和取消误报。
- [x] 增加通信路由释放确认。
- [x] 增加四种音乐压低策略。
- [x] 增加直接蓝牙双向通信、实际输入路由验证和临时 WAV。
- [x] 将 Core-Telecom 路径升级为备用双向通信测试。
- [x] 增加麦克风权限链、实时电平、试听和删除界面。
- [x] 完成 Debug APK、单元测试与 Android Lint 验证。
- [x] 换入来源明确、许可友好的自然女声测试语音。
- [ ] 如需官方 NOMI 音色，先取得覆盖 APK 和 GitHub 分发的书面授权。
- [x] 小米 15 + EC6 实车验证；ES6 与 EC6 使用相同测试结论。

## 1. 术语与本轮边界

本轮统一使用以下术语：

- **双向通信**：App 音频发送到车机扬声器，同时 App 接收麦克风输入。目标行为类似微信语音，把车机视为蓝牙通信耳机。
- **拨号通话**：通过电话系统建立拨号式通话，可能触发车机专用通话界面。本轮不实现。

本轮不使用真实电话号码，不实现默认拨号器，不请求拨号、联系人、短信或通话记录权限。

## 2. 已确认的 0.1 实车结论

- 普通媒体路径会在手机播放，不能打断车机自带音乐。
- `MODE_IN_COMMUNICATION + setCommunicationDevice(BLUETOOTH_SCO)` 在 RTI 开启和关闭时均可工作。
- 蓝牙通信路径会暂停车机音乐，完整播放 App 音频。
- 播放停止后车机音乐可在可接受延迟内恢复。
- 连续测试至少三次稳定成功，语音开头和结尾完整。
- 车机不出现通话界面，但这不影响当前双向通信目标。

因此，直接蓝牙通信路径是当前首选；Core-Telecom 仅作为备用双向通信路径继续验证。

## 3. 第一阶段：修复现有测试框架

- 修复 Core-Telecom `availableEndpoints` 和 `currentCallEndpoint` 的多消费者竞争。
- 每个 Telecom Flow 只保留一个采集器，再通过 App 自己的 `StateFlow` 分发状态。
- 当前端点已是蓝牙时直接确认，不重复等待同一事件。
- 合并手动停止与测试协程 `finally` 的清理路径，避免重复清理。
- 将主动取消记录为取消，不再误报为 Telecom session failure。
- `clearCommunicationDevice()` 后等待并记录通信路由释放确认。
- 继续保证播放器、录音器、通信设备、音频模式、音频焦点和 Telecom 会话统一清理。

## 4. 第二阶段：音乐压低实验

新增公开 Android 音频策略组合：

- `USAGE_MEDIA`
- `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`
- `USAGE_ASSISTANT`
- `USAGE_NOTIFICATION_EVENT`
- `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`

记录每种组合的：

- 音频焦点请求结果；
- 实际输出设备；
- 车机音乐是无变化、压低、暂停还是混音；
- 播放结束后的恢复情况。

手机 App 不直接修改车机自带音乐音量。若所有公开策略仍然暂停音乐，则判定该车机组合不支持通过公开手机 API 实现 duck 或混音。

## 5. 第三阶段：直接蓝牙双向通信

以已经成功的测试 2 为基础：

1. 设置 `MODE_IN_COMMUNICATION`。
2. 选择车机 `BLUETOOTH_SCO` 或 `BLE_HEADSET` 通信输出端点。
3. 枚举输入设备，优先选择蓝牙 SCO 输入。
4. 使用 `AudioRecord` 和 `VOICE_COMMUNICATION` 采集 16 kHz、单声道、16-bit PCM。
5. 同时播放固定测试语音。
6. 录音过程中实时显示输入电平、PCM 字节数和实际输入路由。
7. 最长录制 10 秒，生成临时 WAV。
8. 通信结束后允许用户试听或删除录音。

只有实际输入路由是蓝牙通信设备时，才标记“车机麦克风路由确认”。如果 Android 实际使用手机麦克风，将明确记录失败；本轮不自动回退到手机麦克风。

## 6. 第四阶段：Core-Telecom 双向通信

- 修复 0.1 中端点事件被日志采集器消费的问题。
- 使用 Core-Telecom 建立无真实远端的自管理 VoIP 会话。
- 不使用电话号码或 `tel:`。
- 不要求车机显示通话界面。
- Telecom 会话内只通过 `CallControlScope` 管理输出端点。
- 在蓝牙端点确认后，同时播放固定提示音并启动麦克风采集。
- 记录 Telecom 当前端点和 `AudioRecord` 实际输入端点。

## 7. 权限与隐私

0.2 新增：

```text
RECORD_AUDIO
```

继续禁止：

```text
INTERNET
CALL_PHONE
READ_PHONE_STATE
READ_CALL_LOG
WRITE_CALL_LOG
READ_CONTACTS
BLUETOOTH_SCAN
```

录音规则：

- 仅在用户主动点击双向通信测试后开始；
- 最长 10 秒；
- Activity 离开或用户停止时立即结束；
- 只保存在 App 临时目录；
- 不联网、不上传；
- 用户可一键试听和删除。

## 8. UI 与日志

保留原有环境、RTI 条件、端点选择、日志复制和安全停止功能，并新增：

- 音乐压低策略选择器；
- 直接蓝牙双向通信按钮；
- Core-Telecom 双向通信按钮；
- 麦克风实时输入电平；
- 首选输入设备和实际输入设备；
- 录音时长、字节数及有效输入活动；
- `试听最近录音`和`删除最近录音`按钮。

日志必须明确区分：

- `PREFERRED_INPUT_DEVICE`
- `ACTUAL_INPUT_DEVICE`
- `BLUETOOTH_INPUT_CONFIRMED`
- `PCM_BYTES_CAPTURED`
- `INPUT_ACTIVITY_DETECTED`
- `ROUTE_RELEASE_CONFIRMED`

## 9. 验收标准

开发侧：

- `./gradlew assembleDebug` 成功。
- 单元测试和 Android Lint 通过。
- 麦克风权限拒绝时不崩溃。
- 停止按钮在一秒内停止播放和采集并开始释放路由。
- 所有路径最终回到 `IDLE`。
- APK 不包含网络、拨号或个人数据权限。

实车侧：

- App 音频稳定从车机扬声器播放。
- `AudioRecord` 实际输入路由显示蓝牙 SCO。
- 试听录音能够听到车内用户讲话。
- 双向通信连续三次成功。
- 音乐压低实验能明确分类为无变化、压低、暂停或混音。
- 结束后车机音乐恢复。

## 10. 后续阶段

确认双向通信链路后，再进入：

1. 如需官方 NOMI 音色，确认并取得可随项目使用的书面授权；
2. 本地或云端语音识别方案选择；
3. 通知监听、应用允许列表和隐私过滤；
4. 消息聚合、短摘要与 NOMI 语音播报；
5. “重播、忽略、回复”等指令解析；
6. 敏感操作前的明确确认；
7. 根据确认后的语音指令回复消息或操作手机；
8. 必要时再单独评估拨号通话方案。
