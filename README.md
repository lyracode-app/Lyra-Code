<h1 align="center">Lyra Code</h1>

<p align="center">
  <img src="logo.png" alt="Lyra Code Logo" width="140" />
</p>

<p align="center">
  <strong>A highly integrated, plugin-based AI Agent app for Android</strong>
</p>

<p align="center">
  <a href="README_zh-CN.md">简体中文</a> ·
  <a href="https://github.com/lyracode-app/Lyra-Code">GitHub</a> ·
  <a href="https://gitee.com/yukisoffd/lyra-code">Gitee</a>
</p>

<p align="center">
  <img alt="Version" src="https://img.shields.io/badge/version-4.4.1-blue" />
  <img alt="Android" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" />
  <a href="https://github.com/termux/proot"><img alt="PRoot Linux" src="https://img.shields.io/badge/PRoot-Linux-FCC624?logo=linux&logoColor=black" /></a>
  <a href="https://github.com/termux/termux-app"><img alt="Termux" src="https://img.shields.io/badge/Termux-integrated-000000" /></a>
  <img alt="License" src="https://img.shields.io/badge/license-AGPL--3.0-orange" />
</p>

Lyra Code is a full-featured, plugin-based AI Agent app that runs on Android. It brings capabilities usually spread across many desktop and mobile apps into one workspace: multi-model chat, deep file and workspace management, real Linux and Termux command execution, web search and browser automation, cross-app device automation, email, SSH and cloud storage, scheduled tasks, media generation and rich visual output. The Agent drives all of it through natural language and tool calls, with MCP, Skills, sub-agents, memory and ComboLite plugins for extension.

## Screenshots

| Chat | Settings | Agent Tools |
| --- | --- | --- |
| <img src="example-img/chat.png" alt="Chat screen" width="260" /> | <img src="example-img/set.png" alt="Settings screen" width="260" /> | <img src="example-img/agent.png" alt="Agent tools screen" width="260" /> |

## Highlights

- **One Agent, many jobs:** research the web, organize files, draft and send email, manage remote servers and cloud storage, automate other apps, schedule recurring tasks, generate images/video/music/audio, or write and build software — all from one chat.
- **Plugin-based and extensible:** MCP client and local MCP server mode, Skills, sub-agent orchestration, memory, custom prompts, natural-language configuration of integrations, and installable ComboLite plugins that add tools, pages, themes and protocol adapters.
- **Real Linux on the phone:** download the verified Debian Trixie seed or import compatible rootfs archives such as Ubuntu and Alpine. Keep multiple environments and use distro package managers and full toolchains; Termux can be reused through `run_command`.
- **Device-level automation:** let the Agent see the screen, operate controls and verify results through accessibility, Shizuku Shell, optional Root and vision models, with a floating chat and an importable desktop pet.
- **Reach from anywhere:** drive the phone Agent from a desktop browser, expose local tools to other MCP clients, or serve and debug workspaces with the built-in HTTP/HTTPS mini server.

<details>
<summary><strong>Capability map</strong></summary>

The Agent and its tool layer span a wide range of everyday, advanced and development tasks:

| Area | Capabilities |
| --- | --- |
| Chat and models | OpenAI-compatible, Anthropic and Gemini API formats; sign-in for New API compatible sites, ChatGPT and DeepSeek Harness accounts; streaming output, queued and steerable follow-ups, edit and regenerate, optional summary/compression/vision/OCR models, usage statistics and audit logs |
| Reasoning control | Sub-agent orchestration with dedicated models, cross-conversation memory, custom system prompts, Skills packages, per-tool enable/disable |
| Workspace and files | Workspace and Android shared-storage search, read, precise edit and append, change review, Diff visualization, `.bak` backups, dual-pane file manager, Sora Editor |
| Web | `web_search`, `read_web_page`, `browser_page` built-in browser actions (open, snapshot, click, type, select, scroll), DeepSeek Search/Fetch backends, domain blacklist, source attribution |
| Automation | Background tasks, scheduled tasks (once, daily, weekly or monthly, each with its own model), system notifications, interactive HTML widgets, local MCP server mode |
| Device interaction | Accessibility UI control, Shizuku Shell, optional Root, screenshots with vision/OCR, floating chat, desktop pet, verified action results, optional full access |
| Communication and storage | SMTP/IMAP email with attachment quarantine and mandatory send confirmation, SSH, WebDAV, FTP/FTPS/SFTP, native downloads with SHA-256 verification, local/WebDAV backups |
| Creation and presentation | Image, video, music and audio generation through dedicated models; offline flowcharts, sequence and Gantt charts, line/bar/pie charts, mind maps, architecture, relationship and circuit diagrams; SVG playback; Markdown/LaTeX/media rendering |
| Remote access | Web access from a desktop browser (chat, history, uploads and settings in sync), HTTP/HTTPS mini server with TLS, authentication, SPA fallback and mDNS, local MCP server for other clients |
| Linux and development | App-internal PRoot Linux (Debian/Ubuntu/Alpine), external Termux, Linux X11 GUI forwarding, full toolchains, commands, services and live preview |
| Plugins | ComboLite plugin APKs with Agent tools, plugin pages, themes and protocol adapters; plugin sources and searchable catalogs, update checks, previous-APK rollback and diagnostics |

</details>

## Linux and developer environments

| | App-internal PRoot Linux | External Termux |
| --- | --- | --- |
| Environment | Full Linux userspace managed by Lyra Code | Your existing Termux installation and packages |
| Agent tool | `proot_command(linux_id, ...)` | `run_command(...)` |
| Terminal | Built in; one persistent session per Linux environment | Continue using Termux itself |
| Best for | Debian/Ubuntu/Alpine toolchains and isolated distro environments | Android-native Termux workflows and an existing setup |

PRoot needs no Termux installation, and both modes can coexist. PRoot shares the Android kernel, so it is not a VM, root access, or a security boundary.

## Quick start

1. Add a model provider and select a model. OpenAI-compatible, Anthropic and Gemini API formats are supported, and you can sign in with a New API compatible site, ChatGPT or DeepSeek Harness account.
2. Choose what the Agent works with: a workspace folder, Android shared storage, an app-internal PRoot Linux environment, or your existing Termux.
3. Start chatting in natural language — research a topic, organize files, draft email, manage servers, automate another app, schedule a task, generate media, or build a project.
4. Optionally extend the Agent with Skills, MCP servers, sub-agents and ComboLite plugins, or start **Settings → Web access** to drive it from a desktop browser.

For the Linux path, open **Settings > PRoot Linux** and download Debian or import a compatible rootfs; no Termux installation is required. Then open a terminal, or let the Agent use `proot_command` to set up language runtimes, dependencies, build tools and services. You can also connect Termux to reuse an existing environment.

<details>
<summary><strong>Connect Termux (one-time setup)</strong></summary>

Run this once in Termux:

```bash
mkdir -p ~/.termux && (grep -qxF 'allow-external-apps=true' ~/.termux/termux.properties || echo 'allow-external-apps=true' >> ~/.termux/termux.properties) && termux-reload-settings
```

Then grant the Termux `RUN_COMMAND` permission from Lyra Code settings. Without it only `run_command` is disabled; app-internal PRoot Linux keeps working.

</details>

<details>
<summary><strong>PRoot Linux notes</strong></summary>

- Every APK includes the small PRoot engine but no rootfs. The managed runtime matches the device architecture and does not emulate other architectures.
- With Android “All files access”, shared storage mounts at `/storage`, primary storage at `/sdcard`, and a directly accessible workspace at `/workspace`. Android app-UID and SELinux restrictions still apply.
- Workspaces start from shared storage (system directory permission flow) or from proot (choose a Linux ID, then a directory inside it). Proot workspaces use app-private storage without shared-storage permissions, so Unix permissions, symbolic links and binary files work.
- Rootfs instances are mutable app data: clearing app data or uninstalling Lyra Code removes them, and Android cloud backup/device transfer excludes them.
- Supported archives, lifecycle, storage, limitations and source information: [App-internal PRoot Linux environments](docs/DEBIAN_RUNTIME.md).

</details>

<details>
<summary><strong>Toolkit and advanced features</strong></summary>

- **Web access:** start **Settings → Web access** on the phone, then open its address in a desktop browser and enter the access code to use chat, session history, file upload and agent settings in sync. The foreground Activity keeps the screen awake while the service runs.
- Workspace search and editing, change review, diff visualization, TODO/process records, native downloads, background tasks and scheduled tasks.
- Sora Editor with TextMate highlighting, line numbers, search, navigation, wrapping, `.bak` backups and an AI editing panel, plus a dual-pane file manager.
- MCP client/server, SSH, SMTP/IMAP, WebDAV, FTP/FTPS/SFTP, native HTTP/HTTPS downloads, and natural-language configuration.
- Skills import, image input and annotation, Markdown/LaTeX/media rendering, device diagnostics, usage statistics, and local/WebDAV backups.
- **SVG previews:** raw inline SVG, `svg` code fences and SVG data URLs (percent encoded or Base64), with fullscreen viewing and `.svg` export. Static images use AndroidSVG; SMIL and CSS animations play in an isolated WebView with SVG scripts and external resources disabled. Static previews do not support filters or `foreignObject`.
- **Offline AI charts:** flowcharts, sequence diagrams, Gantt charts, line/bar/pie charts, mind maps, architecture and relationship diagrams, and circuit schematics, with fullscreen viewing and PNG/SVG/source export. See [inline charts](docs/CHARTS.md).
- Optional Shizuku and Root tools, each independently switchable.
- Linux GUI graphics forwarded from PRoot to Android pages, useful for debugging and developing GUI projects.

</details>

<details>
<summary><strong>Device interaction and full access</strong></summary>

Enable device interaction and accessibility in **Settings > Device interaction**, then use main or floating chat. Each main-chat task requires explicit approval within 60 seconds. Approval covers consecutive routine actions and still images during that session. Overlay permission enables the blue gradient border across apps. Stop the run from its notification. Sub-agents cannot use the device tools. The AI calls `device_get_capabilities` first to check actual ADB Shell permissions and availability; when Shell is available it combines Shizuku Shell, accessibility controls and image recognition, and verifies the results of its actions. Mobile Computer Use combines still window images with accessibility labels and native gestures. Enable **Current model supports images** for a multimodal floating chat model, or configure a separate vision model.

**Device interaction full access** is off by default. Enabling it requires Android screen-lock credential or biometric verification, and devices without a secure screen lock cannot enable it. Once authenticated, the AI can operate any app and perform sensitive actions without the repeated approvals used in standard mode; turning it off restores standard restrictions. Lyra Code never reads or stores credentials or biometric data, and the grant is excluded from backups and device transfers. Full access does not grant missing Shell, Root or other Android permissions, and operations remain subject to actual system capabilities.

</details>

## Build

Requirements: JDK 17, Android SDK 37, and Android Studio or a command-line Android SDK. Minimum supported version is Android 8.0 (API 26).

```powershell
git submodule update --init --recursive
.\gradlew.bat :app:assembleDebug
```

The APK is generated under `app/build/outputs/apk/debug/`. Configure release signing locally, and never commit signing keys, keystores, API keys, `.env`, `local.properties`, or other private files.

<details>
<summary><strong>Build options, plugins and the plugin example</strong></summary>

- Builds generate one universal APK by default; release builds enable R8 and resource shrinking. Per-ABI builds remain available with `-Plyra.abiSplits=true`.
- **ComboLite plugins:** open **Settings → Plugins** and use the three-dot menu to import a local APK, add a plugin source, check for updates, or update all installed plugins. A badge marks each installed plugin with a compatible update; tap one to see its APK metadata, open its page, run diagnostics, restore its previous APK, update it, or uninstall it. Plugins run with Lyra Code’s permissions, and ComboLite asks for authorization when the signing certificate requires it.
- **Plugin example:** run `.\gradlew.bat :plugin-example:assembleDebug` and import the APK from `examples/combolite-plugin/build/outputs/apk/debug/`. It includes light and dark themes, the `power_status` Agent tool, a protocol adapter and plugin pages; manage plugin tools under **Settings → AI Agent tools**. Developers can package metadata in the APK and publish a searchable catalog on their own server: [Plugin APK and source specification](docs/PLUGIN_DISTRIBUTION.md).

</details>

## Security

Lyra Code can execute commands, modify files, start servers and connect to third-party services. Review Agent tool calls, use HTTPS/TLS or trusted networks for remote endpoints, protect backups that contain secrets, and install only rootfs archives, Skills, scripts and MCP servers you trust. PRoot processes have Lyra Code’s Android permissions and must not be treated as isolated from the app.

## Contributing

Pull requests are welcome from anyone; frequent contributors may apply to join the organization. AI-assisted contributions are welcome, but contributors must test and review their changes, remain responsible for the result, and describe the test scope in the PR.

**Claude and Claude Code are not accepted.** This project does not accept code generated by Claude (Anthropic) or by an AI operating inside Claude Code. Such contributions may break existing project functionality. Do not use Claude or Claude Code to read, modify or test this repository, and do not submit pull requests or patches produced with them.

## License

Original Lyra Code source code is licensed exclusively under GNU AGPL v3. Third-party components retain their own licenses. See [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
