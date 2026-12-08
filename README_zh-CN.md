<h1 align="center">Lyra Code</h1>

<p align="center">
  <img src="logo.png" alt="Lyra Code Logo" width="140" />
</p>

<p align="center">
  <strong>AI 驱动的 Android 端全栈开发环境</strong>
</p>

<p align="center">
  <a href="README.md">English</a> ·
  <a href="https://github.com/lyracode-app/Lyra-Code">GitHub</a> ·
  <a href="https://gitee.com/yukisoffd/lyra-code">Gitee</a>
</p>

<p align="center">
  <img alt="Version" src="https://img.shields.io/badge/version-4.4.0-blue" />
  <img alt="Android" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" />
  <a href="https://github.com/termux/proot"><img alt="PRoot Linux" src="https://img.shields.io/badge/PRoot-Linux-FCC624?logo=linux&logoColor=black" /></a>
  <a href="https://github.com/termux/termux-app"><img alt="Termux" src="https://img.shields.io/badge/Termux-integrated-000000" /></a>
  <img alt="License" src="https://img.shields.io/badge/license-AGPL--3.0-orange" />
</p>

Lyra Code 把 Android 设备变成 AI 辅助的全栈开发环境。Agent 可进入应用内管理的 **PRoot Linux 环境**或已有的 **Termux 环境**，直接在手机上编辑项目、安装工具链、执行命令、构建测试、启动服务并调试应用。

## 界面预览

| AI 对话 | 设置 | Agent 工具 |
| --- | --- | --- |
| <img src="example-img/chat.png" alt="AI 对话页" width="260" /> | <img src="example-img/set.png" alt="设置页" width="260" /> | <img src="example-img/agent.png" alt="Agent 工具页" width="260" /> |

## 核心能力

- **手机上跑真 Linux：** 可下载经过校验的 Debian Trixie，也可导入 Ubuntu、Alpine 等兼容 rootfs；支持多环境共存，可使用发行版包管理器和完整开发工具链。
- **复用已有 Termux：** `run_command` 通过 Termux RunCommandService 执行命令，并返回退出码、stdout 和 stderr，现有软件包、脚本和工作区都能继续用；Termux:API 不是必需项。
- **Agent 开发闭环：** 支持 OpenAI 兼容接口、Anthropic 和 Gemini，能搜索、读取、修改及审查文件，执行命令、查看 Diff、跟进 TODO、联网检索并使用 Skills。
- **预览与排查：** 在 Linux/Termux 中运行前后端命令，再用内置 HTTP/HTTPS 微型服务器预览静态站点，并查看实时请求和 JavaScript 错误日志。

## 两条执行路径

| | 应用内 PRoot Linux | 外部 Termux |
| --- | --- | --- |
| 环境 | 由 Lyra Code 管理的完整 Linux 用户空间 | 用户已有的 Termux 安装及软件包 |
| Agent 工具 | `proot_command(linux_id, ...)` | `run_command(...)` |
| 终端 | 应用内置；每个 Linux 环境拥有独立持久会话 | 继续使用 Termux 自身终端 |
| 适合场景 | Debian/Ubuntu/Alpine 工具链与相互独立的发行版环境 | Android 原生 Termux 工作流与已有配置 |

PRoot 不依赖 Termux，两种模式可同时使用。PRoot 共享 Android 内核，不是虚拟机、Root 权限或安全隔离边界。

## 快速开始

1. 添加模型服务商并选择模型。
2. 打开“**设置 > PRoot Linux**”，下载 Debian 或导入兼容的 rootfs；这条路径不需要安装 Termux。
3. 打开终端，或让 Agent 通过 `proot_command` 为项目配置语言运行时、依赖、构建工具和服务。
4. 可选：连接 Termux，复用已有的 Termux 开发环境。

<details>
<summary><strong>接入 Termux（一次性配置）</strong></summary>

先在 Termux 中运行一次：

```bash
mkdir -p ~/.termux && (grep -qxF 'allow-external-apps=true' ~/.termux/termux.properties || echo 'allow-external-apps=true' >> ~/.termux/termux.properties) && termux-reload-settings
```

然后在 Lyra Code 设置中授予 Termux `RUN_COMMAND` 权限。未授权时只会禁用 `run_command`，应用内 PRoot Linux 不受影响。

</details>

<details>
<summary><strong>PRoot Linux 说明</strong></summary>

- 每个 APK 都包含小型 PRoot 引擎，但不打包 rootfs。运行时与设备架构匹配，不提供其他架构模拟。
- 授予 Android“所有文件访问”权限后，共享存储挂载到 `/storage`，主存储可通过 `/sdcard` 访问，可直接访问的工作区挂载到 `/workspace`。访问仍受应用 UID 和 SELinux 限制。
- 工作区可选共享存储（沿用系统目录授权）或 proot（先选 Linux ID，再选实例内部目录）。proot 工作区使用应用私有文件系统，无需共享存储授权，适合需要 Unix 权限、符号链接和二进制文件的开发。
- Linux rootfs 是可变的应用数据：清除应用数据或卸载 Lyra Code 会将其删除，Android 云备份和设备迁移也不会包含。
- 支持的归档格式、生命周期、存储、限制和源码信息详见[应用内 PRoot Linux 环境](docs/DEBIAN_RUNTIME.md)。

</details>

<details>
<summary><strong>配套工具与进阶特性</strong></summary>

- **网页访问：** 在“设置 → 网页访问”启动手机端服务，用电脑浏览器打开地址并输入访问码，即可同步使用对话、会话历史、文件上传和 Agent 设置；服务运行时前台界面保持屏幕常亮。
- 工作区文件搜索与编辑、变更审查、Diff 可视化、TODO/过程记录、原生下载、后台任务和定时任务。
- 集成 Sora Editor（TextMate 高亮、行号、搜索跳转、换行、`.bak` 备份、AI 编辑侧栏）与双栏文件管理器。
- MCP 客户端/服务端、SSH、SMTP/IMAP、WebDAV、FTP/FTPS/SFTP、原生 HTTP/HTTPS 下载及自然语言配置管理。
- Skills 导入、图片输入与标注、Markdown/LaTeX/媒体渲染、设备诊断、用量统计及本地/WebDAV 备份。
- **SVG 预览：** 支持原始内联 SVG、`svg` 代码块和 SVG data URL（百分号编码或 Base64），可全屏浏览并另存 `.svg`。静态图片使用 AndroidSVG；SMIL 与 CSS 动画在隔离 WebView 中播放，不执行 SVG 脚本、不加载外部资源。静态预览不支持滤镜和 `foreignObject`。
- **离线 AI 图表：** 流程图、时序图、甘特图、折线图、柱状图、饼图、思维导图、架构图、关系图和电路图，支持全屏浏览及 PNG/SVG/源码另存。详见[图表说明](docs/CHARTS.md)。
- 可选 Shizuku 和 Root 工具，均可独立开关。
- 支持将 PRoot 内的 Linux GUI 转发至 Android 页面，便于调试和开发带界面的 Linux 项目。

</details>

<details>
<summary><strong>设备交互与完全权限</strong></summary>

在“设置 > 设备交互”中启用设备交互和无障碍服务，再通过悬浮对话发起任务。AI 会先调用 `device_get_capabilities` 检查实际 ADB Shell 权限和连接状态；Shell 可用时，联合 Shizuku Shell、无障碍控件与图片识别完成操作，并检查操作结果。图片识别需要配置可用的视觉模型。

“设备交互完全权限”默认关闭，开启时必须通过 Android 系统的锁屏凭据或生物验证，未设置安全锁屏的设备无法开启。验证成功后，AI 可操作任意应用并执行敏感操作，无需普通模式下的重复确认；关闭后恢复普通模式的限制。验证信息不会由 Lyra Code 读取或保存，授权不会随备份或设备迁移恢复。完全权限不会自动授予 Shell、Root 等系统权限，系统拒绝的操作仍需按实际能力处理。

</details>

## 构建

需要 JDK 17、Android SDK 37，以及 Android Studio 或命令行 Android SDK。最低支持 Android 8.0（API 26）。

```powershell
git submodule update --init --recursive
.\gradlew.bat :app:assembleDebug
```

APK 会生成到 `app/build/outputs/apk/debug/`。Release 签名应仅在本地配置，请勿提交签名密钥、keystore、API Key、`.env`、`local.properties` 或其他隐私文件。

<details>
<summary><strong>构建选项、插件与插件示例</strong></summary>

- 默认仅生成通用 APK；release 开启 R8 和资源裁剪。后续可通过 `-Plyra.abiSplits=true` 重新启用按架构分包。
- **ComboLite 插件：** 打开 **设置 → 插件**，在三点菜单中导入本地 APK、设置插件源、检测更新或一键更新。检测到兼容的新版本时，已安装卡片会显示「可更新」角标；点击可查看 APK 信息、打开页面、运行诊断、还原上一版 APK、更新或卸载。插件使用 Lyra Code 的应用权限，ComboLite 会根据 APK 签名请求安装授权。
- **插件示例：** 运行 `.\gradlew.bat :plugin-example:assembleDebug`，再导入 `examples/combolite-plugin/build/outputs/apk/debug/` 中的 APK。示例包含浅色与深色主题、`power_status` Agent 工具、协议适配和插件页面，插件工具可在 **设置 → AI Agent 工具** 单独管理。开发者可把元信息写入 APK 并在自己的服务器发布可搜索的插件目录：[插件 APK 与插件源规范](docs/PLUGIN_DISTRIBUTION.md)。

</details>

## 安全说明

Lyra Code 可以执行命令、修改文件、启动服务器并连接第三方服务。请审查 Agent 工具调用，为远程端点使用 HTTPS/TLS 或可信网络，妥善保管含密钥的备份，并且只安装可信的 rootfs、Skills、脚本和 MCP Server。PRoot 进程拥有 Lyra Code 的 Android 权限，不能视为与应用隔离。

## 参与贡献

本项目接受任何人提交的 PR；频繁贡献的开发者可申请加入组织。欢迎 AI 辅助贡献，但提交者必须完成实际测试与人工审查、对结果负责，并在 PR 中说明测试范围。

## 许可证

Lyra Code 原创源代码仅依据 GNU AGPL v3 开源。第三方组件保留各自许可证，详见 [LICENSE](LICENSE) 和 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
