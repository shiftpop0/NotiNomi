# NotiNomi 当前交接快照

> 更新时间：2026-07-30
> 当前分支：`1.0`
> 首批实现提交：`fa4a477`
> 功能索引提交：`a0e2370`
> 微信通知 key 复用修复：`a1018ad`

## 当前目标

执行 [1.0 优化计划](NOTINOMI_1_0_OPTIMIZATION_PLAN.md)，将首版通知播报升级为可累计、可总结、支持手机脱车调试的稳定产品链路。

1.0 的全部功能范围和状态统一查阅
[功能与未来计划索引](NOTINOMI_1_0_FEATURE_INDEX.md)。新增的重点未来计划为 UI 界面优化和音色多选。

“打开微信后，同一通知 key 的后续消息不再播报”的 P0 回归已完成代码修复，当前最高优先级是真机确认。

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
- 微信通知撤回改为按通知实例发布时间边界取消，不再永久污染复用 key；
- 首页只在设备真正锁屏时按隐私策略清除最近消息；
- Debug 编译、23 项单元测试和 Android Lint 验证。

## 正在进行

- 安装修复版 APK，执行微信通知 key 复用回归；
- 验证打开微信和返回桌面不会清空最近消息；
- 通过后恢复小米 15 脱车完整链路验证。

## 下一阶段

1. 安装修复版 `app/build/outputs/apk/debug/app-debug.apk`；
2. 执行“收到消息 → 打开微信 → 回桌面 → 同会话再来消息”，确认第二条仍播报；
3. 确认普通切换 App 后最近播报仍显示，实际锁屏时按隐私设置隐藏；
4. 导出日志，检查新消息没有出现 `cancelledCount=1`；
5. 通过后继续手机模式、AI 和实车验收。

真机核心链路稳定后，按照功能索引依次进行 UI 视觉规范和系统 TTS 中文音色多选。

## 阻塞与风险

- 当前无构建阻塞；本机使用 Homebrew JDK 17 和 Android SDK 36；
- 工作区有用户提供的未跟踪日志文件，开发时不得删除或覆盖；
- DeepSeek 测试密钥不得写入仓库，真实联网测试必须显式注入或由用户在 App 内保存；
- 本轮功能尚未做真机/实车验收，不能把编译通过等同于产品验收；
- 微信严格增量差分需要更多实际通知样本，当前先覆盖已观察到的累计格式。
- P0 回归已通过单元测试和构建验证，但尚未在真实微信上确认 `StatusBarNotification.postTime` 的代次行为；
- “最近一条通知”仍表示最近一次成功播报，而不是最近一次系统通知回调。

## 当前工作区与产物

- 首批功能、工作记录和 1.0 功能索引均已提交；
- 原始日志 `docs/2026_07_29_14_57_07_577.txt` 与
  `docs/notinomi-log-20260729-213523.txt` 属于用户输入，不纳入代码提交；
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`；
- APK SHA-256：`d17e2d7d6ceca61ce1e07677b18add4b025678f101eaaf1d714dbd36d2b0e9bf`；
- Lint 报告：`app/build/reports/lint-results-debug.html`。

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
./gradlew testDebugUnitTest lintDebug assembleDebug --no-daemon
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
