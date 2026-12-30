# 日笺 1.7.1（10）内测

在 1.7（9）源码上修复退出演示时的迁移入口。已有 Room 账本优先。中断后手动重试，标记本身不能证明没有旧数据。仅在旧偏好键缺失、未发现异常偏好文件、WebView 目录不存在或仅含锁文件和空 Default 时跳过渲染器。其他内容仍需实际读取、校验，无法确定时保留现场。临时演示仅使用内存，退出会再次尝试原账本。更多与中断页显示构建版本。

JDK 21、SDK 36，在根目录运行 sh gradlew :shared:jvmTest :androidApp:assembleDebug。独立目录检查可运行

    kotlinc androidApp/src/main/kotlin/cn/rijian/daily/legacy/StorageProbe.kt checks/StorageProbeCheck.kt -include-runtime -d /tmp/probe.jar
    java -jar /tmp/probe.jar

仅限独立测试设备、虚构数据。签名不同不能覆盖原应用。原机升级须由持有原签名的开发环境构建。验收范围见随附报告。
