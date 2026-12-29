# 更新日志

## [0.3.0] - 2026-12-29

> 新增极简设置与运维页；恢复工具审批（沙箱仍暂缓）。

### 新增
- 原生 `SettingsActivity`：显示引擎状态、运行时版本（App / DSH / Node / Ubuntu / PRoot / ABI）、电池优化状态；支持启动 / 停止 / 重启、重建运行时（保留 `/root/.dsh` 与 `/root/workspace`）、查看 / 复制 / 分享日志、跳转电池优化设置。
- 设置页入口：主界面加载 / 错误页的“应用设置”按钮、前台服务通知的“设置”操作、长按应用图标的“运行状态”静态快捷方式。
- 恢复工具审批：在 DSH 的 web patch 中覆盖 `approval.policy=ask` 与 `permission` 预设置，使新会话在沙箱仍为 `danger-full-access` 的情况下走官方审批卡片。

### 说明
- 已有的旧会话如果持久化了旧的 `never` 审批策略，需要在会话权限选择器里切换一次或新建会话。
- 沙箱隔离仍暂缓启用（PRoot 下 bwrap/Landlock 不可用），本轮只恢复审批。

## [0.2.0] - 2026-12-29

> 去掉 Preview 标识，应用正式命名为 DSH Lite。

### 变更
- 应用名、启动页标题、前台服务通知标题由 `DSH Lite Preview` 改为 `DSH Lite`。
- 版本号改为 `0.2.0`（versionCode 6）；Release 安装包命名改为 `DSH-Lite-0.2.0-arm64.apk` / `DSH-Lite-0.2.0-x86_64.apk`。
- Gradle 根项目名改为 `DshLite`；更新 README、GitHub Pages 与 CI artifact 名称。
- 包名 `com.dshlite.preview` 保持不变，这样可以直接覆盖安装旧版并保留用户数据；它只是内部标识，不显示给用户。
- 真机基础功能验证通过：登录、对话、基础系统信息读取、暗色模式。

## [0.1.4-preview] - 2026-12-29

> 启动界面跟随 DSH 外观设置：深色模式下不再白屏。

### 新增
- 原生启动页读取 DSH 的 `ui-theme.preference`（`dark` / `light` / `system`，来自 `$DSH_HOME/cordis.patch.yml` 或 `$DSH_HOME/profiles/web/cordis.patch.yml`，home patch 优先），据此选择深色或浅色启动主题。
- 深色启动页：背景 `#111318`、浅色文字、深色状态栏 / 导航栏；WebView 底色同步。
- `system` 或无设置时跟随 Android 系统深色模式；系统启动画面提供 `values-night` 深色主题。

### 验证
- 模拟器写入 `ui-theme.preference: dark` 后重启：启动页为深色背景 + 浅色文字 + 深色状态栏（见 `screenshot-dark-startup.png`）。

## [0.1.3-preview] - 2026-12-29

> 修复：从插件设置 / 全局面板返回时回到之前的对话，而不是新建会话。

### 修复
- 全局面板（Plugins / Automation tasks）激活时，DSH 会清除侧边会话列表的 `aria-selected` 高亮；旧逻辑找不到当前会话行，会走“无会话时点击 New Session”的兜底，导致新建会话。
- 新增 `monitor.js`：页面加载后持续记录 `[data-conversation-session]` 的会话 ID（窗口变量 + localStorage），返回时按该 ID 点击对应会话行，恢复原对话；只有在确实没有任何会话时才回退到 New Session。
- 宽屏侧栏折叠时先展开侧栏再点击记住的会话行，并恢复折叠状态。

### 验证
- 模拟器：注入会话 ID + 模拟会话行，验证全局面板返回时点击的是记住的会话行而不是 New Session；窗口内 `monitor.js` 已随 `onPageFinished` 注入。

## [0.1.2-preview] - 2026-12-29

> 更新应用图标为紫发角色插画，按笨笨鱼 player 的图标规格生成。

### 变更
- 应用图标改为提供的紫发角色插画；launcher 图标使用 `@mipmap/ic_launcher`。
- 按 benbenyu-player 规格生成 mipmap mdpi / hdpi / xhdpi / xxhdpi / xxxhdpi：传统 `ic_launcher.webp`（RGB 48–192px）+ 自适应前景 `ic_launcher_foreground.webp`（RGBA 108–432px）+ `mipmap-anydpi-v26/ic_launcher.xml`。
- 自适应背景色取原图边缘中位色 `#DDD7F1`；前景内容占 108dp 画布的 84dp，保证圆形/圆角矩形裁切后角色主体完整。

### 验证
- Gradle 构建通过；APK 资源检查确认 mipmap 各密度与 adaptive icon 已打包。

## [0.1.1-preview] - 2026-12-29

> 修复：Android 返回键现在按界面层级逐层返回，不再直接退回桌面。

### 修复
- 硬件返回键 / 返回手势接入页面内层级判断：有弹窗、菜单时先关闭；右侧面板打开时折叠；左侧抽屉打开时关闭；插件设置/详情子页先点返回；Plugins / Automation tasks 等全局面板回到当前会话；主界面才退出 App。
- DSH 官方 Web UI 是单页应用且不写浏览器历史，因此不依赖 WebView `canGoBack()` 判断层级；仅在页面层全部未处理时才回退到 WebView 历史和离开任务。

### 验证
- Android 15 x86_64 模拟器上使用 `adb shell input keyevent 4` 实测：Get started 弹窗 → 关闭弹窗；侧边抽屉 → 收起抽屉；Plugins → 会话；插件设置子页 → 插件列表 → 会话；主界面 → 返回桌面。全程 App 在前台时不会误退。

## [0.1.0-preview] - 2026-12-29

> 最早预览版：内置运行时 + 官方 DSH Web UI + 只读设备信息工具。

### 新增
- Kotlin Android 薄壳：首次解压内置 rootfs，前台服务启动/停止 PRoot，WebView 加载 `dsh --profile web` 官方 UI。
- 运行时：Ubuntu Base 24.04.5 + Node 24.22.3 + `@deepseek-ai/dsh@0.4.0-rc.1` + Termux PRoot 5.1.107.106（arm64-v8a / x86_64）。
- 只读设备信息 MCP 服务（原生 `127.0.0.1` HTTP + Bearer token），DSH 侧通过 `@deepseek-ai/dsh-mcp-client` 配置接入，工具名 `mcp__device__device_info`。
- 启动失败页、查看日志、重试、前台服务通知；日志中的 `token=` / Bearer 脱敏。
- `runtime/build-runtime.sh` 与 `runtime/install-assets.sh`，可在 x86_64 Linux/WSL 上重建运行时。
- GitHub Actions 工作流：重建运行时并编译两个 ABI 的 debug APK。

### 验证（Android 15 x86_64 模拟器）
- APK 安装成功；首次解压 58,645 个条目约 74 秒，随后 DSH 约 8 秒就绪。
- 官方 Web UI 在 WebView 中加载出 Preview Notice 与 Get started 页面。
- DSH MCP 客户端完成 `initialize`、`notifications/initialized`、`tools/list`；`tools/call device_info` 返回模拟器信息。
- 强杀 App 后无 proot/node 残留；重新打开约 7–8 秒就绪且不重复解压。

### 已知限制
- arm64 真机未实测；没有 API Key，真实聊天流式回复/审批/会话持久化未实测。
- DeepSeek 账号登录只验证到唤起系统浏览器，完整 OAuth 回调未验证。
- 预览版使用 `DSH_PERMISSION_MODE=danger-full-access`，沙箱隔离与工具审批关闭。
- 尚未实现设置页、runtime/userdata 分离、文件上传/下载选择器、移动端布局微调、权限引导。
