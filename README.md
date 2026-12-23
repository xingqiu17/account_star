# 记账星 · AccountBook

**1.3.1 (versionCode 9)** · Android 12（API 31）及以上的本地个人记账应用。已通过本机全量离线回归与 Release R8 构建，未正式签名或对外分发。请只用隔离测试账本进行回归。

## 离线功能

- **账本**：按北京时间记账，金额以 `Long` 分保存。首页按月浏览、按日分组，分页明细与全量汇总分开计算。通栏页头用两道渐隐柔光，支出下方无框并列展示收入和差额，窄屏、大字或长金额时上下排列。除横滑与选月外，到底上拉看上月，历史月到顶下拉看下月，须在 1 秒内大幅过拉并松手。
- **录入**：底栏「＋」先选类别，再从底部滑出录入面板，仍可换类（展开时上方至少保留 1 行可见类别网格）。点把手或下拉收起可保留草稿；系统返回依次结束名称输入、收起面板、退出。左上角箭头直接退出，未保存的改动不会保留，也不会再弹确认框。金额框右侧有圆圈 × 清空金额，名称与日期胶囊合并为单行（日期靠右贴近右手拇指），常规竖屏数字键盘单键 54dp / 22sp（3 列 × 4 行，仅 `< 560dp` 极短屏/横屏才降级 6 列），支持连续记账、快捷名称和自定义金额键盘。记账、类别管理、检索共用默认四列的紧凑自适应网格，全应用统一弹窗与底部面板。
- **维护**：编辑、删除、并发冲突检查；39 个可见初始类别（可新增、改名、停用和启用），另内置支出/收入两条系统隐藏「未定义」类别（专属图标，仅供程序归类使用）。外观可跟随系统或固定浅色、深色。
- **支出分析**：按关键词、日期和类别组合检索，查看匹配明细、小计和总额。月度环形图与卡片内双列色点图例、排行同步高亮，点排行或每日趋势查看明细。
- **自动记账（可选，默认关闭）**：坚持 0 联网权限、无前台常驻服务、无无障碍识屏。在设置页「自动记账」子页提供全部独立开关（总开关、通知栏监听及微信/支付宝/银行 App 子开关、后台自动重连保活开关、可选银行动账短信及主流银行多选/自定义短号、入账提醒通知），所有通知类与需授权功能均默认关闭、按需引导授权。开启后台自动重连保活后，划掉任务栏、监听断连或开机/升级后均在后台静默恢复通知监听与 15 分钟周期巡检（零常驻通知、零显式弹窗），并提供电池优化白名单检测与原生一键放行入口。原始通知与短信文本仅在内存瞬时解析即丢弃，不落盘不进日志不进备份；自动入账归入系统隐藏「未定义」类别并优先保留商户名，支持 1 分钟三通道跨源防重与商户名回填、两阶段崩溃恢复、持久化编辑深链、防误删安全撤销及冷启动自动副本补偿。
- **数据保护与表格互通**：设置页从「导出数据」「导入数据」选择格式，亦支持从系统分享或文件管理器「用记账星打开」已解压的 `.xlsx` / `.csv` 账单直达导入预览。通过系统文件选择器（SAF）支持 `.accountbook` 完整手动备份、校验预览及整本替换导入，并支持导出全部账目为标准 `.xlsx` 表格及从 `.xlsx` / `.csv` 双模式追加导入（默认开启「跳过疑似重复账目」，按日期/收支/金额精确优先计数比对，也可关闭开关全量追加；未命中类别自动归入隐藏「未定义」）。健康主库在整本替换或表格追加导入前均自动保存一个唯一恢复点。授权目录后可自动写入双代副本，后台补偿失败时提示重试或重选目录。主库故障时可重新打开，或确认风险后从已验证文件隔离恢复。脱敏诊断日志仅由用户主动导出。

应用不申请联网权限。自动记账配置与本地防重快照独立保存在 `noBackupFilesDir`，主库保持 Room v1 且系统备份/迁移仅允许主库、关联文件和活动定位记录；是否实际传输由系统决定。`.accountbook` 与 `.xlsx` 导出文件**未加密**，请选可信目录，勿公开分享。`.accountbook` 导入为整本替换而非合并，`.xlsx` / `.csv` 导入为追加新增而非覆盖，故障恢复不能保证找回备份之后的记录。

## 工程与依赖

使用 Android Studio 打开含 `settings.gradle.kts` 的根目录，由 IDE 设置 `local.properties`。Wrapper 8.13、AGP 8.13.2、JBR 21、Kotlin 2.3.20（Android、JVM、Compose 插件）、KSP 2.3.7，Java/Kotlin 字节码目标 17。compileSdk / targetSdk 36，minSdk 31。

`:app` 负责 Compose、导航与 Hilt 装配，依赖 `:domain` 和 `:data`；`:data` 依赖 `:domain`，负责 Room、系统 SQLite、安全开库、备份和后台调度；`:domain` 是纯 JVM。Room [v1 结构](data/schemas) 未变。

直接依赖与工具见[版本目录](gradle/libs.versions.toml)：

| 用途 | 组件与版本 |
| --- | --- |
| 界面 | Core KTX 1.17.0、Activity Compose 1.11.0、Compose BOM 2025.10.01（UI、Foundation、Material 3、Tooling Preview、Debug Tooling） |
| 生命周期与导航 | Lifecycle 2.9.4（Runtime KTX、Runtime Compose、ViewModel Compose）、Navigation Compose 2.9.7 |
| 注入与异步 | Hilt Android / Compiler 2.58、AndroidX Hilt Lifecycle ViewModel Compose 1.3.0、Coroutines Core / Android 1.10.2 |
| 数据与调度 | Room 2.8.4（Runtime、Compiler、Paging）、AndroidX SQLite 2.6.2、Paging Common / Compose 3.4.0、DataStore Preferences 1.2.0、WorkManager Runtime KTX 2.11.0 |
| 测试 | JUnit 4.13.2、Coroutines Test 1.10.2、Room Testing 2.8.4、AndroidX JUnit 1.1.5、Runner 1.5.2、Espresso Core 3.5.1、Compose BOM 管理的 UI Test JUnit4 / Test Manifest |
| 静态检查 | Android Lint（随 AGP）、ktlint CLI 1.8.0、Detekt CLI 1.23.8 |

## 本机离线复检

先在 Android Studio 确认 Gradle 主缓存（本机 `D:\Android\Gradle`）与 JDK，Sync 后按需运行 `verifyM0 --continue` 和 `:app:assembleRelease` 补齐依赖。等待 IDE 构建结束。首次准备或更新工作缓存时运行 `.\scripts\Sync-GradleCache.ps1`，单向复制，不清空目标。缓存已齐可直接在根目录独立 PowerShell 会话运行：

```powershell
$env:GRADLE_USER_HOME = 'D:\workspace\gradle-account-book'
$env:ANDROID_USER_HOME = 'D:\workspace\gradle-account-book\android-user'
.\scripts\Verify-Offline.ps1 -Scope All
.\gradlew.bat --offline --no-daemon :app:assembleRelease --rerun-tasks
```

`All` 离线执行 `verifyM0 --continue --rerun-tasks`，覆盖三个模块 JVM 测试、静态检查、Debug 和两份 androidTest 包编译，不安装、不执行设备测试。可用 `Domain`、`Data`、`App` 单独复检。缺缓存时记录坐标，在 IDE 补齐后再同步。

- Debug：`app/build/outputs/apk/debug/app-debug.apk`，ID `com.asterfall.accountbook.debug`。
- Staging：`app/build/outputs/apk/staging/app-staging.apk`，ID `com.asterfall.accountbook.staging`。继承 `release` 的 R8 缩减与混淆配置并使用本机 debug 签名，可在 Android Studio 的 Build Variants 中直接选择 `staging` 安装到隔离测试机对比优化构建流畅度。
- Release：`app/build/outputs/apk/release/app-release-unsigned.apk`，ID `com.asterfall.accountbook`。R8 缩减和混淆开启，映射在 `app/build/outputs/mapping/release/mapping.txt`。不生成额外的 Compose 分组映射。未签名 APK 不能直接安装。

## 用户真机验收与安装

1. 只连接一台已授权、可管理测试包且无真实账本的设备。用 Android Studio 的 Gradle 工具窗口依次运行 `:data:connectedDebugAndroidTest`、`:app:connectedDebugAndroidTest`。查看各模块 `build/reports/androidTests/connected/debug/index.html`，失败先保留现场。测试工具可能移除调试包，应在手工记账前完成。
2. 用 Android Studio 选择 `app`、Debug 和目标设备，点击 Run。独立缓存的调试签名可能不同，不要混装。升级仅使用同包名、同签名的隔离测试安装；遇到签名冲突或迁移失败立即停止，不卸载、不清数据。按钮灰显见[同步排查](docs/TEST_PLAN.md#运行按钮呈灰色时)。
3. 按[真机清单](docs/TEST_PLAN.md#用户真机待执行)断网实测，另测 API 31、SAF、重启补偿、故障恢复和优化构建性能。优化构建由用户在本机用隔离测试签名安装，勿使用正式密钥或分发。

[变更记录](CHANGELOG.md) · [开发计划](docs/DEVELOPMENT_PLAN.md) · [测试记录](docs/TEST_PLAN.md) · [工程搭建](docs/PROJECT_SETUP.md) · [需求](REQUIRMENTS.md) · [架构](ARCHITECTURE.md) · [UI](docs/UI_DESIGN.md)
