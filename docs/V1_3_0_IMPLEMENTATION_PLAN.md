# 记账星 v1.3.0 实施方案（设计定稿）

> **【历史归档】** 本文档为 v1.3.0（`versionCode 8`）里程碑的原始设计方案，仅作历史决策追溯保留。自 v1.3.1～v1.4.2 起，自动记账保活、银行短信通知、自动记账映射、Room v3 与防重库 v5 等后续演进已覆盖部分早期设计；当前最新技术基线请以 [AGENTS.md](../AGENTS.md)、[ARCHITECTURE.md](../ARCHITECTURE.md)、[开发计划](DEVELOPMENT_PLAN.md) 与 [测试计划](TEST_PLAN.md) 为准。

本文为 v1.3.0（versionCode 8）开发的唯一设计约束，整合用户全部 15 项确认决策及只读架构评审结论。

## 1. 核心边界与基线变更

- **版本与模块**：`versionName = "1.3.0"`、`versionCode = 8`；保持 `:app`、`:domain`、`:data` 三模块依赖方向；`:domain` 保持纯 JVM（无 Android/Hilt/Room/Compose 依赖）；保持单账本模型（不引入多账户余额与转账）。
- **权限基线（修订 ARCHITECTURE.md Q74）**：
  - 坚守 **0 `INTERNET` 权限**，继续移除 `ACCESS_NETWORK_STATE` 与 `FOREGROUND_SERVICE`，不引入 `AccessibilityService` 无障碍识屏，不引入第三方加密 `.zip` 解压库。
  - 清单仅按需新增声明：`BIND_NOTIFICATION_LISTENER_SERVICE`（`BillNotificationListenerService`）、`RECEIVE_SMS`（`BankSmsReceiver` 加 `android:permission="android.permission.BROADCAST_SMS"` 防第三方伪造，不申请 `READ_SMS`）、`POST_NOTIFICATIONS`（Android 13+ 可选入账提醒）。
  - 所有通知类、需授权类功能在设置页均有独立开关且**默认关闭**，不在启动时或未开启开关时申请权限。
- **隐私与备份隔离**：
  - 原始通知与短信文本仅在内存瞬时解析即丢弃，永不落盘、不进诊断日志、不进任何备份。
  - **主库 `ledger.db` 保持 Room v1 零结构变更**（不触发老版本结构迁移，`.accountbook` 100% 双向兼容）。
  - 自动记账配置存 `noBackupFilesDir/auto_capture.preferences_pb`，本地防重与撤销快照存独立轻量 SQLite 库 `noBackupFilesDir/auto_capture.db`（天然排除在 Android 云备份、换机传输与 `.accountbook` 备份之外）。

## 2. 模块设计与契约

### 2.1 `:domain`（纯 JVM）

建议拆分文件以严守 `config/detekt/detekt.yml`（`maxIssues: 0`）：
- `domain/model/AutoCapture.kt`：
  - `CaptureChannel`：`WECHAT_NOTIFICATION`、`ALIPAY_NOTIFICATION`、`BANK_APP_NOTIFICATION`、`BANK_SMS`
  - `CaptureSourceRole`：`PAYMENT_APP`（微信/支付宝）、`BANK`（银行 App / 银行短信）
  - `ProxyTarget`：`NONE`、`WECHAT`、`ALIPAY`、`GENERIC`
  - `AutoCaptureConfig`（全部默认关闭/空）：
    - `masterEnabled: Boolean = false`
    - `notificationListenerEnabled: Boolean = false`
    - `wechatNotificationEnabled: Boolean = false`
    - `alipayNotificationEnabled: Boolean = false`
    - `bankAppNotificationEnabled: Boolean = false`
    - `bankSmsEnabled: Boolean = false`
    - `selectedBankCodes: Set<String> = emptySet()`
    - `customSmsSenders: Set<String> = emptySet()`
    - `captureAlertEnabled: Boolean = false`
  - `BankPreset(code, displayName, smsPrefixes, smsSignatures, packageNames)`
  - `RawCaptureSignal(channel, sourceKey, title, body, timestampMillis, stableEventKey, bankCode)`（仅内存）
  - `ParsedCapture(type, amountFen, transactionDate, name, normalizedName, hasMerchantName, isThirdPartyProxy, proxyTarget, channel, bankCode, exactFingerprint, timestampMillis)`
  - `AutoCaptureOutcome`：`Saved(captureEventId, transactionId, type, amountFen, name, upgradedExisting)` / `DuplicateSkipped` / `Ignored` / `Failed(AppError)`
  - `UndoCaptureResult`：`Undone` / `AlreadyEdited` / `AlreadyRemoved` / `Failed(AppError)`
- `domain/rule/BankCatalog.kt`：
  - 内置主流国内银行（工行 95588、建行 95533、农行 95599、中行 95566、交行 95559、邮储 95580、招行 95555、兴业 95561、民生 95568、中信 95558、平安 95511、浦发 95528、光大 95595、广发 95508、华夏 95577、北京银行 95526、上海银行 95594）。
  - 提供严格短号匹配（精确短号或标准 `1069/1065` 通道前缀配合 `【银行名】` 签名校验，防短号子串误匹配）、自定义短号校验（纯数字 3～20 位）与白名单银行 App 包名映射。
- `domain/rule/CaptureAmountParser.kt` & `domain/rule/CaptureMessageParser.kt`：
  - 仅解析人民币金额（`¥/￥/RMB/CNY/元`、千分位）；检测到外币（USD/HKD/EUR/JPY/GBP/美元/港币/欧元/日元/英镑等）直接返回 `null`。
  - 余额/额度/手续费干扰消除：优先匹配紧邻动账动词（消费/支出/付款/扣款/转出/入账/收入/收款/到账/退款）的金额；剥离“余额/可用余额/当前余额/可用额度/手续费”后续金额；多个无法消歧的交易金额时直接返回 `null` 不猜测。
  - 非动账与中性流转过滤：先排除验证码/动态码/登录/营销/广告/余额查询/账单提醒/退款申请中/退款处理中/发起退款/预计到账；再排除充值、提现、零钱通/余额宝转入转出、信用卡还款、花呗/白条还款、本人账户互转、交易关闭/交易失败。
  - 收支判定：实际到账退款、商户/个人收款、收到红包/转账、银行入账 → `INCOME`；消费、付款、支出、扣款、发出红包/转账 → `EXPENSE`；方向不明返回 `null`。
  - 交易日期解析：优先解析正文明确日期（含 `YYYY-MM-DD`、`YYYY年M月D日`、`M月D日`、`M-D`）；无年份时按北京时间今天推算最近且不晚于今天的合法日期（如 1 月 1 日收到 12 月 31 日延迟短信自动归入上一年）；无正文日期取 `timestampMillis` 转北京自然日；严格校验 `2000-01-01..北京今天`。
  - 名称与代理判定：有商户名清洗控制字符并按 Unicode 码点安全截断到 100 码点内（`hasMerchantName = true`）；无商户名填简洁来源兜底名（如 `微信支付`、`支付宝支出`、`微信收款`、`支付宝收款`、`招行卡支出`、`银行卡支出` 等，`hasMerchantName = false`）。仅当银行通道明确出现“财付通/微信支付/支付宝/网联/财付通支付”等第三方代扣特征且缺真实商户名时设 `isThirdPartyProxy = true` 及对应 `ProxyTarget`。
  - 类别由仓储层固定绑定系统隐藏「未定义」类别。
  - 指纹生成（SHA-256 不可逆哈希，纯 JVM `MessageDigest`）：`SHA-256(channel | sourceKey | stableEventKey_or_minuteBucket | type | amountFen | normalizedName)`。
- `domain/rule/CaptureDedupPolicy.kt`（1 分钟 = `60_000L` ms 窗口）：
  - 输入：当前 `ParsedCapture` + `exactFingerprintMatched: Boolean` + 60 秒窗口内同方向、同金额且已提交（`COMMITTED`）的主事件候选列表（按 `capturedAt DESC` 排序，每条记录含已吸收通道集合 `mergedChannels`）。
  - 判定顺序（按来源通道消费，支持微信/支付宝 + 银行短信 + 银行 App 通知三通道并入同一主事件）：
    1. `exactFingerprintMatched == true` → `SkipDuplicate`；
    2. 候选满足 `current.channel !in candidate.mergedChannels`；若新信号为 `PAYMENT_APP`，候选不得已吸收过其他 `PAYMENT_APP`；
    3. 候选为 `BANK` + `isThirdPartyProxy == true`（且 `proxyTarget` 与当前 `PAYMENT_APP` 匹配或为 `GENERIC`），新信号为 `PAYMENT_APP` → 若新信号 `hasMerchantName`，返回 `UpgradeMerchant(candidate)`，否则 `MergeSkip(candidate)`；
    4. 候选已含对应 `PAYMENT_APP` 通道，新信号为 `BANK` + `isThirdPartyProxy == true`（目标匹配或 `GENERIC`）→ `MergeSkip(candidate)`；
    5. 跨源同名商户：候选与新信号 `hasMerchantName == true`、`normalizedName` 相同且通道未在 `mergedChannels` → `MergeSkip(candidate)`；
    6. 同银行双通道无商户名：两者均为 `BANK`、`bankCode` 非空且相同、通道不同、均 `!hasMerchantName` → `MergeSkip(candidate)`；
    7. 其他一律 `InsertNew`（不误杀不同商户、同通道连续同额真实消费或普通非代理银行刷卡）。
- `domain/repository/AutoCaptureRepositories.kt` & `Spreadsheet.kt`：
  - `AutoCaptureSettingsRepository`：`observeConfig(): Flow<AutoCaptureConfig>`、当前快照读取及各独立更新方法。
  - `AutoCaptureRepository`：`ingest(signal: RawCaptureSignal): AutoCaptureOutcome`、`undoCaptured(captureEventId: String): UndoCaptureResult`。
  - `SpreadsheetSummary(incomeCount, expenseCount, incomeTotalFen, expenseTotalFen, undefinedIncomeCount, undefinedExpenseCount, willCreateUndefinedIncome, willCreateUndefinedExpense)`：
    - `SpreadsheetPreview` 包含 `dedup: SpreadsheetSummary`、`full: SpreadsheetSummary`、`duplicateCount: Long`、`canImportFull: Boolean`（若全量超容量上限而去重模式未超限，允许去重模式预览并禁用全量切换）；
    - `SpreadsheetRepository.appendImport(handle, preview, skipDuplicates: Boolean = true)`。

### 2.2 `:data`

- **本地配置**：`DataStoreAutoCaptureSettingsRepository`，文件路径 `File(context.noBackupFilesDir, "auto_capture.preferences_pb")`。
- **独立本机去重与快照库**：`AutoCaptureStore`，文件路径 `File(context.noBackupFilesDir, "auto_capture.db")`，两张轻量表：
  - `capture_records(event_id TEXT PRIMARY KEY, ledger_id TEXT, transaction_id INTEGER, channel TEXT, bank_code TEXT, type TEXT, amount_fen INTEGER, transaction_date TEXT, saved_name TEXT, normalized_name TEXT, saved_category_id INTEGER, saved_updated_at INTEGER, has_merchant_name INTEGER, is_third_party_proxy INTEGER, proxy_target TEXT, merged INTEGER, undone INTEGER, captured_at INTEGER)`
  - `capture_fingerprints(fingerprint TEXT NOT NULL, event_id TEXT NOT NULL, captured_at INTEGER NOT NULL, PRIMARY KEY(fingerprint, event_id))`
  - 每次写入/撤销顺手清理 7 天前（`captured_at < now - 7d`）过期记录。
- **后台安全写入**：
  - `LedgerSessionManager` 新增 `openExistingOnly(): LedgerSession?`：在 `gate` 锁内仅当 `liveLocked()` 存在或 `store.inspect() == OpenPlan.Existing(id, pending = false)` 时打开/返回会话；未初始化、故障态、切换态一律返回 `null`。
  - `RoomAutoCaptureRepository`：内部单一 `Mutex` 串行处理；写入前复核最新 `AutoCaptureConfig`（总开关 + 对应通道/来源开关，若已关闭立即返回 `Ignored`）；在 `LedgerSessionManager.write(session)` 事务中执行插入（自动确保隐藏「未定义」类别存在并递增 `revision`）、安全回填商户名（必须核对 `transactions.id == record.transactionId && updated_at == record.savedUpdatedAt && amount_fen == record.amountFen && name == record.savedName && category_id == record.savedCategoryId`，已被用户修改则跳过不覆盖）或安全撤销删除（同样快照核对；已被用户修改返回 `AlreadyEdited`；已不存在返回 `AlreadyRemoved`；撤销成功标记 `undone=1` 并保留指纹 60 秒防重投）。
  - 整本替换导入（`BookTransfers` / 故障恢复）成功后，调用 `AutoCaptureStore.clear()` 清理旧账本的本机去重快照。
- **表格双模式去重导入**：
  - `SpreadsheetReader` 两阶段/按日期区间查询或单次遍历拿到文件日期范围 `[minDate, maxDate]`，再在 `SheetSnapshot` 中仅查询该日期区间内的既有账目构建计数多集合（同时支持 `(date, type, amountFen, normalizedName)` 精确优先匹配和 `(date, type, amountFen)` 疑似匹配，计数消费避免同日多笔同额全误跳过）。
  - `SpreadsheetStage` 为每行写入 `isDuplicate: Boolean`，并分别累计 `dedup` 与 `full` 两套 `Totals` 与估算字节数 `dedupBytes` / `fullBytes`；校验按所选模式独立检查容量；`validCount == 0` 时后端强制拒绝提交、不创建恢复点、不递增 `revision`。
  - 保留 `SpreadsheetDatabase.recheck()` 对 `ledgerId` 与 `revision` 的乐观锁检查（预览期间若有自动入账触发 `LEDGER_CHANGED`，提示重新选择文件刷新预览）。

### 2.3 `:app` 与 Mobile UI 契约

- **Android 采集与安全边界**：
  - `BillNotificationListenerService`：静态声明 `BIND_NOTIFICATION_LISTENER_SERVICE`；排除自身包名、`FLAG_ONGOING_EVENT`、`FLAG_GROUP_SUMMARY`；仅解析白名单包名（微信/支付宝/内置银行 App），原始文本仅内存提取，异步交 `AutoCaptureRepository.ingest`；用静态原子状态或回调追踪当前服务连接状态（`onListenerConnected` / `onListenerDisconnected`）。
  - `BankSmsReceiver`：声明 `android:permission="android.permission.BROADCAST_SMS"`，监听 `android.provider.Telephony.SMS_RECEIVED`；先合并同一 `Intent` 同发件人多 PDU 长短信分片；使用 `goAsync()` 异步复核开关与已选银行/自定义短号后再解析入账，其余直接丢弃。
  - `CaptureAlertNotifier` + 非导出 `CaptureUndoReceiver`：仅当 `captureAlertEnabled` 且通知可用时发送轻量提醒（通知渠道低打扰）；点击通知通过带进程/本地随机校验 token 的 `PendingIntent` 打开 `MainActivity` 校验后跳转 `entry/{id}`；点击「撤销」按钮携带 `captureEventId` 触发 `CaptureUndoReceiver` 执行安全撤销并取消通知（若已被编辑则轻量 Toast 提示）。
  - **外部分享 / 打开方式直达**：`MainActivity`（`launchMode="singleTop"`）增加 `ACTION_VIEW` / `ACTION_SEND` 对 `.csv`/`.xlsx` MIME 类型的 `intent-filter`；`onCreate` 与 `onNewIntent` 仅接受 `content://` URI 并写入一次性待消费队列，消费后立即清除 `intent`（旋转/重建不重复触发）；在 `AppNavHost` 处于 `Startup.Ready` 且当前无编辑页草稿、无忙碌导入时自动触发 `ProtectionViewModel.previewSpreadsheet(uri)`；将 `ProtectionDialogs` 提升至 `MainRoutes` 层承载，确保从账本首页或任何 Tab 被分享拉起时都能直接弹出 `ConfirmSpreadsheetImport`。
- **Mobile UI 契约**：
  - 设置首页「账本与外观」组新增「自动记账」入口（右侧显示“已开启”/“未开启”），路由 `auto_capture`。
  - 「自动记账」子页首读为「自动记账总开关」与服务就绪摘要，其下按 `SettingsCard` 分组：「通知栏监听（含微信/支付宝/银行 App 三个子开关）」「银行动账短信（含主流银行多选面板与自定义短号添加/删除）」「入账提醒通知」「状态自检与轻量保活指引」。
  - 新增专用 `SettingSwitchRow`（`Modifier.toggleable(role = Role.Switch)`，单一整行切换语义、无右箭头、最小高 56dp、标题副标题支持换行与 2.0x 大字号）。
  - 区分配置开关与系统权限/连接状态：总开关关时保留子配置并置灰禁用；未授权时展示明确提示与一键跳转系统设置/权限请求；兼容 Android 12 与 Android 13+ 通知权限差异；银行短信开启但银行与自定义短号均为空时提示不会解析任何短信。
  - `ConfirmSpreadsheetImport` 弹窗新增「跳过疑似重复账目」开关行（默认开，支持切换即时刷新收支笔数、金额、未定义提示与确认按钮状态；全量超限时禁用关闭去重并提示原因），文案明确说明“按日期、收支、金额比对，同日同额不同消费可关闭此开关全量导入”。
  - 严格沿用 `docs/UI_DESIGN.md` 浅/深色暖色系，完整避让状态栏与导航栏安全区，所有触控热区 `>= 48dp`，TalkBack 语义完整。

## 3. 分阶段开发与验收标准

- **Stage 1（`:domain`）**：完成上述全部 `:domain` 模型、银行清单、解析引擎、1 分钟防重策略与接口调整，补齐高覆盖 JVM 单测；验收：`scripts/Verify-Offline.ps1 -Scope Domain` 100% 通过。
- **Stage 2（`:data`）**：完成 `DataStoreAutoCaptureSettingsRepository`、`AutoCaptureStore`、`LedgerSessionManager.openExistingOnly`、`RoomAutoCaptureRepository`、整本替换清理及双模式表格去重导入；验收：`scripts/Verify-Offline.ps1 -Scope Data` 100% 通过。
- **Stage 3（`:app`）**：完成监听服务、短信广播、提醒与撤销、分享/深链一次性状态机、`SettingSwitchRow`、「自动记账」设置页、表格预览去重弹窗及 Manifest 权限/导出测试；验收：`scripts/Verify-Offline.ps1 -Scope App` 100% 通过。
- **Stage 4（收尾与全局验收）**：版本升至 `1.3.0 (8)`，同步文档（`REQUIRMENTS.md`、`ARCHITECTURE.md` Q74、`docs/DEVELOPMENT_PLAN.md`、`docs/TEST_PLAN.md`），运行 `scripts/Verify-Offline.ps1 -Scope All` 与 `:app:assembleRelease` R8 验证，进入「架构师 + 老法师」并行全局验收。
