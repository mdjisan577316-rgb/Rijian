# 日笺 · RIJIAN

**你的生活，你的版本。**

日笺是一个面向个人的生活管理应用：把记账、日程、习惯、专注、日记和每日回顾放在同一个地方。它更希望成为可由使用者及其 AI 编程 Agent 自主改造的起点，而不是要求每个人接受同一套功能。

> 当前准备开源的基础版本为 Android 1.7.1 (10)，仍是内测状态。源码采用 MIT 许可；当前为内测预发布，不是稳定商业版本。旧数据迁移、覆盖升级、iOS 与真机性能仍需验证。

## 界面一览

以下为 1.7.1 Android 模拟器的演示数据截图，并不代表正式发行版。

<img src="docs/screenshots/home-demo-1.7.1.png" width="260" alt="日笺首页演示账本" /> <img src="docs/screenshots/more-demo-1.7.1.png" width="260" alt="日笺内测设置及版本" />

## 你可以怎么玩

- 不写代码：先在独立设备体验本机账本、日记、日程、专注、习惯和回顾。
- 想加入自己的功能：Fork 到自己的 GitHub 仓库，让 Codex、Claude Code、其他编程 Agent 或自己修改源码。
- 想删掉不喜欢的功能：可以在自己的分支修改 UI 和业务逻辑，不需要等待官方接受 PR。
- 想使用自己的服务：本机基础功能不需要 AI API；云同步可配置自己的 Supabase 项目，AI 可选择兼容的 HTTPS 模型接口和 Key。不要使用公共仓库维护者的账号、API Key 或数据库。

项目源代码采用 MIT 许可证；使用、修改与分发时保留版权及许可信息。第三方字体、构建工具、视觉资源的授权边界独立于项目源代码。

## 技术栈

Kotlin Multiplatform / Compose Multiplatform / Room / Ktor。Android 与 iOS 共用主要业务逻辑；Android 自动记账依赖用户主动授权通知监听，iOS 没有同等的跨应用通知读取能力。

| 路径 | 主要职责 |
|---|---|
| `shared/src/commonMain/kotlin/cn/rijian/daily` | 共享 UI、记录模型、离线持久化、迁移、导航 |
| `.../finance`, `.../planner`, `.../diary` | 记账与预算、日程/习惯/专注、日记 |
| `.../assistant`, `.../cloud`, `.../weather` | AI 提案、账号与同步、可选天气 |
| `androidApp` | Android 宿主、通知监听、提醒、旧 WebView 迁移、安装更新 |
| `iosApp` | Xcode/Swift 宿主 |
| `shared/src/commonTest`, `shared/src/jvmTest` | 跨平台和 JVM 测试 |

## 自己编译

准备 JDK 21、Android SDK 36、可访问 Gradle/Maven 的网络。Gradle Wrapper 为 9.4.1。进入包含 `settings.gradle.kts` 的根目录：

```sh
./gradlew :shared:jvmTest :androidApp:assembleDebug
```

Windows 使用 `gradlew.bat :shared:jvmTest :androidApp:assembleDebug`。

也可以在自己的 GitHub fork 中进入 Actions → Android build and tests → Run workflow，由独立构建任务运行 JVM 测试并生成 debug APK。该工作流为手动触发，不自动发布或部署；需确认自己的 Actions 用量。
APK 默认位于 `androidApp/build/outputs/apk/debug/`。使用 Android Studio 也可打开根目录构建。iOS 需要 macOS、Xcode 和自行配置的签名，未对本草稿完成 iOS 构建验收。

**不要卸载旧版来解决签名冲突。** 原有安装只有兼容签名才可以直接升级。自己的 fork 建议在独立设备或模拟器测试，并先改用自己的唯一 application ID 与 iOS bundle ID，再使用自己的签名；应用标识变化不会自动迁移旧账本。仅使用虚构数据测试。

## 给自己的 AI Agent

仓库内的 [AGENTS.md](AGENTS.md) 提供项目结构、测试入口和数据安全约束。
也可以直接交给它这段话：

> Read AGENTS.md, inspect the current repository, and summarize its architecture and known risks before editing. Work in my fork and create a branch. Implement my requested change in a small, reviewable patch. Protect existing records and account isolation, use synthetic data, never use production credentials, run tests and explain the changes and remaining limitations. Do not publish or deploy anything without my approval.

云同步搭建详见 [supabase/README.md](supabase/README.md)；独立个性化开发流程详见 [docs/FORK-GUIDE.md](docs/FORK-GUIDE.md)；已知问题见 [docs/KNOWN-ISSUES.md](docs/KNOWN-ISSUES.md)，数据与隐私说明见 [PRIVACY.md](PRIVACY.md)。

## 已知限制

1. 1.7.1 已报告通过 77 项 JVM 测试，Android 12 全新安装退出演示进入空本机账本成功；同一轮模拟器也有两次暂时无响应。改动后的社区候选源码已独立通过 77 项 JVM 测试及 Android Debug 构建验签，细节见 [docs/VERIFICATION.md](docs/VERIFICATION.md)。
2. 实际旧机故障根因、旧账本带图迁移、历史中断重试及同签名覆盖升级仍待真机验收。
3. iOS 功能、相册选图、部分配置变更场景仍待复测。
4. 社区候选默认禁用原维护者的远程更新源，独立维护自己的版本。非官方改版不受原维护者签名或更新通道支持。
5. 只在明确授权后访问第三方 AI、天气和云同步服务；靠用户自己的服务配置运行，不承诺永久免费或端到端加密。

## License

项目自有源码采用 [MIT License](LICENSE)。字体 Noto Serif SC 为 OFL-1.1，Gradle Wrapper 为 Apache-2.0，见 [LICENSES](LICENSES/) 和 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
