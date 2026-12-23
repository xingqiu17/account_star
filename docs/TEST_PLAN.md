# 记账星 · 测试计划与验收记录

最新状态见 [M5 综合回归](#m5-综合回归)及[用户真机待执行](#用户真机待执行)。下文按时间保留各轮独立结果，不将早期设备验证算作 1.0.0 实测。

## 2026-12-18 · M0 工程验证

**M0 已验收，15/15 项完成。** 用户确认真机手动验收通过。自动化结果按实际执行的用例单独统计。M0 仅验证工程同步、构建、启动、主题及测试基础设施，当时尚未引入业务数据库或记账页面。逐项状态见[搭建清单](PROJECT_SETUP.md#5-m0-验收清单)。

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

## 2026-12-19 · 评审后新增验收场景

以下均为**待测**，不计入 M0。仅在隔离环境使用合成账本。按 [开发计划](DEVELOPMENT_PLAN.md) 分阶段执行，记录设备、构建、数据规模、实际结果和未覆盖项。

| 编号 | 阶段与测试层 | 操作与预期 |
| --- | --- | --- |
| T01 | M1 领域、界面，M2 编辑 | 输入 `1000.20` 保存为 100020 分，展示 `1,000.2`，编辑回填 `1000.2`。核对明细 `+1,000.2`、`−1,000.2` 和差额正、负、零。拒绝第三位小数及溢出。 |
| T02 | M1 领域，M2 类别，M3 检索 | 99 个 ASCII 字母加一个 🍜 合法，再加空格超长。类别测 20 和 21 个码点。全角、不间断空格仅在匹配时去首尾，原文不变。拒绝换行和制表符。 |
| T03 | M1 领域与界面，M3 图表 | 注入时钟从 `2026-12-31T15:59:59Z` 前进一秒。北京时间跨年，新开表单取 1 月 1 日，原表单日期和历史月份保持。前台跨日及回前台都刷新标签和趋势截止日。 |
| T04 | M1 数据库与界面 | 限制首批只加载 10 笔，同日共 15 笔各 1 元支出。首屏日小计为 15，翻页不变，组头不重复。追加同日收入、快速切月，验证收支分列且不混入旧月金额。 |
| T05 | M1 资源与查询 | 39 个预设项全部映射到图标，顺序符合清单，重开不重复。快捷名称同次数同日期时按创建时间、ID 决胜，名称取同一条记录。比较不同索引的实际查询计划与代价。 |
| T06 | M1 开库，M4c 系统恢复 | 分别核对云备份与设备迁移的排除项。模拟主库与定位记录不匹配、仅恢复点丢失、目录失权。前者停止写入，后两者不影响健康主库，不沿用旧同步结果。 |
| T07 | M2 事务与界面 | 同一类型只剩两个启用项，同时请求停用二者。只允许一次成功，版本只加一，另一类型不受影响。模拟无可用类别，检查修复入口。切换类型再切回时仅可重选启用项，取消不修改原记录。 |
| T08 | M3 数据库与界面 | 跨页、跨月、多选类别，含已停用项和字面量 `%`、`_`。用全量匹配明细核对逐日小计、总笔数和金额。拖动折线图只选日，不切月。 |
| T09 | M4a 文件与事务 | 导出时并发写入，核对快照版本与数据一致。导入预览后替换源文件、修改本机账本、模拟恢复点失败，分别验证固定快照、重新确认、原库不变。 |
| T10 | M4b 文件与状态 | 同秒同版本重试，模拟读回失败、提交前中断和提交后清理失败。失败不提前轮换，成功后两代均可恢复。手动导出、同名未知文件与旧目录不受影响。 |
| T11 | M4c 故障与并发 | 在副本写入过程中切换目录或恢复到新库，再放行旧任务。旧任务不能发布或写入新库。中断重开不误建空库，保留原文件，验证启动补偿和后台重试去重。 |

## 2026-12-19 · M1.1 领域规则

- 已按 README 单向同步，离线 Gradle 8.13、JBR 21.0.8，`projects` 确认三个模块。基线 `--offline verifyM0 --continue --rerun-tasks` 成功，171 项执行，JVM 各 1/1。未执行 clean，设备包仅编译。
- `scripts/Verify-Offline.ps1 -Scope Domain` 对应 `:domain:test`。首次脚本将单任务名按字符传参，未运行测试，已改为字符串数组。随后逐项观察金额解析与格式、汇总、码点与匹配、日期和类别用例在实现前失败，实现后复测。首轮跨模块检查因 ktlint 格式及 Detekt 行长、返回次数失败，拆分换算逻辑并按既有规范格式化，未调整规则。
- **最终结果**　domain 11/11，失败、错误和跳过均为 0。金额 3、汇总 1、名称 2、日期 2、类别 2、环境 1。T01 领域部分通过（含 .5、35.、第三位、极长数字、明细符号、差额和累计溢出），T02 领域部分通过（原文码点、Zs、Cc、Zl、Zp、ASCII 折叠），T03 领域部分通过（UTC+8 跨年、2000-01-01 下限、闰日、未来日期、月区间）。验证退款收入不改变支出、同名跨类、各类型启用保护和停用历史可读。
- `-Scope All` 重跑跨模块 172 项执行通过，含 ktlint、Detekt、Debug、设备测试包编译和 Lint。JVM 共 13/13（含上述 domain 及 data、app 环境或主题各 1），app Lint 0 错误 11 警告（9 项版本提示及备份和单色图标），data 无问题。Kotlin 配置检查 SKIPPED、Java 等 NO-SOURCE 均未计入测试。证据取自各模块 build/test-results 和 build/reports。
- 本阶段设备测试执行 0 项。T01～T03 的页面部分、T04～T06 仍待验证。

## 2026-12-19 · M1.2 预设与图标

- **T05 部分通过**　`PresetCategoriesTest` 首次对空清单断言失败，补全清单后验证支出 34、收入 5 的名称、顺序、名称合法性与键唯一性。`CategoryIconCatalogTest` 对空目录断言失败，映射后独立比对 39 项名称、稳定键、资源 ID 去重和未知键。键清单及来源见[图标记录](CATEGORY_ICONS.md)。
- **本机实测**　`-Scope Presets` 复测通过，`-Scope All` 重新执行 174 项成功，JVM 共 15/15（domain 11、data 2、app 2），失败、错误、跳过均为 0。ktlint、Detekt 通过，app Lint 0 错误 11 警告，data 无问题。SDK 工具 `VdPreview` 离线渲染并目测明暗两套 39 项，图形和收付礼金方向可区分。本机预览使用指定色值，未覆盖设备资源解析。
- **设备通过 1/1**　用户在 API 36 真机运行，已核对 app 的 connected XML（2026-12-19 06:18:11 UTC）。`CategoryIconResourceTest.allIconsRenderWithContrastInBothThemes` 失败、错误、跳过均为 0，验证两种主题下的 39 项资源名、实际绘制、图形去重及至少 3:1 对比度。未计入其他启动或主题用例。T05 的 Room 初始化与重开、快捷名称及索引对照留后续阶段。

- **反例复测**　按方案临时互换餐饮与游戏，data 清单测试如期失败（2 项中 1 项失败）。恢复原序后临时移除餐饮图标映射，app 目录测试如期失败（2 项中 1 项失败）。两项反例均已撤回，恢复原清单和图标后 `-Scope Presets` 成功。以上是测试有效性检查，不计作新增通过用例。

## 2026-12-19 · M1.3 安全开库与 Room v1

- **范围**　按确认的路线 A 接入 Room 2.8.4、AndroidX SQLite 2.6.2 和系统 SQLite。Android Studio 同步和构建后单向同步独立缓存。Codex 只用离线任务。M1.3 当时入口仍为 M0 验证页，后续已由 M1.6 替换。
- **本机通过**　`-Scope Data` 与 `-Scope App` 分模块验证通过。JVM 中新增 `ActiveLedgerStoreTest` 5 项和 `BackupRulesTest` 1 项，覆盖待初始化及活动定位、目录不可用、残留文件、换机缺本机标记、缺一端、恢复痕迹与两套备份白名单。复核合并 Debug 清单包含 allowBackup 和 dataExtractionRules，未声明 INTERNET。
- **结构证据**　[1.json](../data/schemas/com.asterfall.accountbook.data.database.LedgerDatabase/1.json) 可被 Git 识别，重复生成及设备测试包内 assets 内容一致，SHA-256 为 `0bf7240b5a749dcbf3fa5bcd93d9487cc6c7411117fa439da8ef599ed469fea0`。核对了三表、四个索引、限制删除外键、元数据 ledger_id 和 recovery_key。v1 没有历史 Room 版本。
- **额外本机检查**　用桌面 SQLite 3.50.4 在临时文件执行导出 DDL 和 34+5 预设，验证唯一约束、缺失父记录、限制删除、Long 分、回滚、重开、完整性及引用检查。破坏第一页 B 树页面类型后两次读取均检测到损坏，文件内容未变。此项独立于 JVM 数量，未覆盖 Android 系统回调。
- **真机待执行**　M1.3 时未检测到已连接设备，后续用户选择自行验证。此阶段预期 19 项，含 M0 存储环境 1、`SafeOpenTest` 10、`LedgerBootstrapTest` 8。M1.4～M1.5 增加 3 项后 data 共 22 项。使用测试包 cache 下独立临时目录。无需在启动页操作。
- **设备验收重点**　T05 验证并发首次打开、39 项顺序、元数据、索引、外键与重开不补种。T06 验证初始化中断、身份错配、旧库消失、空库、过新版本、模拟升级失败、空间不足注入和会话失效回滚。损坏测试分别比对主文件和已有 WAL、SHM、journal 在拒绝打开及重试后的字节，另测实际损坏页与运行中回调注入。真实系统传输、外部目录授权与恢复点回退留 M4c。未通过设备保护检查前，M1.3 保持待验收。

## 2026-12-19 · M1 统一验证

按用户调整后的流程，M1.4～M1.7 一并实现后运行本机验证，设备由用户自行测试。Debug 0.2.0（2）包名为 `com.asterfall.accountbook.debug`。核对 aapt2 输出，应用未申请 INTERNET。合并后的 app 测试清单已使用 `LedgerTestRunner`，以临时私有目录隔离普通调试账本。项目未增加 Gradle 子模块。

- **本机最终通过**　`scripts/Verify-Offline.ps1 -Scope All` 运行 `--offline --no-daemon verifyM0 --continue --rerun-tasks`，57 秒，177 项执行。已逐模块核对 XML，JVM 27/27（domain 13、data 7、app 7），失败、错误、跳过均为 0。4 项 Gradle SKIPPED 及 22 项 NO-SOURCE 均未计为测试。Debug、两个 androidTest 包编译、ktlint、Detekt 通过。Android Lint 中 data 无问题，app 0 错误、10 警告（9 项版本提示、1 项单色启动图标）。未升级工具链。导出 schema 与测试 APK 中的内容一致。
- **新增覆盖**　用例测试验证无效字段不调用仓储、北京时间、原名和分值。表单状态测试验证交替双击、在途冻结、失败后按原意连续保存、基线重置、再次主动提交相同内容、切方向清类别和非法输入。首页状态测试验证 A→B→A 的迟到汇总、未来月拒绝及会话失效。以上使用受控仓储和时钟，不计作真实 Android 运行。

- **过程**　首次离线编译报告无法解析 `androidx.paging:paging-common:3.4.0`。Android Studio 已下载依赖并完成构建，单向同步后独立缓存仍有旧进程复用元数据的现象，改用 `--offline --no-daemon` 后离线编译成功。首轮 Detekt、ktlint 未通过，已整理方法参数、状态处理、循环、行长和测试源码目录。系统 SQLite 转发类因必须实现完整接口，仅该类标注 TooManyFunctions 例外，保留全局检查阈值。
- **额外 SQL 验证**　桌面 SQLite 3.50.4 在临时库运行导出表结构及 DAO SQL。空月为零，15 笔同日各 100 分支出按 ID 倒序取 10+5 条，小计 1500 分。新增收入 10000 分、跨月样本和停用类别后，月汇总与日小计仍为收入 10000、支出 1500。版本上限条件更新为零行，手动回滚后金额不变。此项与 Android Room 事务及分页回归分开记录。
- **T05 索引对照**　桌面合成数据 100000 笔、500 类、2015-01-01～2025-12-31，同一快捷查询预热 2 次、计时 10 次，两方案前十项相同。三列与追加 created_at、id 倒序的五列索引均命中类别条件。五列省去窗口排序的最后两列临时 B 树，最终排序仍需临时 B 树。查询中位数分别 84.94 / 79.55 ms，单次批量写入 2956 / 4054 ms，文件 12234752 / 13033472 字节。构建期间的本机样本仅供参考，保留 Q26 三列索引，设备性能和 Q70 仍待测。
- **待真机**　按 [README](../README.md) 在隔离测试机运行 data 22 项和 app 5 项。app 包含 Hilt 与重建 1、故障页浅深色及大字体 2、图标 1、实际录入 1。核对本轮 connected XML，不能沿用 M0/M1.2 报告。其后用 Android Studio Run 普通调试版，按 [方案第 5 节](M1_IMPLEMENTATION_PLAN.md) 验收断网记账、强停重开、跨月查看、连续保存、输入法、滚动和读屏。M1 不提供用户可触发的故障注入按钮。

## M1 试用反馈与复测

2026-12-19，用户直接使用应用，反馈启动相对顺畅、首页下滑和进入新增页明显卡顿，并要求收起名称输入法后立即回到金额。未提供构建类型、账目规模、帧数据或本轮设备自动化报告。保留上轮本机 27/27 记录。以下为修复前三项反馈和复测步骤，M1.8 未完成整体验收。真机由用户操作。

| 场景 | 用隔离测试数据复现 | 修复后逐项核对 |
| --- | --- | --- |
| 名称转金额 | 新增时先输金额 `12.`，选餐饮，名称输入「午餐」。分别用输入法完成、系统返回键或手势、输入法隐藏按钮收起。另测直接点金额和空金额 | 无需再点，金额末尾光标可见，自定义键盘立即可用。按 5 得 `12.5`，空金额得 `5`。名称、类别、日期不变。首次返回不退出、不保存、不弹确认。再点名称可继续输入 |
| 首页下滑 | 先用一屏以上同日明细，再用跨多天且足以触发分页的明细。分别慢滑、快速滑动、反向滑回，记录卡顿位置，区分普通行、吸顶交界和加载更多 | 画面跟手，无明显停顿或跳位。组头不重复，日月金额不随翻页改变。复查 T04、左右切月和从新增页返回的位置 |
| 点击「＋」 | 进程首次打开账本后点一次「＋」，输入一位，放弃后重复进入。分开记录首次和后续进入，分别核对空月和有明细月份 | 转场连贯、类别出现时无明显跳动，首次按键生效，不重复入栈。记录从点击到金额可输入、类别可选的时间，确认普通保存和「再记一笔」仍正常 |

- **输入补测**　小屏、大字体、外接键盘、切后台、日期面板、连续记账。检查无双键盘、无焦点来回跳动，弹窗和保存过程不被打断。在 M2 编辑页复用同组用例，保留原始回填值，取消不修改记录。
- **性能对照**　修改前后使用相同设备、系统、刷新率、构建类型和合成数据，记录总笔数、当月笔数、样本次数、可复现次数。可采集帧时间线时，对齐触摸、转场、分页和绘制时点，比较慢帧数、总帧数和最长帧。只有主观反馈时如实记录，不填估算耗时。留存脱敏摘要。
- **结论边界**　Q70 的主入口切换和事务提交各有独立计时口径。点「＋」进入表单和滚动流畅度单列，不套用提交耗时阈值。M5 在优化构建上补全性能矩阵。编译、JVM 结果不能替代触控、系统输入法或真机帧表现。

## M2.0 本机复验

- 对照 `cdbfef6`：由仅看名称焦点改为跟踪本次 IME 显隐，金额光标空值在占位前、有值在末尾。首页由逐行约束子组合和逐笔计数改为外层判断宽度、按有序快照二分日期边界。新增页按网格行数预留高度，移除默认淡入淡出，按键从最新草稿续输。
- `Verify-Offline.ps1 -Scope All` 整改后通过，98 秒，177 项执行。JVM XML 33/33（domain 13、data 7、app 13），失败、错误、跳过均 0。Gradle SKIPPED 4、NO-SOURCE 22，不计入测试。Debug、两份 androidTest 包编译、Detekt、ktlintCheck 通过；Lint 0 错误，app 1 警告、data 0 警告。
- 未运行设备测试。上表三项交互和性能对照、M1 遗留 data 22 项与 app 5 项设备验收仍待用户实测，无帧耗时结论。

## M2.1～M2.4 合并复验

- 本机离线 All 通过，JVM 39/39。按检查点 `8dc7995` 的测试清单复核拆分：domain 16、data 7、app 16。为合并验收结果，不拆作四轮执行。
- 编辑删除、类别并发停用、主题持久化与联动的真实 SQLite 和界面行为另待设备验证。

## M3 检索与图表

- `Verify-Offline.ps1 -Scope All` 最终通过，82 秒，179 项执行。JVM XML 48/48（domain 20、data 8、app 20），失败、错误、跳过均 0。Gradle SKIPPED 4、NO-SOURCE 20，不计为测试。Debug、两个 androidTest 包编译、Detekt 和 ktlintCheck 通过；Lint 0 错误，app 仅既有单色启动图标警告，data 无问题。
- JVM 覆盖关键词原文校验、日期边界、类别合并与排序、趋势补零和日均、绑定参数数量与筛选谓词、300 ms 防抖和查询代次、跨日更新及选中项失效。Room v1 和导出 schema 未变。
- 待设备：在隔离账本运行 `LedgerRepositoryTest` 新增两项 T08，核对组合筛选跨页小计、改名使分页失效、转收入后汇总刷新、图表不抵减收入。手工复测从三主页搜索、图表排行和单日跳转、编辑返回保留筛选与位置、跨北京零点、折线拖动不切月及读屏。排行历史月取完整自然月，当月上限取北京今天。

## M4A 手动备份、恢复点与自动副本

- 本机 `Verify-Offline.ps1 -Scope All` 通过，79 秒，179 项执行。核对 JVM XML：domain 22、data 19、app 22，共 63/63，失败、错误、跳过均为 0。Gradle SKIPPED 4、NO-SOURCE 20 不计入测试。Debug、两个 androidTest 包编译、Detekt 和 ktlintCheck 通过。Lint 0 错误，app 原有单色启动图标警告 1，data 0。
- JVM：v1 严格解析、原始字节摘要、格式/业务错误及限额拒绝，100001 笔合成记录流式往返；空账本、合并窗口、发布中变更、暂停排空、双代轮换、旧目录保护、重试上限、缺失最新文件后的启动补偿；替换事件与迟到故障隔离、首页只重试副本、备份白名单。实际限制：压缩包 128 MiB，清单 16 KiB，类别 16 MiB / 5 万条，账目 180 MiB / 50 万条，解压总量 192 MiB。JVM 往返不等于真机性能验收。
- 设备未运行：在隔离测试机执行 `BookTransfersTest` 四项，验证 T09 固定快照、版本冲突、恢复点失败和再次轮换、旧句柄拒写、并发导出与 T10 读回失败不轮换。另用真实 SAF 复测首次授权、重名、断电、空间不足、权限失效、关闭重选和未加密提示。恢复点及暂存在 `no_backup/ledger/` 下，副本配置为 `no_backup/copies.preferences_pb`，系统备份白名单不变。
- 4A 只有活跃期调度与健康开库补偿。WorkManager、Q71 故障换库、Q72 日志见下节。

## M4B 后台补偿、故障换库与脱敏日志

- 工作缓存补齐 `androidx.work:work-runtime-ktx:2.11.0` 后，`Verify-Offline.ps1 -Scope All` 离线通过，82 秒，179 项执行。JVM XML 核对：domain 22、data 28、app 23，共 73/73，失败、错误、跳过均 0。Gradle SKIPPED 4、NO-SOURCE 20 单列。Detekt、ktlintCheck、Debug、两个 androidTest 包编译通过；Lint 0 错误，app 仅既有 `MonochromeLauncherIcon` 警告，data 无问题。
- 合并 Debug 清单仅有 `WAKE_LOCK`（执行任务）、`RECEIVE_BOOT_COMPLETED`（重启重排）及应用自有动态接收器签名权限。保留 SystemJobService、ForceStopRunnable 接收器和 RescheduleReceiver；Startup 保留表情、生命周期和 ProfileInstaller，不自动初始化 WorkManager。未引入 INTERNET、网络状态、前台服务权限或 Work 诊断接收器。`LedgerTestRunner` 使用独立目录并关闭后台副本入队和执行。
- JVM 验证 T06 白名单、失权清除成功状态，T11 同一发布锁、旧目标/库任务拒绝、重试间隔 30/60/120/240/480 秒与停等、定位记录中断续切及保全失败回滚；另测恢复预览确认/取消、防重复安装、Q72 字段过滤、导出复核、写失败隔离和 7 天 / 2 MB 上限。
- 设备执行 0 项。待在隔离测试机运行 `BookTransfersTest`、`SwitchRestartTest`、`StartupAppearanceTest`，核对实际 SQLite 文件与 WAL/SHM/journal、复开和主键续写、缺失恢复点与失权、空目录后台拒建。另用独立测试账本实测系统迁移、进程终止和重启后 JobScheduler 补偿、SAF 目录失权与日志导出；JVM 调度测试不等于系统实际投递。

## M5 综合回归

版本 `1.0.0`（3）。下表为各检查点本机离线 JVM 通过数，同一用例跨轮重复执行不累加。androidTest 编译和设备执行均不计入表内。

| 阶段 | domain | data | app | 通过 / 总数 |
| --- | ---: | ---: | ---: | ---: |
| M2.0 | 13 | 7 | 13 | 33/33 |
| M2.1～M2.4 | 16 | 7 | 16 | 39/39 |
| M3 | 20 | 8 | 20 | 48/48 |
| M4a～M4b | 22 | 19 | 22 | 63/63 |
| M4c | 22 | 28 | 23 | 73/73 |
| M5 初验 | 22 | 28 | 23 | 73/73 |
| M5 阻塞修复复验 | 22 | 31 | 24 | 77/77 |
| M5 双上限复验（方案已替换） | 22 | 32 | 24 | 78/78 |
| M5 统一主键上限与续写闭环 | 22 | 32 | 24 | 78/78 |

**统一主键上限与续写闭环（当前）**

- `Verify-Offline.ps1 -Scope All` 通过，82 秒、179 项执行。JVM XML 78/78，失败、错误、跳过均 0；Gradle SKIPPED 4、NO-SOURCE 20 单列。Debug 和两份 androidTest APK 编译通过，Detekt、ktlintCheck、两模块 Lint 均无问题。离线 `:app:assembleRelease --rerun-tasks` 含 R8，86 秒、92 项执行，0 警告、0 错误。
- 类别和账目在导出、自动副本、外部导入、恢复点及故障恢复中均使用 `1..MAX_RECORD_ID`（`Long.MAX_VALUE - 1`）。`ArchiveTest` 验证上限可读，零、负数及 `Long.MAX_VALUE` 拒绝；临界归档读入后追加空洞 ID，再导出并重新读入，原 ID 和外键保持不变。
- 本机 SQLite 3.50.4 内存库使用实现中的分配与序列重建 SQL，临界两表各新增 10 条、快照重载后再新增、回退恢复、普通序列重建及同会话自增到顶转空洞均通过。核查外键及 `EXPLAIN QUERY PLAN` 主键索引。此项独立于 JVM 归档往返，不计入设备通过数。
- 设备执行 0 项。`BookTransfersTest` 待实测临界文件导入、连续新增两表、手动导出、自动副本、同一导出文件外部预览并整本替换、再次新增及恢复点还原。每次成功替换只保留最近一个恢复点；另测直接回退普通账本后恢复两表自增及空表从 1 续写。

**双上限复验（历史，已由统一上限替代）**

- `Verify-Offline.ps1 -Scope All` 通过，78 秒、179 项执行。JVM XML 合计 78/78，失败、错误、跳过均 0；Gradle SKIPPED 4、NO-SOURCE 20 单列。Debug 与两份 androidTest APK 编译通过，Detekt、ktlintCheck、两模块 Lint 均无问题。离线 `:app:assembleRelease --rerun-tasks` 含 R8，88 秒、92 项执行，0 警告、0 错误。
- 当时内外使用不同上限，导出成功的高位主键文件可能无法重新导入。复审否决了该方案及其拒绝重导入的测试预期。
- 本机 SQLite 3.50.4 内存库执行实现中的序列重建与查询 SQL，验证两表临界值后连续新增 10 次、低位和高位恢复、越界回滚、空表从 1 续写。单列，不计入 JVM 通过数。
- 设备未执行。`BookTransfersTest` 待验证完整导入、连续新增、手动导出与自动副本、双向恢复点还原及本机新增越界回滚。整本替换现在按新内容重建序列，旧序列耗尽不再阻止合法替换，取代下文上一轮的旧预期。

**前轮记录**

- 阻塞修复后 `Verify-Offline.ps1 -Scope All`：80 秒，179 项执行，BUILD SUCCESSFUL。按 `domain/build/test-results/test` 和 `data`、`app` 的 `build/test-results/testDebugUnitTest` XML 统计，失败、错误、跳过均 0。Gradle SKIPPED 4、NO-SOURCE 20 不计为用例。Debug APK 和两份 androidTest APK 编译通过。Detekt、ktlintCheck 0 问题；默认启动图标复用已有单色资源，app、data Lint 均 0 警告、0 错误。
- 修复前复现、修复后通过的 JVM 用例：切换目录和关闭副本分别等待在途写入结束、普通变更遇到最新副本损坏时保留上一代、类别与账目主键限制为 `1 until Long.MAX_VALUE`、编辑失败后确认删除优先于保存重试。原目录切换用例改为两项，JVM 总数净增 4。Release R8 离线重新执行 92 项，89 秒通过，0 警告、0 错误。
- 新增 3 项 androidTest 仅编译，待设备执行：`SwitchRestartTest` 验证后台会话撤销后重新打开及故障独占；`BookTransfersTest` 验证非法归档不污染 `sqlite_sequence`、本地序列已耗尽时普通替换整体回滚。
- 首次离线 Release 缺少 `org.jetbrains.kotlin:compose-group-mapping:2.3.20`。关闭额外 Compose 分组映射，不关闭 R8，不跳过检查任务。`--offline --no-daemon :app:assembleRelease --rerun-tasks` 复验 89 秒，92 项执行，含 `minifyReleaseWithR8`，无 R8 警告。`app-release-unsigned.apk` 经 apksigner 确认为未签名，不可直接安装。
- 核对 `app/build/outputs/mapping/release/` 的 configuration、mapping、seeds 和 APK 中解出的 DEX。业务 ViewModel 已混淆；`CopySyncWorker` 原类名、公开 `(Context, WorkerParameters)` 构造器和 Room `LedgerDatabase_Impl` 保留。Room、DataStore、Hilt 和导航沿用库规则，路由使用字符串和基本类型，无全包保留或忽略警告。静态核验不替代优化构建实机启动。
- Debug / Release 合并清单与 APK：版本均为 1.0.0（3），最低 API 31、目标 36。权限仅 WAKE_LOCK、RECEIVE_BOOT_COMPLETED 和各自包名下的动态接收器签名权限；无 INTERNET、ACCESS_NETWORK_STATE、FOREGROUND_SERVICE。`allowBackup=true`；按资源表解析两包的 `data_extraction_rules`，云备份与设备迁移均仅包含 `database/ledger.db`、其 `-wal`、`-shm`、`-journal` 和 `file/ledger/active`。

### 首页与搜索页分页快照回归

- `Verify-Offline.ps1 -Scope All` 复验通过，143 秒、179 项执行。JVM XML 78/78（domain 22、data 32、app 24），失败、错误、跳过均 0。Gradle SKIPPED 4、NO-SOURCE 20 单列。Detekt、ktlintCheck 通过，app、data Lint 均无问题。Debug 与两份 androidTest APK 编译通过。
- 离线 `:app:assembleRelease --rerun-tasks` 含 R8，140 秒、92 项执行，0 错误、0 警告。
- [ ] `GroupedRowsTest` 两条列表路径各 2 项，仅编译，设备执行 0 项。隔离测试机运行后核对空快照首次载入历史记录、长列表滚至末尾后缩短、等长换 ID 后按新键定位并点击、清空无残留，以及同日跨页预取、组头唯一和全日小计不变。
- [ ] 真机使用已有当月历史账目的测试账本，强停后冷启首页，再首次检索历史支出。核对首屏、日期、金额和点击进入的记录，滚动追加及切换条件均无闪退。

### 2026-12-20 · 1.0.1（versionCode 4）性能优化与全应用 UI 精修

- 合并至 `main` 后实测 `Verify-Offline.ps1 -Scope All` 与离线 `:app:assembleStaging :app:assembleRelease` 全部通过（总耗时 3 分 17 秒，退出码 `0,0`）。
- 核对 JVM XML：**85/85 通过**（domain 22/22、data 32/32、app 31/31），失败、错误、跳过均为 0；新增 `DateWheelTest`（4 项）、暖色表面容器测试、类别首帧预热与换库重置测试、水平切月手势阈值测试。
- ktlint、Detekt（`maxIssues: 0`）通过；`data` Lint 无问题，`app` Lint 0 错误（仅 9 项既有 `libs.versions.toml` 的 `NewerVersionAvailable` 版本提示，零源码/资源/清单警告）。Debug、本地 debug 签名 `staging`（R8 开启）与未签名 `release`（R8 开启）及两份 androidTest APK 均编译通过。
- [ ] 设备执行 0 项。待用户在隔离测试机优先选择 Android Studio `staging` 变体实测：首页竖滑/横滑切月跟手度、点「＋」首帧速度、名称转金额 IME 收起与光标恢复、纯 Compose 吸附日期滚轮与底部月份网格、640×320dp 短屏/横屏记账可达性、快速连点返回防白屏、320dp 双倍字号检索筛选栏及两张图表与设置页视觉效果。

### 2026-12-22 · 1.1.0（versionCode 5）设置页瞬闪修复、系统隐藏「未定义」类别与 Excel / CSV 导入导出

- 本机离线验证：`Verify-Offline.ps1 -Scope All`（1 分 44 秒，179 项执行）与离线 `:app:assembleStaging :app:assembleRelease` 均退出码 0 通过。
- 核对 JVM XML：**120/120 通过**（domain 24/24、data 55/55、app 41/41），失败、错误、跳过均为 0；ktlint、Detekt（`maxIssues: 0`）、app/data Lint 均无问题，两份 androidTest APK 编译通过，已核对 Release 合并清单无联网权限。
- 核心回归覆盖：系统隐藏「未定义」类别（41 条初始预设、保留名/系统图标拦截、`.accountbook` 普通图标禁用「未定义」、搜索有记录可见、编辑只读保留）；`.xlsx` 导出往返、`.xlsx`/`.csv` 流式解析（UTF-8/GB18030、RFC 4180、1900/1904 日期、稀疏列、富文本、公式缓存、严格千分位金额、显式空类型拒绝、微信/支付宝转账与中性交易跳过、单行 256 列 / 262144 字符 OOM 上限与 ZIP 炸弹防护）；设置页静默刷新不弹模态窗、请求代次隔离、首次中断自动补刷与预览互斥。
- 审查结论：架构师与「老法师」并行全局只读审查通过（首轮发现 6 项阻塞问题，全部修复并补测后复验 `PASS`）；因离线无自动截图环境，本次未执行截图 `UI验收`。
- [x] 用户已于 2026-12-23 完成手工真机测试，确认未发现恶性 bug，放行 `v1.1.0` 发布。设备自动化仪器测试（`:data:connectedDebugAndroidTest` / `:app:connectedDebugAndroidTest`）与 Q70 性能矩阵仍保留在下方待测清单中。

### 2026-12-23 · V1.2.0（versionCode 6）离线全量回归与 Release R8

- `Verify-Offline.ps1 -Scope All` 退出码 0，1 分 27 秒，179 项执行。ktlint、detekt 通过，app/data Lint XML 各 0 警告、0 错误；Debug 及 app、data 两份 androidTest 包编译通过。
- `gradlew.bat --offline --no-daemon :app:assembleRelease --rerun-tasks` 退出码 0，1 分 33 秒，92 项执行。`minifyReleaseWithR8` 通过，生成未签名 APK。两次最终构建日志均为 0 警告、0 错误。

| JVM XML | 通过 | 跳过 | 失败 | 错误 |
| --- | ---: | ---: | ---: | ---: |
| domain | 24 | 0 | 0 | 0 |
| data | 55 | 0 | 0 | 0 |
| app | 60 | 0 | 0 | 0 |
| 合计 | 139 | 0 | 0 | 0 |

- Gradle 任务另计：All `SKIPPED` 4、`NO-SOURCE` 20；Release `SKIPPED` 3、`NO-SOURCE` 8。跳过项为三模块 Kotlin 插件配置检查及仅 All 的 `:app:preDebugAndroidTestBuild`，不计入 JVM 跳过。
- 补充斜滑锁轴、非触摸滚动、触摸中断、抬手与 fling 去重及录入短屏边界共 5 项 JVM 测试。
- 新增图例列数临界值、七项末行与「其余类别」重复点选取消测试。未执行真机仪器测试及 UI 截图验收；待用隔离账本复核明暗主题、大字号、弹窗与录入返回、过拉切月、四种文件操作及扇区、图例、排行联动。

### 2026-12-23 · V1.2.1（versionCode 7）离线全量回归与 Release R8

- 独立缓存执行 `Verify-Offline.ps1 -Scope All`：退出码 0，1 分 26 秒，179 项执行。ktlint、detekt 通过；app、data 的 Debug Lint XML 均为 0 错误、0 警告。Debug 和两份 androidTest 包编译通过。
- `gradlew.bat --offline --no-daemon :app:assembleRelease --rerun-tasks`：退出码 0，1 分 30 秒，92 项执行。R8 通过并生成未签名 APK。两次最终构建日志均为 0 错误、0 警告。

| JVM XML | 通过 | 跳过 | 失败 | 错误 |
| --- | ---: | ---: | ---: | ---: |
| domain | 24 | 0 | 0 | 0 |
| data | 55 | 0 | 0 | 0 |
| app | 66 | 0 | 0 | 0 |
| 合计 | 145 | 0 | 0 | 0 |

- Gradle 任务另计：All `SKIPPED` 4、`NO-SOURCE` 20；Release `SKIPPED` 3、`NO-SOURCE` 8。跳过三模块 Kotlin 插件配置检查和仅 All 的 `:app:preDebugAndroidTestBuild`，不计入 JVM 跳过。
- 新增 6 项 JVM 测试：位移、速度临界值，触摸与滚动位置限制及取消归零，密度换算与 fling 去重，以及两项手势阻塞回归。BLOCK-01：固定坐标速度 500 dp/s、移动层回调 1179 dp/s 时，40 dp 短拉回弹。BLOCK-02：下拉 56 dp 收起后保持偏移，忽略取消和重复结算，重新展开归零。更新锁定优先级、名称回金额、面板收起后有修改也直接退出的断言。
- 未执行设备仪器测试和截图验收。待用隔离账本核对：三处网格单行与长名称、把手点击与跟手下拉、内容回顶后下拉、回弹及重开、横屏短屏整页滚动、名称输入法关闭后金额光标、顶栏直接退出与删除确认；明暗主题页头接缝、窄屏和大字汇总、图表纯色顶栏及 1 秒过拉切月。

### 2026-12-23 · V1.3.0（versionCode 8）离线全量回归与 Release R8

- 独立缓存执行 `powershell -ExecutionPolicy Bypass -File scripts/Verify-Offline.ps1 -Scope All`，最终通过（1 分 35 秒，179 项执行）。首轮发现通知权限 API 判断和旧表格文案两条 Lint 警告，修复后全量重跑。app、data Debug Lint XML 均为 0 错误、0 警告，ktlintCheck、detekt 通过。Debug APK 及 app、data 两份 AndroidTest APK 构建通过。

| JVM XML | 通过 | 跳过 | 失败 | 错误 |
| --- | ---: | ---: | ---: | ---: |
| domain | 51 | 0 | 0 | 0 |
| data | 74 | 0 | 0 | 0 |
| app | 74 | 0 | 0 | 0 |
| 合计 | 199 | 0 | 0 | 0 |

- `gradlew.bat --offline --no-daemon :app:assembleRelease --continue` 通过（1 分 7 秒，23 项执行、69 项最新）。`minifyReleaseWithR8` 实际执行，生成未签名 APK。Gradle `SKIPPED` / `NO-SOURCE`：All 4 / 20、Release 3 / 8，不计入 JVM 跳过。
- **R8 静态核对**：AAPT 规则与 R8 seeds 保留通知监听服务、短信和撤销接收器及其无参构造器。对照 mapping 与 Release DEX，三个组件原名存在，Hilt 单例仍实现混淆后的 `CaptureDependencies`，两仓储与消息解析器均存在，去重决策可在映射中追踪。未追加 keep 规则。
- **权限核对**：Debug、Release 合并清单及 `aapt2` 读取的 APK 均为 1.3.0（8）。申请项仅 `RECEIVE_SMS`、`POST_NOTIFICATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 和各包自有动态接收器签名权限；无 `INTERNET`、`ACCESS_NETWORK_STATE`、`FOREGROUND_SERVICE`、`READ_SMS` 或无障碍服务。监听服务与短信接收器分别受 `BIND_NOTIFICATION_LISTENER_SERVICE`、`BROADCAST_SMS` 保护，撤销接收器不导出。

**真机待测（未执行，不计入上述通过数）**：使用隔离账本运行两份 connected 测试；在 Android 12、13+ 及优化构建上验证默认关闭、授权拒绝与撤权、服务重连、长短信拼接、跨源防重、静默入账、提醒编辑和安全撤销。核对分享冷启动与已有草稿、旋转不重复、双模式导入与预览后账本变化、同签名升级和备份隔离，并复核大字号、明暗主题和 TalkBack。

### 2026-12-23 · V1.3.1（versionCode 9）静默重连与单手录入

- 独立缓存执行 `powershell -ExecutionPolicy Bypass -File scripts/Verify-Offline.ps1 -Scope All` 最终通过（1 分 50 秒，179 项执行）。JVM XML：domain 52、data 75、app 77，共 **204/204**，跳过、失败、错误均为 0。覆盖保活默认值及八种组合、DataStore 重开、三开关调度回调与键盘 560/317/342 dp 边界。Windows 首轮同文件二次覆盖重命名失败，持久化用例改为写入后关闭重开，关闭路径由 ViewModel 单测覆盖。
- detekt、ktlintCheck 通过，app、data Debug Lint 均 0 错误、0 警告。电池豁免直接请求触发的 `BatteryLife` 政策提示仅在用户主动发起的函数局部豁免；若上架 Play 须另行核查。不计入设备通过数：Debug 及两份 AndroidTest APK 已构建，`StartupTest` 已编译未运行。
- `gradlew.bat --offline --no-daemon :app:assembleRelease --continue` 通过（1 分 41 秒，87 项执行、5 项最新），R8 实际执行，生成未签名 APK。Gradle `SKIPPED` / `NO-SOURCE`：All 4 / 20、Release 3 / 8。mapping、seeds 与解包后 `classes.dex` 核对：`CaptureRebindWorker(Context, WorkerParameters)` 和 `CaptureBootReceiver()` 原名及公开构造器保留。
- Debug、Release 合并清单与 `aapt2` APK 均为 1.3.1（9），含 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 和 `RECEIVE_BOOT_COMPLETED`。导出接收器只声明开机与本包替换；无 `INTERNET`、`ACCESS_NETWORK_STATE`、`FOREGROUND_SERVICE`、`READ_SMS`、前台服务或无障碍服务。
- **真机待测**：隔离账本核验断连、划卡、重启、覆盖升级、撤权、关闭任一开关取消两类任务，确认无常驻通知、弹窗或 Toast；验证用户点击电池放行、拒绝与两级回退。复核大字号跨年日期、金额清空与锁定、横竖屏键盘、类别换类和拖动收起。WorkManager 延迟非准点保证。

- **F1 抽检复验**：开机或本包替换后，未连接且首次重绑请求成功才安排 5 秒唯一复查，不重复立即重绑。电池服务缺失或抛异常按未放行处理。离线 All 通过（1 分 37 秒，204/204 JVM），Release R8 通过（58 秒）。`StartupTest` 新增电池服务缺失、拒绝访问时其余状态不变的设备用例，已编译未运行；开机与升级调度仍待真机验证。

### T01～T11 核查范围

| 场景 | 本机证据 | 仍需设备核对 |
| --- | --- | --- |
| T01～T03 | 金额、名称码点、日历、表单状态及图表模型单测 | 键盘、编辑回填、真实跨北京零点与回前台 |
| T04～T05 | 分组范围、总额、预设清单及图标映射单测 | Room 跨页日小计、重开不补种、快捷排名和查询计划 |
| T06～T07 | 备份白名单、定位记录、失权、类别规则及 ViewModel 单测 | 系统迁移、缺失恢复点、并发停用与回滚 |
| T08 | SQL 绑定、检索代次、占比和趋势单测 | 实库跨月分页、图表拖动及编辑返回 |
| T09～T10 | 归档校验、100001 笔合成往返、轮换与退避单测 | SAF 读回、固定预览、事务替换与恢复点 |
| T11 | 文件切换中断、回滚、旧任务拒绝、确认去重单测 | SQLite 主库及关联文件保全、主键续写、进程重启和真实后台调度 |

### 用户真机待执行

**M5 设备执行 0 项。** 使用无真实数据的隔离测试机，先自动化再手工，步骤见 [README](../README.md#用户真机验收与安装)。

- [ ] Android Studio 依次运行 `:data:connectedDebugAndroidTest`、`:app:connectedDebugAndroidTest`。分别保存报告和 XML，记录通过、失败、错误及跳过。设备未授权则保持待测。
- [ ] 断网冷启，连续记收支、跨月补记、编辑删除、停用与恢复类别、检索和图表明细往返；强停重开核对账目、汇总、主题。复测首页滑动、点「＋」、收起 IME 后金额续输。用同包名同签名的 0.2.0 测试安装覆盖升级至 1.0.0，不卸载、不清数据。
- [ ] SAF 手动导出、读回、导入取消及确认、恢复点回退。授权自动副本，连续提交后重启，验证两代均可恢复；模拟失权、换目录、空间不足、损坏文件及中断，确认失败不覆盖有效副本。测试系统迁移、Q71 两处切换中断和 Q72 主动导出脱敏检查。
- [ ] 在 API 31 与较新系统分别核对冷启、文件授权、后台任务、明暗主题、双倍字号及读屏。另在本地测试签名的优化包核对 Hilt、Room、DataStore、导航、进程重启后的 Worker 反射创建与投递。测试 Runner 禁止真实后台入队，不能替代此项。
- [ ] **Q70 性能矩阵**：中端真机，优化构建，固定 10 万笔合成交易、500 类、至少 10 年。按[架构 Q70](../ARCHITECTURE.md#2-性能预算与测量口径q70)分别记录设备、系统、构建、样本数、中位数、P95、失败次数、峰值内存及滚动帧耗时。区分首次与稳定、冷启动与热操作。下列均为目标，非实测值。

| 操作 | P95 目标 |
| --- | ---: |
| 冷启动至可操作 | ≤ 2 秒 |
| 主入口切换 / 月份切换 | ≤ 300 / 500 ms |
| 新增、编辑、删除提交（不含副本） | 各 ≤ 300 ms |
| 支出检索（不含防抖） / 月度图表 / 高频名称 | ≤ 800 / 500 / 200 ms |
| 完整备份含复核 / 整本导入含恢复点、不含人工等待 | ≤ 15 / 30 秒 |
