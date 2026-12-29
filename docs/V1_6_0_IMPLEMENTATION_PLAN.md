# 记账星 v1.6.0 实施方案（微信/支付宝无障碍自动记账，仿 Pebble 架构）

> 版本目标：`1.6.0`（`versionCode = 18`），纯离线（0 `INTERNET` / `ACCESS_NETWORK_STATE` / `FOREGROUND_SERVICE`），Room 主库维持 v4、`.accountbook` 维持 v4，本机防重库无损升级 v7 → v8。
> 参考实现：`D:\project\account_book\参考代码\Pebble-main`（严禁提交进 Git）。

## 一、核心架构与已确认决策

1. **统一无障碍服务与兼容类名**：
   - 声明唯一无障碍服务 `com.asterfall.accountbook.feature.capture.BillAccessibilityService`（`exported="false"`，`android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`，`proguard-rules.pro` 显式保留完整类名与成员）。
   - `res/xml/bill_accessibility_service.xml`（替换 `alipay_accessibility_service.xml`）：
     - `android:packageNames="com.tencent.mm,com.eg.android.AlipayGphone"`
     - `android:accessibilityEventTypes="typeWindowStateChanged|typeWindowContentChanged|typeViewScrolled|typeNotificationStateChanged"`
     - `android:accessibilityFlags="flagReportViewIds|flagRetrieveInteractiveWindows|flagIncludeNotImportantViews"`
     - `android:canPerformGestures="true"`，`android:canRetrieveWindowContent="true"`，`android:notificationTimeout="50"`。
   - `<queries>` 增加 `com.tencent.mm`、`com.eg.android.AlipayGphone` 与 `alipays` scheme（用于主动同步拉起应用/深链）。
   - 移除失效的旧 `AlipayAccessibilityService`、`AlipayPageTracker`、`AlipayResultExtractor`、`AlipayAmounts`（阶段 3 统一清理）；**保留** `CaptureChannel.ALIPAY_ACCESSIBILITY_V2` 枚举仅作只读历史遗留标识（永久拒绝新信号入账，不删旧库记录，保证升级前残留 `PENDING_*` 恢复、撤销快照、编辑令牌与防重凭据完整）。

2. **4 条实时安全护栏（服务层强制执行）**：
   - **包名与窗口即时复核**：不仅依赖 XML `packageNames` 和 400ms 巡检；**每次**读取节点、执行 `ACTION_CLICK` 或 `dispatchGesture` 前必须在主线程同步即时核验：`会话存活 && 授权仍在 && rootInActiveWindow.packageName == expectedPkg && windowId 未异常跳转 && 非锁屏 && 无敏感页锚点`。
   - **平时零手势 & 互斥**：非主动同步态严禁派发任何点击/滑动手势；主动同步期间暂停微信实时旁听，防止巡检账单页被实时旁听重复消费。
   - **敏感与切出硬熔断**：遇到 `isPassword`、密码/指纹/人脸验证、安全警告、未知窗口、锁屏、权限撤销、服务中断或用户切出目标应用，**立即终止整批任务**（含一键串行中的下一平台），禁止强制切回记账星抢占前台；仅在正常完成时切回记账星。
   - **输入隔离与脱敏**：跳过 `isEditable` 节点，节点采集限制 `maxDepth <= 45`、`maxNodes <= 2500`、单文本长度上限；不落盘原始节点树与敏感正文。

## 二、模块契约

### 1. `:domain`（纯 JVM，零 Android 依赖）
- **通道与传输**：
  - `CaptureSourceTransport`：`NOTIFICATION | DIRECT_SMS | ACCESSIBILITY | BILL_SYNC`；
  - `CaptureChannel` 新增：
    - `WECHAT_ACCESSIBILITY_PAGE(PAYMENT_APP, WECHAT, ACCESSIBILITY)`
    - `WECHAT_BILL_SYNC(PAYMENT_APP, WECHAT, BILL_SYNC)`
    - `ALIPAY_BILL_SYNC(PAYMENT_APP, ALIPAY, BILL_SYNC)`
  - 保留 `ALIPAY_ACCESSIBILITY_V2` 标记只读退役（仅用于历史记录反序列化与防重查询，永不接受新信号）。
- **配置 `AutoCaptureConfig`**：
  - 新增 `accessibilityEnabled: Boolean = false`（无障碍卡片总开关）与 `wechatAccessibilityEnabled: Boolean = false`（微信实时页面旁听子开关，受 `masterEnabled && accessibilityEnabled` 约束）；
  - 阶段 1 暂保留 `alipayAccessibilityEnabled`（默认 `false`），阶段 3 切换完毕后移除并清理对应接口方法。
- **统一内部流转规则 `CaptureInternalTransferRules`**：
  - 供 `CaptureMessageParser`、微信实时解析、微信账单解析、支付宝账单解析共用；
  - **过滤**：零钱通/余额宝/朝朝宝转入转出、微信/支付宝零钱或余额充值/提现、信用卡还款、花呗/白条/借呗/微粒贷/网商贷还款、本人账户互转、失败/取消/关闭/冻结/免押/待支付/处理中/0 元无实际扣款记录；
  - **放行**：普通商户消费（含银行卡/花呗/零钱/余额消费）、话费/水电/交通卡/会员等服务充值消费、个人转账与红包收发、独立退款收入。
- **微信实时旁听解析（`WeChatTextNormalizer` + `WeChatPageParser`）**：
  - 繁→简归一；15 秒收银台暂存快照（`PendingWeChatCheckout`），支持 `Weixin Pay` 与 `付款方式` 节点树；
  - **取消即时清空**：进入编辑页（`塞钱进红包`/`添加转账说明`）、失败/取消、离开微信、锁屏、撤权/断连立即清空暂存（不经过 120ms 防抖）；
  - **严禁裸「返回聊天窗」单独落闸**：仅接受明确成功证据——(a) 支付/转账/收款/红包/退款成功页（严格排除历史详情页，包括当天重开的旧详情页专属锚点如「账单详情/交易详情/查看往来记录/对此订单有疑问/常见问题/账单分类/申请电子凭证/全部账单」），或 (b) `TYPE_NOTIFICATION_STATE_CHANGED` 顶部成功 Toast（`付款成功/支付成功/转账成功/已发送/已传送`）配对 15s 内未消费收银台；聊天窗仅辅助提供好友名，不单独触发入账；
  - 单账本适配：**不跳过银行卡付款**，经过 `CaptureInternalTransferRules` 过滤内部流转后正常产出 `StructuredCapture`；同一笔付款的多次刷新复用同一 `stableEventKey`（支持无名帧补全为实名帧，同时由一次性认领令牌防止重复落账）。
- **账单列表解析与跨屏拼接**：
  - `WeChatBillRowParser`（优先 `content-desc` 压缩行）+ `WeChatBillParser`（扁平节点兜底）；
  - `AlipayBillPageParser`（兼容 `XRiverActivity` 逗号压缩行 + 原生 `BillMainListActivity` 扁平流；先解析方向再按绝对金额过滤 `<= 0`）；
  - **退款口径**：原支出行（即使带「已全额退款/对方已退还」标签）仍作为 `EXPENSE` 参与防重与入账，不改方向也不虚造退款；独立退款收入行作为 `INCOME (isRefund = true)` 入账；
  - **`BillPageStitcher`（跨屏有序衔接 + 完整分钟组稳定编号）**：
    - 每屏经坐标去镜像后传入 `BillPageStitcher`，用上一屏尾部锚点与新屏头部做最大后缀-前缀重叠对齐；无重叠即标记 `partial = true`；
    - 按北京时间倒序流扫描，对跨屏后完整的每个分钟组，从旧到新分配组内序号 `#0, #1, ...`；若截断在存在多笔同额同商户同方向歧义的边缘分钟，标 `partial = true` 且不推进完成状态；
    - `stableEventKey` 为 SHA-256 摘要：`sha256("bill|$provider|$type|$isRefund|$minuteEpoch|$amountFen|$normalizedName|$seq")`，绝不存明文商户拼接串。
  - **`WeChatNavNavigator`**：`我 → 服务/支付 → 钱包 → 账单` 双锚点防误点状态机；
  - **`BillSyncPatrol` & `BillSyncIncremental`**：
    - 统一管理微信/支付宝翻页上限、加载中等待、断页判定、硬回溯上限 **35 天**；
    - 顶部 `HEAD_COUNT = 4` 条锚点必须连续、有序、状态一致；仅在 `!partial && !loadingTimeout && writeFailed == 0 && !aborted && reachedCompleteBoundary` 时允许提交 `BillSyncState`；
    - 命中 24h 内 4 条锚点快捷早停时，**不刷新 `lastCompleteAt`**（沿用上次全扫时间，保证每天至少一次完整核对）；深度同步跳过早停并在完整结束后刷新 `lastCompleteAt`。
- **防重与跨源合并（`CaptureDedupPolicy`）**：
  - **双向对称窗口**：`windowMillis(a, b) = if (a.transport == BILL_SYNC || b.transport == BILL_SYNC) 120_000L else 60_000L`；
  - **强证据优先 & 防误认 `UNDONE`**：先判 `samePresentation` / `sameReference` / `stableEventKey`，再判普通 `COMMITTED` 候选（`current.channel !in it.mergedChannels`），同商户连续同额独立新付款/新序号绝不误消费旧 `UNDONE`；
  - **退款跨源认领契约**：保留 `REFUND_NO` 与银行短信双通道 `refundSmsKey` 规则；新增同平台（`WECHAT` 或 `ALIPAY`）退款一对一配对——`isRefund == true`、`sameProvider`、同金额、`windowMillis(a, b)` 内、`current.channel !in mergedChannels`、去退款词后商户名兼容或至少一方无商户名、且 **`singleOrNull` 唯一命中** 时执行跨源合并/升级商户名（多笔等额部分退款不盲并）。

### 2. `:data`（防重库 v7 → v8 与配置存储）
- **`AutoCaptureStore` v7 → v8 无损迁移**：
  - **保留**历史 `ALIPAY_ACCESSIBILITY_V2` 记录，不删记录，不破坏两阶段 `PENDING_*` 恢复；
  - 新增 `bill_sync_state(provider TEXT PRIMARY KEY, ledger_epoch TEXT NOT NULL, history_start_at INTEGER NOT NULL, last_complete_at INTEGER NOT NULL, head_markers TEXT NOT NULL)`；
  - 新增持久墓碑表 `bill_sync_tombstones(event_key TEXT PRIMARY KEY, ledger_epoch TEXT NOT NULL, provider TEXT NOT NULL, state TEXT NOT NULL, created_at INTEGER NOT NULL)`（仅随 `clear()` / `ledger_epoch` 切换清空，不受时间剪枝影响，保障历史扫描与撤销永久幂等）；
  - `capture_watermark` 新增 `wechat_a11y_since INTEGER NOT NULL DEFAULT 0`；
  - `CaptureStoreV6.tables` 同步纳入 `bill_sync_state` 与 `bill_sync_tombstones`（在 `clear()`、`advance()`、`prune()` 全覆盖，并同步更新 `AutoCaptureStoreTest` 断言）；
  - `prune()` 差异化保留期：`channel IN ('WECHAT_BILL_SYNC','ALIPAY_BILL_SYNC')` **或 `merged_channels` 含任一账单同步通道**的记录按 `max(captured_at, created_at)` 保留 **45 天**；其余实时通道保持 7 天；
  - `candidates()` SQL 粗查询窗口统一覆盖 `±120_000ms`（精确窗口由 `CaptureDedupPolicy.windowMillis(a, b)` 在领域层严格裁决）；`fingerprintActive()` 按通道区分精确窗口，不放宽原有 60s 实时撤销窗口；
  - 写入 `BILL_SYNC` `COMMITTED` / `UNDONE` 时同步写入 `bill_sync_tombstones`；`decide()` 优先核对 `bill_sync_tombstones` 拦截重复与防撤销复活。
- **`RoomAutoCaptureRepository`**：
  - 新增 `BillSyncSessionContext(sessionId, provider, expectedEpoch, expectedConfigRevision, historyStartAt, deepSync)`；
  - 新增 `beginBillSync(provider)` / `loadBillSyncState(provider)` / `ingestBillSync(signal, session)` / `commitBillSyncState(state, session)`：
    - `ingestBillSync` 严格绑定 `expectedEpoch` 与 `expectedConfigRevision`（不自动重试新 epoch），并校验 `masterEnabled && accessibilityEnabled`、`timestampMillis >= max(session.historyStartAt, now - 35d)`；
    - 批量写入时在写锁内保证 `createdAt` 严格单调递增（`maxOf(now, lastCreatedAt + 1)`），消除连续同额交易崩溃恢复 `findExisting()` 误认；
  - `allowed()` 永久拒绝 `ALIPAY_ACCESSIBILITY_V2` 新信号；`WECHAT_ACCESSIBILITY_PAGE` 校验 `masterEnabled && accessibilityEnabled && wechatAccessibilityEnabled` 及 `receivedAtMillis >= max(boundary, replacedAt)`。
- **`DataStoreAutoCaptureSettingsRepository`**：
  - 新增 `accessibility_enabled`、`wechat_a11y_page_enabled`；`Source.active()` 显式校验 `ACCESSIBILITY` 父开关 `master && accessibility_enabled && wechat_a11y_page_enabled`；原子推进 `sourceRevision` 与对应 `since`；静默忽略旧 `alipay_a11y_v2_enabled`。

### 3. `:app`（服务、同步协调与 UI）
- **`com.asterfall.accountbook.feature.capture.BillAccessibilityService`**：
  - 复用 `ListenerConnection` 代次隔离，完整处理 `onServiceConnected / onInterrupt / onUnbind / onDestroy`；
  - `Mutex` 串行队列处理微信实时旁听（窗口变化即时处理取消/切出、120ms 防抖扫描、Toast 落闸、一次性收银台认领）；
  - 主动同步执行器（与实时旁听互斥；每次读节点/点击/滑动前主线程即时复核 4 条护栏；微信自动导航与翻页、支付宝短慢翻页；切出/验证/锁屏立即整批中止且不强切回；正常完成自动切回记账星）；
  - 全部解析与落库均在 `Dispatchers.IO` 异步执行，不阻塞主线程。
- **`BillSyncCoordinator`（`@Singleton` 进程级单例）**：
  - 管理微信单步、支付宝单步、一键微信+支付宝串行同步、超时与取消、进度与结果 `StateFlow`（ViewModel 重建不中断）；
  - 主动同步静默抑制逐笔提醒，仅在整轮结束后通过页面结果条 +（如已授通知权限则 1 条普通）汇总通知汇报（同步进行中也支持可选普通本地「停止同步」通知，零前台服务）。
- **UI 契约（仅改「设置 → 自动记账」页）**：
  - 复用 `SettingsCard` / `SettingSwitchRow` / `AccountBookDialog`；
  - 「无障碍自动记账（微信/支付宝）」卡片：顶部开关（开启前弹透明告知与风险确认含权限范围、4 条护栏及单账本银行卡合并说明）→ 授权与连接状态 + 「前往无障碍设置」→ 「微信实时页面监听」子开关 → 主动同步区（「一键同步微信和支付宝」+「同步微信」「同步支付宝」，短按增量、长按深度，首次同步/整本恢复后弹起点选择确认：今日 00:00 推荐 / 本月 1 日 00:00 + 重复提醒）→ 同步中进度与停止按钮 / 结果摘要条；
  - `CaptureStatus` 严格区分 `realtimeReady` 与 `billSyncReady`；状态自检与诊断同步更新。
- **阶段 3 清理与同步更新**：
  - 清理旧 `AlipayAccessibilityService.kt`、`AlipayPageTracker.kt`、`AlipayResultExtractor.kt`、`AlipayAmounts.kt`、`alipay_accessibility_service.xml` 及对应旧测试；
  - 同步更新 `BackupRulesTest`、`StartupTest`、`AutoCaptureViewModelTest`、新增无障碍与同步测试；
  - 严守 `.editorconfig`、`ktlintCheck`、`detekt`（`maxIssues = 0`，拆小类小函数）、`lintDebug`（0 警告 0 错误）；
  - 升级 `app/build.gradle.kts` 至 `versionCode = 18`、`versionName = "1.6.0"`。

## 三、三阶段实施与验收标准

| 阶段 | 允许改动范围 | 必跑离线验收命令 |
| --- | --- | --- |
| **阶段 1** | `:domain` 新增/适配模型、解析器、内部流转、导航、跨屏拼接、增量状态机、防重策略与单测（保留旧 `AlipayResultExtractor`/`AlipayAmounts` 暂不删以保三模块可编） | `Verify-Offline.ps1 -Scope Domain` 退出 0 |
| **阶段 2** | `:data` `AutoCaptureStore` v7→v8、墓碑与增量状态表、`RoomAutoCaptureRepository`、`DataStoreAutoCaptureSettingsRepository` 与 `:data` 全套单测 | `Verify-Offline.ps1 -Scope Data` 退出 0 |
| **阶段 3** | `:app` `BillAccessibilityService`、`AccessibilityNodes`、`RpaGesture`、`BillSyncCoordinator`、UI、清单/XML/ProGuard，清理旧代码与更新全部受影响测试，升级版本 `1.6.0 (18)` | `Verify-Offline.ps1 -Scope All` 与离线 `:app:assembleRelease --rerun-tasks` 退出 0 |

## 四、测试与文档基线
- 本机无真机，跳过截图 `UI验收`；阶段 3 完成后由「架构师」+「老法师（只读）」并行全局验收；
- 文档收尾同步更新：`REQUIRMENTS.md`、`ARCHITECTURE.md`（Q74 v1.6.0 变更记录）、`docs/DEVELOPMENT_PLAN.md`、`docs/TEST_PLAN.md`、`README.md`、`CHANGELOG.md`。
