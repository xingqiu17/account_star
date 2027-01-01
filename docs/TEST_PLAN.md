# 记账星 · 测试计划与验收记录

> 本文聚焦**当前版本验证基线、核心回归矩阵与用户真机待执行清单**；早期 M0～M5 逐轮过程日志已归档于 Git 历史与 [变更记录](../CHANGELOG.md)。离线构建与缓存同步命令见 [AGENTS.md](../AGENTS.md#本机环境构建与离线复检)。

## v1.6.3 类别整理与主动同步入口隐藏（versionCode 21）

- [x] **2027-01-01 全量离线复检**　在隔离目录使用独立缓存运行 `verifyM0 :app:assembleRelease --continue --rerun-tasks`，全量检查通过。JVM **612/612**（domain 167、data 205、app 240），三模块均有测试源，失败、错误、跳过均为 0。新增 7 项 JVM 测试。Gradle 的 `NO-SOURCE` 与 `SKIPPED` 为无输入的编译、资源或辅助任务。ktlint、detekt、两模块 lintDebug、Debug 及两份 androidTest APK 编译通过。设备测试未执行。
- [x] **Release R8**　隔离构建通过。AAPT2 核实 Debug 与未签名 Release 均为 1.6.3 (21)，无 `INTERNET`、`ACCESS_NETWORK_STATE` 或 `FOREGROUND_SERVICE` 权限。R8 映射保留无障碍、通知监听服务及类别迁移 ViewModel。
- [x] **数据核对**　在本机内存 SQLite 中按 Room v4 结构和 KSP 生成的查询填入 10 万笔合成记录，覆盖两个方向、停用及系统来源。验证同名分组、目标已有记录不改写、映射外键阻止删除后整笔事务回滚，解除映射并迁移删除后总笔数、总金额、收入金额不变，外键检查通过。此项不计入 JVM 结果。
- [x] **入口核对**　Debug 编译结果中 `AutoCaptureScreenKt` 无主动同步按钮和起点弹窗调用，仍引用微信和支付宝实时监听选项。应用单测确认只有无障碍连接时不再显示可手动同步。
- [ ] **真机 · 自建类别删除**　隔离账本验证预设无删除入口，空自建类别取消与确认、删除后名称复用、已停用类别迁移并删除、最后启用项和映射占用保护。核对历史账目未丢失，已有映射、图标库未变化。
- [ ] **真机 · 类别迁移**　支出与收入分别测试，准备跨月、分属多个类别、不同大小写和首尾空格的同名账目，另含相近名称、停用项和「未定义」。验证按笔数降序、搜索与筛选、默认范围、全类别范围、目标已含部分记录时的实际金额与笔数、成功后保留筛选。核对图表、搜索、快捷名称、编辑保护及自动副本。测试预览后并发入账、双击确认及取消不误改。
- [ ] **真机 · 页面与手感**　窄屏、大字号、深浅色、长名称与大量分组下验证滚动、切换、键盘收起与底部面板，复测 60/120 Hz 跟手度。确认无主动同步按钮、起点弹窗和可同步提示，微信与支付宝实时页面监听、通知、短信和状态自检正常。
- [ ] **设备仪器测试**　按下方 Android Studio 流程执行两模块用例。重点关注 `LedgerRepositoryTest` 新增的跨类别迁移、已在目标记录不改写、映射保护、并发冲突回滚、版本只递增一次及删除后复用名称。

<a id="v162-release"></a>

## v1.6.2 支付宝「交易提醒」通知修复与结果页实时无障碍恢复（离线全检与 Release R8 已通过，真机复测待执行）

下列为 v1.6.2 实机只读取证摘要、离线全检记录与真机待测项，保留后文 v1.6.1、v1.6.0、v1.5.0 基线与[真机清单](#用户真机待执行)。

- **实机只读 ADB 取证摘要（2026-12-29，vivo `10CG6917JK000HA`，`com.asterfall.accountbook.debug`，已脱敏）**：
  - 两个监听服务均在线无崩溃：`BillNotificationListenerService` 在活跃监听列表、`BillAccessibilityService` 在 `Bound services`。
  - **微信 `8.0.81`（零钱好友转出）**：收银台与转账结果页均运行在 `com.tencent.mm/.framework.app.UIPageFragmentActivity` 且带 `FLAG_SECURE`，`uiautomator` 无障碍树被整树屏蔽（仅 1 个空节点 407 字节、`bounds="[0,0][0,0]"`）；零钱转出当下及对方确认收款后均未下发微信系统通知。
  - **支付宝 `12.12.68.8000`（余额转出）**：发出 `channel=ACCOUNT` 标准系统通知（`title="交易提醒"`、`text="你有一笔X.XX元的支出，点此查看详情。"`），原正则未匹配；同时转账结果页 `MspContainerActivity` 不带 `FLAG_SECURE`，无障碍树完整可读（80 个节点，含容器 `desc="转账成功￥X.XX"`、子节点 `text="转账成功"` / 裸数字 `"X.XX"` / `收款方` / `<收款方>` / `付款方式` / `账户余额` / `完成` / `回首页`）。
- [x] **离线全检与 Release R8（2026-12-29，老法师多轮审查终审 `PASS` 后，1.6.2 (20)）**：
  - 审查闭环：老法师多轮只读深度审查（R1 9 项、R2 7 项、R3 3 项及最终结构化本人银行卡目标字段 2 处边界，全部闭环并补齐红绿回归单测，终审 `PASS`）；本次仅复用同款开关行未改动核心视觉，按分诊约定跳过截图 `UI验收`。
  - 离线复检：`Verify-Offline.ps1 -Scope All` 通过（182/182 项执行，退出码 0），JVM **605/605** 通过（`:domain` 165、`:data` 203、`:app` 237；失败/错误/跳过均为 0，三模块均有测试源，含余额宝作为付款方式/入账渠道放行与内部转入转出/收益拦截回归测试）；`ktlintCheck`、`detekt`（`maxIssues = 0`）、双模块 `lintDebug`（0 错误 0 警告）、Debug APK 及两份 androidTest APK 全部编译通过。
  - Release R8：离线 `:app:assembleRelease --rerun-tasks` 通过（93/93 项执行，版本 `1.6.2 (20)`，合并清单确认零 `INTERNET`/`ACCESS_NETWORK_STATE`/`FOREGROUND_SERVICE` 且较 v1.6.1 零新增权限；`mapping.txt` 确认 10 项核心组件完整保留）。
- [ ] **真机 · 支付宝通知与结果页实时无障碍**：由用户在 Android Studio 安装 v1.6.2 后，先测仅开「支付宝通知」转出 0.01 元（核对 `交易提醒` 实时入账），再开启「无障碍自动记账 → 支付宝实时页面监听」复测支付宝余额及余额宝转账转出/收款/扫码支付/退款（核对结果页实时入账、补全精确收款方户名、与通知 60 秒跨源合并仅记 1 笔、后台来微信通知不重复记账、撤销不复活、历史账单详情/未确认收款/余额宝内部转入转出/本人银行卡互转零误记），并检查覆盖升级后「支付宝实时页面监听」默认保持关闭。

<a id="v161-release"></a>

## v1.6.1 自定义图标删除回退与息屏跨天/跨月修复（离线全检与 Release R8 已通过，真机项待执行）

下列为 v1.6.1 新增验证记录与真机待测项，保留后文 v1.6.0、v1.5.0 基线与[真机清单](#用户真机待执行)。

- [x] **离线全检与 Release R8（2026-12-29，三轮审查闭环后，1.6.1 (19)）**：
  - 审查闭环：老法师三轮只读深度审查累计定位 7 项问题（R1 6 项：跨天保存失败重试日期同步、开库前系统改时夹紧选中月、翻页动画期跨月挂起落位、独立删图并发编辑锁、校时后重排北京零点、删除确认完整名单含仅原图引用；R2 1 项：删图后异步重发前旧帧点击回选已删键），全部闭环并补齐红绿回归测试，R3 终审 `PASS`；按用户确认跳过本机截图 `UI验收`。
  - 离线复检：`Verify-Offline.ps1 -Scope All` 通过（182/182 项执行，退出码 0），JVM **561/561** 通过（`:domain` 134、`:data` 200、`:app` 227；失败/错误/跳过均为 0，三模块均有测试源）；`ktlintCheck`、`detekt`（`maxIssues = 0`）、双模块 `lintDebug`（0 错误 0 警告）、Debug APK 及两份 androidTest APK 全部编译通过。
  - Release R8：离线 `:app:assembleRelease --rerun-tasks` 通过（93/93 项执行，1 分 56 秒，退出码 0），产出 `app-release-unsigned.apk`（`4,857,005` 字节，版本 `1.6.1 (19)`）；合并 Release 清单确认零 `INTERNET`/`ACCESS_NETWORK_STATE`/`FOREGROUND_SERVICE` 且较 v1.6.0 零新增权限；`mapping.txt` 确认 10 项核心组件完整保留。
- [ ] **真机 · 自定义图标删除与独立管理**：新建自定义类别时直接导入并应用自定义图标，随后更换图标或直接通过类别管理顶部「我的图标」入口或编辑弹窗删除该图标，核对确认弹窗完整列出当前使用与仅原图引用类别、原图可用的预设类别恢复原图、无原图的新建类别回退为「未定义」图标且可正常改名/停用保存、长按拖动排序无错位、`.accountbook` v4 导出导入往返无异常。
- [ ] **真机 · 息屏跨天与跨月记账**：在「记一笔」页（含未选类、已选类未保存、「再记一笔」默认今天）息屏跨天（或手动调整系统时间跨越北京零点/月末）后亮屏记账，核对自动同步为新今天且正确落账；手动选择历史日期补记或编辑旧账目时跨天不覆盖原日期；月末停留在首页旧本月跨月亮屏后，首页与图表页自动切至新本月，浏览历史月时保持不动。

<a id="v160-release"></a>

## v1.6.0 微信/支付宝无障碍自动记账与主动账单同步（离线全检与 Release R8 已通过，真机项待执行）

范围见 [v1.6.0 实施方案](V1_6_0_IMPLEMENTATION_PLAN.md)。下列为本次新增验证记录与真机待测项，保留后文 v1.5.0 基线与[真机清单](#用户真机待执行)。

- [x] **离线全检与 Release R8（2026-12-29，R4 修复后，1.6.0 (18)）**：
  - 审查闭环：老法师四轮只读深度审查累计定位 29 项阻塞（R1 10 项、R2 9 项、R3 6 项、R4 4 项）+ 架构师 3 项真机可达性补充，共 **32 项全部闭环**并补齐红绿回归测试；R4 最后 4 项修改因 GPT 触发限额且无已知重置时间，按用户确认由架构师逐行审查全部 5 个改动源码文件放行；按用户确认跳过本机截图 `UI验收`。
  - 离线复检：`Verify-Offline.ps1 -Scope All` 通过（182/182 项执行，退出码 0），JVM **548/548** 通过（`:domain` 134、`:data` 199、`:app` 215；失败/错误/跳过均为 0，三模块均有测试源）；`ktlintCheck`、`detekt`（`maxIssues = 0`）、双模块 `lintDebug`（0 错误 0 警告）、Debug APK 及两份 androidTest APK（含新增真实 `LedgerSessionManager + changed` 回调仪器测试）全部编译通过。
  - Release R8：离线 `:app:assembleRelease --rerun-tasks` 通过（93/93 项执行，退出码 0），产出 `app-release-unsigned.apk`（`4,836,665` 字节，版本 `1.6.0 (18)`）；合并 Release 清单确认零 `INTERNET`/`ACCESS_NETWORK_STATE`/`FOREGROUND_SERVICE`，唯一受 `BIND_ACCESSIBILITY_SERVICE` 保护且 `exported="false"` 的 `BillAccessibilityService` 与 `BillNotificationListenerService` 及 `<queries>` 完整合规；`mapping.txt` 确认 10 项核心组件完整保留。
- [ ] **真机 · 微信实时无障碍旁听**：开启总开关、无障碍自动记账与「微信实时页面监听」，实测扫码支付（零钱/银行卡）、转账收支、收发红包与退款成功页，核对取消回编辑页不误记、聊天正文不误记、当天重开转账/账单详情不重复入账、提现/充值/零钱通内部流转拦截，以及与微信通知/银行短信 60 秒跨源合并与户名补全。
- [ ] **真机 · 微信/支付宝主动账单列表同步**：在「设置 → 自动记账」实测首次同步起点弹窗（默认今日 00:00 / 整本恢复边界 vs 本月 1 日 00:00）、单步与一键串行同步（短按增量/长按深度）、微信自动导航 `我 → 服务/支付 → 钱包 → 账单` 与支付宝 `alipays://` 深链直达（及无深链回退）、中途切出/锁屏/点停止通知立刻中止不抢前台、二次同步墓碑防重与撤销不复活、以及批量入账仅触发一次自动副本同步。
- [ ] **真机 · 覆盖升级与仪器测试**：从 v1.5.0 同签名覆盖升级至 v1.6.0，核对 `AutoCaptureStore` v7→v8 无损迁移（保留历史 `ALIPAY_ACCESSIBILITY_V2` 防重与撤销凭据）及运行 `:data:connectedDebugAndroidTest` 与 `:app:connectedDebugAndroidTest`。

<a id="v150-release"></a>

## v1.5.0 正式发行验收（离线全检与 Release R8 已通过，真机项待执行）

范围见 [实施与协作方案](V1_5_0_IMPLEMENTATION_PLAN.md)。下列为目标版本的验收项，保留后文 v1.4.6 基线与未完成的[真机清单](#用户真机待执行)。

- [ ] **A · 断连复现与恢复**　已完成 v1.4.6 Android 17 T0/T1/T2 断连对照并确认无需组件重启（见下方实机记录）；待安装 v1.5.0 后验证 5 态提示、首次授权/撤权/冷启/息屏解锁/后台清理/重启/覆盖升级/保活开关与冷却上限指引。
- [ ] **A · 自检与隐私**　离线已覆盖自测拦截、超时、防回写与 24 小时计数；待真机实测通知成功、超时、权限或渠道受限反馈、零入账及息屏补读回归。
- [ ] **B · 支付宝真机**　已完成离线候选实现与三轮 20 项阻塞闭环；待在真机（已检出支付宝 `12.12.68.8000`）按场景实测主动扫码、被扫、商家消费、网购、收款码、转账收支、退款及历史详情/失败/内部流转零误记。
- [ ] **B · 防重与撤销**　离线已覆盖五源全 120 序、多类型标识、退款配对、同页补全归并、人工编辑与撤销保护及 v6→v7 迁移；待真机跨来源实测。
- [ ] **C · 图标与交互**　离线已覆盖 4 类格式解码护栏、SVG 白名单与复杂度限制、裁剪规范化、原图/删除保护与缓存隔离；待真机实测文件导入、缩放裁剪、深浅主题预览与流畅度。
- [ ] **C · 升级与数据保护**　离线已覆盖 Room v3→v4 SQL 迁移、v1～v4 兼容、300×320 KiB + 50 万笔往返、损坏/悬空拒绝与 Excel/CSV 回归；待隔离账本真机覆盖升级与 SAF 实测。
- [x] **D · 离线检查**　已按 [工程约定](../AGENTS.md) 依次执行改动模块测试、`Verify-Offline.ps1 -Scope All`（182 项全过，JVM **457/457**：domain 91、data 176、app 190；失败/错误/跳过均为 0，三模块均有测试源；ktlint、detekt、双模块 Lint 0 问题，Debug 与两份 androidTest APK 编译通过）及离线 `:app:assembleRelease --rerun-tasks`（93 项执行，3 分 03 秒，版本 `1.5.0 (17)`，`app-release-unsigned.apk` `4,744,297` 字节；合并清单零 `INTERNET`/`ACCESS_NETWORK_STATE`/`FOREGROUND_SERVICE`，唯一受 `BIND_ACCESSIBILITY_SERVICE` 保护的 `AlipayAccessibilityService` 与 `BillNotificationListenerService` 及 R8 `mapping.txt` 10 项核心组件完整保留）。
- [ ] **D · 真机与权限**　待用户在 Android Studio 安装并执行 `:data:connectedDebugAndroidTest` 与 `:app:connectedDebugAndroidTest`，核对同签名覆盖升级与实机运行稳定性。
- [ ] **D · 操作体验与发行结论**　按架构 Q70 以优化包及 10 万笔合成数据检查 60/120Hz 首页切月、过拉、列表滚动、类别拖动、图标加载与单手录入；因本机未执行真机截图流程，本次未执行截图 `UI验收`。真机全部项有实测证据后再填写发行签发结论。

每次执行追加记录，注明提交、变体、设备系统、相关应用版本、步骤、预期与实测、计数和脱敏证据。待测、跳过与编译通过分别登记，禁止用构建成功替代设备执行。

**A · Android 17 实机断连现场取证（2026-12-27 12:30～12:39，只读 ADB，脱敏摘要）**：

- 设备与目标：vivo `V2571A`（Android 17 / API 37 `REL`，user 0），`com.asterfall.accountbook.debug` v1.4.6 (16)，同机检出支付宝 `12.12.68.8000`。
- **T0（12:30 进页前基线）**：`pid=32217` 存活（`curProcState=16 CAC`、`isFrozen=true`、`stopped=false`、电池白名单已放行、`RUN_ANY_IN_BACKGROUND=allow`）；`ApplicationExitInfo #0` 记录 `10:57:11.090` 曾被 OriginOS `single-cleaner` 强制停止（`reason=10 subreason=21 FORCE STOP`）。`enabled_notification_listeners` / `Allowed` 均在列，但 `Live notification listeners (19)` 与 `dumpsys activity services` 均缺失 `BillNotificationListenerService`，`JobScheduler` 中该包 0 条活跃保活任务。
- **T1（12:35 进页 + 点击「尝试重连」）**：应用内总开关、通知栏监听、后台保活均开启，页面显示未连接；点击「尝试重连」后仍未连接，`Live notification listeners (19)`、`activity services` 仍无该服务，`Snoozed notification listeners (0)`，`JobScheduler` 仍 0 条保活任务。
- **T2（12:38:32 仅切换应用内「通知栏监听」关→开，未触动系统授权）**：`CaptureKeepAlive.sync()` 重建 `CaptureRebindWorker`（job 48）并重绑，`BillNotificationListenerService` 于 `12:38:32.5` 创建并恢复进入 `Live notification listeners (20)`。
- **工程决策**：确认无需启用高风险 `setComponentEnabledSetting` 组件重启；v1.5.0 已将冷启动与手动「尝试重连」在保活开启时统一同步重建 `CaptureRebindWorker`（保活关闭时严格取消、绝不入队）并辅以有限次数退避与冷却。

**D · 最终离线复检与 Release R8（2026-12-27，R3 修复后，1.5.0 (17)）**：

- 审查闭环：老法师三轮只读深度审查（Task A 与 Task C 全程零阻塞；自动记账识别与防重累计定位 B01～B08、R2 7 项、R3 5 项共 20 项阻塞，前两轮由老法师复核通过，R3 5 项由程序员闭环并按用户指示经架构师逐项审查源码与单测放行）；本次未执行截图 `UI验收`。
- 离线复检：`Verify-Offline.ps1 -Scope All` 通过（182 项执行，JVM **457/457**：domain 91、data 176、app 190；失败/错误/跳过均为 0）；ktlint、detekt（maxIssues=0）、双模块 `lintDebug`（0 错误 0 警告）、Debug APK 及两份 androidTest APK（含 Room `3→4` 迁移测试）全部编译通过。
- Release R8：离线 `:app:assembleRelease --rerun-tasks` 通过（3 分 03 秒，93 项执行），产出 `app-release-unsigned.apk`（`4,744,297` 字节）；合并 Release 清单确认版本 `1.5.0 (17)`、零 `INTERNET`/`ACCESS_NETWORK_STATE`/`FOREGROUND_SERVICE`，唯一无障碍服务 `AlipayAccessibilityService` 受 `BIND_ACCESSIBILITY_SERVICE` 保护；`mapping.txt` 确认 10 项核心组件完整保留。

**B01～B08 离线复检**（`feat/v1.5.0-release`，基于 `7211ed2` 的未提交工作树，1.5.0 (17)）：

- 合成结果页排除余额、额度、费用等非本金；同页异步补户名重跑映射，不覆盖人工修改、不复活撤销记录。空帧和加载帧不重置，返回收款码后同额无单号收款在 1 秒与 61 秒均保留两笔。
- 支付宝订单 A → 银行交易 B → 支付宝订单 C 保留两笔。验证本机 v7 多标识与退款标志 SQLite 重开、旧单值解码、升级中断恢复和撤销消费。全实名与含代理五来源各 120 种顺序均只记一笔，连续两组同额短信双通道保留两笔。
- 同订单普通收款合并；同原交易号的两次等额部分退款分开，相同退款单号跨页及通知合并。普通通知同时间反复补读只记一次，5 秒重发合并，120 秒复用同 ID 和正文保留两笔。
- `Verify-Offline.ps1 -Scope Domain / Data / App / All` 依次退出 0。全检 JVM 通过 domain 87、data 161、app 187，共 435；各模块失败、错误、跳过均为 0，均有测试源。ktlint、detekt、Lint、Debug APK 和两份 androidTest APK 编译通过；未执行设备测试，本轮未重跑 Release R8。

**B · R2 七项阻塞离线复检**（`feat/v1.5.0-release`，基于 `7211ed2` 的未提交工作树，1.5.0 (17)）：

- B01、B03：未知跨行标签和残留 `80 元` 拒绝整帧；正常裸金额、折扣实付可提取。缺标题刷新保持一个事件键，收款码含「正在收款」后同额收款产生两个事件键。
- B02：无名页、实名银行通知分别入账后，同页补交易号归并为一笔；覆盖 70 秒后补全、任一侧或双方手改、银行已撤销、稳定键和指纹归并。
- B05、B07：`95555` 同一退款短信双通道只记一笔，连续两条记两笔；六种本次退款标签统一识别，退款交易号、退款订单号跨页与通知合并，同原交易号的部分退款分开。
- B08a、B08b：SQLite v6 凭据迁移到 v7 后通过仓储补读，已提交保持一笔、已撤销保持零笔，旧指纹单独可识别；第 110 秒撤销后补读第 0 秒原通知不复活，第 120 秒复用 ID 和正文的新付款正常入账。
- `Verify-Offline.ps1 -Scope Domain / Data / App / All` 顺序退出 0。全检 182 个任务执行，JVM 新增 13 项，domain 89、data 170、app 189，共 448 通过，各模块跳过、失败、错误均为 0，均有测试源。ktlint、detekt、Lint、Debug APK 和两份 androidTest APK 编译通过；未执行设备测试，本轮未重跑 Release R8。

**B · R3 五项组合回归离线复检**（`feat/v1.5.0-release`，基于 `7211ed2` 的未提交工作树，1.5.0 (17)）：

- B01、B03：原价 100、优惠 20、红包抵扣 5 后的独立金额及分节点收款方「测试店」后的金额均提取为支出 7500 分；未知金额字段仍拒绝。缺金额刷新含「支付成功 / 付款方式 / 付款码 / 完成」或仅剩付款方式字段时维持一个事件键；返回「收款码 / 正在收款」后新收款产生第二个键。
- B02：支付宝页与无名银行记录经交易号归并，已映射页保留原行；双方均无名时用补全帧升级，两者最终均为一笔 `Shop`、类别 2。银行记录被手动编辑时保留手改行，复测原有撤销和双侧编辑保护。
- B08a、B08b：SQLite v6 退款快照迁移、补读后再到达同退款单号银行通知，已提交保持一笔、已撤销保持零笔。无单号付款第 110 秒撤销的旧指纹回到第 0 秒，第 120 秒复用 ID 与正文的新付款入账，重放原通知不复活。跨源第 60 秒补全、第 65 秒同键刷新仍防重。
- `Verify-Offline.ps1 -Scope Domain / Data / App / All` 依次退出 0。全检 182 项任务执行，新增 9 项 JVM 测试，domain 91、data 176、app 190，共 457 通过；各模块跳过、失败、错误均为 0，均有测试源。ktlint、detekt、Lint、Debug APK、两份 androidTest APK 编译通过；未执行设备测试，未重跑 Release R8。

## 当前验证基线 · v1.4.6（versionCode 16）

- **本机离线全量复检**（2026-12-27，功能开发 + 横滑流畅度根治专项均经老法师三轮只读审查、累计 13 项阻塞全量闭环终审 `PASS`）：`Verify-Offline.ps1 -Scope All` 通过（1 分 50 秒，182 项执行）。
  - **JVM 单元测试**：**349/349 通过**（`:domain` 73、`:data` 127、`:app` 149；失败 0、错误 0、跳过 0；较 v1.4.5 累计新增 19 项首页切月、热路径补载、惯性归顶与过拉状态机回归用例）。
  - **静态检查与测试包**：`ktlintCheck`、`detekt`（maxIssues=0）、`:app:lintDebug` 与 `:data:lintDebug` 均通过（Lint 0 错误、0 警告），Debug APK 及两份 androidTest APK 编译通过。
  - **核心回归覆盖**：`LedgerViewModel` 严格 ≤ 3 月活跃窗口、`preload`、`retry`、换库清理与旧订阅防污染；月份页码映射（`2000-01` ～ 本月）、`shouldPreloadMonth` 普通单月冻结与 `firstMissingMonth` 连甩视口缺失补载、`headerMonth` 顶栏跟随 `currentPage`、`resetPagePosition` + `MutatorMutex` 离屏惯性中断/主动拖动抢占重试、`DeleteAnchor` 按需窗口坐标回退与单行弹窗关闭；`LedgerPullSwitch` / `MonthGesture` 无超时 `136dp` 阈值、惯性 fling 拦截、队列末帧回退与 `UP` 位移校正、`ACTION_CANCEL` 与多指中断清理、顶底边界与空月对称、`canPushMonth` 快照有效校验。
- **Release R8 与权限核验**：`:app:assembleRelease --rerun-tasks` 离线通过（2 分 00 秒，93 项执行）。核对合并清单：版本 `1.4.6 (16)`，权限与 v1.4.5 完全一致（`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`RECEIVE_SMS`、`READ_SMS`、`POST_NOTIFICATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 与自有动态接收器权限），**无**新增权限，**无** `INTERNET`、`ACCESS_NETWORK_STATE`、`FOREGROUND_SERVICE`、`BIND_ACCESSIBILITY_SERVICE`。
- **审查与真机边界**：老法师终审 `PASS`；按用户确认跳过截图 `UI验收`；用户已将 `debug` 导出的 `.accountbook` 同一份测试数据导入 `staging` 变体（R8 优化包），真机实测同等大量数据下**首页左右滑切月丝滑不卡顿**。其余未测项（两份仪器测试、`30%` 阈值与边界细节、`136dp` 过拉回退防误触、纵向推入回弹动画、减少动效降级、自动记账真机验收等）仍待设备执行，详见下方待执行清单。

## 历史验证基线 · v1.4.5（versionCode 15）

- **本机离线全量复检**（2026-12-26，老法师三轮深度审查 + 12 项阻塞修复闭环 + 架构师逐行终验 `PASS`）：`Verify-Offline.ps1 -Scope All` 通过（1 分 46 秒，182 项执行）。
  - **JVM 单元测试**：**330/330 通过**（`:domain` 73、`:data` 127、`:app` 130；失败 0、错误 0、跳过 0）。
  - **静态检查与测试包**：`ktlintCheck`、`detekt`（maxIssues=0）、`:app:lintDebug` 与 `:data:lintDebug` 均通过（Lint 0 错误、0 警告），Debug APK 及两份 androidTest APK 编译通过。
  - **核心回归覆盖**：`AutoCaptureStore` v5→v6 无损迁移、`capture_sms_claims` 设备接收时间对齐与一对一双向认领、精确身份优先预结算（同批/跨批反向排列不漏记）、跨来源 `UNDONE` 一对一消费防撤销后重记、DataStore 五类来源原子开启时间/代次（关闭中断后重开不误读旧短信）、`MessagingStyle` 混合发送者隔离、`ingestCatchUp` 区分账本不可用与业务忽略、`CaptureTransitions` 原子过渡日志与 `targetLedgerId` 故障恢复发布前预写（隔离主库提交与防重库异步清理/重放）、4 项串行权限队列与 8 项状态自检；搜索页紧凑日期格式化全边界与极短屏降级、图表页 `HorizontalPager` 与趋势折线手势方向消歧。
- **Release R8 与权限核验**：`:app:assembleRelease --rerun-tasks` 离线通过（1 分 54 秒，93 项执行）。核对 Debug / Release 合并清单与 APK：版本 `1.4.5 (15)`，权限仅 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`RECEIVE_SMS`、`READ_SMS`（Q74 v1.4.5 变更，按需归并「银行动账短信」）、`POST_NOTIFICATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 与自有动态接收器权限；**无** `INTERNET`、`ACCESS_NETWORK_STATE`、`FOREGROUND_SERVICE`、`BIND_ACCESSIBILITY_SERVICE`。R8 `mapping.txt` 确认全部系统组件、Worker 与 `LedgerDatabase_Impl` 完整保留。
- **审查与真机边界**：老法师三轮只读深度审查（阶段二零阻塞、阶段一 12 项阻塞全量闭环）+ 架构师终验 `PASS`；因本机无连接真机/模拟器，本次未执行截图 `UI验收`；v1.4.5 真机息屏补读、权限降级、搜索页交互布局与图表平滑切换尚未执行（设备执行 0 项，见下方待执行清单）。

## 历史验证基线 · v1.4.4（versionCode 14）

- **本机离线全量复检**（2026-12-26，老法师全量阻塞修复闭环复验 `PASS`）：`Verify-Offline.ps1 -Scope All` 通过（2 分 58 秒，182 项执行）。
  - **JVM 单元测试**：**271/271 通过**（`:domain` 68、`:data` 94、`:app` 109；失败 0、错误 0、跳过 0）。
  - **静态检查与测试包**：`ktlintCheck`、`detekt`（maxIssues=0）、`:app:lintDebug` 与 `:data:lintDebug` 均通过（Lint 0 错误、0 警告），Debug APK 及两份 androidTest APK 编译通过。
  - **核心回归覆盖**：记账面板剩余退场距离 `panelExitDistance`、底栏居中胶囊颜色状态 `capsuleColor`、搜索 `hasActiveFilter` 判定、搜索汇总与每日小计独立重试、自动记账异步单飞行状态刷新/并发乱序序号丢弃/`null` 中性占位/FIFO 串行权限锁与防重复拉起、类别管理可空未加载与真实空列表区分。
- **Release R8 与权限核验**：`:app:assembleRelease --rerun-tasks` 离线通过（3 分 07 秒，93 项执行）。核对 Debug / Release 合并清单与 APK：版本 `1.4.4 (14)`，权限仍仅 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`RECEIVE_SMS`、`POST_NOTIFICATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 与自有动态接收器权限；**无** `INTERNET`、`ACCESS_NETWORK_STATE`、`READ_SMS`、`FOREGROUND_SERVICE`、`BIND_ACCESSIBILITY_SERVICE`。
- **审查与真机边界**：老法师只读深度审查闭环复验 `PASS`；按用户确认跳过截图 `UI验收`；v1.4.4 真机交互、跨断点 IME 焦点、连续权限弹窗与首帧过渡流畅度验收尚未执行（设备执行 0 项，见下方待执行清单）。

## 历史验证基线 · v1.4.3（versionCode 13）

- **本机离线全量复检**（2026-12-26，老法师 1 项并发重复 key 阻塞修复复验后）：`Verify-Offline.ps1 -Scope All` 通过（3 分 04 秒，182 项执行）。
  - **JVM 单元测试**：**260/260 通过**（`:domain` 68、`:data` 94、`:app` 98；失败 0、错误 0、跳过 0）。
  - **静态检查与测试包**：`ktlintCheck`、`detekt`（maxIssues=0）、`:app:lintDebug` 与 `:data:lintDebug` 均通过（Lint 0 错误、0 警告），Debug APK 及两份 androidTest APK 编译通过。
  - **核心回归覆盖**：无 `LEFT JOIN transactions` 的 `CategoryDao.observeAll()` 排序与单类 `transactionCount(categoryId)` 独立 SQLite 验证、`CategoryViewModel` 预热首帧承接/按需计数/快切取消防串台/拖动期间并发停用自动废弃预览与网格键唯一性、自动记账 6 项 `ⓘ` 精简清单与开启前风险确认。
- **Release R8 与权限核验**：`:app:assembleRelease --rerun-tasks` 离线通过（2 分 12 秒，93 项执行）。核对 Debug / Release 合并清单与 APK：版本 `1.4.3 (13)`，权限仍仅 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`RECEIVE_SMS`、`POST_NOTIFICATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 与自有动态接收器权限；**无** `INTERNET`、`ACCESS_NETWORK_STATE`、`READ_SMS`、`FOREGROUND_SERVICE`、`BIND_ACCESSIBILITY_SERVICE`。无 `keystore.properties` 时正常产出未签名 `app-release-unsigned.apk`（约 4.3 MB）。
- **R8 映射核验**：`mapping.txt` 确认 `AccountBookApplication`、`MainActivity`、`BillNotificationListenerService`、`BankSmsReceiver`、`CaptureBootReceiver`、`CaptureUndoReceiver`、`CopySyncWorker`、`CaptureRebindWorker`、`LedgerDatabase_Impl` 类名完整保留。
- **审查与真机边界**：老法师只读深度审查二轮复验 `PASS`；v1.4.3 设备自动化、真机流畅度与本机正式密钥签名出包验收尚未执行（设备执行 0 项，见下方待执行清单）。

## 历史验证基线 · v1.4.2（versionCode 12）

- **本机离线全量复检**（2026-12-26，老法师 4 项阻塞修复复验后）：`Verify-Offline.ps1 -Scope All` 通过（1 分 52 秒，179 项执行）。
  - **JVM 单元测试**：**256/256 通过**（`:domain` 68、`:data` 93、`:app` 95；失败 0、错误 0、跳过 0）。Gradle `SKIPPED` 4、`NO-SOURCE` 20 不计入测试数。
  - **静态检查与测试包**：`ktlintCheck`、`detekt`（maxIssues=0）、`:app:lintDebug` 与 `:data:lintDebug` 均通过（Lint 0 错误、0 警告），Debug APK 及两份 androidTest APK（含 Room `1→2`、`2→3` 迁移测试）编译通过。
  - **核心回归覆盖**：触点删除弹窗上下翻转/视口夹紧/TalkBack 回退、通知栏重连缓冲与仅标题非短信解析、短信通知多样式提取/历史过滤/双向混合标题冲突拒绝/消息级稳定键、映射精确匹配/停用类回退/编辑删除并发快照校验、`AutoCaptureStore` v4→v5 与 `PENDING_INSERT`/`PENDING_UPGRADE`/`epoch` 推进竞态重试、`.accountbook` v3/v2/v1 兼容往返。
- **Release R8 与权限核验**：`:app:assembleRelease --rerun-tasks` 离线通过（1 分 49 秒，92 项执行）。核对 Debug / Release 合并清单与 APK：版本 `1.4.2 (12)`，权限仍仅 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`RECEIVE_SMS`、`POST_NOTIFICATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 与自有动态接收器权限（仅新增 `smsto` 包可见性 `<queries>`）；**无** `INTERNET`、`ACCESS_NETWORK_STATE`、`READ_SMS`、`FOREGROUND_SERVICE`、`BIND_ACCESSIBILITY_SERVICE`。
- **R8 映射核验**：`mapping.txt` 确认 `AccountBookApplication`、`MainActivity`、`BillNotificationListenerService`、`BankSmsReceiver`、`CaptureBootReceiver`、`CaptureUndoReceiver`、`CopySyncWorker`、`CaptureRebindWorker`、`LedgerDatabase_Impl` 类名完整保留。
- **审查与真机边界**：老法师只读深度审查二轮复验 `PASS`；按用户要求跳过截图 `UI验收`；v1.4.2 设备自动化与实机验收尚未执行（设备执行 0 项，见下方待执行清单）。

## 历史验证基线 · v1.4.1（versionCode 11）

- **本机离线全量复检**（2026-12-26，混合来源升级修复后）：`Verify-Offline.ps1 -Scope Data` 通过（27 秒），`-Scope All` 通过（1 分 49 秒，179 项执行）。
  - **JVM 单元测试**：**219/219 通过**（`:domain` 59、`:data` 79、`:app` 81；失败 0、错误 0、跳过 0）。Gradle `SKIPPED` 4、`NO-SOURCE` 20 不计入测试数。
  - **静态检查与测试包**：`ktlintCheck`、`detekt`（maxIssues=0）、`:app:lintDebug` 与 `:data:lintDebug` 均通过（Lint 0 错误、0 警告），Debug APK 及两份 androidTest APK 编译通过。单测覆盖旧 DataStore 文件重开、无效主通道回退到首个合法合并来源、无合法来源时跳过、同一通知更新防重。
  - **本机防重库**：另用内存 SQLite 验证 v3 → v4 清理 SQL，112 条合成记录中，54 条退役主通道的混合记录全部转到首个合法合并来源，仅删除 2 条纯退役记录并清理孤儿指纹。保留 110 条记录及 220 条指纹，撤销快照、事件 ID 和稳定事件键不变。此项不计入 JVM 测试，不替代真机覆盖升级。
- **Release R8 与权限核验**：`:app:assembleRelease --rerun-tasks` 离线通过（1 分 44 秒，92 项执行，`SKIPPED` 3、`NO-SOURCE` 8）。核对 Debug / Release 合并清单与 APK：版本 `1.4.1 (11)`，权限仅 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`RECEIVE_SMS`、`POST_NOTIFICATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 与自有动态接收器权限；**无** `INTERNET`、`ACCESS_NETWORK_STATE`、`READ_SMS`、`FOREGROUND_SERVICE`、`BIND_ACCESSIBILITY_SERVICE`。
- **R8 映射核验**：`mapping.txt` 确认 `BillNotificationListenerService`、`BankSmsReceiver`、`CaptureBootReceiver`、`CaptureUndoReceiver`、`CopySyncWorker`、`CaptureRebindWorker`、`LedgerDatabase_Impl` 原类名完整保留。
- **真机执行数**：v1.4.1 设备自动化与实机验收尚未执行（设备执行 0 项，见下方待执行清单）。

## 历史验证基线 · v1.3.1（versionCode 9）

- **本机离线全量复检**（2026-12-23）：`Verify-Offline.ps1 -Scope All` 通过（1 分 50 秒，179 项执行），F1 抽检复验后复跑仍全通过（1 分 37 秒）。
  - **JVM 单元测试**：**206/206 通过**（`:domain` 54、`:data` 75、`:app` 77；失败 0、错误 0、跳过 0）。Gradle `SKIPPED 4`（三模块 Kotlin 插件配置检查与 `:app:preDebugAndroidTestBuild`）、`NO-SOURCE 20`，均不计入测试数。
  - **静态检查与测试包**：`ktlintCheck`、`detekt`（`maxIssues: 0`）、`:data:lintDebug`（0 错误、0 警告）与 `:app:lintDebug`（0 错误、9 条已有依赖版本提示，无新增代码警告，`BatteryLife` 仅在电池豁免请求函数局部豁免）；Debug 与两份 androidTest APK 编译通过。
- **Release R8 与权限核验**：`:app:assembleRelease` 离线通过，R8 缩减混淆实际执行，生成未签名 APK；静态核对 mapping、seeds 与解包 DEX，确认 `CopySyncWorker`、`CaptureRebindWorker`、`CaptureBootReceiver`、`BillNotificationListenerService`、`BankSmsReceiver`、`CaptureUndoReceiver` 与 `LedgerDatabase_Impl` 构造器及组件均完整保留。
- **合并清单与 APK 核查（Debug / Release）**：版本 `1.3.1 (9)`，minSdk 31 / targetSdk 36；权限仅 `RECEIVE_SMS`、`POST_NOTIFICATIONS`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`WAKE_LOCK`、`RECEIVE_BOOT_COMPLETED` 与各包自有动态接收器签名权限；**无** `INTERNET`、`ACCESS_NETWORK_STATE`、`FOREGROUND_SERVICE`、`READ_SMS` 或无障碍服务。Room 保持 v1，系统备份/迁移白名单仅包含 `ledger.db` 及其 `-wal`/`-shm`/`-journal` 和 `file/ledger/active`。
- **真机执行数**：v1.3.1 设备自动化与实机验收尚未完成（设备执行 0 项，见下方待执行清单）。

## 历史版本 JVM 回归汇总

各行为对应版本完整套件，不跨版本累加；仅统计本机 JVM 单元测试，不含设备测试。

| 版本 | domain | data | app | 通过 / 总数 | 备注 |
| --- | ---: | ---: | ---: | ---: | --- |
| 1.0.0 (3) | 22 | 32 | 24 | 78/78 | M5 综合验收与主键上限闭环 |
| 1.0.1 (4) | 22 | 32 | 31 | 85/85 | 性能优化与全应用 UI 精修 |
| 1.1.0 (5) | 24 | 55 | 41 | 120/120 | 设置页瞬闪修复、「未定义」类别、Excel/CSV 导入导出（已通过用户手工真机回归） |
| 1.2.0 (6) | 24 | 55 | 60 | 139/139 | 弹窗/网格/面板/首页折光与过拉切月/环形图图例 |
| 1.2.1 (7) | 24 | 55 | 66 | 145/145 | 面板下拉收起、手势边界、页头柔光与无框汇总 |
| 1.3.0 (8) | 51 | 74 | 74 | 199/199 | 纯离线自动记账、三通道防重、表格去重与系统分享直达 |
| 1.3.1 (9) | 54 | 75 | 77 | 206/206 | 无感后台重连保活、电池白名单入口、单手大键盘录入与银行短信解析修复 |
| 1.4.0 (10) | 61 | 82 | 86 | 229/229 | 首页长按直删、无外框切换器、Room v2 类别拖动排序、17 家银行规则增强与逐项风险说明 |
| 1.4.1 (11) | 59 | 79 | 81 | 219/219 | 精简自动记账来源，兼容旧配置与防重记录 |
| 1.4.2 (12) | 68 | 93 | 95 | 256/256 | 触点上方删除弹窗、通知栏重连与银行短信通知、Room v3 / 备份 v3 自动记账映射 |
| 1.4.3 (13) | 68 | 94 | 98 | 260/260 | 类别管理首帧与按需查询优化、自动记账 6 项 `ⓘ` 精简、设置页版本号与可选本地签名 |
| 1.4.4 (14) | 68 | 94 | 109 | 271/271 | 记账叠层实时露出类别、底栏居中暖色胶囊、搜索页暖黄视觉升级与设置子页首帧去瞬闪 |
| 1.4.5 (15) | 73 | 127 | 130 | 330/330 | 自动记账息屏补读（`AutoCaptureStore` v6 + 按需 `READ_SMS`）、搜索页去自动聚焦与紧凑筛选/汇总条重构、图表页平滑左右切换 |
| 1.4.6 (16) | 73 | 127 | 149 | 349/349 | 确立「操作手感、操作体验永远优先」设计原则；首页 `HorizontalPager` 跟手横滑切月及热路径掉帧根治、30% 单手翻页手感、顶底对称 136dp 无超时过拉防误触与纵向推入回弹动画 |
| 1.5.0 (17) | 91 | 176 | 190 | 457/457 | 通知监听可靠性与自测/可清空脱敏自检、可选支付宝无障碍记账与五源防重（`AutoCaptureStore` v7）、类别自定义图标（零依赖位图/SVG 裁剪与内存缓存渲染）与 Room v4 / `.accountbook` v4 完整备份 |
| 1.6.0 (18) | 134 | 199 | 215 | 548/548 | 应用自有 `BillAccessibilityService` 与 4 条实时护栏、微信实时无障碍旁听、微信/支付宝主动账单列表同步、统一内部流转过滤与 `AutoCaptureStore` v8（永久墓碑、45 天混合保留、±120s/±60s 对称防重与批量单次副本收尾） |
| **1.6.1 (19)** | **134** | **200** | **227** | **561/561** | **自定义图标解除 `original_icon_key` 死锁与在用删除原子回退（兜底「未定义」图标 + 独立「我的图标」管理入口）、息屏跨天/跨月日期同步修复与前台校时重排零点** |
| 1.6.2 (20) | 165 | 203 | 237 | 605/605 | 支付宝交易提醒及结果页实时识别。 |
| **1.6.3 (21)** | **167** | **205** | **240** | **612/612** | 自建类别删除、单个名称迁移、隐藏主动同步入口。 |

## 核心测试场景矩阵（T01～T11）

| 编号 | 验证重点 | 本机已覆盖 | 需在真机核对 |
| --- | --- | --- | --- |
| T01 | 金额整数分换算、千分位展示与编辑回填、第三位小数及溢出拦截 | 领域与表单单测 | 键盘录入、粘贴、编辑回填与符号显示 |
| T02 | 名称 100 码点 / 类别 20 码点上限、空白折叠与控制字符拦截 | 领域与检索单测 | 输入法组合输入与长文案截断 |
| T03 | 北京时间跨日/跨年、2000-01-01 下限、前后台跨日刷新 | 时钟注入与图表单测 | 真实跨北京零点与切回前台刷新 |
| T04 | 分页加载、同日跨页全日小计、组头唯一与快速切月 | 分组快照与汇总单测 | Room 实库跨页预取、滑动手感与过拉切月 |
| T05 | 预设类别映射与顺序、快捷名称决胜规则、索引查询 | 清单、图标映射与桌面 SQL 对照 | 实库首启不补种、快捷排名与查询性能 |
| T06 | 系统备份白名单、活动库定位、目录失权与缺失恢复点 | 开库状态与规则单测 | 系统迁移、主库/定位错配与权限撤销 |
| T07 | 类别并发停用保底、无可用类别修复、跨类型编辑与回滚 | 事务规则与 ViewModel 单测 | 实库并发停用与编辑冲突提示 |
| T08 | 组合支出检索、字面量 `%`/`_`、类别占比与每日趋势联动 | SQL 绑定、防抖与图表模型单测 | 实库跨月分页、折线拖动与编辑返回 |
| T09 | `.accountbook` 归档校验、10 万笔流式往返、固定预览与恢复点 | 归档与事务单测 | SAF 读写、预览后账本变更拦截与回退 |
| T10 | 双代自动副本轮换、读回校验与退避重试 | 调度、轮换与异常单测 | 真实 SAF 重名、断电、失权与空间不足 |
| T11 | 换库/切目录并发锁、旧任务失效、故障保全与脱敏日志 | 锁竞争、恢复与日志过滤单测 | SQLite 损坏保全、主键续写与重启后台补偿 |

## 用户真机待执行

### 安装与仪器测试步骤

1. 只连接一台已授权、可管理测试包且**无真实账本**的测试设备。在 Android Studio 的 Gradle 工具窗口依次运行 `:data:connectedDebugAndroidTest` 与 `:app:connectedDebugAndroidTest`，核对各模块 `build/reports/androidTests/connected/debug/index.html`（失败先保留现场；测试工具可能清理调试包，应在手工记账前完成）。
2. 在 Android Studio 选择 `app`（推荐优先用 `staging` 变体实测优化构建流畅度，或 `debug` 变体）点击 Run。勿混装 IDE 与命令行独立缓存的不同调试签名；同签名覆盖升级如遇冲突或异常立即停止，不卸载、不清数据。
3. **运行按钮呈灰色时**：确认顶部已选中 `app` 配置与已授权设备；若编辑器提示 Gradle 变更先点 **Sync Now** 等待同步完成。

### 待测检查清单

- [ ] **自动化仪器测试**：运行 `:data:connectedDebugAndroidTest` 与 `:app:connectedDebugAndroidTest`，分别记录通过、失败、错误与跳过数。
- [ ] **v1.4.6 首页切月动画与过拉手势专项**（仅隔离测试账本，建议用 `staging` 构建实测；**已实测**：`staging` 导入同一份重数据测试账本后，真机首页左右滑切月丝滑不卡顿，其余子项待测）：
  - **跟手左右翻页**：在首页左右慢拖与快滑（右滑看上月、左滑看下月），核对顶部月份栏固定不动且标题实时联动、下方暖黄汇总区与明细整页平滑跟手滑动不闪白；在 `本月` 继续左滑或在 `2000年1月` 继续右滑不越界；横滑拖到一半松手回弹留在当月时保持原滚动位置，确认切到其他月份再滑回后重置回顶部最新一笔；长按明细弹出红色删除浮窗后横滑/过拉自动关闭，且随后再次长按删除浮窗仍在触点正上方不跑偏；
  - **非手势点击直达**：点击顶部月份面板选月、点「回到本月」、跨月记账后点 Snackbar「查看」、以及在图表页切月后再切回账本页，均无动画直接落位；
  - **顶底对称过拉与防误触**：正常列表静止浏览时底部/顶部无提示占位；快速惯性下滑撞到底部绝不进入过拉；手指滑到底后继续上拉，底部平滑浮现「继续上拉切换至 X 月」，拉满 136dp 变为「松手切换至 X 月」（跨年显示年月、全程无震动）；拉超后松手前稍微往下回退，文案立即变回未达标且松手绝不切月并平滑回弹；拉满状态下触发系统返回/多指取消也不误切；松手达标时旧月保持底部画面向上移出、上月数据从下方顶上来带柔和回弹落位，且紧接着左右横滑无缝衔接；在历史月顶部验证完全对称的下拉切下月（新月从上方落入回弹），并在空月、不足一屏月份、过渡中途快速点击/横滑打断、过渡中途点「回到本月」及系统开启「移除动画」时均表现正常。
- [ ] **v1.4.5 息屏补读、搜索页与图表页专项**（仅隔离测试账本）：
  - **自动记账息屏补读**：开启总开关、通知栏监听及「银行动账短信」（确认依次申请接收与读取短信权限，核对 8 项状态自检含「读取短信权限」）；分别在**息屏**状态下接收微信/支付宝/银行通知及银行动账短信，随后手动解锁手机或打开记账星，核对自动补记、不主动亮屏、不读取开启前历史旧短信、同一笔通知/短信不双记、撤销后再次解锁或打开应用不重记；验证单拒 `READ_SMS` 时实时短信仍可用且显示补授权提示；
  - **搜索页无自动弹键盘与布局精修**：分别从底栏搜索、图表类别排行与趋势某日明细进入搜索页，核对均不自动聚焦名称框、不自动弹键盘，主动点击搜索框正常输入；核对筛选栏紧凑日期格式（当年/跨年/单端）+ `FlowRow` 大字号折行零裁切、无筛选隐藏「重置」/有筛选显示轻量中性胶囊「重置」且点击后清焦收起键盘；核对紧凑单行汇总条（13sp 常规标签 + 16sp Medium 金额，无左侧粗黄条与大号加粗）及极短屏、三路独立重试；
  - **图表页平滑左右滑动**：在图表页左右平滑滑动切换「类别占比 ↔ 每日趋势」，核对与顶部胶囊联动、同月左右切换各自保留滚动位置、整月无支出空态也能顺滑滑动、点击顶部月份栏切月正常且不再被左/右滑切月干扰、账本页原有左右滑与上下过拉切月完好；在「每日趋势」验证折线图卡片内轻点与横拖选日、纵拖顺畅滚动列表，卡片外区域右滑平滑切回类别占比。
- [ ] **v1.4.4 交互体验、视觉升级与首帧流畅度专项**（仅隔离测试账本）：
  - **记账/编辑页下拉实时露出类别**：在新增与编辑页展开录入面板后，分别按住顶部把手和金额栏缓慢下拉与快速轻扫，核对下方类别实时浮现不露白、超过阈值松手顺滑滑出无位移叠加、退场中途再次点击类别平滑回弹无瞬跳、退场结束网格滚动位置不跳动、保存跨月提示 `Snackbar` 不被面板遮挡；横屏弹出软键盘跨越极短屏断点时名称输入焦点与输入法不丢失；横屏侧边挖孔无遮挡；
  - **底栏居中暖色胶囊**：依次切换账本 / 图表 / 搜索 / 设置与点击中央「＋」，核对彻底消除贴边宽矩形灰块、选中与按压/焦点反馈收敛于居中圆角暖色胶囊内、中央「＋」按压波纹与 `16dp` 圆角严密贴合，大字号、窄屏与横屏挖孔下均无裁切；
  - **搜索页视觉与交互**：在浅色与深色模式下核对暖黄圆角页头、紧凑搜索框（左侧放大镜、聚焦描边与大字号不裁切）、分层筛选胶囊与固定右侧「重置」（无筛选置灰禁用、有筛选亮暖金）、带暖金竖条的层级化汇总卡及日期吸顶头；验证横屏展开输入法等极短视口下结果、空态与重试仍可滚动到达；验证汇总或每日小计失败重试不销毁已加载明细；
  - **设置子页首帧流畅度与串行授权**：反复进入「设置 → 类别管理」「设置 → 自动记账」「设置 → 自动副本」，核对三者均为顺滑一致的轻量淡入不再瞬闪；在自动记账页滚动列表测试选银行/短号/`ⓘ` 弹窗稳定不销毁，验证关闭总开关时不瞬闪「正在检查状态…」，验证同时触发短信与提醒通知授权时串行依次弹窗且旋转屏幕或快速返回不卡死后续授权。
- [ ] **v1.4.3 性能、弹窗精简与内测正式签名专项**（仅隔离测试账本）：
  - **类别管理打开流畅度**：在含较多账目的隔离测试账本下，使用 `staging` / 正式签名 `release` 包反复进入「设置 → 类别管理」、切换支出/收入，核对首帧无明显卡顿、长按拖动排序让位顺滑，点开单个类别编辑弹窗按需显示关联笔数（不误闪 `0 笔`）、快速切换或关闭不串台；
  - **自动记账 6 项精简 `ⓘ` 弹窗**：核对仅「自动记账总开关 / 通知栏监听 / 银行短信通知 / 后台自动重连保活 / 银行动账短信 / 自动入账提醒通知」保留 `ⓘ` 图标，微信/支付宝/银行 App/选择银行/自定义短号行无 `ⓘ` 且原有副标题与点击交互正常；弹窗展示「功能说明」+「隐私与注意」精简文案，开启「通知栏监听」「银行动账短信」前仍弹风险确认且无重复离线段；
  - **设置页版本与正式签名覆盖升级**：核对「设置」页底部清晰显示 `版本 1.4.3`；测试确认无误后在本机配置 `.gitignore` 忽略的 `keystore.properties` 与备份完好的正式 `.jks` 打出签名 `release` APK，实机验证安装与同签名覆盖升级。
- [ ] **v1.4.2 新功能与交互专项**（仅隔离测试账本）：
  - **首页触点删除**：在首行靠近顶部、中段不同横向位置与末行长按明细，核对高亮与红色「删除」浮窗在触点上方居中生成、左右不越界、顶边不足自动下翻、外部/返回键取消、滚动/短按后 TalkBack 不复用旧触点；点「删除」直接永久删除且只执行一次（失败保留记录）；核对短按编辑、搜索不弹窗、编辑页二次确认与四向切月；
  - **监听重连与连接缓冲**：开启通知栏监听后冷启应用、返回自动记账页与模拟断连，核对 2 秒连接缓冲态在总开关摘要/监听卡片/状态自检三处一致不瞬闪红字，超时后「尝试重连」与「前往系统设置」均正常，保活关闭时不产生后台定时任务；
  - **银行短信通知（免短信权限）**：仅开启通知栏监听与「银行短信通知」（关闭下方「银行动账短信」且不授短信权限），实测 17 家主流银行短信通知自动入账、连续两笔同额短信不误判重复、自定义短号生效，以及与微信/支付宝/直接短信 60 秒跨源合并；
  - **自动记账映射**：在「设置 → 自动记账 → 入账映射 → 自动记账映射」新增、编辑、二次确认删除支出/收入精确户名规则，实测真实户名自动替换名称/归类（兜底名不误触）、60 秒跨源补全户名触发映射、通知栏安全撤销、停用目标类别后名称照常映射且类别回退「未定义」（重新启用恢复）；
  - **透明告知与视觉一致性**：核对自动记账 11 项 `ⓘ` 说明、通知与短信开启前风险取消/确认、拒绝授权与撤权、7 项状态自检；核对 4 处无外框胶囊切换器（记账、图表、类别管理、自动记账映射）在深浅色、窄屏与大字号下的选中态与过渡；核对收支类别独立长按拖动、跨屏双向滚动、禁跨区、取消与保存失败回滚及重启后录入/筛选顺序。
- [ ] **自动记账保活与单手录入回归**（仅隔离测试账本）：
  - 自动记账默认关闭；开启通知监听与「后台自动重连保活」后，实测断连、划掉任务栏、重启、同签名覆盖升级与撤权恢复，确认全程零常驻通知、零弹窗/Toast；实测「关闭电池优化」放行、拒绝与回退；
  - 微信/支付宝/银行 App 通知与直接银行长短信解析、60 秒跨源防重与商户名回填、提醒通知点击编辑与安全撤销；
  - 单手录入面板（18dp 把手拖动/点击收起保留草稿、金额框 × 清空、名称与日期同行、大字号跨年日期、横竖屏键盘、收起输入法回金额光标、顶栏直接退出与编辑页删除确认）。
- [ ] **同签名覆盖升级与备份兼容专项**（仅隔离测试账本）：
  - 从 v1.4.1 / v1.4.0 同签名覆盖升级至 v1.4.2，验证 Room v2 → v3 与 `AutoCaptureStore` v4 → v5 无损迁移（若自 v1.4.0 升级，同时确认旧无障碍入口消失、混合记录与通知/短信配置保留）；验证历史账目与类别顺序不变；
  - 验证 `.accountbook` v3 备份导出/导入（预览显示映射条数）与旧版 v1/v2 备份向下兼容导入（确认导入旧版备份会清空映射表）。
- [ ] **基础账本、图表、搜索与表格互通**：断网冷启与强停重开、连续记账与跨月补记、首页左右横滑与 136dp 过拉切月、环形图双列图例/排行联动、每日趋势与组合搜索；`.xlsx`/`.csv` 系统分享直达与去重/全量双模式追加导入。
- [ ] **数据保护与兼容性**：SAF `.accountbook` 导出/整本替换/唯一恢复点回退、双代自动副本、失权/空间不足/故障隔离恢复、脱敏诊断日志导出；在 Android 12（API 31）与较新系统分别核对明暗主题、双倍字号与 TalkBack。
- [ ] **Q70 性能矩阵**：中端真机、`staging`/优化构建，固定 10 万笔合成交易、500 类、至少 10 年数据；按[架构 Q70](../ARCHITECTURE.md#2-性能预算与测量口径q70) 记录设备、系统、样本数、中位数、P95、峰值内存与滚动帧耗时（以下均为目标值）：

| 操作 | P95 目标 |
| --- | ---: |
| 冷启动至可操作 | ≤ 2 秒 |
| 主入口切换 / 月份切换 | ≤ 300 / 500 ms |
| 新增、编辑、删除提交（不含副本） | 各 ≤ 300 ms |
| 支出检索（不含防抖） / 月度图表 / 高频名称 | ≤ 800 / 500 / 200 ms |
| 完整备份含复核 / 整本导入含恢复点（不含人工等待） | ≤ 15 / 30 秒 |
