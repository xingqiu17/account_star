# 记账星项目开发约定

## 最高原则：操作手感、操作体验永远优先

- **所有功能、动画、布局与重构都必须以「操作手感、操作体验永远优先」为第一准则**，任何新增能力或视觉修饰都不得以牺牲 60/120Hz 跟手度、响应速度与单手自然度为代价。
- **手势 / 滚动 / 翻页热路径硬约束**：禁止在拖动、滚动、翻页过程中触发无关整页重组、指针节点销毁重建、每帧全局坐标遍历（如列表项/页级 `onGloballyPositioned`）或滑行中段数据库/IO 阻塞；状态读取必须尽量下沉到绘制层、图层或滑停后的协程中。
- **审查口径**：可感知的掉帧、粘手、起手/落位顿挫或误触退化，与功能错误同级，视为**阻塞发布项**，必须定位根因并彻底修复。

## 按任务查阅

先读 [开发计划](docs/DEVELOPMENT_PLAN.md) 的当前状态和 [测试计划](docs/TEST_PLAN.md) 的最新基线与待测项。按改动范围查阅以下文档，避免重复加载全部材料：

- 业务范围与验收场景：[REQUIRMENTS.md](REQUIRMENTS.md)（保留现有文件名）。
- 分层、领域规则、主库、备份、导航与故障保护：[ARCHITECTURE.md](ARCHITECTURE.md)。
- 界面与交互规范：[docs/UI_DESIGN.md](docs/UI_DESIGN.md)。
- 产品介绍、发布说明与用户手册：[README.md](README.md)、[RELEASE_NOTES.md](RELEASE_NOTES.md)、[CHANGELOG.md](CHANGELOG.md)、[docs/USER_GUIDE.md](docs/USER_GUIDE.md)；依赖版本见 [gradle/libs.versions.toml](gradle/libs.versions.toml)。
- 已确认需求发生冲突时指出具体条款，先确认业务变更。

## 实施边界

- 仅保留 `app`、`domain`、`data` 三个 Gradle 子模块。`app` 依赖 `domain`、`data`；`data` 依赖 `domain`；`domain` 为纯 JVM，禁止 Android、Hilt、Room、Compose 依赖。
- 装配集中到 `app`。页面和 ViewModel 不得直接访问 DAO、数据库对象或文件读写实现。关键业务规则集中维护。
- Kotlin 使用英文标识符，关键业务注释和界面文案用中文。文案放在资源文件。遵守 `.editorconfig` 和版本目录，禁止动态依赖版本。
- 禁止引入联网权限、分析 SDK、真实账目样例、密钥或未经脱敏的诊断日志。禁止自动清库、破坏性迁移及通过卸载处理升级失败。
- 不触碰独立的 AndroidTest 测试工程及用户其他项目。AI 代理仅操作本地 Git，不推送、不代为分发安装包。

## 本机环境、构建与离线复检

- **工具链与基线**：Gradle Wrapper `8.13`、AGP `8.13.2`、JBR `21`（`D:\Software\android\jbr`）、Android SDK（`D:\Android\Sdk`）、Kotlin `2.3.20`（Android / JVM / Compose 插件）、KSP `2.3.7`、JVM 目标 `17`；`compileSdk` / `targetSdk 36`，`minSdk 31`。Room 结构已由 v1 无损升级至 [v4](data/schemas)（保留 `1.json`、`2.json`、`3.json` 与 `4.json` 及 `MIGRATION_1_2`、`MIGRATION_2_3`、`MIGRATION_3_4`），WorkManager 按需初始化（禁用自动 `WorkManagerInitializer`，测试 Runner 禁用真实后台入队）。
- **缓存隔离**：Android Studio 主缓存位于 `D:\Android\Gradle`，仅由 IDE 联网下载或更新依赖；命令行 / AI 代理使用独立工作缓存 `D:\workspace\gradle-account-book` 与独立 `android-user`，禁止在 IDE 构建期间同时清理同一工程。缺依赖时记录具体坐标，回 IDE 补齐后再单向同步（`.\scripts\Sync-GradleCache.ps1`，不清空目标）。
- **离线复检命令**（根目录独立 PowerShell 会话）：

```powershell
$env:GRADLE_USER_HOME = 'D:\workspace\gradle-account-book'
$env:ANDROID_USER_HOME = 'D:\workspace\gradle-account-book\android-user'
.\scripts\Verify-Offline.ps1 -Scope All
.\gradlew.bat --offline --no-daemon :app:assembleRelease --rerun-tasks
```

`Verify-Offline.ps1` 支持 `-Scope Domain | Presets | Data | App | All`。`All` 离线执行 `verifyM0 --continue --rerun-tasks`，覆盖三模块 JVM 单测、`ktlintCheck`、`detekt`、`lintDebug`、Debug APK 及两份 androidTest APK 编译（不安装、不执行设备测试）。

- **构建变体**：
  - `debug`：`app/build/outputs/apk/debug/app-debug.apk`（ID `com.asterfall.accountbook.debug`）
  - `staging`：`app/build/outputs/apk/staging/app-staging.apk`（ID `com.asterfall.accountbook.staging`，继承 `release` R8 缩减混淆 + 本机 debug 签名，适合在真机实测优化构建流畅度）
  - `release`：`app/build/outputs/apk/release/app-release-unsigned.apk`（ID `com.asterfall.accountbook`，R8 开启，映射在 `app/build/outputs/mapping/release/mapping.txt`，关闭额外 Compose 分组映射，未签名不可直接安装）

## 检查与交付

- 先运行改动模块对应测试，再做跨模块构建与静态检查；设备验证单列。测试结果须标明跳过、无测试源、失败与真实通过数。
- 无设备或设备未授权时保留待测记录。独立缓存产生的调试签名与 IDE 可能不同，真机仪器测试和安装统一由用户在 Android Studio 操作（详见 [docs/TEST_PLAN.md](docs/TEST_PLAN.md#用户真机待执行)）。不得清除真实应用数据，仅使用测试账本和隔离目录。
- 修改构建或行为时同步维护受影响的说明及验收记录。重大架构决策维护原编号和变更原因。
