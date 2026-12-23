# 记账星 · AccountBook

一款坚持离线优先的 Android 个人记账应用。不申请联网权限，没有广告、云账号或数据上传，只把日常记账、消费复盘和本地数据保护做好。

> 当前版本：**v1.4.0**（`versionCode 10`，内部测试阶段） · 适用系统：**Android 12（API 31）及以上** · 运行方式：**纯本地离线**

---

## 界面预览

<table>
  <tr>
    <td align="center"><img src="docs/assets/screenshots/ledger-light.jpg" width="210" alt="账本首页（浅色）" /><br /><sub>账本首页（浅色）</sub></td>
    <td align="center"><img src="docs/assets/screenshots/ledger-dark.jpg" width="210" alt="账本首页（深色）" /><br /><sub>账本首页（深色）</sub></td>
    <td align="center"><img src="docs/assets/screenshots/entry-light.jpg" width="210" alt="记账录入" /><br /><sub>记账录入</sub></td>
    <td align="center"><img src="docs/assets/screenshots/chart-category.jpg" width="210" alt="类别占比" /><br /><sub>类别占比</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/assets/screenshots/chart-trend.jpg" width="210" alt="每日趋势" /><br /><sub>每日趋势</sub></td>
    <td align="center"><img src="docs/assets/screenshots/search-light.jpg" width="210" alt="支出搜索" /><br /><sub>支出搜索</sub></td>
    <td align="center"><img src="docs/assets/screenshots/settings-dark.jpg" width="210" alt="设置与数据保护" /><br /><sub>设置与数据保护</sub></td>
    <td align="center"><sub>支持跟随系统、浅色与深色外观<br /><br />所有页面均针对单手操作<br />与系统大字号做过适配</sub></td>
  </tr>
</table>

---

## 主要功能

### 随手记一笔
- 点击底部「＋」进入记账页，先选类别再输入金额；录入面板展开后仍可随时切换类别，下拉把手或按返回键可收起面板并保留当前草稿。
- 内置大按键数字键盘、高频快捷名称、一键清空金额，以及「再记一笔」连续记账。
- 预置 34 个支出类别与 5 个收入类别，可在设置中长按拖动已启用类别排序，也可新增、改名、停用或重新启用；历史账目不受类别停用影响。

### 清晰的月度账本
- 按北京时间记账、按分精确保存，首页按日分组列出明细，顶部展示当月支出、收入与收支差额。
- 支持顶部选月、左右横滑切月，也支持在列表首尾大幅过拉快速切换相邻月份。
- 点击明细即可编辑，编辑页删除需确认。首页长按明细后点「删除」立即永久删除，不再确认。支持外观跟随系统或固定浅色、深色模式。

### 图表复盘与组合搜索
- **类别占比**：月度环形图搭配双列色点图例与完整排行，点选任意类别可同步高亮并查看明细。
- **每日趋势**：展示当月每日支出曲线、峰值与日均支出，拖动或切换日期即可直达当天明细。
- **支出搜索**：支持按账目名称关键词、日期范围和类别多选组合检索，实时统计匹配笔数与支出总额。

### 可选的本地自动记账（默认关闭）
- 全程离线，不挂常驻前台通知。通知、短信及微信/支付宝无障碍界面识别均默认关闭，阅读风险说明后按需开启。界面识别不截屏，不保存页面原文。
- 支持监听微信支付、支付宝、银行 App 通知，以及可选的银行动账短信（内置主流银行选项，支持自定义银行短号）。
- 1 分钟内自动合并同一笔消费的多通道消息并补全商户名称；入账后可通过提醒通知直接编辑或一键撤销。
- 原始通知与短信文本仅在内存中瞬时解析即丢弃，不落盘、不写入日志、不进入备份。
- 可选开启「后台自动重连保活」与电池优化白名单引导，降低系统清理后台后的断连漏记概率。

### 完整的数据保护与表格互通
- **完整备份（`.accountbook`）**：导出当前账本的全部账目与类别，适合换机和整本恢复；导入前自动保存当前账本为唯一恢复点，便于误操作后撤回。
- **Excel / CSV 互通**：支持导出标准 `.xlsx` 表格方便电脑查看；支持从 `.xlsx` / `.csv` 账单追加导入（默认开启「跳过疑似重复账目」，也支持从系统分享或文件管理器直接「用记账星打开」）。
- **双代自动副本**：授权本地目录后，账本变动会自动同步并保留「最新」与「上一次」两代完整副本，后台任务自动补偿失败写入。
- **故障保全与隔离恢复**：打开主库异常时不会静默清空数据，支持重新打开或从已验证的备份文件隔离恢复。

---

## 隐私与安全说明

- **零联网权限**：安装包未声明 `INTERNET` 或 `ACCESS_NETWORK_STATE` 权限，不包含第三方统计、广告或崩溃上报 SDK。
- **权限按需申请**：日常手动记账无需任何敏感权限；仅在主动开启自动记账的对应来源时，才会引导授予通知使用权、无障碍服务、接收短信或发送通知权限。
- **明文导出提醒**：手动导出的 `.accountbook` 备份与 `.xlsx` 表格均**未加密**，请选择可信的本地存储目录，勿公开分享。

---

## 文档与手册

| 文档 | 说明 |
| --- | --- |
| [用户手册（Markdown）](docs/USER_GUIDE.md) | 面向日常使用的功能说明、自动记账配置与数据迁移指南 |
| [用户手册（Word 版）](docs/记账星用户手册.docx) | 与 Markdown 版内容同步，带排版与截图，方便直接发送阅读 |
| [版本发布说明](RELEASE_NOTES.md) | 当前 `v1.4.0` 内测版更新亮点、安装须知与反馈建议 |
| [变更记录](CHANGELOG.md) | 各版本完整迭代历史 |

---

## 项目架构与开发指南

工程采用三模块清晰分层，基于 Kotlin 2.3、Jetpack Compose（Material 3）、Room、Paging 3、DataStore、WorkManager 与 Hilt 构建，目标字节码 JVM 17（`minSdk 31` / `compileSdk & targetSdk 36`）：

```text
account_book/
├── app/       # Compose 界面、导航、自动记账系统组件与 Hilt 装配（依赖 :domain、:data）
├── data/      # Room v2 主库、安全开库、备份/自动副本、Excel/CSV 解析与后台调度（依赖 :domain）
├── domain/    # 纯 JVM 领域模型、金额/日期/分类与解析规则（无 Android / Room / Hilt 依赖）
├── docs/      # 用户手册、工程搭建、开发计划、测试记录、UI 规范与界面截图
└── scripts/   # 独立缓存同步与本机离线复检脚本
```

更多面向开发者的内容（完整依赖版本、独立缓存离线构建与回归命令、Build Variants 说明及真机测试步骤）请查阅：

- [开发约定、环境与离线复检](AGENTS.md)
- [开发计划](docs/DEVELOPMENT_PLAN.md) · [测试计划与验收记录](docs/TEST_PLAN.md)
- [需求说明](REQUIRMENTS.md) · [架构设计](ARCHITECTURE.md) · [UI 设计规范](docs/UI_DESIGN.md)
