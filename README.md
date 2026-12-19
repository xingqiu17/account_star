# 记账星 · AccountBook

Android 12 及以上的本地个人记账应用。M1 调试版 0.2.0（versionCode 2）已接入月度账本和全屏新增页，真机验收未结束。请只用隔离测试数据。冷启动后点底栏「＋」记账，点左上角月份或左右滑动切月。图表、搜索、设置及编辑留待后续阶段。

用户试用发现首页滚动、打开记账页卡顿及收键盘后的焦点问题。见[复测清单](docs/TEST_PLAN.md#m1-试用反馈与复测)、[修复顺序](docs/DEVELOPMENT_PLAN.md#m2-启动前的体验修复)和 [M2 启动提示词](docs/DEVELOPMENT_PLAN.md#m2-启动提示词)。

## 打开与运行

用 Android Studio 打开包含 `settings.gradle.kts` 的工程根目录。使用 Wrapper 8.13、AGP 8.13.2、JBR 21 和 Android SDK 36。Kotlin 2.3.20 与 Java 的字节码目标统一为 17。SDK 路径通过 Android Studio 生成的 `local.properties` 指定。

1. 在 Gradle 设置核实 Gradle user home 和 JDK。本机主目录为 `D:\Android\Gradle`。执行 Sync Project with Gradle Files。
2. 在 Gradle 工具窗口执行根任务 `verifyM0 --continue`，下载并检查编译、测试、Lint、ktlint 和 Detekt 所需组件。此任务编译设备测试包，实际设备测试另行执行。
3. 需要自动化验收时，先看下方「M1 真机验收」。日常启动可跳过这一步。
4. 选择顶部的 `app` 和已授权的 Android 12+ 真机，使用 Run 启动。若按钮灰显，先检查 [Gradle 同步状态](docs/TEST_PLAN.md#运行按钮呈灰色时)。Debug 应用 ID 为 `com.asterfall.accountbook.debug`。Release ID 为 `com.asterfall.accountbook`，暂未配置正式签名。

## M1 真机验收

首次同步后在 Android Studio 的 Gradle 工具窗口执行 `:data:assembleDebug :data:assembleDebugAndroidTest :app:assembleDebug :app:assembleDebugAndroidTest`，再执行根验证任务。新增依赖为 Room 2.8.4（runtime、compiler、testing、paging）、AndroidX SQLite 2.6.2、Paging 3.4.0（common、compose）。使用系统 SQLite，v1 结构在 [data/schemas](data/schemas) 下，由 KSP 导出，随源码保留。

1. 只连接一台已授权、没有真实账本的测试机。Android Studio → Gradle → Execute Gradle Task 先运行 `:data:connectedDebugAndroidTest`（预计 22 项），检查开库保护和文件重开。若有失败，保留报告并暂停安装业务版。
2. 通过后运行 `:app:connectedDebugAndroidTest`（预计 5 项）。测试使用独立临时账本，设备测试工具可能移除调试包。只在允许管理测试包的设备运行，遇到签名冲突或要求卸载时停止。报告在对应模块的 `build/reports/androidTests/connected/debug/index.html`。
3. 自动测试结束后切回 `app` 配置，用 Android Studio Run 普通调试版。按 [M1 方案第 5 节](docs/M1_IMPLEMENTATION_PLAN.md) 做断网、强行停止后重开、跨月补记与外观验收。勿在手工验收中途运行可能移除调试包的任务。故障注入只在测试中进行。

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

缓存就绪后也可用 `.\scripts\Verify-Offline.ps1 -Scope Domain` 跑领域单测。`Presets` 跑 data 和 app 的 JVM 测试，`Data` 或 `App` 跑对应模块本机测试并编译设备测试包，`All` 运行 `--offline verifyM0 --continue --rerun-tasks`。脚本临时使用上述两个目录，结束后恢复会话变量，不清理工程或安装 APK。

仅限上述会话使用独立 Android 用户目录，避免默认目录的签名锁写入冲突。首次构建会生成独立的调试签名，离线 APK 用于构建复核。**真机统一使用 Android Studio 安装**，避免调试签名不同导致覆盖安装失败。不可卸载已有应用来绕过签名或迁移问题。

若缺少依赖，先在 IDE 执行对应任务，再重新同步缓存。离线 Debug APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。验证步骤与实际执行情况见[测试计划](docs/TEST_PLAN.md)。

## 工程导航

| 模块 | 职责 |
| --- | --- |
| app | Compose、Material 3、Hilt 装配及 Android 应用入口 |
| domain | 独立 Kotlin/JVM 领域层 |
| data | Android 库，负责 Room、系统 SQLite 适配、安全开库与仓储实现 |

[开发计划](docs/DEVELOPMENT_PLAN.md) · [测试记录](docs/TEST_PLAN.md) · [工程搭建与本机环境](docs/PROJECT_SETUP.md) · [需求](REQUIRMENTS.md) · [架构](ARCHITECTURE.md) · [UI](docs/UI_DESIGN.md)
