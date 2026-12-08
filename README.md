<h1 align="center">Lyra Code</h1>

<p align="center">
  <img src="logo.png" alt="Lyra Code Logo" width="140" />
</p>

<p align="center">
  <strong>AI-powered full-stack development on Android</strong>
</p>

<p align="center">
  <a href="README_zh-CN.md">简体中文</a> ·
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

Lyra Code turns an Android device into an AI-assisted full-stack development environment. The Agent works inside an app-managed **PRoot Linux** environment or your existing **Termux** install: it edits projects, installs toolchains, runs commands, builds and tests code, starts services, and debugs apps on the device itself.

## Screenshots

| Chat | Settings | Agent Tools |
| --- | --- | --- |
| <img src="example-img/chat.png" alt="Chat screen" width="260" /> | <img src="example-img/set.png" alt="Settings screen" width="260" /> | <img src="example-img/agent.png" alt="Agent tools screen" width="260" /> |

## Highlights

- **Real Linux on the phone:** download the verified Debian Trixie seed or import compatible rootfs archives such as Ubuntu and Alpine. Keep multiple environments and use distro package managers and full toolchains.
- **Your existing Termux:** `run_command` calls Termux RunCommandService and returns the exit code, stdout and stderr, so existing Termux packages, scripts and workspaces keep working; Termux:API is optional.
- **Agent coding loop:** OpenAI-compatible, Anthropic or Gemini APIs; search, read, edit and review files, run commands, inspect diffs, follow TODO plans, search the web, use Skills.
- **Preview and inspect:** run front-end or back-end commands, then serve static sites with the built-in HTTP/HTTPS mini server and follow live request and JavaScript-error logs.

## Two execution paths

| | App-internal PRoot Linux | External Termux |
| --- | --- | --- |
| Environment | Full Linux userspace managed by Lyra Code | Your existing Termux installation and packages |
| Agent tool | `proot_command(linux_id, ...)` | `run_command(...)` |
| Terminal | Built in; one persistent session per Linux environment | Continue using Termux itself |
| Best for | Debian/Ubuntu/Alpine toolchains and isolated distro environments | Android-native Termux workflows and an existing setup |

PRoot needs no Termux installation, and both modes can coexist. PRoot shares the Android kernel, so it is not a VM, root access, or a security boundary.

## Quick start

1. Add a model provider and select a model.
2. Open **Settings > PRoot Linux** and download Debian or import a compatible rootfs. No Termux installation is required for this path.
3. Open a terminal, or let the Agent use `proot_command` to set up language runtimes, dependencies, build tools and services.
4. Optionally connect Termux to reuse an existing development environment.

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

Enable device interaction and accessibility in **Settings > Device interaction**, then send tasks through floating chat. The AI calls `device_get_capabilities` first to check actual ADB Shell permissions and availability; when Shell is available it combines Shizuku Shell, accessibility controls and image recognition, and verifies the results of its actions. Image recognition requires a configured vision model.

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

## License

Original Lyra Code source code is licensed exclusively under GNU AGPL v3. Third-party components retain their own licenses. See [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
