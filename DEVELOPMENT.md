# DSH Lite for Android — 开发记录

> 最后更新：2027-01-02。当前版本 **0.13.3**（新增 **APK 应用内更新**：启动 / 回前台自动检查与设置页手动检查、更新提示、前台服务下载与 SHA-256 校验、包名 / 版本 / 签名复核、`PackageInstaller` 系统确认与“安装未知应用”授权引导；不自动安装、不包含运行时更新。保留 0.13.2 的会话修复 / 项目工作区 / 只读存储页 / PRoot 回归、0.13.1 的同目录 l2s、WebView 安全加固、备份与签名运行时包等全部功能；lint 0 issues；93 JVM / 19 仪器测试）。0.9.4 及之前的历史见下文；**vivo 无障碍结论保留**：手动开启会被系统清空，现有“自动恢复无障碍” + `WRITE_SECURE_SETTINGS` 在 V2546A 手机与 iPA2693 平板验证有效，用户明确不需要独立保活。本文件记录功能状态、关键设计决策、权限与安全模型、发版检查和待办，方便后续维护。

## 1. 项目定位与硬约束

- 用原生 Kotlin 薄壳运行内置 Ubuntu + Node + DeepSeek Harness（DSH），界面是官方 Web UI，不重写聊天 UI。
- 包名固定为 `com.dshlite.preview`（内部标识），用于覆盖升级保留数据；应用显示名 **DSH Lite**。
- `minSdk = 26`、`compileSdk = 36`、**`targetSdk = 28`**。
  - targetSdk 28 是有意选择：Android 10（API 29+）的 W^X 限制会禁止执行 App 私有目录（`filesDir`）里的文件，而 PRoot 的整套 guest 二进制（node / bash 等）都解压在 `files/runtime/rootfs`。
  - 若以后必须升级 targetSdk，需要更换运行时架构（例如拆出低 targetSdk 的辅助包），不能只改清单。
  - 因 targetSdk 28，已安装应用列表不需要 `QUERY_ALL_PACKAGES`；相册权限使用 `READ_EXTERNAL_STORAGE`（旧存储模型）。
- 仅自用、侧载分发；不面向 Google Play。卸载 App 会清空运行时与用户数据。

## 2. 运行时与用户数据

- 运行时：`files/runtime/rootfs`（只读视为可替换部件）；由 `runtime/build-runtime.sh` 在 Linux/WSL 里构建，产物不进 Git，CI 每次重建。
- 用户数据（独立于运行时）：
  - `files/userdata/dsh` → 启动时通过 PRoot bind 到 `/root/.dsh`（DSH_HOME：配置、凭据、会话）
  - `files/userdata/workspace` → bind 到 `/root/workspace`（0.13.2 起项目目录 `projects/<名称>` 是它的子目录，不新增 bind）
- 升级首次启动自动迁移旧 `rootfs/root/.dsh` 与 `rootfs/root/workspace`：优先 rename，失败则复制后切换；只在目标为空时迁移，不覆盖已有数据；迁移失败阻止替换运行时。
- 重建 / 升级运行时：完整解压到 `rootfs.tmp`、写 `.complete`、rename 原子切换；旧运行时保留为 `rootfs.old` 直到成功，失败回滚；中断后下次可恢复。重建运行时不触碰用户数据。**0.13.1 起不再设置 `PROOT_L2S_DIR`，PRoot `--link2symlink` 的中间/最终文件使用默认同目录布局，位于 `files/userdata` 的 dsh/workspace（0.13.2 起还有 workspace/projects）内，不随 rootfs 替换**；`L2sStore` 在启动/切换前把旧 `rootfs/root/.l2s` 或 0.13.0 集中 `files/userdata/l2s` 中的可见 fakelink 实体化为普通文件并删除旧目录；运行时包里的 `root/.l2s` 只是空占位或不存在，不再承载数据。
- 启动页主题优先读取 `userdata/dsh` 的 `ui-theme.preference`，兼容旧 rootfs 路径。

## 3. 引擎生命周期、保活与日志

- `DshService` 前台服务启动 PRoot；入口 URL 由 stdout 的 `dsh web: http://127.0.0.1:<port>/?token=...` 解析，日志写入前把 token / Bearer 脱敏。
- 环境变量：`DSH_PERMISSION_MODE` 在启动时按探测结果设置（Landlock 可用 → `workspace-write`，否则 `danger-full-access`，审批始终 `ask`）；`NODE_OPTIONS=--dns-result-order=ipv4first --import=/opt/dsh-lite/direct/proot-dns.mjs`。
- 运行期间默认持有 `PARTIAL_WAKE_LOCK`（设置页可切换，停止/退出时释放）。
- 引擎异常退出后等待 3 秒自动重启一次；自动重启后再次失败进入错误页并显示原因；每次手动启动重置计数。自动重启只针对 App 进程仍存活时引擎子进程退出；整个 App 进程被杀（例如部分 ROM 从最近任务划掉）不会自动恢复。
- 任务移除行为（0.9.3）：`DshService` 声明 `android:stopWithTask="true"` 并覆盖 `onTaskRemoved`；用户从最近任务划掉 App 时停止引擎、释放 WakeLock、`stopForeground(true)` + `NotificationManager.cancel(NOTIF_ID)` 移除通知并 `stopSelf`。`onStartCommand` 收到系统 null intent 时也不再启动引擎（`START_NOT_STICKY`）。此前没有 `stopWithTask`/`onTaskRemoved`，划掉任务不会停止前台服务，所以通知/引擎会继续存在；这是实现行为，不是系统自动重启。
- 通知栏：引擎常驻通知“打开 / 设置 / 停止”。通知权限在 Android 13+ 需要用户开启（设置页有“应用通知（授权提醒）”项）。
- 日志：`files/logs/dsh.log`（4 MB）、`files/logs/control.log`（2 MB，手机操控审计）、`files/logs/accessibility.log`（2 MB）、`files/logs/extract.log`（1 MB），统一经 `LogFiles` 按行轮转、串行写入；`dsh.log` 仍脱敏 token / Bearer。

## 4. WebView 与交互

- WebView 仅加载 `127.0.0.1` / `localhost`；外部链接交给系统浏览器；`allowBackup=false`。
- 返回键：`back.js` + `MainActivity.onBackPressed` 逐层处理弹窗/菜单 → 侧栏 → 右侧面板 → 插件子页 → 全局面板 → 原会话；`monitor.js` 记录会话 id 恢复原对话；无层可退再回退 WebView history / 退到后台。
- 启动 / 解压页与 WebView 底色读取 DSH 主题；运行中 `monitor.js` 监测页面深浅色并通过 `DSHLiteUI.setDark` 同步状态栏/导航栏/WebView 底色。
- 软键盘 `adjustResize`（实测底部输入框保持可见）；旋屏保留 WebView 状态并重新布局；手机宽度（393 CSS px）下官方 UI 无横向溢出。
- 上传：`<input type=file>` → 系统文件选择器（`ACTION_GET_CONTENT`），支持 accept 过滤与多选，取消回调 null。
- 下载：用户选择保存位置（`ACTION_CREATE_DOCUMENT`），无需存储权限。
  - HTTP(S) / content URI：`DownloadService` 前台服务流式写入，通知栏进度 + 取消，取消/失败用 `DocumentsContract.deleteDocument` 删除未完成文件。
  - Blob：JS 按 1 MB 分块经 `DSHLiteDownload` bridge 写入临时文件，无 50 MB 限制；Data URL 分块解码；正式保存阶段走 DownloadService。
  - 准备临时文件阶段只显示 Toast，正式保存阶段才有通知进度/取消；不支持断点续传。

## 5. MCP 工具（共 21 个）

原生 MCP 服务监听 `127.0.0.1` 随机端口 + Bearer token，DSH 通过 `@deepseek-ai/dsh-mcp-client` 接入；工具名 `mcp__device__<tool>`；`toolCallTimeoutMs = 90000`（等待手机确认弹窗）。

### 设备信息 / 数据类（13 个）

| 工具 | 需要授权 | 说明 |
|---|---|---|
| `device_info` | 无 | 品牌/型号/Android/ABI/屏幕与刷新率/CPU/内核/传感器/电量/存储/内存/网络/亮屏/开机时长/语言/时区 |
| `installed_apps` | 无 | 应用列表（默认用户应用；支持过滤/limit） |
| `notifications` | 通知监听 | 开启后的新通知，内存保留最近 50 条，重启清空 |
| `usage_stats` | 使用情况访问 | 应用前台使用时长（最多 7 天，近似值） |
| `clipboard` | 无需（仅前台） | 剪贴板文本；Android 10+ 后台不可读 |
| `shared_files` | SAF 目录 | 只读列目录与读取 ≤2 MB 文本；拒绝 `..` 与二进制 |
| `photos` | 相册（READ_EXTERNAL_STORAGE） | 图片元数据，不返回图片内容 |
| `contacts_search` | 通讯录 | 必须关键词，避免全量导出 |
| `calendar_events` | 日历 | 未来 N 天事件（Instances，含重复事件实例） |
| `location` | 位置（精确或大致） | 单次定位，超时回退最近已知位置 |
| `sms_search` | 短信 | 按关键词/天数，正文截断 |
| `call_log` | 通话记录 | 按天数，限制条数 |
| `system_info_permissions` | 无 | 查看每项权限状态 |

### 手机操控类（8 个，V2）

| 工具 | 需要 | 说明 |
|---|---|---|
| `ui_dump` | 无障碍 | 当前界面文本/控件/坐标（只读）；敏感界面/密码框拦截 |
| `current_app` | 无障碍 | 前台应用名称与包名（只读） |
| `screen_shot` | 无障碍 + 总开关 + 悬浮确认窗；Android 11+ | 返回 JPEG 图片内容块；需每次确认 |
| `tap` | 同上 | 屏幕像素点击；需确认 |
| `swipe` | 同上 | 滑动；需确认 |
| `input_text` | 同上 | 当前焦点输入框写入/追加；不能写密码框；需确认 |
| `press_key` | 同上 | home / back / recents；需确认 |
| `open_app` | 总开关 + 悬浮确认窗 | 包名或名称关键词启动应用；需确认 |

## 6. 权限与安全模型

### 数据权限

设置页“数据权限”逐项显示状态；授权前弹说明；每次调用实时检查；未授权返回 `isError` 指引且不返回数据；未授权调用会（同一项 10 分钟内最多一次）发本地提醒通知，点击直达设置页对应项。

项目：应用通知、相册、通知监听、使用情况访问、共享文件目录（SAF）、剪贴板、通讯录、日历、位置、短信、通话记录、屏幕读取（无障碍）、悬浮确认窗（显示在其他应用上层）。

- 无障碍：系统无障碍服务手动开启；Android 13+ 侧载应用可能需先“允许受限设置”。
- 无障碍排障：设置页提供“打开自启动 / 后台管理设置（厂商入口）”“打开应用信息（允许受限设置 / 权限）”以及“无障碍诊断”（显示系统 accessibility_enabled、enabled_accessibility_services、AccessibilityManager 状态、服务是否连接、accessibility.log 末尾）；状态区分“已开启（已连接）/已开启（服务未连接）”。Android 没有标准“自启动权限”可被 App 声明或弹窗申请，只能引导用户到厂商设置手动允许（vivo/iQOO 需自启动、后台高耗电、忽略电池优化、最近任务锁定；若仍被系统关闭，可能是厂商安全/限制名单）。
- 无障碍/通知监听判断使用 `ComponentIds` 解析全/短格式组件名（如 `pkg/pkg.Service` 与 `pkg/.Service`），并参考 `AccessibilityManager` 已启用列表与实际连接状态；避免系统已启用时误报未授权。
- **0.8.2 根因结论（已修正）**：短格式兼容、`AccessibilityManager` 列表、已连接实例三者都在 0.8.2 加入。当时把改善归因于“短格式误判”没有用户真机原始 `enabled_accessibility_services` 证据；2026-12-29 用户 vivo V2546A / Android 17 (SDK 37) 的诊断显示原始列表是完整格式 `com.dshlite.preview/com.dshlite.preview.DshAccessibilityService`，且 `inSettingsList / reportedByManager / instance!=null` 全为 true。**短格式不是这次 vivo 现象的原因**，应撤回该根因说法。同期 `accessibility.log` 显示服务多次在 `connected` 后 0.5–1 秒内被 `unbound`/`destroyed`，9–18 秒后又重连；该快照中无 `keeper:` 行，自动恢复可能未开启或未授予 `WRITE_SECURE_SETTINGS`。需要继续确认这些 unbind 是用户手动切换、系统策略还是进程被杀导致。
- **0.9.2 排查方向（用户明确：先不研究自动恢复，手动开启必须可用）**：对比 DSH Go（`phone_accessibility_service.xml` / `xml-v33`、`PhoneA11yService.kt`、`build.gradle.kts`）：两边均 `minSdk 26 / targetSdk 28`；DSH Go 无障碍配置含 `isAccessibilityTool=false`、`notificationTimeout=0`、事件类型 `typeWindowsChanged|typeViewTextChanged|typeViewTextSelectionChanged|typeViewScrolled`（加上窗口状态/内容变化），Android 13+ 的 flags 额外含 `flagInputMethodEditor`，并在 `onServiceConnected` 调 `super.onServiceConnected()`。DSH Lite 0.9.1 及之前缺这些，且发布 APK 是 **debug 构建（application-debuggable=true）**；DSH Go 发布包是 release（不可调试）。0.9.2 对齐无障碍配置并首次发布 **release 构建**（同签名），诊断加入构建类型、`ACCESS_RESTRICTED_SETTINGS` appop 与 packageSource。上述差异是否能改善 Android 17 上手动开启后立即被系统 unbound，尚需真机确认。
- **0.9.3 诊断入口与设置入口修复**：用户反馈“打不开无障碍时没有诊断选项”。根因是 `handleAccessibility` 在 `isGranted=false` 分支的弹窗只有“去开启 / 打开应用信息 / 取消”，没有诊断入口；只有已开启或已列出未连接状态才有。0.9.3 在设置页权限列表下新增固定按钮“无障碍诊断（始终可用）”，未开启弹窗的“取消”改为“诊断”；诊断新增 `AccessibilityManager 已启用服务 ID`，受限设置读取尝试 raw/rawBare/typed/typedUpper 四种方式并显示失败原因。`DshAccessibilityService` 的 connected/interrupted/unbound/destroyed 日志追加 `pid / sysEnabled / amEnabled / enabledList / managerServices` 快照。
- **0.9.3 状态误报修复**：用户 0.9.2 真机诊断出现 `accessibility_enabled=0`、`AccessibilityManager.isEnabled=false`、`reportedByManager=false`、服务未连接，但 `enabled_accessibility_services` 仍保留完整服务名；旧 `isEnabled()` 只看列表所以“综合判断”误报 true。0.9.3 改为：已连接实例直接 true；否则必须 `AccessibilityManager.isEnabled == true`，再接受设置列表或 `AccessibilityManager` 已启用列表。此修复不代表手动开启已经修好，只是不再把系统已关闭误报为已开启。
- **App 内设置入口（0.9.3 加入、0.9.4 移除悬浮按钮）**：用户反馈设置入口只在启动加载页出现，进入 Web UI 后找不到。原因：`MainActivity` 的“应用设置”按钮放在 `overlay` 加载层里，WebView 加载后被整体隐藏。0.9.3 曾在 WebView 上方新增可拖动的“⚙ 设置”悬浮按钮；用户随后来反馈平板横屏后容易找不到，要求去掉，改用通知入口。0.9.4 已从 `MainActivity` 完全移除该悬浮按钮（及相关 imports/字段/刷新逻辑），保留加载页“应用设置”按钮、通知栏“DSH Lite 运行中”通知的“设置”动作（`DshService.buildNotification` → `SettingsActivity`）和长按应用图标的“运行状态”快捷方式（`res/xml/shortcuts.xml`）。
- **0.9.4 验证**：`check_version.py` 通过；41 个 JVM 单测全部通过；lint 0 errors / 26 warnings；`aapt2` 确认 versionCode 19 / versionName 0.9.4、minSdk 26 / targetSdk 28、无 `application-debuggable`，release APK 签名与旧版一致。Android 15 x86_64 模拟器安装 release x64：WebView 完全加载后截图与界面树均无“⚙ 设置”；展开“DSH Lite 运行中”通知可见“设置”“停止”动作，点“设置”打开 `SettingsActivity`（标题“DSH Lite 设置”）。本版未在 vivo Android 17 真机验证，也未修改无障碍逻辑。
- **0.9.4 用户真机补充对照（2026-12-29，vivo V2546A / Android 17）**：用户报告（1）点通知栏“停止”停引擎后再重启，也会掉无障碍授权；（2）开启 Bitwarden 的无障碍后从最近任务划掉其进程，Bitwarden 的无障碍也会掉，但可以手动重新开启，并在下一次划掉进程前一直保持启用。说明“划掉进程后无障碍掉”在真机上并非 DSH Lite 独有，关键差异是 **Bitwarden 可手动重新开启，而 DSH Lite 被系统立刻打回**。检查 `DshService` 停止路径：`ACTION_STOP` 只停止引擎、释放 WakeLock、移除通知并 `stopSelf`，不调用 `disableSelf`/不清无障碍设置；停引擎后失去前台服务保护，可能被系统回收并触发同一限制（需真机日志确认）。检查 Bitwarden 上游 `accessibility_service.xml` 同样声明 `android:isAccessibilityTool="false"`；若其安装在 Play 商店，则安装来源/受限设置仍是首要怀疑点（`packageSource=4` 侧载）。下一步优先核对：Bitwarden 与 DSH Go 的安装来源；DSH Lite 应用信息⋮是否有“允许受限设置”及状态；若 DSH Go 也是侧载，其“允许受限设置”是否已允许，或其自动恢复/WSS 是否参与（此前未确认）。
- **0.9.4 真机复现（2026-12-29 23:58，平板 iQOO Pad Pro 8.8 / iPA2693 / DPD2653，Android 17，DSH Lite 0.9.4）**：ADB 确认 `ACCESS_RESTRICTED_SETTINGS=allow`、`BIND_ACCESSIBILITY_SERVICE=allow`；Bitwarden 由 Play 商店安装（`com.android.vending`，packageSource=0），DSH Lite 由 Chrome/包安装器侧载（`com.android.packageinstaller`，packageSource=4）。现象：在系统“DSH Lite 屏幕读取”详情页把开关打开后，`enabled=1`、`Bound services` 包含 DSH Lite、`Binding/Crashed` 为空；**按一次返回离开详情页后 1 秒内**变为 `enabled=0`、服务列表为空、`Bound=0`，而 DSH Lite 进程（pid 8521）一直存活、未被杀。系统日志时间线：23:58:34.031 返回键 → 23:58:34.034 `VivoSubSettings` finish/onPause → 23:58:34.052 `A11yMonitor` 检测到无障碍设置变化 → 23:58:34.056 设置进程调用 `com.vivo.accessibility`。相反，用 adb 直接写 `enabled_accessibility_services` + `accessibility_enabled=1` 时服务可绑定并稳定保持 1–2 分钟（无人操作时），说明不是 DSH Lite 自身崩溃/主动关闭，而是 vivo 系统在离开设置页面/应用进入后台时清掉设置。该现象与公开报告 [vivo-a11y-clear-on-background](https://github.com/tiddlefox/vivo-a11y-clear-on-background)（vivo X200 Pro / OriginOS 5 / Android 15）高度吻合：报告称 vivo 的 WorkingStateManager/DelayGC 在应用进入后台时清空非白名单（侧载）App 的 `enabled_accessibility_services`，商店安装（如 Bitwarden）可保留；可用方案为商店白名单，或由持 `WRITE_SECURE_SETTINGS` 的常驻前台服务用 ContentObserver/高频 watchdog 回写。当前平板未查到该报告中的 `accessibility_report_black_names` 键或 `dgc_arg` 日志，故机制尚未在本机直接证实；但“侧载被清、商店安装保留、离开设置即清、进程存活”完全一致。DSH Lite 虽内置可选自动恢复（默认关闭，依赖 WSS），本机只看到 WSS 在 requested permissions，未确认已授予；且现有 keeper 线程在 `DshService` 内，引擎停止后也会停，不满足常驻 watchdog 需求。**结论：在该 ROM 上手动开启无法作为可靠方案；后续已验证现有自动恢复 + WSS 可规避，用户明确不需要独立保活（详见下条 2026-12-30）。** 未发布代码变更。
- **2026-12-30 最终结论（用户确认视为修复）**：在平板 iQOO Pad Pro 8.8（iPA2693 / DPD2653）与手机 vivo V2546A（均为 Android 17，DSH Lite 0.9.4）上完成 WSS + 自动恢复验证。两台设备均已 `pm grant com.dshlite.preview android.permission.WRITE_SECURE_SETTINGS`（用户 0 `granted=true`），在 DSH Lite 设置页开启“自动恢复无障碍”，启动引擎让 `DshService` 前台运行；模拟系统清空（`accessibility_enabled=0` 后清空列表）后，平板约 3 秒、手机约 1 秒自动恢复为 `accessibility_enabled=1` / 列表含 DSH Lite / `Bound=1`，之后保持。手动开启仍会被 vivo 在离开详情页或应用退到后台时清空（已单次返回复现），`ACCESS_RESTRICTED_SETTINGS=allow`，不是 App 崩溃；与 OriginOS working-set/DelayGC 清理侧载应用的公开报告高度吻合，具体内部机制未直接证实。**限制**：自动恢复由 `DshService` 的 5 秒循环驱动，只在引擎运行时生效；停引擎、划掉任务或强停 App 后需重新打开 DSH Lite 并启动引擎；用户明确不需要独立常驻保活，所以不修改 `AccessibilityKeeper`、不新增服务、不发新版本。`WRITE_SECURE_SETTINGS` 授权重启后保留；App 不会开机自启，重启后需打开 App/启动引擎。系统无障碍页开关可能短暂显示关闭，以实际绑定或手机操控为准；在系统设置关闭无障碍会被自动重新打开，需先在 DSH Lite 设置页关闭自动恢复。**0.9.4 仍为当前版本，APK 和 App 代码未变。**
- **0.10.0（2026-12-30）六项增强**：① 内置 DSH 从 0.4.0-rc.1 升级到 **0.4.0-rc.2**（Node/Ubuntu/PRoot 版本不变）；运行时移除 Node 头文件、文档与 `.map` source map（约 114 MB 未压缩），解压缓冲区 128→256 KB，以减小 APK 与首次解压量。② 新增用户数据 ZIP 备份/恢复：`DataBackup` 打包 `files/userdata`（dsh + workspace），通过 SAF 读写，记录符号链接和可执行位，拒绝路径穿越/未知条目/越界符号链接；恢复用 staging + 备份目录原子切换，失败保留旧数据；`UserData.ensureMigrated` 先调用 `DataBackup.recoverInterrupted`。③ 运行时独立更新：`RuntimeSpec` / `RuntimePack` 校验 manifest（schema 1、ABI、文件名、SHA-256、大小），`RuntimeInstaller` 维护 `files/runtime/active-manifest.json`，导入时从 ZIP 的 `rootfs` 条目解压到 staging、SHA 校验、原子切换并写入 active manifest，失败恢复旧 rootfs/manifest；导入的运行时在用户点击“重建运行时”前覆盖 APK 内置版本；Pack 格式为 `manifest.json` + `rootfs-<abi>.tar.xz`，生成脚本 `runtime/make-pack.sh`。④ vivo / iQOO Android 13+ 的 App 内引导：`DeviceHints` 在设置页显示说明并复制 ADB 命令；无障碍弹窗也提示自动恢复。⑤ 手机操控策略：`ControlPolicy` + `ControlPolicyActivity` 支持额外允许/禁止应用、仅允许清单模式（内置敏感应用始终禁止）、四类动作的逐次确认开关（默认全开）和审计日志导出 TXT；`SensitiveScreens` / `currentApp` / `openApp` 执行应用策略，`requireUserAllow` 按类别跳过弹窗但仍保留总开关、频率限制、敏感界面与审计；操控通知文案同步。⑥ 工程：lint 清理到 0 warnings；新增 6 个 JVM 单测（DeviceHints 2、RuntimeSpec 4）和 6 个仪器测试（ControlPolicy 2、DataBackup 2、RuntimePack 2）；CI 仍不运行仪器测试，需本地模拟器执行。版本号 0.10.0 / versionCode 20。
- **0.10.1（2026-12-30）数据事故修复**：用户报告 0.10.0 更新后旧会话消失。检查手机上的只读用户数据备份发现 `dsh/sessions/--root-workspace--/session-*/session.v4.jsonl.zstd` 和 5 个附件对象都是绝对符号链接，指向 `files/runtime/rootfs/root/.l2s/...`；而 `.l2s` 是 `DshService` 为 PRoot `--link2symlink` 设置的 `PROOT_L2S_DIR`，位于会被运行时替换删除的 rootfs 内。0.10.0 的 `RuntimeInstaller.commitBundled` / `installImported` 在切换时直接删除了旧 rootfs（包括 `.l2s`），故旧 userdata 链接变断链。修复：新增 `RuntimeL2s.preserve(oldRootfs, stagedRootfs)`，在删除旧 rootfs / 重命名前复制旧 `root/.l2s` 到新 rootfs 同一路径，旧 rootfs 保留到切换成功以便回滚；重建与导入运行时两条路径都调用。`DataBackup` 导出时识别 symlink 目标：目标在 userdata 内则保留（绝对路径改写为相对），目标存在但在外部则展开为实际文件 / 目录内容（`dereferencedSymlinks`），失效的外部链接跳过并计数（`skippedDanglingSymlinks`），避免生成 restore 会拒绝或无法恢复的绝对链接。设置页备份结果会提示展开 / 跳过数量。回归：`RuntimeL2sTest`（3 个 JVM 单测）、`DataBackupInstrumentedTest` 外部链接测试、`RuntimePackInstrumentedTest` 导入时保留 `.l2s` 并解引用旧链接。版本号 0.10.1 / versionCode 21。
- **0.10.0 事故复盘与测试缺口**：0.10.0 之前的升级测试只种了 `files/userdata` 下的普通文件并强制重新解压，证明的是“userdata 目录本身没被删”，没有覆盖 userdata 中指向 rootfs `.l2s` 的符号链接。`DataBackup` 只记录 symlink 文本、不包含外部目标内容；恢复又拒绝绝对链接，因此这种备份即使成功导出也不能完整恢复。0.10.0 的 Release 已标为 Prerelease；0.10.1 不能找回 0.10.0 已经删除的 `.l2s` 字节。手机端的只读 ZIP 仅包含两个会话的投影缓存与 5 张请求缓存 JPEG；完整日志 / 附件对象已缺失。该备份的本地副本和部分恢复报告保存在本机私有 `dsh-lite-build/`，不入公开仓库。**教训：跨目录硬链接 / 符号链接必须作为升级不变量测试；备份必须测试“删除外部目标后恢复”。**
- **0.11.0（2026-12-30）加密备份、日志轮转、Robolectric**：按用户指定只做三项。① `BackupCrypto`：可选口令备份（`.dshenc`），文件头 `DSHLITE-ENC` + version 1 + PBKDF2-HMAC-SHA256 迭代数 200000 + salt/iv 长度 + 16 字节 salt + 12 字节 nonce；整个 ZIP 用 AES-256-GCM 加密，文件头为 AAD；口令不保存，盐/IV 每次随机。`isEncrypted` 按魔数检测；`decryptFile` 在错误口令、篡改或截断时抛 `BackupPasswordException`，不进入 `DataBackup.restore`。设置页：备份弹窗三选一“加密备份（推荐）/ 明文 ZIP / 取消”；加密口令至少 8 字符并二次确认；恢复支持任意文件选择器，检测到加密则提示口令，错误口令提示重试且保留旧数据；旧版明文 ZIP 兼容。恢复确认弹窗已说明加密/明文风险。修改了 `DataBackup` 文档注释但没有改变格式 1。② `LogFiles` 统一上限与按行轮转：`dsh.log` 4 MB、`control.log` 2 MB、`accessibility.log` 2 MB、`extract.log` 1 MB；达到上限取尾部约半上限，跳过截断行，写入串行化；替换了 `DshService`、`ControlAudit`、`AccessibilityKeeper`、`DshAccessibilityService`、`RuntimeInstaller`、`MainActivity` 的分散写入。③ Robolectric 4.14.1：`testOptions.unitTests.isIncludeAndroidResources = true`，所有测试 JVM 的 `user.home` 指向 `app/build/robolectric-home`（避免主目录锁文件权限问题并隔离下载缓存）；`DshService.keepAwakeEnabled` 改为 internal 供测试。新增 `BackupCryptoTest`（4）、`LogFilesTest`（3）、`DshServiceRobolectricTest`（2），JVM 共 59；`DataBackupInstrumentedTest` 加加密往返与错误口令测试，仪器共 8。版本 0.11.0 / versionCode 22。
- **0.11.0 验证**：JVM 59 个全部通过（Robolectric 2 个通过）；仪器 8 个通过（模拟器 Android 15 x86_64，`ANDROID_SERIAL=emulator-5554`）；lint `No issues found`。模拟器 UI：加密导出（口令 `e2etest123`，`.dshenc` 头和 200000 迭代数核对）、错误口令提示重试且标记文件/会话未恢复、正确口令恢复标记文件与会话、旧版 `DSH-Lite-Login-Profile-Recovery.zip` 恢复凭据且原标记消失。发现并修复恢复选择器 MIME 过滤会让旧 ZIP 不可选的问题：移除 `EXTRA_MIME_TYPES`，仅 `*/*`，格式由 `DataBackup` 校验。
- **0.12.0（2026-12-30 晚上）按用户选择实现**：① 工作区 SAF 导入/导出：`WorkspaceFiles.importUris` 多文件导入、`uniqueFile` 以 `createNewFile()` 原子预留同名序号、失败清理部分文件；`exportWorkspace` 用 DocumentFile 在用户选择目录下新建 `dsh-lite-workspace-<stamp>` 文件夹，递归导出普通文件/目录并跳过符号链接；设置页按钮与进度 Toast，`workspaceOpRunning` 与 `isDataBusy` 防止与备份/恢复并发。② 分享入口：`ShareImportActivity`（Manifest 对 SEND/SEND_MULTIPLE + `*/*` 导出，透明无界面）把 EXTRA_TEXT/EXTRA_STREAM/clipData 写到 `workspace/Inbox`（文本为 `shared-yyyyMMdd-HHmmss.txt`），随后打开 MainActivity；调用 `UserData.ensureMigrated`。③ 备份预览/选择性恢复：`DataBackup.inspect` 读 manifest 并统计文件/目录、settingsFiles、workspaceFiles、sessionFiles、是否含凭据/profile/workspace；`RestoreScope` = ALL / SETTINGS_LOGIN / WORKSPACE；`restoreScoped` 选择性以当前根目录硬链接复制为 staging（失败则复制），删除所选范围后在 staging 中叠加备份条目，再 root 原子切换；删除改为不跟随符号链接的 `deleteTreeNoFollow`。SettingsUserData 恢复流程：明文先 inspect，加密先解口令再 inspect，然后显示自定义 ScrollView + RadioGroup 选择范围（修复长 message + setSingleChoiceItems 不显示选项的问题）；仅在 backup.settingsFiles>0 时显示仅登录/设置，仅在 workspaceFiles>0 时显示仅工作区，避免空范围清空当前数据。④ 运行时包签名：`RuntimeSignature` 内置 ECDSA P-256 公钥（SPKI SHA-256 `abaeb1c0...58005b1f`），`RuntimePack.open` 必须读取 `manifest.sig` 并对 manifest 原始字节做 SHA256withECDSA 验签，再解析/校验；0.12.0 起未签名/签名错误/不受信任包拒绝。私钥在本地 `dsh-lite-build/runtime-signing-key.pem`（WSL `~/.config/dsh-lite/runtime-signing-key.pem`），不入库；`runtime/make-pack.sh` 生成 ZIP 含 manifest.json + manifest.sig + rootfs，已重新生成两个签名 pack。⑤ 手机操控：`tap` 支持 text/view_id/content_desc，BFS 最多 2000 节点、仅可见节点、文本/描述精确优先再包含、view_id 精确或 `/id` 后缀，多个匹配报错；坐标仍从 bounds 中心，沿用原有确认/敏感拦截/审计。`input_text` 在 ACTION_SET_TEXT 失败后尝试 `pasteFallback`（临时剪贴板、ACTION_FOCUS + ACTION_PASTE、150ms 后恢复可读原剪贴板否则清空；确认框说明）。⑥ 设置页拆分：`SettingsActivity` 1969→约 1114 行；新增 `SettingsUserData.kt`（455 行）、`SettingsPermissions.kt`（430 行）、`SettingsLogs.kt`（78 行）同包扩展函数；相关字段/方法/常量改 internal；用户数据、权限无障碍、日志分别独立文件。⑦ CI：Build APK 的 build job 用 actions/cache@v4 缓存 runtime-out/arm64-v8a 与 x86_64，key `runtime-out-v1-${{ runner.os }}-${{ hashFiles('runtime/**') }}`，命中跳过运行时重建；新增 `scripts/emulator-smoke.sh`（adb install → 启动 → 循环等待 DshService isForeground=true 与 /proc/net/tcp 端口 0C08）和 `.github/workflows/emulator-smoke.yml`（release published / workflow_dispatch tag，下载 x86_64 Release APK，android-emulator-runner API 35 google_apis x86_64）。版本 0.12.0 / versionCode 23。
- **0.12.0 验证**：JVM 63 个全过（新增 RuntimeSignatureTest 4 个，其中生产 arm64 manifest+sig fixture 用内置公钥验签通过）；仪器 13 个全过（新增 DataBackup 选择性恢复、WorkspaceFiles 导入/分享文本/分享文件、RuntimePack 未签名拒绝，签名 pack 用临时 EC key 测试）；lint No issues found。模拟器 UI：工作区导入 test 文件写入 `workspace/workspace-import-test.txt`；分享文本通过 `am start SEND` 写入 `workspace/Inbox/shared-20261230-200751.txt`；导出工作区在 `/sdcard/Download/Dsh-export-test/dsh-lite-workspace-20261230-200936` 生成并包含 `Inbox/shared-...txt` 与导入文件；备份预览显示“文件 10、目录 10、登录/设置 6、工作区 0、会话 1”，单选范围可见，执行仅登录与设置后工作区仍保留 Inbox/导入文件。签名 runtime pack 用 openssl 验证两 ABI 均 Verified OK。本地卸载后全新安装 release x64，用 `scripts/emulator-smoke.sh` 71.2 秒通过（Android 15 x86_64 硬件加速模拟器；DshService 前台且 127.0.0.1:3080 监听）。
- **0.12.0 CI 最终状态（2026-12-30 21:30–21:33）**：Build APK run `52760169430` 成功（version-check / unit-test / lint / build；`Build bundled runtimes (arm64 + x86_64)` 命中缓存 skipped）；Pages run `52760167646` 成功；Emulator Smoke run `52760172834` 在 2 分 34 秒内成功（KVM step 后 `/dev/kvm` 为 `crw-rw-rw- root kvm`；日志 Emulator booted、install Success、`isForeground=true`、端口 3080 监听）。此前托管烟测失败的根因是 GitHub-hosted runner 的 `/dev/kvm` 默认不属于 runner 用户，action 退化到 TCG，并非 runner 完全没有 KVM；workflow 已按 action 文档添加 udev 规则（MODE=0666、static_node=kvm + udevadm reload/trigger）修复。
- **0.12.1（2026-12-30 晚，安全加固）**：新增 `WebViewSecurity.kt`：`newBridgeToken()` 用 `SecureRandom` 生成 32 字节并转 64 位十六进制；`bridgeTokenMatches()` 用 `MessageDigest.isEqual`；`isDshUiUrl()` 只接受 `http://127.0.0.1:<enginePort>`（scheme、host、port 精确，拒绝 userinfo 与无效端口）。`MainActivity`：每个 WebView 会话持有随机 `bridgeToken`；`onPageFinished` 只在精确 origin 注入 `monitor.js`，并用 `(function(bridgeToken){ ... })(token)` 闭包包装；`shouldOverrideUrlLoading` 只放行精确 origin，外部主 frame 交给系统浏览器，非主 frame 保持原行为（由 token 保护 bridge）；`refreshUi` 加载 `EngineState.url` 前校验，不符合 origin 时拒绝并置错误；`fetchBlobChunked` 的 `appendBlobChunk` / `finishBlob` / `failBlob` 都带 token；`DownloadBridge` 与 `ThemeBridge` 所有方法先校验 token，缺失/错误静默拒绝（参数改为可空避免恶意 JS 缺参异常）；`monitor.js` 的 `setDark(bridgeToken, dark)` 已同步。未迁移到 `WebViewCompat.addWebMessageListener`，未改第三方 Cookie / mixed content 设置（用户本次只选前两项加固）。
- **0.12.1 验证**：JVM 67 个全过（新增 `WebViewSecurityTest` 4 个：精确 origin 接受与拒绝、畸形 URL / 无效端口、token 随机十六进制、精确匹配）；仪器 13 个全过；lint `No issues found`。调试构建 Android 15 x86_64 模拟器真实 UI：DSH WebView 正常加载（Preview Notice）；通过 CDP 捕获 monitor 传入的主题 bridge token，为 64 位十六进制且不在任何 window 全局；无 token 的 `appendBlobChunk` 返回 false；带有效 token 的主题切换能改变系统状态栏，证明注入包装与 native 校验联通。release x64 卸载后全新安装，经 `scripts/emulator-smoke.sh` 91.4 秒通过（DshService 前台 + 3080 端口监听）；release WebView 实际加载 DSH Preview Notice，截图 `dsh-lite-build/emu-0121-release.png`。`aapt2` 确认 versionCode 24 / versionName 0.12.1 / targetSdk 28 / 无 debuggable，签名不变；arm64 APK 180,815,786 bytes、x64 APK 190,494,215 bytes。
- **0.13.0（2027-01-02）l2s 持久化 / 导出收紧 / 发布校验和**：删除 `RuntimeL2s.kt`，新增 `L2sStore.kt`：`PROOT_L2S_DIR` 改为 `files/userdata/l2s`；`prepare()` 先确保持久目录，再迁移旧 `rootfs/root/.l2s`（复制链式存储、重写 userdata 与当前 rootfs 中绝对链接、验证无残留后删除旧目录）。userdata 扫描严格（失败即中止），rootfs 扫描忽略 PRoot bind 占位目录（如 `rootfs/system` 权限 000）的不可读错误，避免阻断引擎。`DshService` 在 `UserData.ensureMigrated` 后调用 `L2sStore.prepare` 并设置新 `PROOT_L2S_DIR`；`RuntimeInstaller` 在重建/导入切换前调用 `UserData.ensureMigrated` + `L2sStore.prepare`，移除 `RuntimeL2s.preserve` 调用。`DataBackup` 的内部链接判定从整个 userdata 改为当前导出根（`dsh` 或 `workspace`），因此 `files/userdata/l2s` 目标会展开为普通文件；根内相对链接保持原行为。`SettingsActivity` 改为 `exported=false`；新增 `scripts/release_checksums.py` 生成发布用 `SHA256SUMS`（APK + 已签名运行时包）。
- **0.13.1（2027-01-02）l2s 回归修复 + PRoot 升级**：用户真机（vivo V2546A / Android 17，0.13.0）反馈旧会话消失。先通过设置页导出临时明文 ZIP（本地私有 `dsh-lite-build/phone-0130-backup.zip`，手机副本已删除）：5 个会话字节（2 个空会话）与投影缓存都在，21 个 l2s 链接全部展开、无断链；`workspace.json` 只剩升级后新会话 ID。根因是 0.13.0 的集中 `PROOT_L2S_DIR=files/userdata/l2s` 位于 rootfs 与所有 bind 挂载之外：模拟器用真实备份数据复现，普通文件会话可列出，改成指向集中 l2s 的 fakelink 后立即消失；直接用 App 自带 PRoot 验证 fakelink 的 `lstat` 仍显示普通文件/818743 字节，但 `head` 返回 `No such file or directory`。0.13.1 重写 `L2sStore`：启动/运行时切换前，把指向旧 `rootfs/root/.l2s` 或集中 `files/userdata/l2s` 的可见符号链接用宿主解析出的最终字节原子实体化为普通文件，再删除旧存储；`DshService` 不再设置 `PROOT_L2S_DIR`，之后 PRoot 默认把 l2s 中间/最终文件放在原文件同目录（userdata bind 内），与 rootfs 替换解耦。`RuntimeInstaller` 仍在切换前调用同一迁移。备份保留同根内 PRoot 默认 l2s 链（用户链接 + 中间链接 + 最终文件）。PRoot 固定版本从下架的 5.1.107.106 升级到 5.1.107.107，更新两个 deb 的 SHA-256；本地重建两个 ABI 运行时并由原 ECDSA 密钥重签，runtime 不再创建 `root/.l2s` 占位目录。
- **0.13.1 验证（2027-01-02）**：JVM 70 个（本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例跳过，Linux CI 运行）、仪器测试 17 个（模拟器，0 失败 0 跳过）、lint `No issues found`。模拟器真实 0.13.0 → 0.13.1 覆盖升级（`adb install -r`，未卸载）：0.13.0 侧栏只有普通文件会话，缺失集中 l2s fakelink 会话；升级后 `extract.log` 记录 `l2s materialized for PRoot: links=4 storesRemoved=2 skipped=0 remaining=0`，随后重新解压新运行时；会话文件变为普通文件、zstd 魔数可读，PRoot 进程环境无 `PROOT_L2S_DIR`，侧栏“未分组”恢复两个旧会话。另验证：同目录 fakelink 重启后能被 DSH 列出；删除 `.complete` 强制重解压运行时后同目录 l2s 链与会话仍在；release x64 全新安装 38.2 秒到 DshService 前台 + 3080 监听（手动轮询，不含脚本 20 秒预等待）。两个运行时包用原 ECDSA 密钥重签、用 App 公钥 `openssl` 验证 `Verified OK`；APK 证书 SHA-256 仍为 `15756aaf...94fae`。CI：Build APK run `53248578236` 成功（version-check / unit-test / lint / build；runtime 缓存未命中，`Build bundled runtimes` 实际执行并成功），Pages run `53248577022` 成功。Release v0.13.1 已发布（Latest，非 Pre-release，5 资产，tag 指向 `01d23b4`）；Release 自动触发的 Emulator Smoke run `53250027796` 在 2 分 35 秒通过。
- **0.13.2 验证（2027-01-02）**：JVM 单测 85 个（本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例按宿主能力跳过）；仪器测试 17 个（本地 Android 15 x86_64 模拟器，`ANDROID_SERIAL=emulator-5554`，0 失败 0 跳过）；Android Lint 0 errors / 0 warnings。模拟器真实 UI：修复按钮预览显示将挂回 2 个会话，跳过已归档 / 已归属 / 空会话各 1 个；应用并重启后 `workspace.json` 写入两个会话 ID、生成 `workspace.json.bak-...`，约 8 秒引擎恢复 ready，侧栏两个会话回到 `workspace` 组且“未分组”消失（单测断言只改归属，不碰会话日志、标题与归档状态）。项目页实测：新建 `test-project`、导入 `proj-import.txt`、重命名 `test-renamed` 后文件保留；手工加入 DSH Workspace 记录（模拟官方添加）后项目页显示“DSH Workspace：Test Project”并拒绝目录重命名；DSH 侧栏出现 Test Project，并从该嵌套路径新建会话，会话 header `cwd=/root/workspace/projects/test-renamed`。只读存储页显示 rootfs / 残留 / 日志 / 缓存 / WebView / dsh / workspace / projects / 旧集中式 `.l2s` / 设备空间与跳过计数，页面未修改文件。PRoot 回归脚本已在本地（WSL 调用 Windows adb 的路径适配包装）通过：PRoot 读取 fixture 字节一致，真实 DSH 侧栏 session action 标记 4→6；移除 `.credentials.yaml` 的模拟无登录场景下侧栏仍可用。CI：Build APK run `53282840629` 成功（version-check / unit-test / lint / build；runtime 缓存命中）；Pages run `53282839029` 成功；PRoot Regression run `53282840544` 成功（约 4 分 55 秒，API 35 `google_apis`；API 30 AOSP WebView 渲染空白且 uiautomator 无 DOM，诊断 run `53281664164`）；Release `v0.13.2` 已发布（Latest，非 Pre-release，5 资产）；Release 自动触发的 Emulator Smoke run `53283648894` 在 2 分 11 秒通过。
- **未分组会话归属工具（0.13.1 后续）**：DSH 0.4.0-rc.2 的 UI 只允许同一 workspace 内排序，没有把已有会话移到另一个 workspace 的 API。`docs/repair-workspace.mjs` 可在 DSH 右侧终端以 Node 运行：读取会话头 `cwd`，把未归档、非空、未归属任何 workspace 的会话挂到匹配的 workspace；跳过空会话和归档会话，原子写 `workspace.json` 并保留 `.bak-<时间戳>`，不改会话日志/标题。模拟器验证：两条旧会话从 Un-grouped 移入 workspace，设置页“重启”后仍生效。
- **0.13.0 CI 最终状态（2027-01-02 11:32–11:40 +08）**：Build APK run `53242506958` 成功（version-check / unit-test / lint / build；runtime 缓存命中，`Build bundled runtimes` skipped）；Pages run `53242505527` 成功；Release v0.13.0（tag 指向 `1fbb016`）发布自动触发的 Emulator Smoke run `53243088092` 成功（smoke job 2 分 34 秒；KVM + DshService `isForeground=true` + 3080 监听）。Release 已发布为 Latest（非 Pre-release），5 个资产：两个 APK、两个已签名 runtime pack 与 `SHA256SUMS`。
- **0.13.0 构建注意（已在 0.13.1 解决）**：0.13.0 发布时 Termux 已下架 `proot 5.1.107.106`，干净缓存的 `runtime/build-runtime.sh` 会 404，当时为保留 runtime 缓存把 `runtime/README.md` 临时恢复为 0.10.1 历史说明，CI 依赖旧 `runtime-out` 缓存。0.13.1 已把 `PROOT_VERSION` 升到 `5.1.107.107`、更新两个 deb 的 SHA-256、重建并重签两个 ABI 运行时，且更新 `runtime/README.md`；CI runtime 缓存 key 随 `runtime/**` 变化，必须从零重建。
- **任务划掉仍显示通知（0.9.3）**：用户反馈手动划掉最近任务后仍出现“DSH 运行中”通知、但以为服务已停。原因：`DshService` 没有 `android:stopWithTask="true"`、没有 `onTaskRemoved`，前台服务不随任务移除而停止（Android 默认行为），引擎/通知会继续；这不是自动重启。0.9.3 改为划掉任务即停止引擎并清通知（见生命周期一节）。
- **自动恢复无障碍（0.9.1，默认关闭）**：`AccessibilityKeeper` + `KeeperPlan`，偏好键 `a11y_auto_restore`（DataPermissions.PREFS，默认 false）。仅当已授予 `WRITE_SECURE_SETTINGS` 且开关开启时生效：系统把本服务从 `enabled_accessibility_services` 删除 → ADD 写回完整组件名并设 `accessibility_enabled=1`；仍在列表但超过 10 秒未连接 → REBIND（移除、等 1 秒、写回并置 enabled=1）；连续写退避 5s→10min，服务稳定 60s 后清零；写回内容保留其他无障碍服务，兼容短格式条目。触发点：MainActivity.onCreate、SettingsActivity.onResume、DshService 每 5 秒循环。结果写入 `files/logs/accessibility.log`（`keeper: ...`）。**开启后用户在系统设置里关闭“屏幕读取”也会被自动重新打开**，必须在 DSH Lite 设置页关闭自动恢复；强制停止后系统清除无障碍，重新打开 DSH Lite 才恢复。未授予权限时不影响原有行为。
- 权限与 Shizuku：清单声明 `WRITE_SECURE_SETTINGS`（受保护权限）与 `moe.shizuku.manager.permission.API_V23`，并注册 `rikka.shizuku.ShizukuProvider`；依赖 `dev.rikka.shizuku:api/provider:13.1.5`。设置页“自动恢复无障碍”弹窗可复制 `adb shell pm grant com.dshlite.preview android.permission.WRITE_SECURE_SETTINGS`；或点“通过 Shizuku 授予”：`ShizukuGrant` 请求 Shizuku 权限，绑定 `SecureSettingsGrantService`（Shizuku UserService，shell/root 进程，AIDL `ISecureSettingsGrant`），执行 `pm grant --user <id> <本包> WRITE_SECURE_SETTINGS`，调用前校验 caller UID 与包名。Shizuku 未运行时应用不崩溃，回退显示 ADB 命令。手机操控本身不依赖 Shizuku。
- 悬浮确认窗：`SYSTEM_ALERT_WINDOW`，用于在操控其他应用时显示确认弹窗。

- **应用内更新（0.13.3）**：新增 `REQUEST_INSTALL_PACKAGES`（特殊访问“安装未知应用”，不是运行时危险权限）用于 `PackageInstaller` 会话安装；`UpdateDownloadService` 与 `UpdateInstallReceiver` 均 `exported=false`，安装 `PendingIntent` 指向显式包内的非导出 receiver。正式构建清单固定为 `https://maizioo123.github.io/dsh-lite-android/update.json`；APK 只接受 HTTPS，且 host/path 属于 `github.com/MaizioO123/dsh-lite-android/releases/download/` 或 `maizioo123.github.io/dsh-lite-android/`。仅 debuggable 构建可用私有 SharedPreferences `dsh_update_debug` 的 `manifest_url` 指定 `127.0.0.1 / localhost / 10.0.2.2` 的 http(s) 开发清单与 APK 地址；release 忽略该覆盖。检查只发匿名 GET，不带账号 / 会话 / 设备标识。下载文件只写入 `cacheDir/updates`，文件名由清单解析校验（安全 `.apk` 名、不接受路径分隔符），下载前校验大小（0, 512 MB]、SHA-256 为 64 位 hex 并检查可用空间 `size*2+32MB`。安装前复核本机当前版本、SHA-256、APK 包名、versionCode 与签名证书；系统安装确认不可绕过，状态回调只处理确认 Intent 与清理/保留缓存，不执行静默安装。下载取消 / 失败会删除 `.part`；系统安装取消 / 失败保留已校验安装包但不自动重试。

### 手机操控

- **总开关**：默认关闭，仅存内存，App 进程重启后自动复位关闭；开启前校验无障碍与悬浮窗已授权；开启时显示常驻通知（紧急停止按钮）。
- **每次确认**：截图/动作均弹原生悬浮确认窗（允许本次 / 拒绝 / 紧急停止），60 秒未确认自动拒绝；确认内容包含当前应用与具体操作。
- **频率限制**：10 秒内最多 12 次动作。
- **敏感拦截**：系统设置、权限控制器、安装器、SystemUI、常见银行/支付/验证器应用；界面文本含支付/密码/验证码/转账等关键词；含密码框的界面；**禁止操控 DSH Lite 自身界面**。密码框不返回文本。
- **审计**：所有读屏/截图/动作与确认结果写入 `files/logs/control.log`，设置页可查看/复制/分享。
- **紧急停止**：总开关通知的“紧急停止”与确认框的“紧急停止”都会拒绝挂起确认、关闭总开关、移除通知。
- 已知安全边界：UI 文本/屏幕内容来自不可信应用；重要确认只走原生界面；但模型仍可能被恶意屏幕内容诱导，请不要在开启总开关时处理不可信页面或敏感账户。

### DSH 自身权限（与电脑一致）

- `SandboxSupport.probe()` 以子进程执行内置 `landlock-run --probe`：Android 16 GKI 内核启用 Landlock 且 Android 16 seccomp 放行时探测成功；Android 15 及更早的探测进程会被 seccomp 用 SIGSYS 结束（exit 159，不影响 App），此时回退 `danger-full-access`。`dsh.log` 记录 `sandbox: landlock=... detail=... permissionMode=...`，设置页显示可用 / 不可用。
- 可用时 `DSH_PERMISSION_MODE=workspace-write`，不可用时 `danger-full-access`；web patch 覆盖 `approval.policy=ask`，并将 `sandbox-policy.workspaceRoot` 与 `working-directory.defaultDirectory` 设为 `/root/workspace`。可用时权限预设暴露 read-only / workspace-write / danger-full-access（均 approval=ask）；不可用时只暴露 danger-full-access，避免选择必然失败的受限模式。
- PRoot 下不能直接用 DSH 自带的 Landlock 档：它只授权访客根 `/`、`/tmp` 与工作区，但 PRoot 实际 `execve` 的是 `nativeLibraryDir` 里的 `PROOT_LOADER`（真实路径在授权根之外），会 `exec failed: Permission denied`（exit 125）；且 `/dev`、`/proc`、`/sys` 等 PRoot 绑定也不在访客根内。
- 0.9.0 增加自定义 runner `/opt/dsh-lite/bin/sandbox-runner`（每次引擎启动由 `DshService.writeSandboxRunner` 生成）：解析 DSH 传入的 bwrap 兼容 profile（`--ro-bind` / `--dev` / `--proc` / `--tmpfs` / `--bind` / `--unshare-pid` / `--die-with-parent`），转换为内置 `landlock-run` 的 `--ro` / `--rw`；未识别参数失败关闭并输出 `dsh-lite-sandbox:`。额外授权访客 `/.dsh-lite-native`（`DshService` 将 `nativeLibraryDir` 绑到此处，供 Landlock 覆盖 `PROOT_LOADER`）、`/dev`、`/proc`、`/sys`、按存在的 `/system` `/apex` `/dev/ptmx` `/dev/pts`、`/root/workspace`、`/dev/null`；`workspace-write` 时由 `--bind` 得到工作区可写、`--tmpfs /tmp` 得到 `/tmp` 可写，read-only 时二者只读。**不**授权 `/root/.dsh`，所以沙盒内 bash 读不到凭据 / 会话（DSH 自身文件读取工具仍可读）。
- 沙盒只是文件写入限制（与 DSH 上游 Landlock 档能力一致），没有网络、PID、挂载或进程可见性隔离；界面文案不得说成完整隔离。
- 用户真机反馈（0.3.0 后）：审批流程可用，行为与电脑类似——选择“完全访问”时不会弹审批，带 `ask` 的模式才弹。
- 旧会话若持久化了旧策略，需要在会话权限选择器切换一次或新建会话。

## 7. 构建、测试与发布检查

### 本地检查（发版前必须）

```bash
python3 scripts/check_version.py
./gradlew :app:testArm64DebugUnitTest --stacktrace --no-daemon
./gradlew :app:lintArm64Debug --stacktrace --no-daemon
./gradlew :app:connectedX64DebugAndroidTest --stacktrace --no-daemon   # 需要 x86_64 模拟器
```

- JVM 单元测试（93 个，Linux CI 运行；本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例按宿主能力跳过）：在 0.13.2 的 85 个基础上新增 `UpdateManifestTest`（5：清单解析、畸形清单拒绝、版本 / ABI / URL 评估、域名与本地调试白名单、24 小时节流与 4 小时失败重试）与 `UpdatePrefsTest`（3：自动检查默认值与持久化、检查时间与跳过版本、下载状态与待安装标志一起清理）；0.13.2 新增的 `WorkspaceRepairTest`（6）、`ProjectsTest`（5）、`StorageReportTest`（4）继续保留，`L2sStoreTest` 仍为 5 个。Robolectric 4.14.1 的下载锁与缓存被重定向到 `app/build/robolectric-home`（测试 JVM 的 `user.home`），不依赖用户主目录写权限。
- 仪器测试（19 个，AndroidX Test / `connectedX64DebugAndroidTest`；2027-01-02 在本地 Android 15 x86_64 模拟器重跑 19 / 19 通过，0 跳过）：`ControlPolicyInstrumentedTest`（2）、`DataBackupInstrumentedTest`（7，含加密往返、错误口令、选择性恢复、持久 l2s 展开与同根 PRoot l2s 链）、`L2sStoreInstrumentedTest`（2，符号链接迁移、不可读 bind 占位目录）、`RuntimePackInstrumentedTest`（3，导入前迁移旧 l2s、签名与未签名拒绝）、`WorkspaceFilesInstrumentedTest`（3，导入不覆盖、分享文本、分享文件）、`UpdateInstallerInstrumentedTest`（2，检查当前已安装 APK 的包名 / versionCode / 签名，拒绝非 APK 文件）。CI 的 build.yml 不运行仪器测试，需要在本地模拟器执行；运行前务必设置 `ANDROID_SERIAL=emulator-5554`，否则 Gradle 会把其他已连接设备也纳入并卸载其上的 App。
- Android Lint：`abortOnError = true`；禁用 `ExpiredTargetSdkVersion`（targetSdk 28 有意选择）、`GradleDependency` / `AndroidGradlePluginVersion`（本地 SDK/AGP 工具链有意固定）；当前 **0 errors / 0 warnings**。
- 版本一致性：`app/build.gradle.kts` 的 `versionName` 必须与 README 当前版本、docs 版本、CHANGELOG 条目、安装包文件名一致；`scripts/check_version.py` 还会校验 `versionCode` 与 `docs/update.json`（schema 1、版本、Release tag / download URL、ABI 文件名、正整数大小、64 位小写 SHA-256），清单由 `scripts/update_manifest.py` 从最终 release APK 计算生成。不要手填 APK 大小或哈希。

### 构建 APK

```bash
bash runtime/build-runtime.sh arm64-v8a x86_64   # Linux / WSL
bash runtime/install-assets.sh
bash runtime/make-pack.sh
./gradlew :app:assembleArm64Debug :app:assembleX64Debug
```

运行时资产不进 Git；产物在 `app/build/outputs/apk/<flavor>/debug/`。签名密钥不进仓库，本地用 `app/keystore.properties`（gitignore）。

### CI（.github/workflows/build.yml）

- `version-check`（python3 脚本）
- `unit-test`（`testArm64DebugUnitTest`，上传测试报告）
- `lint`（`lintArm64Debug`，上传 lint 报告）
- `build`（`needs` 上面三项全部通过；重新构建运行时、编译两个 ABI、上传 `dsh-lite-debug-apks`）
- Actions 均已使用 Node 24 版本：checkout@v7、setup-java@v6、setup-node@v7、setup-gradle@v6、upload-artifact@v7。

### CI（.github/workflows/prroot-regression.yml 与 emulator-smoke.yml）

- `PRoot Regression`（0.13.2 新增）在 push 到 `main`/`master`（仅 `app/src/**`、`app/build.gradle.kts`、`runtime/**`、回归脚本 / fixture、workflow 文件变化时）或手动触发：恢复 / 构建运行时缓存，编译 x86_64 debug APK，在 API 35 `google_apis` x86_64 模拟器（KVM）里运行 `scripts/prroot-regression-emulator.sh <apk>`。API 30 AOSP 镜像的 WebView 把 DSH UI 渲染成空白且 uiautomator 只暴露 WebView 节点（CI run `53281664164` 诊断），因此 UI 回归固定在 API 35。
- 回归脚本（[scripts/prroot-regression-emulator.sh](../scripts/prroot-regression-emulator.sh)）只在模拟器运行，带 `adb root` 守卫；fixture 在 [scripts/fixtures](../scripts/fixtures/README.md)。流程：记录侧栏基线 → 停引擎 → 把合成 DSH 会话日志布置成同目录 PRoot fakelink 链（可见链接 → `.l2s` 中间链接 → `.l2s` 最终文件）并加入 `workspace.json` → 用 App 自带 `libproot.so` 在 guest 中 `cat` 整份日志并与 fixture 逐字节比对 → 重启 App → 真实 DSH 侧栏会话数必须增加。`adb root`、UID / SELinux context 复用与清理（恢复原 `workspace.json`、删除 fixture）都在脚本内完成。
- `Emulator Smoke`（Release 发布触发）保持原有 API 30 release APK 引擎烟测（安装、引擎前台 / 3080 监听），不追加 UI 回归（API 30 AOSP WebView 渲染空白且不暴露 DOM）。PRoot 回归由独立的 `PRoot Regression` workflow 覆盖 debug x64；release 场景已在本地 API 35 验证。

### 发版清单

1. 确定新版本号；改 `app/build.gradle.kts` 的 `versionCode` / `versionName`。
2. 更新 `README.md` 当前版本、安装文件名、功能与限制；`docs/index.html` 版本与安装文件名；`CHANGELOG.md` 新条目。
3. 生成 `release-notes-vX.md`（本目录外：`dsh-lite-build/`）；更新清单的 `releaseNotes` 用简短纯文本（可复用的 `update-notes-vX.txt`）。
4. 跑版本检查、单元测试、lint；构建 arm64 + x64 release 与 debug；本地冒烟（至少启动/引擎/关键功能）。应用内更新必须在模拟器用“旧 versionCode debug APK + 本地测试清单 + 新 versionCode 测试 APK”走完检查 → 下载校验 → 权限 → 系统确认 → 实际升级；release 的线上清单路径另做一次手动检查。
5. 更新 `deliverables/dsh-lite/`（两个 APK 改成 `DSH-Lite-<version>-<arm64|x86_64>.apk`、README、新截图），删除旧版 APK；运行时 ZIP 未变时保留。
6. 用交付/暂存目录中的正式 APK 与 `update-notes-vX.txt` 运行 `scripts/update_manifest.py` 生成 `docs/update.json`，再运行 `scripts/check_version.py` 与 `scripts/release_checksums.py`；用 `aapt2` / `apksigner` 核对版本、非 debuggable 与证书。
7. 同步源码到发布暂存（排除 build / runtime assets / keystore / local.properties），commit、push `main`；等 `Build APK`、`Pages`、`PRoot Regression` 全部 job 通过。首次引入更新器（0.13.3）时旧客户端没有更新器，清单与 Release 同批发布不会触发下载；之后发版应先把 Release 资产上传并确认可下载，再部署包含新 `docs/update.json` 的 Pages，避免客户端看到新版本却下载 404。
8. `gh release create vX <两个 APK> <两个运行时 ZIP> <SHA256SUMS> --target main --title ... --notes-file ... --latest`；确认 5 个资产上传完成，等待 Release 自动触发的 `Emulator Smoke` 通过。
9. 确认 Pages 上的 `update.json` 与 Release 资产 URL 可访问；把 CI / Release run ID 与最终验证记录补进 README、CHANGELOG、DEVELOPMENT、交付 README、release notes 与 HANDOFF，docs-only 提交推送（只重新触发 Build APK / Pages）。
10. 通知用户覆盖安装（数据保留并自动迁移）；应用内更新只会在已安装 0.13.3 或更高版本后生效。

## 8. 已知限制

- 无障碍树对原生控件应用正常，但 WebView 内部页面可能只暴露一个 WebView 节点（实测 DSH 官方 UI 与测试页读不到 DOM 文本）。
- 截图需要 Android 11+；`FLAG_SECURE` 窗口会被系统拒绝/遮挡；截图测试中首次偶发系统错误，已加一次重试。
- 敏感应用/关键词拦截可能误伤（聊天内容含“支付”“转账”等）；被拦截时需用户手动操作。`input_text` 依赖目标输入框支持 `ACTION_SET_TEXT`。
- 悬浮确认窗未授权时截图/动作无法执行（只读 ui_dump/current_app 仍可用）。
- 手机操控总开关不持久化；App 进程被杀后自动关闭；部分 ROM 划掉任务会杀进程，不会自动重启引擎。
- 自动重启每次手动启动只尝试一次；厂商 ROM 后台策略差异大，WakeLock 不能保证不被杀。
- 下载不支持断点续传；Blob/Data URL 准备阶段无通知进度/取消。
- 应用内更新（0.13.3）只覆盖 APK，不包含运行时 rootfs；依赖 GitHub Pages 与 GitHub Releases 可达，无镜像 / 代理 / 增量补丁 / 断点续传 / 测试版通道。每次下载完整 APK（0.13.3 约 173.58 MiB arm64 / 182.80 MiB x86_64），下载前要求 `size*2+32MB` 可用空间；清单与 APK 地址在正式版中必须为 HTTPS 且属于白名单域名。签名必须与当前安装一致且只能升级到更高 versionCode；系统确认和“安装未知应用”授权始终保留，部分 ROM 可能再弹 Play Protect / 风险提示。0.13.2 及更早版本需手动安装 0.13.3 一次。
- 手机端布局依赖官方 Web UI 自适应；壳层处理键盘/旋转/主题同步/安全区。
- Android System WebView 版本：CI 的 API 30 AOSP 镜像（无 Play Store 更新）上 DSH 页面渲染为空白，uiautomator 只暴露 WebView 节点（run `53281664164` 诊断）；UI 回归固定使用 API 35 `google_apis` 模拟器。真机需保持 Android System WebView 更新。
- 联系人必须关键词；短信/通话/日历限制天数条数；定位仅前台单次；通知/相册/共享文件等只读与范围限制见上表。
- 运行时约 1.2–1.3 GB，首次启动需要约 2 GB 可用空间；0.13.3 release APK 约 173.58 MiB（arm64）/ 182.80 MiB（x86_64），相比 0.9.4 约减小 13 MB（Node 头文件、文档与 source map 裁剪）。
- 运行时更新包只替换 rootfs；PRoot 原生库仍随 APK；导入版本在“重建运行时”前覆盖内置版本。0.12.0 起只接受 schema 1、匹配 ABI、带有效 `manifest.sig`（ECDSA P-256 / SHA-256，App 内置公钥）且 rootfs SHA-256/大小校验通过的包；0.11.0 及更早的未签名包会被拒绝。0.10.1 起导入前保留旧 rootfs 的 `root/.l2s`；旧版本 0.10.0 不保留，这是会话丢失的根因。
- 用户数据恢复支持格式 1 的明文 ZIP 与 `.dshenc`；恢复全部或所选范围（SETTINGS_LOGIN 仅 `.credentials.yaml`、`.anonymous-user-id`、`profiles/`；WORKSPACE 仅 `workspace/`）。选择性恢复以当前数据硬链接为底、叠加所选范围后原子切换，未选数据保留；绝对或越界符号链接被拒绝。加密备份口令至少 8 个字符且不保存，忘记口令无法恢复；错误口令、密文篡改或截断会被 GCM 拒绝且不改动当前数据。仅当备份里存在设置文件/工作区文件时才显示对应范围，避免用空范围清空当前数据。旧版 0.10.0 生成且含绝对 `.l2s` 链接的备份仍会被拒绝。
- 工作区导入不覆盖同名文件，自动追加 `-1`…；导出只处理普通文件/目录并跳过符号链接，无法导出工作区外的链接目标。分享入口固定写入 `workspace/Inbox`，文本为 UTF-8 `.txt`，文件保留显示名并自动重名；分享目标由系统分享菜单或显式 Intent 触发，不执行导入文件。SAF 导出需要目录提供者允许写操作。
- 手机操控 `tap` 按文本/id 定位仅在当前活动窗口无障碍树中查找（最多 2000 个节点，只选可见节点）；文本/描述精确优先、无精确时唯一包含，多个匹配报错；`view_id` 精确或 `/id` 后缀。`input_text` 的剪贴板兜底可能无法读取原剪贴板（Android 10+ 后台限制），此时会清空剪贴板，确认框已说明；若目标也不支持 ACTION_PASTE 仍需用户手动输入。
- V2 操控已在用户 arm64 真机（vivo OriginOS 7）验证正常；用户反馈无障碍“启用马上变未启用、退出后实际又启用”。0.8.2 加入全/短格式兼容，并改为同时参考 `AccessibilityManager` 已启用列表与实际连接状态；用户在 0.8.2 后确认“现在可以了”，但**当时归因于“短格式误判”证据不足**：后续对照 vivo 的 DSH Go 问题（#1451 Android 16、#1329 Android 15），系统保存的是完整格式；真正修复原因更可能是旧的“只读设置列表”逻辑误报（或系统时序），仍需用户提供无障碍诊断原文确认。短格式兼容保留为防御性处理。
- 沙盒隔离：0.9.0 实现 Landlock 探测 + 自定义 PRoot runner；在 WSL（内核 6.18，Landlock 可用）用真实 rootfs + PRoot + 显式 loader 授权验证：workspace-write 下工作区写入成功，工作区外与 `/root/.dsh` 写入被拒，`/proc`、`/dev/urandom` 可读，Node crypto 可运行；read-only 下工作区与 `/tmp` 写入被拒、工作区可读；未授权 loader 时复现 `exec failed: Permission denied`，加入后通过。Android 15 模拟器只验证了探测失败（SIGSYS exit 159）→ 自动回退 `danger-full-access`，App 未崩溃；**2026-12-29 用户 vivo 真机 dsh.log 显示 `sandbox: landlock=available (landlock: fully enforced); permissionMode=workspace-write`，沙盒探测与默认启动模式已在真机生效**；实际 bash 写入隔离与文件工具测试待补证。
- 无障碍自动恢复：0.9.1 在 Android 15 x86_64 模拟器实测——先 `pm grant WRITE_SECURE_SETTINGS` 并在设置页开启自动恢复；`am force-stop` 后系统把 `enabled_accessibility_services` 清成 null、`accessibility_enabled=0`；重新打开 DSH Lite 后 keeper 写回 `com.dshlite.preview/com.dshlite.preview.DshAccessibilityService`、置 `accessibility_enabled=1`，`dumpsys accessibility` 显示服务已绑定，`accessibility.log` 有 `keeper: re-added ...`。撤销权限后设置页显示“已开启但缺少系统设置权限”，授权弹窗显示 ADB 命令和 Shizuku 未运行提示，App 不崩溃。**Shizuku 一键授予的真机流程未实测**（编译打包通过；需设备已启动 Shizuku）。对照 DSH Go 源码：其 `A11yKeeper` 同样依赖 `WRITE_SECURE_SETTINGS`（Shizuku / 自连 ADB / root 授予）且仅在其手机操控总开关开启时自动写回/重绑；0.9.1 因手机操控总开关按设计不持久化，改用独立默认关闭的持久偏好作为同意开关。
- vivo V2546A / Android 17 (SDK 37) 用户诊断（2026-12-29）：无障碍诊断显示 `accessibility_enabled=1`，原始列表为完整格式，`inSettingsList=true`、`reportedByManager=true`、`instance!=null=true`、`AccessibilityManager.isEnabled=true`；`accessibility.log` 末尾多次出现 `service connected` 后 0.5–1 秒内 `service unbound`/`service destroyed`，9–18 秒后再次 `service connected`；该片段无 `keeper:` 行。`dsh.log` 中 `sandbox: landlock=available (landlock: fully enforced); permissionMode=workspace-write`，说明 Android 17 真机 Landlock 可用。待用户确认自动恢复开关/权限与失败时刻的开关表现，再定下一步。
- 0.9.2 验证：`assembleArm64Release` / `assembleX64Release` 成功，APK versionCode 17 / versionName 0.9.2，`aapt2 dump badging` 无 `application-debuggable`（release 不可调试），签名证书 SHA-256 与之前相同（`15756aaf...9194fae`），可覆盖安装旧版保留数据。Android 15 x86_64 模拟器安装 release x64 后正常启动引擎与前台服务；`dumpsys accessibility` 显示绑定服务 `capabilities=161`、`notificationTimeout=0`、事件类型含 `TYPE_VIEW_TEXT_CHANGED|TYPE_WINDOW_STATE_CHANGED|TYPE_WINDOW_CONTENT_CHANGED|TYPE_VIEW_SCROLLED|TYPE_VIEW_TEXT_SELECTION_CHANGED|TYPE_WINDOWS_CHANGED`；诊断显示“构建类型：release（不可调试）”，`受限设置状态` 在模拟器上为 `未知（mode=null）`（未崩溃）。真机手动授权效果待用户测试。
- 0.9.3 验证：用户真机确认 0.9.2 的 release 构建 + DSH Go 对齐配置仍未解决手动开启问题（“覆盖安装后首次打开已授权可用，杀一次进程后再也打不开”），因此 release/debug 与无障碍配置差异不是原因。0.9.3 仅修复诊断入口并补充日志快照，不宣称修复手动开启；后续按受限设置/Android 17 系统策略方向排查。
- 0.9.3 用户 vivo V2546A / Android 17 真机日志（最新）：覆盖安装后首次打开 `service connected pid=51607 sysEnabled=1 amEnabled=true enabledList=完整服务名 managerServices=短格式`；杀进程后重新打开，`pid=50523`、`pid=53620` 先后连接，随后在 0.5–4.5 秒内 `service unbound`（此时 `enabledList=` 已被系统清空）→ `service destroyed`（`sysEnabled=0`）；故障诊断显示 `accessibility_enabled=0`、列表为空、AM disabled、App 综合判断=false（isEnabled 修复生效）。结论：系统主动清除无障碍列表并禁用，不是 App 判断、短格式、构建类型或服务配置导致。`packageSource=4(下载文件/侧载)`；受限设置 AppOp 因无 `MANAGE_APPOPS/GET_APP_OPS_STATS` 无法由 App 直接读取，需用户手动确认应用信息⋮“允许受限设置”。下一步优先验证受限设置/vivo 安全策略，必要时取失败时 `dumpsys accessibility` 的 Bound/Enabled/Binding/Crashed。
- **0.10.0 验证**：`check_version.py` 通过（0.10.0 / versionCode 20）；47 个 JVM 单测全部通过；`lintArm64Debug` **No issues found**；Android 15 x86_64 模拟器 `connectedX64DebugAndroidTest` 6 个仪器测试全部通过（策略、备份/恢复、运行时包导入与校验）。Android 15 x86_64 模拟器全新安装 release x64 后，裁剪后的 DSH 0.4.0-rc.2 运行时成功解压（约 36 秒）、引擎 ready（MCP tools/list 成功）、官方 Web UI 加载；`aapt2` 确认 arm64 release versionCode 20 / versionName 0.10.0、targetSdk 28、无 application-debuggable，签名不变。release APK：arm64 172.41 MB / x86_64 181.64 MB（0.9.4 为 186.88 / 195.37 MB）。
- **0.10.0 事故与 0.10.1 修复验证**：0.10.0 的手机只读 ZIP 中有 7 个绝对符号链接（2 个会话日志 + 5 个附件对象）指向 `files/runtime/rootfs/root/.l2s/...`；`dsh/storages/session_projcache` 保留两份会话的标题、轮次大纲和统计，`dsh/cache/session-search` 的 `docs` 表为空；`workspace/` 为空。`RuntimeL2sTest` 3 个 JVM 测试验证复制到新 rootfs、旧 rootfs 保留、替换归档中的陈旧 `.l2s`；`RuntimePackInstrumentedTest` 验证导入 pack 后旧 userdata 链接仍可读到原字节；`DataBackupInstrumentedTest` 验证删除外部 `.l2s` 目标后 ZIP 仍恢复出普通会话文件，且失效外部链接被跳过。JVM 50 个、仪器 7 个全部通过，lint **No issues found**。**注意：手机上的 App 在仪器测试时因未限定 `ANDROID_SERIAL` 被 Gradle 误卸载；电脑上的只读备份仍完整。** 部分恢复报告见私有 `dsh-lite-build/phone-recovery-report.md`。
- **0.11.0 最终验证**：JVM 59 个全部通过、仪器 8 个全部通过、lint `No issues found`（本地 Android 15 x86_64 模拟器，`ANDROID_SERIAL=emulator-5554`；测试前手机无线 ADB 已断开）。模拟器 UI 实测：加密导出 `.dshenc`（头部 `DSHLITE-ENC` v1、200000 次 PBKDF2）、错误口令提示重试且标记 / 会话未恢复、正确口令恢复标记文件 `e2e-marker.txt` 与会话文件、旧版明文 `DSH-Lite-Login-Profile-Recovery.zip` 通过新恢复流程成功恢复凭据（309 → 1037 字节）并移除标记。最终 release APK 哈希 / 大小记录在 `dsh-lite-build/HANDOFF.md` 与交付 README。
- **0.12.0 最终验证**：`check_version.py` OK；JVM 63 个全过；仪器 13 个全过；lint `No issues found`。Android 15 x86_64 模拟器真实 UI：工作区导入写入 `workspace/workspace-import-test.txt`；分享文本写入 `workspace/Inbox/shared-20261230-200751.txt`；导出生成 `/sdcard/Download/Dsh-export-test/dsh-lite-workspace-20261230-200936`（含 Inbox 子目录和导入文件）；加密备份解密后预览显示文件/目录/设置/工作区/会话计数，修复后的单选范围可见，执行“仅登录与设置”后工作区与导入文件保持不变。**卸载后全新安装 release x64**，执行 `scripts/emulator-smoke.sh` 共 71.2 秒后 DshService 前台且 127.0.0.1:3080 监听（本地 Android 15 x86_64 硬件加速模拟器；含安装、首次解压与引擎启动）。签名运行时包 `openssl` 验证两 ABI Verified OK；arm64/x86_64 release APK 分别为 172.44 MB / 181.67 MB，哈希记录在 HANDOFF/交付 README。
- 不包含 Shizuku / ADB。

## 9. 待办 / 路线图

- **真机验证**：0.8.2 已由用户在 vivo OriginOS 7 确认无障碍正常；如之后偶发被系统关闭，仍可收集“无障碍诊断”文本与 `accessibility.log` 判断是否为厂商后台策略。其他新功能（权限授权、userdata 迁移与重建、上传下载、保活/自动重启）按需回归。
- **V2 安全继续深化**：0.10.0 已加入额外允许/禁止应用、仅允许清单、四类确认开关和审计导出；后续按真机反馈补更多关键词规则和策略细项。
- **Shizuku / ADB**（可选增强）：需用户明确授权并纳入统一审计/确认。
- **沙盒真机验证**：用户 vivo 真机日志已确认 Landlock 可用且启动模式为 `workspace-write`；继续验证会话内 bash 写工作区成功、写到工作区外 / `/root/.dsh` 被拒，以及文件工具围栏和旧会话权限切换。
- ~~**手动开启无障碍验证（vivo V2546A / Android 17）**~~（已完成，2026-12-30）：已确认 vivo 会在离开无障碍详情页/应用退到后台时清空侧载应用的无障碍设置，手动授权不可靠；现有自动恢复 + `WRITE_SECURE_SETTINGS` 已在手机与平板验证可用（引擎运行时自动写回）。用户明确不需要独立保活，不再按“改造为独立 keeper”推进；详见 2026-12-30 结论。
- **运行时独立更新**：0.10.0 已实现导入运行时包（rootfs）和用户数据备份/恢复；可继续做在线下载 / 增量更新（当前仅本地可信包导入）。0.13.3 明确只做 APK 应用内更新，运行时更新不混入同一条自动流程；DSH 新版本目前随新的 DSH Lite APK 发布，或在设置页导入签名运行时 ZIP / 重建。
- **手机端体验**：更多布局/键盘/旋转细节按真机反馈调整。
- **体积与启动优化**：0.10.0 已移除 Node 头文件、文档与 source map，解压缓冲 256 KB；继续评估运行时与 WebView 启动优化。
- **工程**：0.10.0 已清理 lint 到 0 warnings 并加入 6 个仪器测试；后续可继续补 Robolectric、更多覆盖与旧 API 清理。
- ~~**PRoot 端到端防回归**~~（已完成，0.13.2）：`scripts/prroot-regression-emulator.sh` + `PRoot Regression` workflow 在模拟器上用 App 自带 PRoot 读取 fakelink 完整日志并核对字节，再用真实 DSH 侧栏验证会话列表（CI 在 API 35 google_apis 模拟器运行）。**启动前 PRoot 读取自检**尚未实现，当前依赖 CI 回归与手工验证。
- ~~**workspace 归属修复体验**~~（已完成，0.13.2）：设置页“修复未分组会话…”已内置规划、预览、备份、原子写、校验与自动重启（`WorkspaceRepair.kt` / `SettingsRepair.kt`）；命令行脚本保留备用。
- ~~**APK 应用内更新**~~（已完成，0.13.3）：`UpdateManifest` / `UpdateChecker` / `UpdateManager` / `UpdateDownloadService` / `UpdateInstaller` / `UpdateUi`；启动 / 回前台自动检查、设置页手动检查与自动开关、提示、下载校验、权限引导与系统安装确认。清单生成 / 校验脚本与模拟器端到端已补齐；**不包含运行时自动更新**。
- **PRoot 构建可控化**：考虑缓存/镜像 proot `.deb` 或从源码构建，避免 Termux 下架固定版本导致干净缓存构建 404。
- **存储清理**：0.13.2 只做只读统计，不提供日志 / 缓存 / `.l2s` 自动清理；孤立 `.l2s` 删除仍不做（判定依赖启发式，风险和收益不匹配）。
- **项目工作区后续**：当前不写 Workspace 记录、不删除项目、不单独展示项目大小；若 DSH 提供稳定 Workspace API 再考虑一键注册 / 改标题。项目是 `workspace` 子目录，自动包含在现有备份、仅工作区恢复与导出中。

## 10. 关键决策记录

- 保留 `com.dshlite.preview` 包名用于覆盖升级；显示名从 0.2.0 起为 DSH Lite。
- targetSdk 固定 28（PRoot 执行私有目录二进制）；不接受为过 Play 审核而升级。
- 保持官方 DSH Web UI，不重写聊天界面；壳层只做生命周期、导航、文件传输、权限与设备工具。
- 审批恢复为 ask，但完全访问语义与桌面一致（不弹审批）；沙盒按设备能力自动启用（Landlock），不可用时回退完全访问并明确告知；只限制文件写入，不夸大隔离范围。
- 无障碍自动恢复采用显式、默认关闭的持久开关（不改“手机操控总开关不持久化”的设计），需一次性授予 `WRITE_SECURE_SETTINGS`；开启后会自动覆盖用户在系统设置里对无障碍的关闭操作，必须在 App 内关闭；强制停止后靠重新打开 App 恢复（与 DSH Go 相同）。
- 2026-12-30：Android 17 / vivo 无障碍手动授权会被系统清空，正式采用现有“自动恢复无障碍” + `WRITE_SECURE_SETTINGS`（仅引擎运行时有效）作为规避方案；用户明确不需要独立常驻保活，不为此新增版本或 APK。
- 2026-12-30（0.10.0）：运行时更新包只替换 rootfs，native 库仍随 APK；导入的运行时在用户点击“重建运行时”前保持有效。用户数据备份格式 1 只接受 dsh/ 与 workspace/，符号链接必须在恢复目录内。手机操控默认四类动作都要确认；内置敏感应用不可被白名单放行。
- 2026-12-30（0.10.1）：rootfs 切换的不变量包含保留 `root/.l2s`（PRoot link2symlink 存储）；运行时重建与 pack 导入均复制到新 rootfs 同一路径后才能删除旧 rootfs。用户数据备份对有效外部 symlink 目标展开为实际内容，对失效外部 symlink 跳过并报告；不再生成恢复器拒绝的绝对链接。测试任务必须限定 x86_64 模拟器串口，禁止影响真机。（该 rootfs `.l2s` 不变量已被 0.13.0→0.13.1 的同目录方案取代；0.13.1 不再使用 `root/.l2s`，见下。）
- 2026-12-30（0.11.0）：用户明确只要加密备份、统一日志轮转、Robolectric 三项，不做升级前快照 / 断点续传 / 关键词放行 / WebView DOM / WakeLock 空闲释放。备份加密采用标准 JCE 原语（PBKDF2-HMAC-SHA256 + AES-256-GCM），口令不保存、盐/nonce 每次随机、文件头 AAD 认证；保留明文 ZIP 仅作为明确选项和旧备份兼容。日志统一经 `LogFiles` 有界轮转。Robolectric 测试的 `user.home` 必须指向可写构建目录，避免主目录锁文件权限问题。
- 2026-12-30（0.12.0）：按用户选择只做工作区文件导入/导出、备份预览/选择性恢复、运行时包签名、tap 文本/id 定位 + input_text 粘贴兜底、CI 运行时缓存、设置页拆分、发布前模拟器烟测、Android 分享入口；未做隐私截屏开关、Quick Settings 磁贴、更多 MCP 读工具等。签名运行时包公钥内置 App、私钥仅本地；选择性恢复以当前数据硬链接为底后叠加备份范围；设置页布局与生命周期保留在 SettingsActivity，业务 dialog/helper 用同包扩展函数拆分。GitHub-hosted Ubuntu runner 的 `/dev/kvm` 默认不属于 runner 用户；托管烟测必须先添加 udev 权限规则，不能据此判定“没有 KVM”而退化到 TCG。
- 2026-12-30（0.12.1）：WebView 顶层 origin 精确到 `http://127.0.0.1:<enginePort>`；继续使用 `addJavascriptInterface`，它拿不到调用方 frame origin，因此用每个 WebView 会话的 256 位 token 作为跨 frame 防线（`webView.url` 只代表主页面，不能证明调用来源）。token 只在 native 注入的闭包或参数中传递，不放全局；外部 frame 仍可看到 bridge 对象但无法调用。后续若要由 WebView 强制按 origin 暴露接口，应迁移到 `WebViewCompat.addWebMessageListener` + `allowedOriginRules`。
- 2027-01-02（0.13.0→0.13.1）：PRoot `--link2symlink` 存储必须同时满足“不随可替换 rootfs 丢失”和“位于 guest 可解析的同一 rootfs/bind 内”。0.13.0 曾把 l2s 集中到 `files/userdata/l2s` 并设置 `PROOT_L2S_DIR`，该目录在 rootfs 与所有 bind 之外；PRoot 的 `lstat` 会假装它是普通文件，但 `open` 返回 ENOENT，导致旧会话不可见。0.13.1 撤销集中存储、不再设置 `PROOT_L2S_DIR`，使用 PRoot 默认同目录布局（在 userdata bind 内），并在启动/切换前把旧集中存储中的可见 fakelink 实体化为普通文件。备份对旧外部链接继续展开为普通文件；同根 PRoot l2s 链随备份保留并在恢复后可解析。`SettingsActivity` 不导出、LauncherApps 静态快捷方式以发布者身份启动的安全边界保持不变。
- 2027-01-02（0.13.2）：未分组会话修复必须“先预览、显式应用、写备份、原子替换、重新解析校验”，并拒绝预览后已变化的 `workspace.json`；只处理未归档、非空、未归属且 cwd 精确匹配默认 Workspace 主目录的会话，不自动迁移归档/空会话。会话日志用 `zstd-jni`（Android AAR 1.5.7-12，host JVM 测试用同版本 plain jar）流式读取，只读 header 与判断第二条非空行；DSH 的 `.jsonl.zstd` 约定首个 Zstandard 帧只包含 header 一行（把多行整体压成一帧会被判为损坏并隐藏会话）。本机 Windows Node 24.22.3 的 `zlib.zstdDecompressSync` 无法解压部分真实 DSH 日志帧（Unknown frame descriptor），而 zstd-jni 与手机端可读；App 因此不依赖 Node 的 zstd 行为。多项目不做新 bind、不放宽 `workspaceRoot`、不写 `workspace.json`：直接使用 `workspace/projects` 子目录，自动进入现有备份与导出；已加入或 registry 不可读时禁止物理改名。存储页只读，不提供清理，也不做 `.l2s` 孤儿删除。PRoot 防回归只在模拟器运行（脚本有 emulator / `adb root` 守卫），用真实 bundled PRoot 读取 fakelink 并用真实 DSH 侧栏会话列表验证；`PRoot Regression` workflow 覆盖 main push；API 30 AOSP 镜像 WebView 渲染空白且 uiautomator 不暴露 DOM，所以 UI 回归使用 API 35 google_apis，`Emulator Smoke` 仍只做 API 30 引擎烟测，release 场景在本地 API 35 验证。fixture 由 Node 的 zstd 以两个帧（header 单独一帧）生成，并已在模拟器中由真实 DSH 接受。
- 2027-01-02（0.13.3）：应用内更新只做 APK，运行时更新单独保留为后续事项。采用“静态 Pages 清单（不消耗 GitHub API 配额）+ 匿名 HTTPS 下载 + 大小 / SHA-256 + APK 包名 / versionCode / 签名复核 + `PackageInstaller` 系统确认”的最小闭环，不复刻 DSH Go 的多下载源 / 增量补丁 / Shizuku / ADB / root 特权安装。用 `versionCode` 判断新旧、按当前安装 APK 的 ABI（`nativeLibraryDir` 末段，失败回退 `Build.SUPPORTED_ABIS`）选资源，避免只看设备支持列表而选错；隐藏 API `primaryCpuAbi` 不可用。自动检查节流 24 小时、失败重试 4 小时，跳过版本只在更高 versionCode 前不自动提示；手动检查不受节流影响。下载使用独立前台服务而不是扩展现有 WebView `DownloadService`，避免把“用户选择保存位置”的语义和更新私有缓存混在一起；APK 流式写入 `PackageInstaller` 会话，不需要 FileProvider 或新依赖。新版本的提示与流程全部在原生壳层，不改 DSH 官方 Web UI，也不在启动解压/引擎未运行/数据操作中弹更新提示。系统安装确认是硬边界，不静默安装。测试用两个同签名、不同 versionCode 的 debug APK 与本地 HTTP 清单完成端到端；只有 debuggable 构建能覆盖清单地址，release 固定 Pages 清单 + HTTPS 白名单，避免测试入口进入正式包。正式发版按“先 Release 资产，后更新清单”原则；0.13.3 首次引入更新器时旧客户端没有更新器，与 Release 同批发布无下载风险，之后必须遵守资产先行。
- 从 0.9.2 起 GitHub Release APK 使用 release（不可调试）构建，与 DSH Go 的发布形态一致；签名密钥不变、targetSdk 仍为 28；CI 继续构建 debug APK 作为开发/检查产物。
- 用户数据独立于运行时，重建运行时不触碰用户数据；首次升级自动迁移。
- 手机操控默认关闭、总开关不持久化、每次动作原生确认、敏感界面拦截、不可自我操控、审计日志。
- 悬停确认窗采用 `TYPE_APPLICATION_OVERLAY`（后台启动 Activity 受限）。
- 为保证确认时间，MCP 工具超时提高到 90 秒。
- 所有下载走系统“另存为”选择位置，不申请存储权限；HTTP 走前台服务，Blob 分块 + 临时文件 + 服务保存。

## 11. 0.13.0 → 0.13.1 事故复盘与教训

1. **先确认字节是否存在，再判断“会话没了”**：0.13.0 后旧会话从侧栏消失，真机备份中 5 个会话日志与投影缓存都在，21 个 l2s 链接全部展开、无断链。问题不是数据被删，而是 PRoot 读不到 fakelink。处理数据消失类反馈时，先做备份和只读取证，再猜测原因；不要先重建、重装或让用户恢复旧备份。
2. **PRoot fakelink 的可达性由 guest 路径决定**：0.13.0 把 l2s 放到 rootfs/bind 之外的 `files/userdata/l2s` 并设置 `PROOT_L2S_DIR`；PRoot 的 `lstat` 会把 fakelink 伪装成普通文件，但 `open` 无法翻译宿主绝对目标，返回 ENOENT。0.13.1 撤销集中存储、不再设置 `PROOT_L2S_DIR`，让 PRoot 默认把中间/最终文件放在原文件同目录（在 userdata bind 内），启动/切换前把旧集中存储的可见链接实体化为普通文件。要点：既要在可替换 rootfs 之外，又必须在 guest 能解析的同一 rootfs/bind 内；同目录布局同时满足两者。
3. **验证必须在真实读取链路而不是元数据层**：旧测试只断言链接被重写、宿主 Java 能读字节；PRoot 下 `lstat`/文件类型看起来也正常。必须用真实 PRoot 对 fakelink 做 `open`/`read`（本次用 `head` 观察 zstd 魔数），并用真实 DSH 数据验证会话列表；模拟器用真实备份数据复现了“普通文件可见、集中 l2s fakelink 消失”。
4. **会话可读性与 workspace 归属是两层数据**：0.13.0 读取失败期间，DSH 的 workspace 写入会过滤未能索引的 `sessionIds`；恢复可读性不会自动恢复归属。DSH 0.4.0-rc.2 没有跨 workspace 移动已有会话的 UI/RPC，需显式修改 `workspace.json`（`docs/repair-workspace.mjs`/手工）并重启引擎；归档会话保持归档、空会话不自动挂回。以后若再出现 session header 读取失败，要预期 workspace 归属可能被 DSH 过滤，并在恢复可读性后单独核对。
5. **命令片段要按真实 shell 验证**：README 的下载命令曾用双引号包裹包含 `!r.ok` 的 Node 代码，交互式 bash 会在命令执行前做历史展开并报 `event not found`。改用单引号包裹后解决。给用户的命令要避免 `!`（或显式 `set +H`），并尽量在手机/目标终端中实测。
6. **ADB 注入不是手机终端输入的可替代方案**：`adb shell input text` 在中文输入法/WebView 终端中会被改写或重复；逐字符 `input keyevent` 才较可靠，但仍慢且易受 IME 影响。真机操作优先通过 App 已有功能（例如把脚本导入工作区）或让用户粘贴短命令；自动化脚本不要假设长文本可无损注入。
7. **构建依赖要能在干净环境复现**：Termux 下架旧 PRoot 包后，干净缓存的 runtime 构建 404；0.13.0 发布时依赖旧缓存是不合格的“可构建”状态。升级 upstream pin 要同步更新 deb SHA-256、重建/重签两个 ABI runtime 与 APK，并在 CI 缓存未命中和命中两种情况下验证。后续考虑把 PRoot 源包/镜像或源码构建纳入可控范围，避免再次被上游移除版本卡住。
8. **真机安全边界**：所有 ADB 操作显式 `-s <serial>`，connected tests 绝不能让真机与模拟器同时在设备列表；安装、覆盖升级、卸载、清数据必须得到明确同意并先保留可验证备份。本次真机处理包括只读诊断、导出临时备份（手机明文副本已删除）和经用户同意的 workspace 归属修复，没有清数据、卸载或由我们安装新 App。0.10.0 事故和本次都说明：先保全、后操作。
9. **根因表达要保守**：0.13.0 发布说明曾把“l2s 迁到 userdata”当成已修复根因；实际只验证了 `lstat`/宿主可写。用户反馈回归后，以真机备份、真实 PRoot 读取和 DSH 行为重新确认。发布说明应区分“已验证事实”与“推测/未覆盖路径”，对数据安全类版本尤其要留可回滚/备份。
10. **后续改进**：在 App 启动前增加 PRoot 读取自检（对真实 fakelink 做 `open`/`read`，而不是只看 `lstat`），失败则不要启动 DSH 并保留旧存储/备份；给 workspace 归属修复加一个设置页显式按钮或一次性、可回退的启动修复；把 PRoot 包来源纳入可控构建。当前修复已由 70 个 JVM 单测、17 个仪器测试以及本次的模拟器/真机手工验证覆盖；真实 PRoot 读 fakelink 的端到端测试仍建议自动化。（0.13.2 已完成设置页修复按钮与真实 PRoot + 真实 DSH 侧栏的模拟器回归；启动前自检与 PRoot 包来源可控化仍未实现。）

## 12. 0.13.3 APK 应用内更新（实现与验证）

### 组件与职责

- `UpdateManifest.kt`：`UpdateManifest.parse` 严格解析清单（schema 1、正整数 versionCode、非空 versionName、releaseNotes / releaseUrl、`assets.arm64-v8a` 与 `assets.x86_64` 必需；每个 APK 名必须是无路径分隔符的安全 `.apk` 文件名，URL 必填，大小在 (0, 512 MB]，SHA-256 为 64 位 hex）；`UpdatePolicy.isAutoCheckDue` 实现成功 24h / 失败重试 4h；`UpdateConfig` 提供正式清单地址、debug 覆盖与 URL 白名单。
- `UpdateChecker.kt`：`currentVersion`（API 28+ `longVersionCode`）、`currentAbi`（`nativeLibraryDir` 末段 `arm64` / `x86_64`，失败回退 `Build.SUPPORTED_ABIS`）、`evaluate` 纯函数（比较 versionCode、找 ABI 资源、检查 URL 白名单）与 `check`（`HttpURLConnection`，连接 10 秒 / 读取 15 秒，最大 256 KB，所有失败返回 `Failure` 不抛到 UI）。
- `UpdatePrefs.kt`：`dsh_update` 私有 SharedPreferences：`auto_check`（默认 true）、`last_check_at`、`last_attempt_at`、`skipped_version_code`、已下载路径 / versionCode / versionName / SHA-256、`pending_install_armed`、`pending_permission`；`clearDownloaded` 同时清两个 pending 标志。
- `UpdateManager.kt`：`checkLock` / `installLock` 两个 `AtomicBoolean`；`maybeAutoCheck` 只在 Activity 可用且 `EngineState.phase == "running"` 时按节流启动；`manualCheck` 立即检查（并显示“检查更新”对话框）；手动失败弹错误 / 重试 / 发布页，自动失败静默；自动检查尊重跳过版本，手动不跳过。`onResume` 处理权限返回：`pendingPermission` 为 true 且已获授权则复用已下载包继续，否则清标志并 Toast；未获授权时不消费。`onWindowFocusGained` 只在没有待授权时消费 `pendingInstallArmed` 的已校验下载，避免关闭“去开启”对话框时的短暂焦点误清权限标志。`startUpdate` 检查当前版本、复用匹配缓存或启动下载服务；`consumeArmedDownload` / `startInstallFromPrefs` / `beginVerifyAndInstallLocked` 在后台线程重新校验 SHA-256、APK 包名 / 版本 / 签名与当前版本；校验失败或已是最新则删包清偏好；无权限则弹引导（保留已下载文件与 downloaded_* 偏好，pendingInstallArmed=false）；有权限则调用 `UpdateInstaller.install`。缓存只接受版本 / SHA 匹配、大小正确、canonical 父目录为 `cacheDir/updates` 的普通文件。
- `UpdateDownloadService.kt`：独立前台服务（通知渠道 `app_update`，id `0x4450`，通知带“取消下载”）；`State` 为 `IDLE / DOWNLOADING / VERIFYING / COMPLETED / FAILED / CANCELLED`，`active` 与 `state` 为 `@Volatile` 供 UI 轮询；下载到 `cacheDir/updates/<name>.part`，读取时统计 SHA-256、超出预期大小立即失败，完成后 `fd.sync()`、校验实际大小与 SHA-256、`renameTo` 正式文件并清理同目录其它旧文件，写 `UpdatePrefs` 并 arm 待安装；取消 / 失败删除 `.part`，成功 / 失败通知可点回 App；`onDestroy` 停止下载。`start(context, release, asset)` 使用 `startForegroundService`；`cancel` 用 `ACTION_CANCEL`。
- `UpdateInstaller.kt`：`inspect` 用 `PackageManager.getPackageArchiveInfo`（API 28+ `GET_SIGNING_CERTIFICATES`，失败 / API 26–27 回退 `GET_SIGNATURES`）读取 APK 包名 / versionCode / versionName 与签名集合，与已安装 App 的签名集合比较；`canRequestInstalls` 查 `canRequestPackageInstalls()`；`openInstallPermission` 用 `ACTION_MANAGE_UNKNOWN_APP_SOURCES` + `package:` URI；`install` 创建 `MODE_FULL_INSTALL` 会话，把 APK 流式写入 `base.apk`、`session.fsync`、`session.commit` 并传入指向显式非导出 `UpdateInstallReceiver` 的 `PendingIntent`（API 31+ `FLAG_MUTABLE`，因为系统需填充确认 Intent）。不需要 FileProvider / 新依赖。
- `UpdateInstallReceiver`（manifest 注册、`exported=false`）：`STATUS_PENDING_USER_ACTION` 时取出 `EXTRA_INTENT` 并 `startActivity` 打开系统安装确认页（不加额外旗标外只补 `NEW_TASK`）；`STATUS_SUCCESS` 删除已下载 APK 并清下载偏好；取消 / 失败清 pending 标志但保留文件供手动重试，不自动再次拉起安装器。
- `UpdateUi.kt`：原生 `AlertDialog`（`SetTextI18n` 已按项目习惯标注）：`showChecking`、`showAvailableUpdate`（当前 / 新版本、versionCode、说明、立即更新 / 跳过此版本 / 稍后）、`showUpToDate`、`showCheckFailed`（重试 / 打开发布页 / 关闭）、`showDownloadProgress`（200ms 轮询、不确定 / 确定进度、百分比与 `StorageReport.formatBytes`、取消下载）、`showDownloadFailed`、`showPermissionPrompt`（去开启 / 稍后）、`showInstallFailed`。发布页兜底固定为 GitHub Releases latest。
- `MainActivity.kt`：`dshPageLoaded` 只在 DSH 精确 origin 的 `onPageFinished` 置 true；页面加载后 4 秒、且运行中时 `maybeAutoCheck`；`onResume` 先 `UpdateManager.onResume`，页面已加载且运行中时 1.5 秒后再按节流检查；`onWindowFocusChanged(true)` → `onWindowFocusGained`；`onNewIntent` 也调用 `onWindowFocusGained`（用户点“更新已下载”通知时 Activity 已在顶部不会重新 onResume）；`onResume` 的 `UpdateManager.onResume(this)` 也保留给权限返回等路径。
- `SettingsActivity.kt`：在“存储占用”与日志按钮之间新增“应用更新”区：说明、“检查更新…”（数据操作忙碌时拒绝并 Toast，否则 `UpdateManager.manualCheck`）、“自动检查更新（每天最多一次）” CheckBox（读 / 写 `UpdatePrefs.autoCheck`）；`onResume` 调 `UpdateManager.onResume(this)`；不改变现有数据操作的互斥逻辑。
- `AndroidManifest.xml`：`REQUEST_INSTALL_PACKAGES`；`UpdateDownloadService` 与 `UpdateInstallReceiver` 均 `exported=false`。无新增第三方依赖；`UpdateDownloadService` 未复用 WebView 下载服务。

### 时序问题与修复（端到端实测发现）

1. **对话框关闭后焦点异步恢复**：`showDownloadProgress` 在 200ms 轮询看到 `COMPLETED` 后先 `dialog.dismiss()`，紧接着 `activity.hasWindowFocus()` 仍为 false，下载/失败提示被跳过；`pending_install_armed` 却已为 true，活动一直未 pause/resume 就不会再被消费。修复：完成后延迟 300ms 在焦点存在时消费；`onResume` 与 `onWindowFocusChanged(true)`、`onNewIntent` 也会消费 armed 下载；下载失败同样延迟 300ms 在 Activity 可用时弹失败框。重新测试后权限引导在下载完成后立即出现。
2. **权限提示的焦点瞬断**：点“去开启”时 Permission AlertDialog 关闭、Activity 短暂重获焦点，若此时把 `pendingPermission` 当作“用户已返回”处理会误清标志（实测 prefs 中 `pending_permission` 被清成 false，系统授权页已打开）。修复：新增 `onWindowFocusGained` 只处理 `pendingInstallArmed`，不处理 `pendingPermission`；权限返回只由 `onResume` 处理，并且只有 `canRequestPackageInstalls()` 已为 true 才继续安装，否则清标志并 Toast。重新测试：系统授权页打开期间 `pending_permission=true`，允许后返回自动进入系统安装确认页。
3. **模拟器实测到的“引擎未启动”注意**：安装/覆盖后直接 `am start MainActivity` 后在很短时间内打开 SettingsActivity，可能看到“状态：未运行”；等 MainActivity 完成启动或点设置页“启动”即可。这是本次测试操作顺序，不是应用内更新引入的回归；E2E 中在启动 MainActivity 并等待引擎 ready 后再做更新检查。

### 0.13.3 本地验证

- JVM 93 个（3 个 Windows 符号链接用例跳过）、仪器 19 个（Android 15 x86_64 模拟器，`ANDROID_SERIAL=emulator-5554`）全部通过；Android Lint 0 errors / 0 warnings。
- 端到端（本地 API 35 x86_64 模拟器，debug 0.13.3 versionCode 28；临时测试 APK 0.13.4 versionCode 29，192,417,050 字节，sha256 `380b252a...fde85a423`，不进发布）：本地 HTTP 清单服务 + `adb reverse`，仅用私有 `dsh_update_debug.manifest_url` 覆盖清单。完整验证：首次自动检查弹出“发现新版本 0.13.4”→ 立即更新 → 前台服务下载并显示进度（65.5 MB / 184 MB）→ 缓存写入 192,417,050 字节正式文件、`.part` 消失、SHA-256 写入 prefs 且 `pending_install_armed=true` → 下载完成自动弹“需要允许安装应用” → 去开启、系统授权页允许、返回自动继续 → 系统“Do you want to update this app?”（Cancel / Update）→ 确认后 `dumpsys package` 为 versionCode 29 / versionName 0.13.4，缓存目录清空、prefs 只剩检查时间（pending 标志与下载信息均已清）。另验证设置页手动“检查更新…”可显示有更新，使用已有缓存走安装路径；升级后手动检查显示“已是最新版本 / 当前版本 v0.13.4”。release x64 全新安装可正常启动到 DSH UI；因为 Pages 当时尚未发布 `update.json`，自动检查按设计静默失败（`DshUpdate: manifest fetch failed: IOException`），不影响启动。
- release 构建：`arm64` 182,012,674 字节 / sha256 `6e5d1642ca085e6a9b3301df854d1e9bb3203200fb8bf07888aebe87bea4bbdd`；`x86_64` 191,682,146 字节 / sha256 `f7da6259cb9d088897af34b4f5857d541e7308f67409ccbea2f29629af8de22c`；`aapt2`：versionCode 28 / versionName 0.13.3、targetSdk 28、无 `application-debuggable`；`apksigner`：两包证书 SHA-256 `15756aaf3f5901135972de0f3e0be6a72e328eb1b50bf78508de4a0069194fae`。
- CI 与发布（2027-01-02）：Build APK run `53290435749` 成功（version-check / unit-test / lint / build；runtime 缓存命中，`Build bundled runtimes` skipped）；Pages run `53290434175` 成功，线上 `https://maizioo123.github.io/dsh-lite-android/update.json` 为 1349 字节，versionCode 28 / 0.13.3，两个 ABI 的大小与 SHA-256 与本地一致；PRoot Regression run `53290435771` 成功（11:23:11Z–11:29:43Z，约 6 分 32 秒，API 35 `google_apis` x86_64）；Release `v0.13.3` 于 2027-01-02T11:32:19Z 发布（Latest，非 Pre-release，5 资产：两个 APK、两个未改动运行时 ZIP、SHA256SUMS；tag 指向 `10aecea`）；Release 自动触发的 Emulator Smoke run `53291394930` 成功（11:32:21Z–11:34:30Z，约 2 分 9 秒）。发布后清单中的两个 APK URL 均返回 HTTP 200。本地模拟器全新安装 release x64 后，用线上 Pages 清单在设置页手动检查显示“已是最新版本 / 当前版本 v0.13.3”，证明正式构建固定清单与 HTTPS 路径工作正常。
