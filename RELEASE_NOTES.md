# 记账星（AccountBook）v1.0.1 Release Notes

- **版本号**：`1.0.1`（`versionCode = 4`）
- **标签**：`v1.0.1`
- **最低系统要求**：Android 12（API 31）及以上
- **运行方式**：纯本地离线运行，无网络权限、无分析/广告 SDK、无后端上传

---

## 本次更新亮点（相对 v1.0.0）

### 1. 整体流畅度根治与优化构建
- **首页滑动与手势修复**：将 `LazyColumn` 外层的横滑切月手势改为方向判定手势（竖向滑动零拦截，不与图表拖动冲突）；按单日隔离吸顶头 `DayHeader` 重组并缓存朗读文案，减少滚动热路径分配。
- **进入记账页与键盘输入优化**：在账本会话层预热启用类别，点「＋」首帧即可完整呈现类别网格；常规竖屏彻底移除记账页嵌套滚动（极短屏/横屏自动切换滚动兜底）；为 `MainActivity` 补齐 `adjustResize`，并使用 `snapshotFlow` 仅在 IME 显隐翻转时同步焦点，消除输入法动画期间的逐帧重组与页面跳动。
- **轻量转场与安全返回**：恢复尊重系统「减少动态效果」设置的 180ms 轻量转场，并统一使用 `popFrom()` 校验栈顶与返回目标，防止退出动画期间连点返回清空导航栈。
- **新增 `staging` 优化构建变体**：继承 `release` 的 R8 缩减与混淆配置并使用本机 debug 签名（包名 `com.asterfall.accountbook.staging`），可在 Android Studio Build Variants 直接安装体验发布级流畅度；保留未签名 `release` 构建不变。

### 2. 全应用 UI 按设计规范全面美化
- **全局暖色系与排版**：补全明暗两套 Material 3 表面容器色（彻底消除弹窗、卡片、Chip 默认淡紫色），统一等宽数字（`tnum`），新增 9 枚统一线宽矢量图标替换生硬字符按钮。
- **日期与月份选择器**：彻底移除原生 `NumberPicker`，升级为纯 Compose 吸附三列日期滚轮（暖黄居中高亮条、上下渐隐层次、点击直选、闰年/短月自动校正）；首页选月升级为底部面板 + 4×3 圆角高亮月份网格。
- **记账输入区**：重构为固定顶栏（矢量返回 + 暖黄胶囊切换）+ 固定暖色金额卡片（`¥` + 等宽数字 + 柔和光标 + 长按粘贴）+ 独立滚动类别网格（圆形勾选徽章）+ 固定底部输入面板（暖色圆角填充名称框配圆形 `×` 清空按钮、日历图标日期胶囊、对称清空金额、暖色数字键盘与保存栏）。
- **两张支出图表**：顶部升级为圆角胶囊分段控件；类别占比升级为暖色环形图卡片（微间隙、选中外扩动画、清晰三层中心字阶）与带彩色占比进度条、右对齐金额的排行列表；每日趋势升级为双指标摘要卡 + 带水平参考线、X 轴日期刻度、暖黄半透明渐变面积、选中虚线与悬浮金额气泡的折线图及卡片化日列表。
- **设置与次级页面统一**：设置首页统一为分组圆角卡片、一致列表行、自动副本状态胶囊及单行「诊断日志」底部面板入口；同步美化首页顶底栏衔接、类别管理、自动副本详情与支出检索（单行横滑筛选不挤压结果列表）。

---

## 本机离线验证结果

- **JVM 单元测试**：**85/85 通过**（`:domain` 22、`:data` 32、`:app` 31；失败 0、错误 0、跳过 0）
- **静态检查**：`ktlintCheck`、`detekt`（`maxIssues = 0`）、`:data:lintDebug` 0 问题、`:app:lintDebug` 0 错误（无源码/资源/清单警告）
- **构建产物（本地离线生成）**：
  - Debug APK：`app/build/outputs/apk/debug/app-debug.apk`
  - Staging APK（R8 缩减混淆开启，本机 debug 签名）：`app/build/outputs/apk/staging/app-staging.apk`
  - Release 未签名 APK（R8 缩减混淆开启）：`app/build/outputs/apk/release/app-release-unsigned.apk`
  - 设备测试包：`:app:assembleDebugAndroidTest`、`:data:assembleDebugAndroidTest` 编译通过
- **架构与隐私核验**：`:domain`、`:data` 与 Room v1 结构（`1.json`）零变更；合并清单无联网及无关敏感权限；`老法师` 只读审查放行。

---

## 待用户执行的真机验收与同步清单

1. **隔离测试机实测**：在 Android Studio 将 `:app` 的 Build Variant 切为 `staging` 安装体验优化构建流畅度与新 UI；按 [docs/TEST_PLAN.md](docs/TEST_PLAN.md) 补齐设备自动化与手工真机清单。
2. **打标签并推送至远程仓库**：
   ```powershell
   git tag -a v1.0.1 -m "记账星 v1.0.1 (versionCode 4): 性能优化与全应用 UI 精修"
   git push origin main --follow-tags
   ```
