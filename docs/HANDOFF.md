# NotiNomi 当前交接快照

> 更新时间：2026-07-30
> 当前分支：`1.0`
> 首批实现提交：`fa4a477`
> 功能索引提交：`a0e2370`
> 微信通知 key 复用修复：`a1018ad`
> UI V2、补播与隐私控制实现：`240c6fd`

## 当前目标

执行 [1.0 优化计划](NOTINOMI_1_0_OPTIMIZATION_PLAN.md)。用户确认的
[UI V2 概念稿](ui-concepts/README.md) 已完成首轮 Compose、Material 3 和分层导航实现，
并补充蓝牙重连条数补播、首页隐私模式和数值滚轮反馈，当前进入真机视觉与交互验收。

1.0 的全部功能范围和状态统一查阅
[功能与未来计划索引](NOTINOMI_1_0_FEATURE_INDEX.md)。新增的重点未来计划为 UI 界面优化和音色多选。

“打开微信后，同一通知 key 的后续消息不再播报”的 P0 回归已完成代码修复并仍待真机确认。
用户已确认 DeepSeek 功能正常使用；当前开发优先级调整为 UI V2。

## 已完成

- Test 0.2 车机播放和蓝牙麦克风链路实车验证；
- 1.0 首版通知监听、允许列表、TTS/SCO 串行播报、日志导出；
- 首轮真实日志分析；
- 1.0 优化计划和工作记录机制；
- 刘海/系统栏安全区适配；
- 微信累计前缀、重复联系人和纯数字正文解析；
- 可调双计时累计、封闭批次、同组优先和队列背压；
- 车机播报与手机扬声器脱车调试模式；
- 可搜索、多选、带图标且不展示包名的允许 App 页面；
- 可搜索的离线帮助中心；
- DeepSeek-V4-Flash 可选摘要、Keystore 密钥存储、连接测试和本地降级；
- DeepSeek 功能已由用户确认正常使用；
- UI V2 浅色、深色和设置详情概念稿及页面结构；
- Compose + Material 3 浅色/深色主题，默认跟随系统；
- “首页 / 应用 / 设置”底部导航和五类分层设置页面；
- 简约首页、允许 App 管理、新版输出设置、隐私和帮助入口；
- AI 摘要风格、自定义播报要求与恢复默认；
- 车机重连时可选按通知栏 App 汇总未读条数，默认关闭且不读取历史正文；
- 首页隐私模式快捷开关，发送者与消息内容可分别允许或隐藏；
- 隐私字段在进入 DeepSeek 前移除；两项都关闭时只播“微信收到 3 条消息”等中性文案；
- 连续消息等待和 AI 阈值改为带点击音与轻触觉反馈的吸附滚轮；
- AI 默认播报要求已修订为覆盖长文本、连续消息和群聊，并拆分为固定规则与用户偏好；
- 微信通知撤回改为按通知实例发布时间边界取消，不再永久污染复用 key；
- 首页只在设备真正锁屏时按隐私策略清除最近消息；
- 非系统音色确定采用 sherpa-onnx + Kokoro v1.1-zh 可选下载包，运行时尚待实现；
- Debug 编译、31 项单元测试和 Android Lint 验证。

## 正在进行

- UI V2 首轮代码已经完成，等待小米 15 上检查首页一屏、大字体、深色模式和应用列表性能；
- 非系统音色已完成技术选型，下一开发项是离线合成最小闭环、下载校验和真机性能测试；
- 微信通知 key 复用和最近消息真机回归仍保留为发布前 P0 验收。

## 下一阶段

1. 在小米 15 安装 Debug APK，验收浅色/深色、首页一屏、系统栏和大字体；
2. 回归通知权限、允许 App、车机/手机输出、示例播报和 AI 设置；
3. 继续微信 key 复用、手机模式和实车 P0 验收；
4. 根据真机结果补齐首次启动引导、错误状态和无障碍细节；
5. 实现 sherpa-onnx + Kokoro 非系统音色的下载、试听、选择和系统 TTS 回退。

## 阻塞与风险

- 当前无构建阻塞；本机使用 Homebrew JDK 17 和 Android SDK 36；
- 工作区有用户提供的未跟踪日志文件，开发时不得删除或覆盖；
- DeepSeek 测试密钥不得写入仓库，真实联网测试必须显式注入或由用户在 App 内保存；
- 本轮功能尚未做真机/实车验收，不能把编译通过等同于产品验收；
- 当前环境没有连接的 ADB 设备，无法在本轮自动截取实现后的真机画面；
- 微信严格增量差分需要更多实际通知样本，当前先覆盖已观察到的累计格式。
- P0 回归已通过单元测试和构建验证，但尚未在真实微信上确认 `StatusBarNotification.postTime` 的代次行为；
- “最近一条通知”仍表示最近一次成功播报，而不是最近一次系统通知回调。
- UI 概念稿由图像生成工具制作，不能直接作为布局或文字资源；实现必须使用确定性的 Compose 组件。

## 当前工作区与产物

- 首批功能、工作记录和 1.0 功能索引均已提交；
- 原始日志 `docs/2026_07_29_14_57_07_577.txt` 与
  `docs/notinomi-log-20260729-213523.txt` 属于用户输入，不纳入代码提交；
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`；
- APK SHA-256：`0b2c26cdc68bc8f381854a000a1322d9444d0c372c8bee766242219cbbc7c512`；
- Lint 报告：`app/build/reports/lint-results-debug.html`。
- UI V2：`docs/ui-concepts/notinomi-ui-v2-light.png`、
  `docs/ui-concepts/notinomi-ui-v2-dark.png`、
  `docs/ui-concepts/notinomi-ui-v2-settings.png`；
- 当前设置详情稿：`docs/ui-concepts/notinomi-ui-v3-settings.png`。
- 非系统音色方案：`docs/NON_SYSTEM_VOICE_PLAN.md`。

## 接手顺序

1. 阅读 `NOTINOMI_1_0_FEATURE_INDEX.md` 确认功能状态和优先级；
2. 阅读 `NOTINOMI_1_0_OPTIMIZATION_PLAN.md` 了解当前技术方案；
3. 阅读 `WORKLOG.md` 最新条目；
4. 检查 `git status --short`，保留用户日志；
5. 继续索引中的首个 P0 待实现或待验收项目；
6. 每批结束后更新功能索引、覆盖本文件并追加 `WORKLOG.md`。

## 验证命令

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 \
PATH=/opt/homebrew/opt/openjdk@17/bin:$PATH \
./gradlew testDebugUnitTest lintDebug assembleDebug --no-daemon -Pkotlin.incremental=false
```

提交前：

```bash
git diff --check
git status --short
```

可选 DeepSeek 联网冒烟测试必须由调用进程临时注入密钥：

```bash
NOTINOMI_DEEPSEEK_TEST_API_KEY='仅在当前终端输入' \
python3 scripts/connected_deepseek_test.py
```

不要把上述命令及真实值复制进工作日志、Shell 脚本或 Git。
