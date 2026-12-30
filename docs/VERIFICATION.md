# 社区源码独立验证

验证日期：2026-12-30。基于此仓库 1.7.1（10）社区源码；不复用之前 1.7.1 内测 APK。运行环境为 Linux x86_64、Temurin JDK 21、Gradle 9.4.1、Android SDK 36/Build-tools 36.0.0；使用独立构建目录，不配置任何原维护者的 AI、云端或签名密钥。

## 命令与结果

```sh
gradle --no-daemon :shared:jvmTest :androidApp:assembleDebug
```

- 16 个 JVM 测试套件，77/77 通过，0 错误、0 失败、0 跳过。
- Android Debug 构建成功。包名 `cn.rijian.daily.debug`，versionName 1.7.1，versionCode 10，SDK 26–36。
- 本次 APK（仅独立测试）31,704,619 字节，SHA-256 `8cb8b3fa85512c9bd9d10f19a1ce3376da0472c6c4c038a42c054f598372f0af`；apksigner 验签成功，临时 Debug 证书与原版不同。不能覆盖升级原有版本。
- APK DEX 内未发现原维护者的旧更新主机标识，包含“社区构建未配置独立更新源”提示。
- Gitleaks 8.30.1 扫描初始提交无发现；这仅是密钥扫描，不代表不存在所有类型的敏感数据或漏洞。
- Gradle wrapper jar 和 distribution 通过官方校验值核对。未主动调用任何生产 Supabase、AI API 或发布服务。

## 未验证

Android 真机安装/启动、旧账迁移、中断重试、真实通知识别、同签名升级以及 iOS 尚未通过本次验收。仓库 GitHub Actions 为手动触发的独立构建工作流，尚未在 GitHub Runner 上实际运行。第三方素材的发布权和所有依赖的完整许可清单须在公开仓库前确认。

## 独立 Fork 改造验证

从初始源码另行导出全新的隔离目录，仅修改每日回顾页面中的日标题：“每日回顾”→“我的今日小结”。未改动原仓库中的代码或数据模型，也没有配置任何用户服务。在已准备好的依赖缓存中，使用相同的测试、打包命令并加上 --offline 重新构建该副本：

- 77/77 JVM 测试再次全部通过（0 失败、0 错误、0 跳过），Android Debug APK 成功编译及验签。
- 对 APK 的 DEX 数据检查确认新标题只出现在独立改造版，原社区版中不存在该标题，证明此次修改确实编译进入了改造版。
- 该结果证明源代码可独立修改、编译，并保留原仓库不变；并未在设备上实际打开改造版 UI，不能替代设备测试。
