# 记账星 · M0 工程搭建实施方案

2026-12-18 · M0 搭建与验收记录。下文保留当时的配置和清单，当前版本以工程配置为准，日常运行与离线复检见 [README](../README.md)，进展见[测试记录](TEST_PLAN.md)。本文的编号独立于[架构设计](../ARCHITECTURE.md)和 [UI 设计](UI_DESIGN.md)。

**本机环境**　M0 验收时使用 Android Studio 2025.2.1 系列，JBR 21.0.8 位于 `D:\Software\android\jbr`，Android SDK 位于 `D:\Android\Sdk`。IDE 主缓存为 `D:\Android\Gradle`。Codex 仅在构建会话使用 `D:\workspace\gradle-account-book` 和其中独立的 `android-user`，不改全局配置。M0 真机已覆盖 Android 16 / API 36，API 31 兼容性仍待补测。

**交付目标**　在现有目录中建立一个可由 Android Studio 安装、由 Codex 离线重建的 Android 应用。真机断网后能启动、显示基础主题并重新打开。M0 仅有启动验证页及工程测试，账目规则、数据库表、预设数据、底栏和功能页从 [M1](DEVELOPMENT_PLAN.md) 开始。

## 1. 已确认配置

| 决策 | 实施约定 |
| --- | --- |
| Q1 应用名 | 桌面和应用标题使用「记账星」，工程名为 `AccountBook` |
| Q2 应用标识 | 基础包、app namespace 和基础 applicationId 均为 `com.asterfall.accountbook` |
| Q3 工程位置 | 原地使用 `D:\project\account_book`，保留现有文档和独立的 AndroidTest 测试工程 |
| Q4 构建工具 | Gradle 8.13、AGP 8.13.2、Kotlin 2.3.20，Java 和 Kotlin 统一输出 JVM 17 字节码 |
| Q5 缓存位置 | Android Studio 主缓存迁至 D 盘，保留 C 盘历史缓存 |
| Q6 下载方式 | Android Studio 联网获取依赖，Codex 仅执行离线构建 |
| Q7 引入节奏 | 集中规划版本，按里程碑引入实际使用的依赖 |
| Q8 Git | 初始化本地仓库，暂不创建或连接远程仓库 |
| Q9 构建隔离 | Debug applicationId 为 `com.asterfall.accountbook.debug`，Release 使用基础 ID。初始 versionName 为 `0.1.0`，versionCode 为 `1` |
| Q10 开发规范 | 建立项目级 AGENTS.md，记录文档索引、分层约束、离线命令和检查要求 |
| Q11 界面范围 | 单 Activity、固定应用配色、跟随系统明暗、中文资源和启动验证页 |
| Q12 文档维护 | 维护搭建方案、开发计划、环境记录。实施时补齐 README、AGENTS 和测试计划。架构发生变化时再同步架构文档 |
| Q13 缓存隔离 | 采用方案 A，Codex 在单独的可写目录构建，缓存只从主目录向工作目录同步 |

## 2. 目录和模块

### M0 创建清单

| 位置 | 文件或目录 | 用途 |
| --- | --- | --- |
| 根目录 | `settings.gradle.kts`、`build.gradle.kts`、`gradle.properties` | 统一插件和仓库，注册三个子模块。插件使用 Google、Maven Central 和 Gradle Plugin Portal，库使用 Google、Maven Central |
| 根目录 | `gradlew`、`gradlew.bat`、`gradle/wrapper/gradle-wrapper.jar`、`gradle/wrapper/gradle-wrapper.properties` | 固定 Gradle 发行版，随源码管理 |
| 根目录 | `gradle/libs.versions.toml`、`.gitignore`、`.editorconfig`、`config/detekt/detekt.yml` | 依赖版本、忽略项和质量规则 |
| 根目录 | `local.properties` | 仅存本机 SDK 位置，不入库 |
| 根目录及 docs | `README.md`、`AGENTS.md`、`docs/TEST_PLAN.md` | 运行说明、开发约束、测试记录 |
| 三个模块 | 各自的 `build.gradle.kts`、`src/main/kotlin/`、`src/test/kotlin/` | 独立构建及本机测试 |
| app、data | 各自的 `src/main/AndroidManifest.xml`、`src/androidTest/kotlin/` | Android 组件和设备测试 |
| app | `proguard-rules.pro`、`src/main/res/` 下的 `values/`、`drawable/`、`mipmap-*/` | 构建规则、中文文案、主题和启动图标 |
| data | `consumer-rules.pro` | Android 库对应用构建的规则 |

排除 IDE 本机状态、Gradle 和 Kotlin 缓存、各级 build 目录、密钥、签名文件、APK、AAB、真实数据库及账本备份。保留 Wrapper 和后续的 Room 结构文件。按实际文件建立目录，不创建空业务类。

### 模块边界和后续包路径

以下路径相对各模块的 `src/main/kotlin/com/asterfall/accountbook/`。Android 库的 namespace 使用 `com.asterfall.accountbook.data`，JVM 库的包名使用 `com.asterfall.accountbook.domain`。

| 模块 | 插件与工程依赖 | M0 内容 | 后续按需新增 |
| --- | --- | --- | --- |
| `:app` | Android Application，依赖 `:domain`、`:data` | `AccountBookApplication.kt`、`MainActivity.kt`、`ui/theme/`，按需增加 `di/` | `navigation/`、`ui/component/`、`ui/format/`、`feature/{ledger,entry,search,chart,category,settings,backup}/` |
| `:domain` | Kotlin/JVM，无工程依赖 | 独立 JVM 编译和测试 | `domain/{model,rule,result,repository}/`、`domain/usecase/{ledger,category,backup}/` |
| `:data` | Android Library，仅依赖 `:domain` | 验证 Android 库及测试配置 | `data/database/{entity,dao,migration}/`、`data/{repository,mapper,preferences,backup,storage}/`，M1 起在模块根目录 `data/schemas/` 导出 Room 历版结构 |

Hilt 由 app 装配。页面与 ViewModel 仅通过领域接口访问业务数据，评审时检查是否直接引用 DAO 或存储实现。domain 无 Android SDK、Room、Hilt 和 Compose 依赖。所有模块合成一个应用。

## 3. 版本和接入时机

下表记录计划版本。正式工程首次解析后，将实际版本和差异写入验收记录。插件和库采用固定版本，Compose 组件由 BOM 统一管理。工具链兼容性参考 [AGP 8.13](https://developer.android.com/build/releases/agp-8-13-0-release-notes)、[Kotlin 兼容表](https://kotlinlang.org/docs/gradle-configure-project.html) 和 [Hilt 版本记录](https://github.com/google/dagger/releases/tag/dagger-2.59)。

| 阶段 | 组件及版本 | 接入位置与检查 |
| --- | --- | --- |
| M0 | JBR 21.0.8、Gradle 8.13、AGP 8.13.2、Java/Kotlin 目标 17 | Gradle 使用现有 JBR，三个模块的字节码目标一致 |
| M0 | minSdk 31、compileSdk 36、app targetSdk 36，Build Tools 使用 AGP 默认 35.0.0 | 仅对 Android 模块配置 SDK |
| M0 | Kotlin Android、JVM、Compose Compiler 插件 2.3.20，KSP2 2.3.7 | app 启用 Compose 和 KSP，domain 使用 JVM 插件，data 按需启用 KSP |
| M0 | Compose BOM 2025.10.01、UI、Foundation、Material 3、预览及测试组件 | app 主依赖和设备测试使用同一 BOM，调试工具限制到 Debug |
| M0 | Core KTX 1.17.0、Activity Compose 1.11.0、Lifecycle 2.9.4、Navigation Compose 2.9.7 | app 接入生命周期、ViewModel、导航基础库 |
| M0 | Coroutines 1.10.2 | domain 使用 core，Android 模块按需使用 android，测试使用 test |
| M0 | Dagger Hilt 2.58、AndroidX Hilt 1.3.0 | app 的 Hilt 插件、运行库和编译器同版，检查生成代码及启动。暂不使用要求 AGP 9 的 Hilt 2.59 |
| M0 | JUnit 4.13.2、AndroidX JUnit 1.1.5、Runner 1.5.2、Espresso 3.5.1 | 运行实际测试，复核与 Compose 测试依赖最终解析的版本 |
| M0 | Android Lint 随 AGP、ktlint CLI 1.8.0、Detekt 1.23.8 | 分别检查资源、格式和静态问题。先验证基础分析，记录 Detekt 与 Kotlin 版本差异及未覆盖的类型分析 |
| M1 | Room 2.8.4、Paging 3.4.0 | data 接入 Room 运行库、编译器、分页与迁移测试。domain 使用 paging-common，app 使用 paging-compose |
| M2 | DataStore Preferences 1.2.0 | data 管理独立偏好 |
| M3 | Compose Canvas | app 复用 BOM 中的绘图能力 |
| M4 | WorkManager 2.11.0 | data 使用 `work-runtime-ktx` 补偿副本，app 通过 `Configuration.Provider` 按需初始化并共享 Hilt 单例，不使用 hilt-work。测试应用禁用后台入队，见 [M4B 清单核查](TEST_PLAN.md#m4b-后台补偿故障换库与脱敏日志) |

## 4. 方案 A 的离线构建流程

| 目录 | 用途 |
| --- | --- |
| `D:\Android\Gradle` | Android Studio 联网下载和更新依赖的主目录 |
| `D:\workspace\gradle-account-book` | Codex 可写的独立工作目录 |
| `C:\Users\xingqiu\.gradle` | 现有历史缓存，保留原状 |

1. 在 Android Studio 核实 Gradle 用户目录和 JDK。同步正式工程后执行 Debug 构建、单测、设备测试构建及质量检查，使对应插件、测试库和工具实际下载。
2. 等待主目录写入结束。将匹配 Wrapper URL 的 Gradle 8.13 发行包目录及 `caches/modules-2/` 的依赖文件和元数据按相对路径同步至工作目录。跳过锁文件和 `gc.properties`，不复制用户凭据、代理配置、初始化脚本及 daemon 状态。参阅 [Gradle 缓存复用说明](https://docs.gradle.org/current/userguide/dependency_caching.html#sec:cache_copy)。
3. 仅在 Codex 构建进程内指定工作目录。启动 Wrapper 前先确认对应发行版已就绪，避免 Wrapper 尝试下载。缺少构件时记录坐标，回到 Android Studio 补齐后再同步，不修改全局环境变量。
4. 确认 IDE 的 Gradle 任务全部结束，运行 [Sync-GradleCache.ps1](../scripts/Sync-GradleCache.ps1) 同步，随后在工程根目录的独立 PowerShell 会话中执行下列命令。首次验收使用 `--rerun-tasks` 检查测试确实执行。

```powershell
$env:GRADLE_USER_HOME = 'D:\workspace\gradle-account-book'
$env:ANDROID_USER_HOME = 'D:\workspace\gradle-account-book\android-user'
.\gradlew.bat --offline --version
.\gradlew.bat --offline projects
.\gradlew.bat --offline clean :domain:build :data:assembleDebug :app:assembleDebug
.\gradlew.bat --offline --rerun-tasks :domain:test :data:testDebugUnitTest :app:testDebugUnitTest
.\gradlew.bat --offline :app:lintDebug :data:lintDebug
.\gradlew.bat --offline ktlintCheck detekt
```

5. 独立 Android 用户目录产生的 Debug 签名与 IDE 可能不同。设备测试和安装统一从 Android Studio 执行，先运行两个 Android 模块的 connectedDebugAndroidTest，再用 app 配置 Run。静态检查版本和报告位置见[验收记录](TEST_PLAN.md)。依赖变化时重复同步和离线重建。电脑端离线构建与手机端断网运行分别验收。

## 5. M0 验收清单

实施顺序见[开发计划](DEVELOPMENT_PLAN.md)。勾选项仅表示已取得对应证据。记录日期、设备、命令、预期、实测和报告位置。无测试源、跳过或未执行不得计为通过。

- [x] M0-A01　Android Studio 正式工程同步成功，记录实际 Gradle 用户目录、JDK 和插件版本。
- [x] M0-A02　除根项目外只注册 app、domain、data 三个模块。
- [x] M0-A03　检查各模块依赖报告和源码，依赖方向与第 2 节一致。
- [x] M0-A04　domain 在无设备条件下独立运行 JVM 测试。
- [x] M0-A05　命令行生成 `app/build/outputs/apk/debug/app-debug.apk`，应用名、Debug ID 和版本符合第 1 节。
- [x] M0-A06　独立工作缓存下离线清理并重建成功，未回退到联网构建。
- [x] M0-A07　Android 16 真机可安装正式工程 Debug 包，原 AndroidTest 应用不受影响。
- [x] M0-A08　手机断网后可冷启动、强制停止并重开，无闪退。另列 API 31 待测结果。
- [x] M0-A09　KSP 生成 Hilt 所需代码，应用入口和 Activity 正常启动。
- [x] M0-A10　系统切换明暗后页面符合 UI 规范，关闭壁纸动态取色，放大字体后可读。
- [x] M0-A11　检查应用合并清单，无 INTERNET 及无关敏感权限，沿用系统默认备份策略。
- [x] M0-A12　各模块 JVM 测试、app 设备测试有实际通过数。Lint、ktlint、Detekt 基础检查结果可追溯，无未处理的阻断性问题。
- [x] M0-A13　核对版本目录和实际解析结果，无动态版本，差异有记录。
- [x] M0-A14　本地 Git 忽略项生效，无密钥、个人账本或本机缓存入库。README、AGENTS、测试计划和环境记录齐备。
- [x] M0-A15　启动页只验证工程运行，未初始化业务数据库或写入账目。

2026-12-18 已完成 15 项验收。A08、A10 包含用户手动验收反馈，自动化覆盖情况见[测试记录](TEST_PLAN.md)。当前真机为 Android 16，保留 Android 12 真机或模拟器补测项。暂不做正式签名、上架或分发。
