# 记账星 · AccountBook

Android 12 及以上的本地个人记账应用。当前为 M0 工程验证版，启动页只展示应用名及启动状态。暂不支持记账，请勿使用真实账本测试。

## 打开与运行

用 Android Studio 打开包含 `settings.gradle.kts` 的工程根目录。使用 Wrapper 8.13、AGP 8.13.2、JBR 21 和 Android SDK 36。Kotlin 2.3.20 与 Java 的字节码目标统一为 17。SDK 路径通过 Android Studio 生成的 `local.properties` 指定。

1. 在 Gradle 设置核实 Gradle user home 和 JDK。本机主目录为 `D:\Android\Gradle`。执行 Sync Project with Gradle Files。
2. 在 Gradle 工具窗口执行根任务 `verifyM0 --continue`，下载并检查编译、测试、Lint、ktlint 和 Detekt 所需组件。此任务编译设备测试包，实际设备测试另行执行。
3. 如需设备测试，先在测试设备上运行 `:app:connectedDebugAndroidTest` 和 `:data:connectedDebugAndroidTest`。测试结束可能清理调试包。日常启动可跳过这一步。
4. 选择顶部的 `app` 和已授权的 Android 12+ 真机，使用 Run 启动。若按钮灰显，先检查 [Gradle 同步状态](docs/TEST_PLAN.md#运行按钮呈灰色时)。Debug 应用 ID 为 `com.asterfall.accountbook.debug`。Release ID 为 `com.asterfall.accountbook`，暂未配置正式签名。

## Codex 离线复检

Android Studio 构建结束且无 Gradle 任务占用缓存时，在项目根目录的独立 PowerShell 会话执行。先确认磁盘空间充足。脚本单向复制 Gradle 发行版与依赖缓存，不清空目标目录。

```powershell
.\scripts\Sync-GradleCache.ps1
$env:GRADLE_USER_HOME = 'D:\workspace\gradle-account-book'
$env:ANDROID_USER_HOME = 'D:\workspace\gradle-account-book\android-user'
.\gradlew.bat --offline --version
.\gradlew.bat --offline projects
.\gradlew.bat --offline clean verifyM0 --continue --rerun-tasks
```

仅限上述会话使用独立 Android 用户目录，避免默认目录的签名锁写入冲突。首次构建会生成独立的调试签名，离线 APK 用于构建复核。**真机统一使用 Android Studio 安装**，避免调试签名不同导致覆盖安装失败。不可卸载已有应用来绕过签名或迁移问题。

若缺少依赖，先在 IDE 执行对应任务，再重新同步缓存。离线 Debug APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。验证步骤与实际执行情况见[测试计划](docs/TEST_PLAN.md)。

## 工程导航

| 模块 | 职责 |
| --- | --- |
| app | Compose、Material 3、Hilt 装配及 Android 应用入口 |
| domain | 独立 Kotlin/JVM 领域层 |
| data | Android 库，后续负责持久化和仓储实现 |

[开发计划](docs/DEVELOPMENT_PLAN.md) · [工程搭建](docs/PROJECT_SETUP.md) · [本机环境](docs/DEVELOPMENT_ENVIRONMENT.md) · [需求](REQUIRMENTS.md) · [架构](ARCHITECTURE.md) · [UI](docs/UI_DESIGN.md)
