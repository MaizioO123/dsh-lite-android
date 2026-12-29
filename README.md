# DSH Lite for Android

[![Build APK](https://github.com/MaizioO123/dsh-lite-android/actions/workflows/build.yml/badge.svg)](https://github.com/MaizioO123/dsh-lite-android/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/MaizioO123/dsh-lite-android?include_prereleases)](https://github.com/MaizioO123/dsh-lite-android/releases)
[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-blue)](LICENSE)

**简体中文**

在 Android 手机和平板上离线运行 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)（DSH）：用原生 Kotlin 薄壳把 Ubuntu/Node/DSH 运行时装进 APK，界面直接是官方 Web UI，另外提供一个只读的 Android 设备信息工具。

在线页面（截图 + 简介）：<https://maizioo123.github.io/dsh-lite-android/>　·　下载：[Releases](https://github.com/MaizioO123/dsh-lite-android/releases)

> 非官方社区项目，与 DeepSeek 公司无关。当前是最早预览版 **v0.1.4-preview**，只适合自用尝鲜。

## 截图

| 官方 UI 的 Preview Notice | 官方 UI 的登录 / API Key 引导页 |
|---|---|
| <img src="docs/images/preview-notice.png" width="420" alt="DSH Preview Notice"> | <img src="docs/images/get-started.png" width="420" alt="DSH Get started"> |

截图来自 Android 15 x86_64 模拟器；界面就是 DSH 官方 Web UI，本 App 没有重写聊天界面。

## 这一版有什么

- **内置运行时**：Ubuntu Base 24.04.5 + Node 24.22.3 + `@deepseek-ai/dsh@0.4.0-rc.1` + Termux PRoot 5.1.107.106，随 APK 分发，首次启动在 App 私有目录解压，运行时不需要电脑、Termux 或 root。
- **官方 Web UI**：`dsh --profile web` 只监听 `127.0.0.1`，系统 WebView 全屏加载官方界面；会话、模型设置、登录、流式输出都走官方实现。
- **只读设备信息工具**：原生 Kotlin 在 `127.0.0.1` 起 MCP 服务，DSH 侧用配置接入 `@deepseek-ai/dsh-mcp-client`，工具名 `mcp__device__device_info`。返回品牌/型号、Android 版本/SDK、ABI、屏幕分辨率/密度、电量/充电状态/电池温度、存储、内存、网络类型/是否计费、亮屏状态、开机时长、语言、时区、App 版本。
- **基础生命周期**：前台服务常驻通知（打开 / 停止）、启动失败页、查看运行日志、重试；日志中的入口 token 会脱敏。
- **返回键适配**：Android 返回键按界面层级逐层返回（弹窗 / 菜单 → 左侧抽屉 → 右侧面板 → 插件设置子页 → 全局面板 → 会话），主界面才退回桌面。
- **启动页跟随外观设置**：原生加载 / 解压页和 WebView 底色会读取 DSH 的 `ui-theme.preference`（dark / light / system）；选深色后重启不再出现白色启动页，选 system 时跟随 Android 系统深色模式。
- **持久化**：运行时、DSH 配置、会话和凭据保存在 App 私有目录，强杀重开不重复解压。

支持 **arm64-v8a**（手机 / 平板）与 **x86_64**（模拟器）两种 ABI，Release 提供两个独立安装包。

## 已知限制（预览版）

- **arm64 真机尚未实测**：arm64 APK 已构建并核对 ELF 架构（Node / PRoot 为 AArch64），但首次预览只在 Android 15 x86_64 模拟器上跑通。
- **真实聊天未实测**：预览时没有 API Key，界面停在官方 `Get started`（Sign in / Add API Key）页；模型回复、工具审批、会话持久化需要填入 Key 或登录后验证。
- **DeepSeek 账号登录只验证到打开系统浏览器**，完整 OAuth 回调与回到 App 刷新登录状态还没做适配和验证。
- **沙箱与审批被关闭**：为绕过 PRoot 下不可用的 bwrap/Landlock，预览版启动 DSH 时设置 `DSH_PERMISSION_MODE=danger-full-access`。工具调用不弹审批，隔离关闭，只适合自用预览。
- 还没实现：极简设置页（状态/重启/重建运行时/电池优化入口）、runtime 与 userdata 分离、日志导出与分享、WebView 文件上传/下载选择器、手机端布局微调、权限引导。
- 不包含手机操控、无障碍、Shizuku/ADB、通知/联系人/短信/共享存储读取。
- 运行时与用户数据都在 App 私有 `filesDir/runtime/rootfs` 下；卸载 App 会全部丢失。
- 首次解压约 1.3 GB，需要约 2 GB 可用空间；APK 约 190 MB。

## 安装

1. 到 [Releases](https://github.com/MaizioO123/dsh-lite-android/releases) 下载对应 APK：手机 / 平板选 `arm64`，x86_64 模拟器选 `x86_64`。
2. 允许“未知来源”安装，或 `adb install -r -t DSH-Lite-Preview-0.1.4-arm64.apk`。
3. 首次启动等待解压（模拟器上约 74 秒），随后进入官方 DSH UI；点 **Add API Key** 或 **Sign in**。

系统要求：Android 8.0+（minSdk 26）。targetSdk 28 是刻意选择，为了让 App 私有目录里的自带二进制可以执行；这个包不面向 Google Play。

## 技术架构

```text
┌──────────────────────── Android App (Kotlin) ────────────────────────┐
│ MainActivity：解压进度 / 错误页 / 重试 → 全屏 WebView 官方 DSH UI     │
│ DshService（前台服务）：启动/停止 proot，解析 token URL，写脱敏日志   │
│ DeviceInfoMcp：原生只读 MCP 服务（127.0.0.1，随机端口 + Bearer token）│
└──────────────────────────────┬───────────────────────────────────────┘
                               │ PRoot（arm64 / x86_64，免 root）
                    ┌──────────▼──────────┐
                    │ Ubuntu Base 24.04.5 │
                    │ Node 24.22.3        │
                    │ @deepseek-ai/dsh    │
                    │ dsh --profile web   │
                    └─────────────────────┘
```

- 不重写 DSH、不重写聊天 UI、不做 Flutter。
- DSH 使用 npm 上游包原样（`--ignore-scripts`，按目标架构解析可选依赖），没有合入 DSH Go 的补丁链。
- 设备信息通过本机 Streamable HTTP MCP 暴露：PRoot guest 与 Android 共用网络命名空间，guest 内 DSH 连接 `127.0.0.1` 即可。
- 入口：DSH stdout 打印 `dsh web: http://127.0.0.1:<port>/?token=<token>`，App 轮询端口就绪后交给 WebView；日志写入前统一把 `token=` 脱敏。

## 构建

### GitHub Actions（推荐）

push 到 `main` 或手动触发 `Build APK`：工作流在 `ubuntu-24.04` 上重新生成两个 ABI 的运行时、装进 `app/src/<flavor>/`、编译 debug APK，并在运行记录底部上传 `dsh-lite-preview-debug-apks` artifact。

### 本地

要求：JDK 17、Android SDK Platform 36 / build-tools 36.1.0、Gradle wrapper（随仓库提供）；运行时构建需要 Linux x86_64（WSL2 或 Ubuntu 容器）以及 Node.js/npm、python3、curl、xz、dpkg-deb。

```bash
# 1) 在 Linux（或 WSL）里生成运行时并放进 flavor 资源目录
bash runtime/build-runtime.sh arm64-v8a x86_64
bash runtime/install-assets.sh

# 2) 编译 APK（Windows 的 PowerShell 里同样可执行 gradlew.bat）
./gradlew :app:assembleArm64Debug :app:assembleX64Debug
```

产物在 `app/build/outputs/apk/<flavor>/debug/app-<flavor>-debug.apk`。运行时资产（约 185–200 MB/ABI）不进 Git，首次构建约需下载 500 MB。

签名：仓库不包含签名密钥。要在本地用固定签名，复制 `keystore.properties.example` 为 `app/keystore.properties` 并填入自己的 keystore；没有该文件时 debug 构建使用 Android 默认 debug keystore。没有 `keystore.properties` 的 release 构建不会签名。

更细的运行时步骤见 [runtime/README.md](runtime/README.md)。

## 目录

```text
app/                         Android App（Kotlin，单 module）
  src/main/java/...           MainActivity / DshService / DeviceInfoMcp / RuntimeInstaller
runtime/                     运行时构建脚本与 DNS 预加载
  build-runtime.sh           下载并组装 Ubuntu + Node + DSH + PRoot
  install-assets.sh          把 runtime-out 复制到 app/src/<flavor>
docs/                        GitHub Pages 宣传页与截图
.github/workflows/build.yml  CI
```

## 路线图

- 极简设置页：运行时状态、启动/停止/重启、重建运行时、导出日志、电池优化入口
- runtime 与 userdata 分离；运行时原子升级并保留会话和 Key
- WebView 文件上传/下载选择器、软键盘/旋转/返回键细节、手机布局微调
- DeepSeek 账号 OAuth 在 Android 上的回调与登录态刷新
- 只读设备信息的更多字段（需单独设计权限）
- **V2（另行评估）**：手机操控（无障碍读屏/截图/点击/输入/启动应用），Shizuku/ADB 可选，以及通知/联系人/短信/文件等需额外授权的信息读取

## 许可证与致谢

- 本仓库代码以 [AGPL-3.0](LICENSE) 发布（其中 `runtime/direct/dns.mjs`、`proot-dns.mjs` 来自 [DSH Go](https://github.com/ccch1mneyyy/dsh-go)，同为 AGPL-3.0）。
- [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness) 及其 npm 依赖、Node.js、Ubuntu Base、Termux PRoot（GPL-2.0）等第三方组件各有自己的许可，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 公开分发或二次分发构建产物前，请自行确认所有第三方许可与源码提供义务；本项目不包含 DSH Go 的商标或素材。
