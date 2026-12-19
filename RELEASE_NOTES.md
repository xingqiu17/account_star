# 记账星（AccountBook）v1.0.0 Release Notes

- **版本号**：`1.0.0`（`versionCode = 3`）
- **标签**：`v1.0.0`
- **最低系统要求**：Android 12（API 31）及以上
- **运行方式**：纯本地离线运行，无网络权限、无分析/广告 SDK、无后端上传

---

## 本次发布亮点（M2.0 ～ M5）

### 1. 体验与流畅度修复（M2.0）
- **名称转金额无缝衔接**：名称输入法通过完成、返回键/手势、隐藏键收起或直接点击金额时，立即切回自定义数字键盘并恢复金额末尾可见光标（空金额光标位于占位 `0` 之前，首次返回不误退表单、不弹放弃弹窗；兼容外接键盘与弹窗/退后台场景）。
- **首页与录入页流畅度**：消除首页明细每行 `BoxWithConstraints` 子组合并改为二分日期分组（保留 Paging 3 访问提示与跨页唯一组头、全日独立小计）；新增页预留类别网格稳定高度，消除首帧跳动。

### 2. 日常维护与主题体系（M2.1 ～ M2.4）
- **编辑与删除账目**：新增与编辑共用表单，回填无千分位、仅显示「保存修改」；支持跨月、跨类型编辑与原停用类别兼容；防并发编辑静默覆盖（比对 `expectedUpdatedAt`）；无实际变更不递增账本 `revision`；删除二次确认展示已持久化原记录名称与金额，且删除意图优先于历史保存重试意图。
- **外观与主题**：通过 DataStore Preferences 持久化「跟随系统 / 浅色 / 深色」主题并立即生效；统一收敛至 `LocalAccountBookColors`，同步 `CategoryIcon` 与系统栏样式，主题变更不修改账本版本。
- **类别管理**：按收支分区展示启用/停用类别及单次聚合关联笔数；支持新增（选 39 个内置线性图标后锁定）、改名同步历史、同名停用项引导一键重启用、事务内并发防停用最后一项启用类别。

### 3. 消费检索与消费图表（M3）
- **组合支出检索**：支持关键词（300ms 防抖、`instr` 字面匹配 `%`/`_`、忽略首尾空白与 ASCII 大小写）、日期快捷/自定义区间（含单端限制）与多选支出类别（含已停用历史项）组合查询；分页明细、逐日匹配小计与全量笔数/总金额共用单一参数化筛选且实时监听双表变更；编辑返回保留筛选上下文，不改写主页月份。
- **月度消费图表**：与账本共享 `selectedMonth`；自绘 Compose Canvas 环形图（前 6 类 + 灰色「其余类别」、中心总额/笔数与点选切换、完整真实类别排行跳检索）与每日支出折线图（历史整月补零、当月截至今、画布内拖动仅选日不切月、有支出日列表与 TalkBack 等价操作）。

### 4. 数据保护、后台补偿与故障恢复（M4a ～ M4c）
- **手动备份与整本导入（`.accountbook` v1）**：ZIP + 流式 UTF-8 JSON + 解压原始字节双 SHA-256 校验；导出前一致性快照且关闭后读回复核；导入先固定私有快照预览对照，确认后在固定锁序下生成并验证唯一导入前恢复点，单事务替换后走「会话刷新」而非误进故障页；全链路统一主键上限并支持饱和安全分配与替换后 `sqlite_sequence` 重建，确保任何报告成功的外部备份均可重新导入并继续新增。
- **自动副本与双代轮换**：SAF 持久化目录授权，支持首次空账本（`revision = 0`）即写、活跃期 `min(T1+3s, T0+15s)` 合并、唯一版本文件名防覆盖、写后读回校验、轮换前校验原最新副本防止误删唯一有效历史版本、目录切换/关闭与发布严格互斥防隐私泄漏。
- **WorkManager 后台补偿**：与前台共享 `CopyCoordinator` / `LedgerSessionManager`；Worker 仅通过 `openExistingOnly()` 开库绝不误建空库；按 30s～8m 有限退避重试，失权/无空间分类停等；合并清单已显式移除 `INTERNET`、`ACCESS_NETWORK_STATE`、`FOREGROUND_SERVICE`。
- **Q71 故障隔离换库与 Q72 脱敏诊断日志**：保持活动主库标准路径与 `data_extraction_rules.xml` 白名单 100% 兼容；故障恢复在 `no_backup/ledger/staging/` 隔离建库、完整保全原故障文件及 WAL/SHM/journal 至 `no_backup/ledger/quarantine/`，并通过 `switching` 原子定位支持中断确定性恢复；本地脱敏诊断日志严格按 7 字段白名单记录、7 天 / 2 MB 双上限轮转并支持主动导出。

---

## 本机离线验证结果

- **JVM 单元测试**：**78/78 通过**（`:domain` 22、`:data` 32、`:app` 24；失败 0、错误 0、跳过 0）
- **静态检查**：`ktlintCheck`、`detekt`（`maxIssues = 0`）、`:data:lintDebug`、`:app:lintDebug` 全部 **0 错误、0 警告**
- **构建产物（本地离线生成）**：
  - Debug APK：`app/build/outputs/apk/debug/app-debug.apk`
  - Release 未签名 APK（R8 缩减与混淆通过，`CopySyncWorker` 反射保留规则已核验）：`app/build/outputs/apk/release/app-release-unsigned.apk`
  - 设备测试包：`:app:assembleDebugAndroidTest`、`:data:assembleDebugAndroidTest` 编译通过
- **架构与隐私核验**：Room v1 结构（`1.json`）与 `data_extraction_rules.xml` 零变更；合并清单无联网及无关敏感权限；并行全局验收（「架构师」+「老法师」）双路 PASS。

---

## 待用户执行的真机验收与同步清单

> 本次本地交付未在真机上执行 `connectedDebugAndroidTest`，未配置远程仓库也未执行 `git push`。

1. **真机自动化测试（隔离测试机，通过 Android Studio 执行）**：
   - `:data:connectedDebugAndroidTest`
   - `:app:connectedDebugAndroidTest`
2. **手工真机与兼容性验证**（详见 `docs/TEST_PLAN.md`）：
   - 断网冷启动、强停重开、跨月补记、编辑删除、类别管理、强制明暗主题与系统栏核对；
   - M2.0 三项体验（名称转金额光标与 IME 收起、首页下滑流畅度、点击「＋」首帧响应）真机对照；
   - SAF 自动副本、手动导出导入、导入前恢复点、WorkManager 后台补偿及 Q71 故障恢复实测；
   - Android 12（API 31）兼容性、TalkBack 无障碍与 Q70（10 万笔 / 500 类 / 10 年优化构建）真机性能矩阵。
3. **同步到远程仓库**：配置远程地址后推送 `main` 与标签 `v1.0.0`（`git push origin main --follow-tags`）。
