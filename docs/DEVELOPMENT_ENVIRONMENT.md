# Android 开发环境检查

## 2026-12-18 · M0 实施记录

Android Studio 已导入 `D:\project\account_book`，显示 AccountBook 和三个模块。首次同步使用原 C 盘缓存。已将本工程 Gradle user home 指向 `D:\Android\Gradle`，确认新目录生成 Gradle 8.13 发行版、daemon 和依赖缓存。原缓存保留。JDK 为 `D:\Software\android\jbr`，JBR 21.0.8。

Codex 构建进程使用 `D:\workspace\gradle-account-book`。原用户目录的 `debug.keystore.lock` 无法在受限会话写入，命令行复检使用独立的 Android 用户目录，避免改动 IDE 的签名文件。详见 [README](../README.md) 和[测试记录](TEST_PLAN.md)。

**收尾复核**　正式工程已在 vivo V2571A（Android 16 / API 36）完成用户手动验收。Android 12 / API 31 保留兼容性补测。用户在本机初始化了 Git，已核对仓库根目录为 `D:\project\account_book`、分支为 `main`，无远程仓库。当前受限会话只能读取项目的 `.git` 目录，未执行暂存或提交。

## 2026-12-18 · 工程搭建前复核

用户已在测试工程 `D:\Android\AndroidTest` 验证 Android Studio 真机运行和 Codex 命令行离线编译。正式工程尚未创建，须按[工程搭建方案](PROJECT_SETUP.md)独立验收。

| 项目 | 当前记录 |
| --- | --- |
| Android Studio 与 JDK | Android Studio 2025.2.1 系列，`JAVA_HOME` 指向 `D:\Software\android\jbr`，JBR 21.0.8 |
| Android SDK | `ANDROID_HOME` 指向 `D:\Android\Sdk`，已安装 API 36、Build Tools 35.0.0 / 36.1.0 / 37.0.0、Platform Tools 37.0.3 |
| 测试工程 | Gradle 8.13、AGP 8.13.2、Kotlin 2.0.21、JVM 11、Compose BOM 2024.09.00。正式工程将调整部分版本 |
| 调试设备 | 用户已验证 V2571A，Android 16 / API 36。M0 优先用此真机，API 31 实机兼容性待测 |
| 主缓存 | 用户和当前进程的 `GRADLE_USER_HOME` 均为 `D:\Android\Gradle`，复核时目录尚未创建。待首次同步时核实 IDE 实际写入路径 |
| Codex 工作缓存 | 计划使用 `D:\workspace\gradle-account-book`，复核时尚未创建。仅为构建进程临时指定 |
| 历史缓存 | `C:\Users\xingqiu\.gradle` 已有 Gradle 8.13 发行包和部分依赖，继续保留。尚未验证正式工程的全部插件与依赖 |

## 2026-12-13 · 历史快照

以下记录保留当时的检查结果和建议。当前搭建步骤见[开发计划](DEVELOPMENT_PLAN.md)的 M0。

**结论**　已找到 Android Studio，其自带的 JDK 通过了 Java 编译和运行测试。未发现可供项目使用的完整 Android SDK，项目也尚无 Gradle 构建入口，暂时无法验证 APK 构建和安装。

### 当时的本机结果

| 项目 | 检查结果 |
| --- | --- |
| 系统与硬件 | Windows 11 家庭中文版 64 位，内部版本 26200。Intel Core i9-13900HX，可见物理内存约 15.7 GiB |
| 可用空间 | C 盘约 17.9 GiB，D 盘约 219.8 GiB。建议将 SDK 放在 D 盘的独立目录，例如 `D:\Android\Sdk` |
| Android Studio | 位于 `D:\Software\android`，产品目录标识为 `AndroidStudio2025.2.1`，找到 `bin\studio64.exe` 和 Android、Kotlin、Gradle 插件。未启动 IDE |
| Java | `D:\Software\android\jbr` 提供 OpenJDK 与 javac 21.0.8。用绝对路径编译并运行临时 Java 程序，验证 10000 分减 3250 分等于 6750 分，临时文件已清理 |
| 终端 | 未发现 JAVA_HOME、ANDROID_HOME 或 ANDROID_SDK_ROOT 配置。当前 PATH 未解析到 java、javac、adb、sdkmanager、emulator 或 gradle。Java 已可直接指定路径使用 |
| SDK | 默认目录不存在。检查安装记录、工具路径、当前用户目录和可访问的常用安装位置，未找到 SDK 平台目录与配套的 Build-Tools、Platform-Tools、Command-line Tools。另有其他软件附带的 adb，以及 IDE 插件内的 android.jar，无法据此确认 SDK 已配置 |
| 模拟器 | 未发现 Android Emulator 或默认 AVD。Windows 的 VirtualMachinePlatform 已启用，HypervisorPlatform 未启用。未运行模拟器加速检测，未推断 BIOS 设置 |
| 工程与版本管理 | Git 2.52.0.windows.1 可运行。项目尚未初始化 Git，未发现 Gradle Wrapper、模块或本地 SDK 配置。未验证依赖下载、构建、设备连接或真机调试 |

### 当时的建议顺序与复查

1. **先补齐 SDK。** 通过 [Android Studio SDK Manager](https://developer.android.com/studio/intro/update) 安装与项目编译目标匹配的 SDK Platform，以及 Build-Tools、Platform-Tools、Command-line Tools。项目约定的最低运行版本为 API 31，编译目标单独选定。
2. **建立工程。** 创建三个 Gradle 模块和项目 Wrapper，指定本机 SDK 路径，按所选构建工具的兼容要求配置 Gradle JDK。命令行先验证 `adb version`、`sdkmanager --list_installed`，再在工程根目录运行 `.\gradlew.bat --version` 和 `.\gradlew.bat :app:assembleDebug`。
3. **选择调试设备。** 可先用 Android 12 或更高版本的真机，通过 `adb devices` 核对连接。若使用模拟器，安装 Emulator 和系统镜像，启用 Windows Hypervisor Platform 并按提示重启，再用 `emulator -accel-check` 验证加速并创建 AVD。已查询的组件状态按[微软状态定义](https://learn.microsoft.com/en-us/windows/win32/cimwin32prov/win32-optionalfeature)解读，配置步骤见 [Android 模拟器加速说明](https://developer.android.com/studio/run/emulator-acceleration)。
4. **首次验收。** 使用测试账本，验证断网录入、保存、关闭与重开后的账目和汇总。真实 Android 验收与[已确认的 UI 规范](UI_DESIGN.md)分别记录。
