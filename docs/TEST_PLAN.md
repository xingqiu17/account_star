# 记账星 · 测试计划与验收记录

## 2026-12-18 · M0 工程验证

**M0 已验收，15/15 项完成。** 用户确认真机手动验收通过。自动化结果按实际执行的用例单独统计。当前只验证工程同步、构建、启动、主题及测试基础设施，未引入业务数据库或记账页面。逐项状态见[搭建清单](PROJECT_SETUP.md#5-m0-验收清单)。

| 检查 | 预期 | 本次实测 |
| --- | --- | --- |
| A01、A02 | Android Studio 可同步，根项目下仅三个模块 | AccountBook 同步成功，识别 app、domain、data |
| A03、A04 | domain 独立运行，依赖只指向允许的模块 | app 引入 domain 和 data，data 仅引入 domain。domain 测试验证 JVM 中无 Android Application 类，Flow 可正常工作 |
| A05、A06 | 仅使用独立缓存从空构建目录生成 Debug APK | 两轮离线构建通过后，收尾再次执行 `--offline clean verifyM0 --continue --rerun-tasks`，耗时 1 分 59 秒，174 项可执行任务全部执行。已用 aapt 核对 APK 名称、ID、版本、SDK 和权限 |
| A07、A09 | 安装 Debug 包，Hilt 能拉起应用和 Activity | 首轮 vivo V2571A，Android 16 / API 36 安装及启动测试通过。已生成 Hilt_AccountBookApplication 和 Hilt_MainActivity，使用独立应用 ID，未操作 AndroidTest |
| A08 | 在真实断网条件下冷启和强停重开 | 用户确认手机端断网启动、重开验收通过。依据手动反馈，未自动控制网络或强停进程 |
| A10 | 跟随系统明暗、关闭动态取色，大字号可读 | 用户确认切换明暗和放大字体通过。另有固定色板 JVM 断言、真机深色双倍字号用例通过 |
| A11、A15 | 合并清单无联网及无关敏感权限，仅显示启动验证页 | 已核对清单及 APK。设备上 INTERNET 权限检查返回拒绝。保留系统默认备份策略，未初始化业务数据 |
| A12 | 三组本机测试、真机测试和静态检查有可追溯结果 | 见下表。无生产源码的 domain、data 编译任务显示 NO-SOURCE，不计为测试 |
| A13 | 依赖声明与解析结果可复核 | 见版本复核 |
| A14 | 本地 Git、忽略规则及文档齐备 | 用户已初始化本地 main 分支，未配置远程。已检查 46 个待纳入文件及忽略规则。源码、Wrapper 和文档可见，SDK 本机配置、IDE 缓存、构建产物、签名、数据库及账本备份已排除。保留后续 Room schema JSON |

### 测试执行

| 类型 | 测试与预期 | 结果 |
| --- | --- | --- |
| domain JVM | DomainEnvironmentTest 检查 Android 类隔离及 Flow | 1/1 通过 |
| data JVM | DataEnvironmentTest 验证协程调度和状态传递 | 1/1 通过 |
| app JVM | ThemeTest 核对浅色、深色的背景、前景和主色 | 1/1 通过 |
| data 真机 | StorageEnvironmentTest 验证测试环境的私有目录可写 | 1/1 通过 |
| app 真机 | StartupTest 核对 Application、包名、无网络权限、标题和 Activity 重建 | 首轮 1/1 通过 |
| app 真机 | StartupAppearanceTest 深色、双倍字号，采样背景并检查三段文字可滚动到可见区域 | 后续单项报告 1/1 通过 |
| app 真机 | StartupAppearanceTest 浅色背景采样 | 未找到该方法的独立通过记录，不计入自动化通过数 |

跨轮次共确认 3 个不同的真机用例通过。第二轮批量测试安装测试包时返回 `INSTALL_FAILED_ABORTED`，该轮 app 执行 0 项，原因未定。当前 app XML 仅含后续单独执行的深色双倍字号用例，启动用例取自首轮记录。收尾时未重新安装测试包，保留手机上的普通调试版。

### 版本复核

- Gradle Wrapper 8.13、AGP 8.13.2、JBR 21.0.8，Java 和 Kotlin 目标 17。Kotlin 与 Compose 编译插件 2.3.20，KSP 2.3.7，Hilt 2.58。Gradle 自身打印的内置 Kotlin 版本不代表项目编译插件版本。
- Android SDK 36，最低 31，目标 36。应用名「记账星」，Debug ID 为 `com.asterfall.accountbook.debug`，版本 0.1.0（1）。
- 离线检查 app 的 debugRuntimeClasspath、debugAndroidTestRuntimeClasspath，data 的 debugRuntimeClasspath 和 domain 的 runtimeClasspath。Compose BOM 2025.10.01 对应 UI、Foundation 和测试库 1.9.4，Material 3 1.4.0。Core KTX 1.17.0、Activity Compose 1.11.0、Lifecycle 2.9.4、Navigation Compose 2.9.7、协程 1.10.2、AndroidX Hilt 1.3.0、AndroidX JUnit 1.1.5、Runner 1.5.2、Espresso 3.5.1 符合版本目录。
- Room、Paging、DataStore、WorkManager 仅规划版本，未作为本阶段业务依赖引入。

### 复测与证据

为保留 IDE 调试签名与真机结果，收尾在 `D:\workspace\accountbook-verify-20261218` 中执行。已逐一比对 34 个构建输入的 SHA-256，均与原工程一致。完整日志位于 `D:\workspace\gradle-account-book\m0-closeout.log`。受限会话无法写入用户目录的 analytics.settings，构建工具的统计初始化出现警告，构建仍成功。三个模块的 Kotlin 配置检查和 app 的 preDebugAndroidTestBuild 显示 SKIPPED，JVM 测试无跳过。

1. IDE 运行 `verifyM0 --continue`，生成调试包和设备测试包。命令行复检按 [README](../README.md) 同步缓存后运行，使用独立 Android 用户目录。命令行生成的调试密钥与 IDE 分开。
2. IDE 执行 `:app:connectedDebugAndroidTest :data:connectedDebugAndroidTest --continue`，手机按需允许本次 USB 安装。设备测试会管理调试包，完成后用 IDE 的 app 配置运行。使用测试环境，禁止清除真实账本。
3. 每次运行覆盖对应报告。JVM 结果在各模块 `build/test-results/`，设备结果在 `build/outputs/androidTest-results/connected/`。Lint 见 app、data 的 `build/reports/lint-results-debug.txt`，Detekt 见根目录 `build/reports/detekt/detekt.html`，ktlint 见 Gradle 控制台。
4. `ktlintCheck`（1.8.0）和 `detekt`（1.23.8）基础检查通过。Detekt 使用 Kotlin 2.0.21 编译器依赖，未做类型分析。data Lint 无问题。app Lint 在 IDE 联网检查为 0 错误、11 警告，离线为 0 错误、2 警告。两者均提示系统备份规则和基础图标单色层。保留当前系统备份策略，单色图标已放在 v33 限定资源中。联网检查另有 9 项版本更新提示，继续使用已验收版本。

### 运行按钮呈灰色时

先确认顶部选择 app 和已授权的手机。如果编辑器上方提示 Gradle 文件已变更，单击 **Sync Now**，在 Build → Sync 查看下载与导入进度。同步完成后用顶部 Run 启动。测试文件左侧的三角按钮会运行测试，测试结束后可能清理安装包。

### 后续复测

- 下次集中跑设备测试时，核对浅色用例 `lightModeUsesTheApprovedBackground` 有独立通过记录。需要保留多轮证据时，每次执行后单独保存脱敏结果。
- 在手机断开 Wi-Fi 和移动数据后，从桌面点击「记账星」，检查启动页。到应用信息强行停止后再次打开，确认无崩溃、无联网提示。完成后恢复原网络状态。无需清除数据。
- 在系统内实际切换浅色、深色和大号字体。确认背景与状态栏协调、文案不截断、横屏可滚动。结束后恢复原设置。
- Android 12 / API 31 另行补测。当前硬件只覆盖 API 36，不据此推断所有受支持系统均已通过。
