# 记账星项目开发约定

## 按任务查阅

先读 [开发计划](docs/DEVELOPMENT_PLAN.md) 的当前里程碑和 [测试计划](docs/TEST_PLAN.md) 的最近结果。根据改动范围读取下列文件的相关章节，避免重复加载全部材料。

- 业务范围、验收场景见 [REQUIRMENTS.md](REQUIRMENTS.md)，保留现有文件名。
- 分层与模块见 [ARCHITECTURE.md](ARCHITECTURE.md) 第一、四章。领域规则和主库见第二、三章，备份见第五章，导航见第六章，质量及故障保护见第七章。
- 界面参考 [UI_DESIGN.md](docs/UI_DESIGN.md)。搭建与依赖参考 [PROJECT_SETUP.md](docs/PROJECT_SETUP.md)、[README.md](README.md) 和版本目录。
- 已确认需求发生冲突时指出具体条款，先确认业务变更。M0 验证限于启动页及非业务测试。

## 实施边界

- 仅保留 app、domain、data 三个 Gradle 子模块。app 依赖 domain、data，data 依赖 domain。domain 为纯 JVM，禁止 Android、Hilt、Room、Compose 依赖。
- 装配集中到 app。页面和 ViewModel 不得直接访问 DAO、数据库对象或文件读写实现。关键业务规则集中维护。
- Kotlin 使用英文标识符，关键业务注释和界面文案用中文。文案放在资源文件。遵守 .editorconfig 和版本目录，禁止动态依赖版本。
- 禁止引入联网权限、分析 SDK、真实账目样例、密钥或未经脱敏的诊断日志。禁止自动清库、破坏性迁移及通过卸载处理升级失败。
- 不触碰独立的 AndroidTest 测试工程及用户其他项目。仅本地 Git，不推送、不分发。

## 检查与交付

- Android Studio 下载依赖。Codex 按 README 使用独立缓存和 `--offline`，禁止在 IDE 构建期间同时清理同一工程。缺依赖时记录具体坐标。
- 先运行改动模块对应测试，再做跨模块构建。M0 使用 `verifyM0`，设备验证单列。标明跳过、无测试源、失败和真实通过数。
- 无设备或设备未授权时保留待测记录。不得清除真实应用数据。仅使用测试账本和隔离目录。
- 修改构建或行为时同步维护受影响的说明及验收记录。重大架构决策维护原编号和变更原因。
