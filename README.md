# DSH Lite for Android

[![Build APK](https://github.com/MaizioO123/dsh-lite-android/actions/workflows/build.yml/badge.svg)](https://github.com/MaizioO123/dsh-lite-android/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/MaizioO123/dsh-lite-android?include_prereleases)](https://github.com/MaizioO123/dsh-lite-android/releases)
[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-blue)](LICENSE)

**简体中文**

在 Android 手机和平板上离线运行 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)（DSH）：用原生 Kotlin 薄壳把 Ubuntu/Node/DSH 运行时装进 APK，界面直接是官方 Web UI；另提供一组 Android 设备信息 / 数据读取工具，以及可选的手机操控能力（默认关闭，每次动作需在手机上原生确认，敏感界面会被拦截）。

在线页面（截图 + 简介）：<https://maizioo123.github.io/dsh-lite-android/>　·　下载：[Releases](https://github.com/MaizioO123/dsh-lite-android/releases)

> 非官方社区项目，与 DeepSeek 公司无关。当前版本 **v0.13.3**。
>
> **2027-01-02 更新（v0.13.3）**：新增 **APK 应用内更新**：DSH 页面加载完成且引擎运行后自动检查（回到前台也会检查；成功检查后 24 小时内不重复，失败后 4 小时再试），设置页可手动检查与关闭自动检查。发现新版本后可选择“立即更新 / 跳过此版本 / 稍后”；更新包在独立前台服务中下载到 App 私有缓存，显示进度、可取消，校验大小与 SHA-256；安装前再次核对 SHA-256、包名、versionCode 与签名，再交给系统 `PackageInstaller` 确认。首次没有“安装未知应用”权限时引导去系统设置授权，返回后继续。**不会自动安装，不包含运行时自动更新**；0.13.2 及更早版本的用户仍需手动安装 0.13.3 一次。
>
> **2027-01-02 更新（v0.13.2）**：设置页新增“修复未分组会话…”：先停止引擎并预览，把 0.13.1 恢复后可读但仍留在“未分组”的会话按 header 的 cwd 挂回匹配的 Workspace，写前留 `workspace.json.bak-<时间戳>`、原子替换并校验，完成后自动重启；不碰会话日志、标题和归档状态。新增“项目工作区…”（`files/userdata/workspace/projects/<名称>` 即 `/root/workspace/projects/<名称>`，不新增 bind，沿用现有工作区、沙箱、备份和导出；已加入 DSH Workspace 的项目只允许在官方 UI 改标题）与只读“存储占用”页。CI 新增 `PRoot Regression` workflow：真实 PRoot 读取同目录 fakelink 并核对字节，再重启真实 DSH 验证侧栏会话列表增加。
>
> **2027-01-02 回归修复（v0.13.1）**：0.13.0 把 PRoot 链接存储集中到 `files/userdata/l2s` 后，DSH 会话/附件 fakelink 位于 bind 挂载内而目标在 rootfs/bind 之外；PRoot 的 `lstat` 仍伪装成普通文件，但 `open` 返回 ENOENT，旧会话因此在侧栏消失。0.13.1 **不再设置 `PROOT_L2S_DIR`**，启动/运行时切换前把旧集中存储中的 fakelink 实体化为普通文件并删除旧目录；之后 PRoot 默认把 l2s 中间/最终文件放在原文件同目录（仍在 userdata bind 内），重建运行时不再影响用户会话。同时 PRoot 升级到 `5.1.107.107`，两个 ABI 的运行时包重新构建并签名。
>
> **2027-01-02 更新（v0.13.0）**：把 PRoot 的 `PROOT_L2S_DIR` 从可替换的 rootfs 迁到持久目录 `files/userdata/l2s`；启动时自动迁移旧 rootfs/root/.l2s、重写会话/附件符号链接并删除旧目录，重建/导入运行时不再依赖复制 `.l2s`。备份会把持久 l2s 中的会话/附件字节展开为普通文件；`SettingsActivity` 改为 `exported=false`（静态快捷方式仍可用）；发布资产新增 `SHA256SUMS`。
>
> **2026-12-30 安全更新（v0.12.1）**：WebView 主页面与程序加载只接受精确的 `http://127.0.0.1:<引擎端口>`（不再放行任意 localhost 端口）；`DSHLiteDownload` / `DSHLiteUI` 的每个 bridge 方法都校验每个 WebView 会话随机生成的 256 位 token。外部 iframe 仍能看到 bridge 对象，但没有 token 无法调用。其余功能与 0.12.0 相同。
>
> **2026-12-30 更新（v0.12.0）**：新增工作区文件 SAF 导入/导出、Android 分享入口（文本/文件进入 `workspace/Inbox`）、备份预览与选择性恢复（全部 / 仅登录与设置 / 仅工作区）、运行时更新包 ECDSA P-256 签名校验、`tap` 按文本/id 点击与 `input_text` 剪贴板兜底、设置页拆分、CI 运行时缓存与发布前模拟器烟测。v0.11.0 的加密备份/日志轮转和 0.10.1 的 `.l2s` 修复继续保留。**v0.10.0 Release 仍为 Pre-release；升级不能找回 0.10.0 已删除的旧字节。**

开发记录（功能状态、权限与安全模型、设计决策、发版检查清单、待办）：[DEVELOPMENT.md](DEVELOPMENT.md)。

## 截图

| 官方 UI 的 Preview Notice | 官方 UI 的登录 / API Key 引导页 |
|---|---|
| <img src="docs/images/preview-notice.png" width="420" alt="DSH Preview Notice"> | <img src="docs/images/get-started.png" width="420" alt="DSH Get started"> |

截图来自 Android 15 x86_64 模拟器；界面就是 DSH 官方 Web UI，本 App 没有重写聊天界面。

## 这一版有什么

- **内置运行时**：Ubuntu Base 24.04.5 + Node 24.22.3 + `@deepseek-ai/dsh@0.4.0-rc.2` + Termux PRoot 5.1.107.107，随 APK 分发，首次启动在 App 私有目录解压，运行时不需要电脑、Termux 或 root。运行时去掉 Node 头文件与 source map 等非运行必需内容，减小安装包和首次解压量。
- **官方 Web UI**：`dsh --profile web` 只监听 `127.0.0.1`，系统 WebView 全屏加载官方界面；会话、模型设置、登录、流式输出都走官方实现。
- **运行时与用户数据分离**：运行时只读地放在 `files/runtime/rootfs`；DSH 用户数据在 `files/userdata/dsh`（绑定到 `/root/.dsh`，含配置、凭据、会话）与 `files/userdata/workspace`（绑定到 `/root/workspace`）。升级时会自动把旧版位于 rootfs 内的数据迁移出来；重建 / 升级运行时只替换运行时目录，不动用户数据。运行时切换采用“完整解压 → rename 原子切换”，失败或中断可回滚 / 恢复。**0.13.1 起不设置 `PROOT_L2S_DIR`：PRoot 默认把 l2s 中间/最终文件放在可见文件同目录，DSH 会话/附件与其 l2s 文件都在 userdata 的同一 bind 挂载内，不再依赖 rootfs，重建运行时不会破坏这些链接。启动和运行时切换前会把旧 `rootfs/root/.l2s` 与 0.13.0 的集中 `files/userdata/l2s` 中的 fakelink 实体化为普通文件并删除旧目录。** 0.10.1 的“切换前复制 `.l2s`”补偿逻辑已被取代。
- **应用内更新（0.13.3，仅 APK）**：自动检查在 DSH 页面加载完成且引擎运行 4 秒后触发，回到前台时也会按节流检查；设置页“应用更新”区显示当前版本说明，提供“检查更新…”和“自动检查更新（每天最多一次）”开关（默认开启，关闭只影响自动检查）。检查读取 GitHub Pages 的静态清单 `update.json`（比较 `versionCode`，按当前安装 APK 的 ABI 选择 `arm64-v8a` 或 `x86_64` 资源），不调用 GitHub API，也不携带账号、会话或设备标识。发现新版本后弹原生对话框，可“立即更新 / 跳过此版本 / 稍后”；跳过只在出现更高 `versionCode` 前不再自动提示，手动检查仍会提示。下载由独立前台服务完成，写入 `cacheDir/updates/` 的 `.part` 文件，显示通知与对话框进度、可取消，校验预期大小与 SHA-256；取消或下载失败会删除未完成的 `.part`。安装前在后台重新计算 SHA-256，并用 `PackageManager` 解析 APK，核对包名、versionCode 与签名证书。校验通过后通过 `PackageInstaller` 会话打开系统安装确认窗口（`REQUEST_INSTALL_PACKAGES` 特殊访问；首次用“去开启”跳到系统授权页，返回后继续），**始终保留系统弹窗确认，不会静默安装**。已下载但尚未安装（权限授权稍后、系统安装取消或失败）时保留安装包，不自动重试安装；安装成功后删除缓存并清理待安装状态。**不含运行时更新**：DSH 运行时仍由当前 APK 内置，或通过设置页“导入运行时更新（ZIP） / 重建运行时”更新。
- **用户数据备份 / 恢复（0.12.0 预览与选择性恢复）**：设置页可导出推荐的口令加密 `.dshenc` 或明文 ZIP，并从任一格式恢复；加密使用 PBKDF2-HMAC-SHA256（20 万次）+ AES-256-GCM，口令不保存，错误口令/篡改/截断不改动当前数据。恢复前先显示创建时间、App 版本、文件/目录数、登录设置文件数、工作区文件数、会话文件数；可选择**全部恢复 / 仅恢复登录与设置 / 仅恢复工作区**，未选数据保持不变。仅登录与设置替换 `.credentials.yaml`、`.anonymous-user-id` 与 `profiles/`；仅工作区只替换 `workspace/`。旧版明文 ZIP 仍兼容；外部符号链接目标会展开，`.l2s` 跨运行时保留修复继续有效。加密备份忘记口令无法找回。
- **工作区文件导入 / 导出（0.12.0）**：设置页“导入文件到工作区（SAF）”支持多文件，同名自动追加 `-1`、`-2` 不覆盖；“导出工作区文件（SAF）”写入所选目录下新建的 `dsh-lite-workspace-<时间戳>` 文件夹，跳过符号链接，不导出工作区之外的内容。
- **未分组会话修复（0.13.2）**：设置页“修复未分组会话…”先停止引擎，扫描 `sessions/` 并只读解析会话头（zstd 日志用打包的 zstd-jni 流式读取，不解压整份日志），只考虑“未归档、非空、不属于任何 Workspace、且 header cwd 等于某个 Workspace 默认环境主目录”的会话，按 `workspaceIds` 顺序挂回第一个匹配项。预览会列出将挂回的会话与各跳过原因计数；应用前若 `workspace.json` 已变化会拒绝写入。写入只改会话归属与 `updatedAt`，保留同目录 `.bak-<时间戳>` 备份，原子替换并重新解析校验；失败会恢复原文件。
- **项目工作区（0.13.2）**：设置页“项目工作区…”管理 `workspace/projects/<名称>`（guest `/root/workspace/projects/<名称>`）下的普通项目目录：可新建、复制 guest 路径、导入文件、重命名未加入 DSH Workspace 的项目；已加入或无法读取 `workspace.json` 时拒绝改目录名，请到官方 UI 改项目标题。项目沿用现有工作区 bind、沙箱授权、备份/仅工作区恢复与导出，不新增 bind，也不由 App 写 Workspace 记录。
- **存储占用（0.13.2，只读）**：设置页“存储占用（只读）…”后台统计运行时 rootfs、旧/临时残留（`rootfs.old` / `rootfs.tmp`）、日志、缓存/临时、WebView 数据、DSH 配置与会话凭据、工作区（含 Inbox 与项目）、其中项目目录、旧集中式 `.l2s`（如存在）以及设备可用/总空间；不跟随符号链接、不访问 `/sdcard`、不提供清理按钮，不会修改或删除任何文件。
- **PRoot 端到端防回归（0.13.2）**：新增 `PRoot Regression` workflow 与 `scripts/prroot-regression-emulator.sh`：在 API 35 `google_apis` x86_64 模拟器上用 App 自带 PRoot 读取同目录 fakelink 会话日志并逐字节比对，再重启真实 DSH 验证侧栏会话列表增加。API 30 AOSP 镜像的 WebView 把 DSH UI 渲染为空白且 uiautomator 不暴露 DOM，所以 `Emulator Smoke` 保持 API 30 release APK 的引擎烟测，不运行该 UI 回归。
- **Android 分享入口（0.12.0）**：DSH Lite 出现在系统分享菜单（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`，文本与任意文件 type）。分享的文本/文件保存到 `workspace/Inbox`（文本为 `shared-<时间戳>.txt`），随后打开 App，无需先启动引擎。
- **WebView 安全加固（0.12.1）**：顶层导航和引擎返回的界面 URL 只允许精确 origin `http://127.0.0.1:<EngineState.port>`，其他本地端口、`localhost` 别名和外部站点都不会加载进 WebView；外部链接仍交给系统浏览器。`DSHLiteDownload` / `DSHLiteUI` 每个 `@JavascriptInterface` 方法要求每个 WebView 会话随机生成的 256 位 token，缺失或错误直接忽略；token 只通过 native 注入的闭包参数传递，不挂到 `window`、DOM、URL 或 Cookie。
- **运行时更新包（0.12.0 签名）**：包为 `manifest.json` + `manifest.sig` + `rootfs-<abi>.tar.xz`。App 内置 ECDSA P-256 公钥，导入前先验证 manifest.sig（签名为 manifest.json 原始字节的 SHA256withECDSA），再校验 ABI、rootfs SHA-256 与大小。**未签名或签名不匹配的包会被拒绝**；请使用 0.12.0 或更高 Release 附带的签名运行时包。0.13.1 起 l2s 与用户文件同目录（userdata 内），重建/导入运行时无需复制旧 `.l2s`；旧 0.13.0 集中存储会在切换前被实体化。只替换 rootfs（Node / DSH / Ubuntu），PRoot 原生库仍随 APK。
- **WebView 文件上传**：`<input type=file>` 通过系统文件选择器选取，支持 accept 类型与多选，取消不会卡住页面。
- **WebView 文件下载**：下载时弹出系统“另存为”（SAF）选择器，无需存储权限；支持 HTTP(S)（带 Cookie、User-Agent、Content-Disposition 文件名）、Blob、Data URL 与 content URI。HTTP(S) / content URI 由前台下载服务写入，通知栏显示进度并支持取消，取消/失败会删除未完成的文件。Blob 按 1 MB 分块从页面读出，不再有 50 MB 限制；Data URL 分块解码；正式保存阶段均显示通知进度、可取消（准备临时文件的阶段只显示 Toast）。
- **只读设备工具（MCP）**：原生 Kotlin 在 `127.0.0.1` 起 MCP 服务，DSH 侧用配置接入 `@deepseek-ai/dsh-mcp-client`。共 13 个只读工具：`device_info`（品牌/型号、Android 版本/SDK、ABI、屏幕分辨率/密度/刷新率、CPU 核心数与型号、内核版本、传感器、电量/充电状态/温度、存储、内存、网络、亮屏、开机时长、语言、时区、App 版本）、`installed_apps`、`notifications`、`usage_stats`、`clipboard`、`shared_files`、`photos`、`contacts_search`、`calendar_events`、`location`、`sms_search`、`call_log`、`system_info_permissions`。
- **手机操控（V2，默认关闭）**：在 13 个只读工具之外新增 8 个手机操控工具，共 21 个 MCP 工具：
  - 只读：`ui_dump`（当前界面文本 / 控件类型 / 可点击可编辑状态 / 屏幕像素坐标）、`current_app`（当前前台应用名称与包名）。
  - 动作：`screen_shot`（Android 11+，返回 JPEG 图片）、`tap`、`swipe`、`input_text`、`press_key`（home / back / recents）、`open_app`。**0.12.0**：`tap` 除 x/y 外支持 `text` / `view_id` / `content_desc` 查找唯一可见节点并点击中心；`input_text` 在 `ACTION_SET_TEXT` 失败时回退到剪贴板粘贴（确认框会说明，尽量恢复原剪贴板）。
  - 授权：`屏幕读取（无障碍）`是读屏 / 截图 / 手势的基础；`悬浮确认窗（显示在其他应用上层）`用于在正在操作的应用上方弹出原生确认框；设置页另有“手机操控总开关”（默认关闭，App 进程重启后自动复位为关闭）。
   - 安全：默认每次截图或动作都会弹出原生确认框（允许本次 / 拒绝 / 紧急停止），60 秒未确认自动拒绝；10 秒内最多 12 次操作。0.10.0 新增“手机操控策略”：可按类别关闭截图 / 点击滑动 / 文本输入 / 按键打开的逐次确认（默认全部开启，敏感界面与该类别以外的拦截仍生效），可添加额外的允许 / 禁止应用清单，或开启“仅允许清单内应用”；内置敏感应用始终禁止。系统设置 / 权限 / 安装 / SystemUI / 银行 / 支付 / 验证器等敏感应用会被拦截，含支付、密码、验证码、转账等关键词的界面也会被拦截；不允许操控 DSH Lite 自身界面；密码框不返回文本；所有调用写入本地审计日志（可查看 / 复制 / 分享 / 导出 TXT）；总开关开启时显示常驻通知和“紧急停止”按钮。
  - 为等待用户确认，设备 MCP 的 `toolCallTimeoutMs` 提高到 90 秒。
- **数据权限**：设置页新增“数据权限”区，默认全部关闭。每个工具调用前实时检查对应权限，未授权时不返回任何数据并给出明确指引；同时（同一项 10 分钟内最多一次）发一条本地提醒通知，点击直达设置页对应项。授权前会先弹说明，再由你决定授权：
  - 应用通知（Android 13+ 的授权提醒与前台服务通知）
  - 相册（`READ_EXTERNAL_STORAGE`，仅读取图片元数据：文件名/时间/分辨率/大小）
  - 通知监听（开启之后收到的新通知，内存保留最近 50 条，重启清空）
  - 使用情况访问（应用前台使用时长，最多最近 7 天）
  - 共享文件目录（系统 SAF 选择器选一个目录，持久授权，只读列目录与读取 ≤2 MB 文本）
  - 剪贴板（无需单独授权，Android 10+ 仅前台可读）
  - 通讯录（`READ_CONTACTS`；必须按姓名或号码关键词搜索，避免全量导出）
  - 日历（`READ_CALENDAR`；读取未来若干天事件，含重复事件实例）
  - 位置（精确或大致位置均可；只做单次定位，超时回退到最近已知位置，不做后台持续定位）
  - 短信（`READ_SMS`；按关键词或天数搜索，正文截断，可能包含验证码等敏感内容）
  - 通话记录（`READ_CALL_LOG`；按天数查询，限制条数）
  - 屏幕读取（无障碍；系统无障碍服务，需手动开启；Android 13+ 侧载可能需“允许受限设置”）
  - 悬浮确认窗（显示在其他应用上层）
  撤销授权后工具立即失效；通过工具读取的数据会随对话发送给模型提供方。
- **基础生命周期**：前台服务常驻通知（打开 / 停止）、启动失败页、查看运行日志、重试；日志中的入口 token 会脱敏。
- **保活与自动恢复**：引擎运行期间默认持有 `PARTIAL_WAKE_LOCK`（设置页可切换，停止引擎自动释放）；引擎异常退出后等待 3 秒自动重启一次（仍失败才报错），每次手动启动会重置。设置页提供按厂商 ROM 提示的“后台保活指引”。按 Home 键时引擎继续在后台前台服务中运行；**手动从最近任务划掉 DSH Lite 会停止引擎、释放 WakeLock 并移除“DSH 运行中”通知**（`stopWithTask` + `onTaskRemoved`），不会自动重启后台服务。
- **工具审批与沙盒隔离**：审批策略保持 `ask`。启动时用内置 `landlock-run --probe` 探测：在支持 Landlock 的系统（Android 16+，内核启用 Landlock 且系统 seccomp 放行）新会话默认进入 `workspace-write`，bash 只能写会话工作区、`/tmp` 与必要的设备节点，写不到 DSH 配置 / 凭据或运行时；`read-only` 可选。不支持的旧系统自动回退为 `danger-full-access`（审批仍开启）。沙盒只限制文件写入，不提供网络、PID、挂载或进程可见性隔离。
- **极简设置与运维页**：查看运行时状态、版本、运行时来源与用户数据位置、沙盒隔离状态（Landlock 可用 / 不可用）、启动 / 停止 / 重启引擎、重建运行时（只替换运行时，用户数据独立保留）、导入签名运行时包、备份 / 恢复用户数据（预览 + 选择性恢复）、导入/导出工作区文件、保持唤醒开关与后台保活指引、自启动 / 后台管理设置快捷入口、打开应用信息（允许受限设置）、无障碍诊断、vivo 无障碍提示与 ADB 授权命令复制、手机操控总开关与策略、查看 / 导出操控审计日志、查看 / 复制 / 分享日志、电池优化设置入口。可从应用内加载页、通知栏“设置”或长按应用图标的“运行状态”快捷方式进入。设置逻辑已拆到 `SettingsUserData.kt`、`SettingsPermissions.kt`、`SettingsLogs.kt`，`SettingsActivity` 保留生命周期与运行时操作。
- **设置入口**：加载页有“应用设置”按钮；进入官方 Web UI 后没有悬浮按钮，需要时从**下拉通知栏的“DSH Lite 运行中”通知 → “设置”动作**进入原生设置页（设置、数据权限、无障碍诊断等），也可以长按应用图标选择“运行状态”快捷方式。0.9.3 曾加入可拖动“⚙ 设置”悬浮按钮；用户反馈平板横屏后容易找不到，0.9.4 已移除。
- **返回键适配**：Android 返回键按界面层级逐层返回（弹窗 / 菜单 → 左侧抽屉 → 右侧面板 → 插件设置子页 → 全局面板 → 会话），主界面才退回桌面。
- **启动页跟随外观设置**：原生加载 / 解压页和 WebView 底色会读取 DSH 的 `ui-theme.preference`（dark / light / system）；选深色后重启不再出现白色启动页，选 system 时跟随 Android 系统深色模式。
- **移动端交互细节**：软键盘使用 `adjustResize`（实测输入框不被遮挡）；旋转屏幕保留 WebView 状态并重新布局；DSH 界面主题变化时实时同步状态栏 / 导航栏颜色和 WebView 底色；手机宽度下官方界面按 viewport 自适应，无横向溢出。
- **持久化**：运行时与用户数据分开保存在 App 私有目录，强杀重开不重复解压；重建运行时不影响用户数据。
- **日志上限与轮转（0.11.0）**：`dsh.log` 4 MB、`control.log` 2 MB、`accessibility.log` 2 MB、`extract.log` 1 MB；达到上限时保留尾部并从完整行边界开始。操控审计日志记录操作摘要与结果（不记录输入文本内容），仍可通过设置页查看 / 复制 / 分享 / 导出 TXT。

支持 **arm64-v8a**（手机 / 平板）与 **x86_64**（模拟器）两种 ABI，Release 提供两个独立安装包。

## 当前状态与已知限制

- **0.10.0 数据事故与 0.10.1 修复（必读）**：0.10.0 在做“重建运行时 / 导入运行时包”时会替换 `files/runtime/rootfs`。PRoot 的 `--link2symlink` 把 DSH 硬链接文件的实际内容放在 rootfs 内的 `root/.l2s`，而 DSH 的会话日志与部分附件在 `files/userdata` 中只是指向该路径的符号链接。旧 rootfs 被替换 / 删除后，这些链接变成断链，表现为会话消失。这是一个严重回归：0.10.0 的测试只验证了 `files/userdata` 目录不被删除，没有覆盖其中指向 `.l2s` 的符号链接。**0.10.1 已在切换前复制旧 `root/.l2s` 到新 rootfs 的同一路径，覆盖内置运行时重建和运行时包导入；备份也会展开有效的外部链接目标。0.13.0 曾把 l2s 搬到 `files/userdata/l2s` 并设置 `PROOT_L2S_DIR`，但该集中存储位于 bind 挂载之外，PRoot 反而无法解析其中的链接，造成 0.13.0 旧会话不可见；0.13.1 已改回 PRoot 默认的同目录布局，使 l2s 与用户文件一起留在 userdata 的 bind 挂载内。** 如果 0.10.0 或更早版本已经删除了 `.l2s` 中的字节，本版无法还原完整日志；DSH 的会话投影缓存可能仍保留会话标题、轮次大纲和部分统计，可用于提取摘要，但不是完整原始会话。不要为了恢复而点击“重建运行时”“导入运行时更新”或恢复旧备份中的绝对符号链接。
- **核心功能已在 arm64 真机验证**：登录、对话、基础系统信息读取、暗色模式切换正常。
- **沙盒隔离按设备能力自动启用**：需要内核启用 Landlock 且系统 seccomp 放行（Android 15 及更早通常不可用；Android 15 模拟器上探测子进程被 seccomp 以 SIGSYS 结束，App 自动回退）。可用时 `DSH_PERMISSION_MODE=workspace-write`，不可用时 `danger-full-access`，审批策略始终为 `ask`。沙盒只限制**文件写入**（DSH 的 bash 与文件工具），不提供网络、PID 或挂载隔离；`workspace-write` 允许会话工作区、`/tmp` 与必要设备节点，`read-only` 禁止写入。沙盒开启时 bash 不能读取 `/root/.dsh`（含凭据 / 会话）；DSH 自身的文件读取工具不受影响。旧会话的权限选择不会被自动改写，如旧会话停留在旧模式，请在会话权限选择器切换一次或新建会话。
- 用户数据目录为 `files/userdata/dsh` 与 `files/userdata/workspace`，启动时通过 PRoot bind 回 `/root/.dsh` 与 `/root/workspace`；重建运行时只替换 `files/runtime`，不保留 guest 临时文件。
- 通知监听只能看到开启之后收到的新通知；相册只返回图片元数据，不返回图片内容；共享文件只读文本文件，不能写入/删除；剪贴板在 App 后台时系统禁止读取。
- 自动重启每次手动启动只尝试一次（自动重启后再次崩溃会停在错误页）。
- 厂商 ROM 的后台策略差异很大，WakeLock 不能保证进程不被杀；仍需按设置页指引逐项设置。
- 下载不支持断点续传；Blob/Data URL 的“准备临时文件”阶段没有通知进度和取消，正式开始保存后才有。
- 手机端布局主要依赖官方 DSH Web UI 的自适应，壳层已完成键盘 / 旋转 / 安全区 / 主题同步；如需进一步微调需按具体页面反馈。
- **Android System WebView 版本**：DSH 官方 UI 需要较新的系统 WebView。CI 的 API 30 AOSP 镜像（无 Play Store 更新）上 DSH 页面渲染为空白，uiautomator 也只暴露 WebView 节点（`PRoot Regression` 的诊断 run `53281664164`）；因此 UI 回归运行在 API 35 `google_apis` 模拟器。真机请保持 Android System WebView 更新。
- 联系人必须提供关键词；短信/通话记录只按时间范围或关键词返回有限条数；定位只在 App 前台可用。
- 手机操控已实现读屏 / 截图 / 手势 / 输入 / 系统按键 / 打开应用；手机操控本身不依赖 Shizuku/ADB。0.9.1 起 Shizuku/ADB 仅用于“自动恢复无障碍”的一次性授权（也可手动用 ADB 命令授予）。
- 无障碍树读取对原生控件应用正常，但对 WebView 内部页面可能只暴露一个 WebView 节点（实测 DSH 官方 UI 与测试页读不到 DOM 文本），因此 ui_dump 可能看不到网页里的按钮文字。
- 屏幕截图需要 Android 11+；带 `FLAG_SECURE` 的窗口会被系统拒绝或遮挡。
- 敏感应用 / 关键词拦截可能误伤（例如聊天内容里出现“支付”“转账”）；被拦截时需用户手动操作。`input_text` 优先直接设置文本；不支持 `ACTION_SET_TEXT` 的输入框会尝试剪贴板粘贴兜底（确认框会说明），若目标也不支持粘贴则需用户手动输入。`tap` 通过文本/id 定位时若匹配多个节点会报错，需要更精确的条件或坐标。
- 悬浮确认窗权限未开启时，截图与动作无法执行（只读的 ui_dump / current_app 仍可用）；手机操控总开关不持久化，App 进程重启后自动关闭。
- 无障碍服务是否保留由厂商 ROM 决定：vivo / iQOO 等可能因后台清理或安全限制名单自动关闭无障碍。请在设置页允许自启动 / 后台高耗电 / 忽略电池优化并锁定最近任务；本版提供厂商设置快捷入口与“无障碍诊断”（含 `accessibility.log`）用于确认服务是否连接。Android 没有标准的“自启动权限”可供 App 声明或弹窗申请。系统保存无障碍服务名时可能使用短格式（`包名/.Service`）或完整格式；本版两种都识别（这是兼容措施；vivo 真机实例中常见为完整格式，不能据此认定短格式就是历史误判的原因）。
- **自动恢复无障碍（0.9.1，默认关闭）**：与 DSH Go 的 `A11yKeeper` 同理，需要一次性授予 `WRITE_SECURE_SETTINGS`（普通权限弹窗无法授予；设置页可复制 `adb shell pm grant ...` 命令，或通过 Shizuku 一键授予）。开启后，系统把 DSH Lite 从无障碍列表移除或服务长时间未连接时，会在打开 App 时写回/重绑；因此**在系统设置里关闭“屏幕读取”会被自动重新打开**，要停用请在 DSH Lite 设置页关闭此功能。强制停止 App 后无障碍仍会被系统清掉，重新打开 DSH Lite 才会恢复。未授予该权限时自动恢复不会生效，行为与之前相同。**已在 vivo V2546A / Android 17 与 iQOO Pad Pro 8.8 / Android 17 上验证：授予权限并开启后，系统清空可在数秒内写回（见下条）。**
- **Android 17 / vivo 无障碍问题（2026-12-30 已定位；使用自动恢复规避）**：在 vivo V2546A 手机和 iQOO Pad Pro 8.8 平板上复现——系统设置详情页内打开 DSH Lite 无障碍时服务能绑定，但按返回离开详情页或应用退到后台后，vivo 会立即清空 `enabled_accessibility_services` 并把 `accessibility_enabled` 置 0；DSH Lite 进程本身存活、不崩溃。当时 `ACCESS_RESTRICTED_SETTINGS` 已经是 allow，Bitwarden 也声明 `isAccessibilityTool=false`；Bitwarden（Play 商店安装）可手动重开，DSH Lite（侧载）不行。现象高度吻合公开的 [OriginOS 侧载无障碍清理报告](https://github.com/tiddlefox/vivo-a11y-clear-on-background)（WorkingState/DelayGC；内部机制在本机未直接证实）。手动开启因此不可靠；**已实测有效的规避方案**：通过 ADB 或 Shizuku 授予 `WRITE_SECURE_SETTINGS`，在 DSH Lite 设置页开启“自动恢复无障碍”，并保持引擎运行。`DshService` 每 5 秒检查，系统清空后数秒内写回并重新绑定：平板模拟清空约 3 秒恢复、手机约 1 秒恢复。限制：保活只在引擎运行时有效；停引擎、划掉任务或强停 App 后需重新打开 DSH Lite 并启动引擎；未实现独立常驻保活（用户决定不需要）。系统无障碍开关可能短暂显示关闭，以实际绑定/手机操控为准；要在系统设置中关掉无障碍，需先在 DSH Lite 设置页关闭自动恢复。`WRITE_SECURE_SETTINGS` 授权重启后保留，但 App 不会开机自启；0.9.2 的 release 构建/配置对齐并未解决此问题。0.10.0 起设置页会在 vivo / Android 13+ 上显示专门提示和授权命令复制。
- **运行时更新包限制**：只替换 rootfs（Node / DSH / Ubuntu），不含 PRoot 原生库；**0.12.0 起必须带有效的 `manifest.sig`（ECDSA P-256 / SHA-256，公钥内置 App）**，再校验 ABI、rootfs SHA-256、大小与条目。0.11.0 及更早的未签名运行时包会被拒绝，请使用 0.12.0 或更高 Release 附带的签名包。导入的运行时不会随 APK 升级被自动替换，直到在设置页点击“重建运行时”。0.13.1 起 l2s 与用户文件同在 userdata 的原文件目录中，运行时替换不影响它。
- **用户数据恢复限制**：支持格式 1 的明文 ZIP / `.dshenc`；恢复只涉及 dsh/ 与 workspace/，路径穿越、未知文件和超出恢复目录的符号链接会被拒绝。恢复前显示预览，可选择全部、仅登录与设置、仅工作区；仅登录与设置替换 `.credentials.yaml`、`.anonymous-user-id` 和 `profiles/`，仅工作区替换 `workspace/`。加密备份口令至少 8 个字符且不保存，忘记口令无法恢复；错误口令或篡改不会改动当前数据，可用正确口令重试。有效的外部符号链接会在导出时展开为实际内容，恢复后不依赖运行时；同根内的 PRoot 默认 l2s 链（用户链接、中间链接和最终文件）会随备份保留并在恢复后仍可解析；失效外部链接会报告并跳过。明文 ZIP 可能泄露 API Key / 会话，请优先使用加密备份。
- **无障碍诊断始终可用（0.9.3）**：设置页新增固定按钮“无障碍诊断（始终可用）”，即使“屏幕读取（无障碍）”当前未开启也能打开诊断并复制；诊断新增 `AccessibilityManager` 已启用服务 ID，并为受限设置状态增加多种读取方式的回退与失败原因。无障碍日志的 connected / interrupted / unbound / destroyed 事件增加进程 pid、系统 `accessibility_enabled`、原始 `enabled_accessibility_services` 与 `AccessibilityManager` 服务 ID，便于区分“系统移除设置”“同时段 unbound/重绑”和“进程被杀后新进程无法绑定”。
- **0.13.3 验证（2027-01-02）**：JVM 单测 93 个（本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例跳过，Linux CI 运行）；仪器测试 19 个（本地 Android 15 x86_64 模拟器，`ANDROID_SERIAL=emulator-5554`，0 失败 0 跳过）；Android Lint 0 errors / 0 warnings。本地 API 35 x86_64 模拟器端到端：debug 0.13.3（versionCode 28）指向本地清单，DSH 页面加载后自动弹出“发现新版本 0.13.4（versionCode 29）”；点“立即更新”后前台服务下载 192,417,050 字节 APK 并校验 SHA-256，首次无“安装未知应用”权限时弹出引导，允许后返回自动继续，进入系统“Do you want to update this app?”确认页；确认后实测升级到 versionCode 29 / 0.13.4，缓存安装包与下载偏好被清理。另验证设置页手动“检查更新…”、更新后“已是最新版本”提示；release x64 全新安装可正常加载 DSH UI。release 构建：arm64 182,012,674 字节（sha256 `6e5d1642ca085e6a9b3301df854d1e9bb3203200fb8bf07888aebe87bea4bbdd`）、x86_64 191,682,146 字节（sha256 `f7da6259cb9d088897af34b4f5857d541e7308f67409ccbea2f29629af8de22c`）；versionCode 28 / 0.13.3、targetSdk 28、非 debuggable，两个 APK 证书 SHA-256 均为 `15756aaf3f5901135972de0f3e0be6a72e328eb1b50bf78508de4a0069194fae`。CI：Build APK run `53290435749` 成功（version-check / unit-test / lint / build；runtime 缓存命中，`Build bundled runtimes` skipped）；Pages run `53290434175` 成功（线上 `update.json` 与本地一致）；PRoot Regression run `53290435771` 成功（约 6 分 32 秒，API 35 `google_apis` x86_64）；Release `v0.13.3` 已发布（Latest，非 Pre-release，5 资产，2027-01-02T11:32:19Z）；Release 自动触发的 Emulator Smoke run `53291394930` 在约 2 分 9 秒通过。本地模拟器安装 release x64 后用线上 Pages 清单手动检查显示“已是最新版本 / 当前版本 v0.13.3”；清单中的两个 APK URL 均返回 HTTP 200。
- **0.13.3 功能限制**：应用内更新仅支持 arm64-v8a 与 x86_64，依赖 GitHub Pages 与 GitHub Releases 可达，未内置镜像 / 代理、断点续传、增量补丁或测试版通道；每次下载完整 APK，下载前要求可用空间至少为 `size*2+32MB`。更新包签名必须与当前安装一致，且只能升级到更高 `versionCode`；系统安装确认与“安装未知应用”授权不可绕过，不静默安装，部分 ROM 可能再弹 Play Protect 或厂商风险提示。0.13.2 及更早版本没有更新器，需要最后一次手动安装；本功能不更新运行时，也不修改 DSH 会话或工作区数据。
- **发布构建**：从 0.9.2 起 GitHub Release 的 APK 是 release 构建（`android:debuggable=false`），与 DSH Go 一致；此前 0.8.x–0.9.1 发布的是 debug 构建。CI 仍构建 debug APK 作为开发产物。
- **0.13.1 验证（2027-01-02）**：JVM 70 个（本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例按宿主能力跳过；Linux CI 运行）、仪器测试 17 个（模拟器，0 失败 0 跳过）、Android Lint `No issues found`。模拟器真实 0.13.0 → 0.13.1 覆盖升级（`adb install -r`，未卸载）：0.13.0 侧栏只见普通文件会话，集中 l2s fakelink 会话缺失；升级后 `extract.log` 记录 `l2s materialized for PRoot: links=4 storesRemoved=2 skipped=0 remaining=0`，会话文件变成普通文件，运行中的 PRoot 环境没有 `PROOT_L2S_DIR`，侧栏“未分组”恢复两个旧会话。另验证：同目录 fakelink 重启后仍列出；删除 `.complete` 强制重解压运行时后同目录 l2s 链与会话仍在；release x64 全新安装并启动到 DshService 前台 + 3080 监听 38.2 秒（手动轮询，不含 `emulator-smoke.sh` 的 20 秒预等待）。PRoot 5.1.107.107 的两个 ABI 运行时由原 ECDSA 密钥重签，`openssl` 对两包验证 `Verified OK`，公钥 SPKI 指纹不变。构建产物 `versionCode 26 / versionName 0.13.1`，APK 证书 SHA-256 与 0.13.0 相同。CI：Build APK run `53248578236` 成功（version-check / unit-test / lint / build；runtime 缓存未命中，两个 ABI 运行时从零重建成功）；Pages run `53248577022` 成功。Release v0.13.1 已发布（5 资产）；Release 自动触发的 Emulator Smoke run `53250027796` 在 2 分 35 秒通过。
- **0.13.2 验证（2027-01-02）**：JVM 单测 85 个（本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例跳过，Linux CI 运行）；仪器测试 17 个（本地 Android 15 x86_64 模拟器，`ANDROID_SERIAL=emulator-5554`，0 失败 0 跳过）；Android Lint `No issues found`。模拟器真实 UI：修复按钮预览显示将挂回 2 个会话，跳过已归档 / 已归属 / 空会话各 1 个，应用并重启后侧栏两个会话回到 `workspace` 组；项目页新建 / 导入 / 重命名、已注册保护，官方侧栏出现 Test Project，新会话 header `cwd=/root/workspace/projects/test-renamed`；只读存储页显示各项统计与跳过计数。release x64 全新安装到引擎 ready 约 45 秒；PRoot 回归在全新 release 与 CI 中均通过（真实 PRoot 读取 fixture 字节一致，真实 DSH 侧栏会话标记 0→2）。构建产物 `versionCode 27 / versionName 0.13.2`，APK 证书 SHA-256 不变。CI：Build APK run `53282840629` 成功（version-check / unit-test / lint / build；runtime 缓存命中）；Pages run `53282839029` 成功；PRoot Regression run `53282840544` 成功（约 4 分 55 秒，API 35 `google_apis` x86_64；API 30 AOSP 镜像 WebView 渲染空白且 uiautomator 不暴露 DOM，诊断 run `53281664164`）；Release `v0.13.2` 已发布（Latest，非 Pre-release，5 资产）；Release 自动触发的 Emulator Smoke run `53283648894` 在 2 分 11 秒通过。
- **0.13.2 功能限制**：会话修复只处理未归档、非空、当前不属于任何 Workspace 且 cwd 精确匹配某个 Workspace 默认环境主目录的会话；其他会话只计数跳过，不改归档 / 标题 / 空会话状态。项目工作区与默认工作区共用同一个 PRoot bind，所以项目也在现有备份、仅工作区恢复和导出范围内；App 不创建或删除 DSH Workspace 记录，已注册项目的标题只能在官方 UI 改。存储页完全只读，不提供清理按钮；同目录 `.l2s` 计入所在目录，不做孤儿分析或删除，旧集中式 `userdata/l2s` 只在存在时报告。
- **0.13.0 验证**：JVM 69 个、仪器 16 个全部通过，Android Lint 0 issues。模拟器端到端迁移：先在旧 `rootfs/root/.l2s` 放入字节并建立 userdata / workspace / rootfs 符号链接，再启动 App；`dsh.log` 记录 `l2s migrated to userdata: files=1 links=3 legacyRemoved=true`，旧目录删除、链接改写到 `files/userdata/l2s` 且字节可读，运行中的 Proot 环境变量为 `PROOT_L2S_DIR=.../files/userdata/l2s`。删除 `.complete` 强制重建运行时后，持久 l2s 字节与 userdata 链接仍有效；`SettingsActivity` 改为 `exported=false` 后，Launcher 长按“运行状态”静态快捷方式仍能打开设置页（debug 与 release 均实测）。备份/恢复测试验证 userdata/l2s 链接展开为普通文件，删除目标后仍可恢复。release x64 卸载后全新安装，`scripts/emulator-smoke.sh` 73.0 秒通过；release WebView 正常加载 DSH Preview Notice；全新安装后 Proot 环境也确认使用持久 l2s。构建产物 `versionCode 25 / versionName 0.13.0`。CI：Build APK run `53242506958`、Pages run `53242505527`、Release 自动触发的 Emulator Smoke run `53243088092`（smoke job 2 分 34 秒）均成功。
- **0.12.1 验证**：JVM 67 个、仪器 13 个全部通过，Android Lint 0 issues。调试构建在 Android 15 x86_64 模拟器真实 WebView 中验证：monitor 传入的 bridge token 为 64 位十六进制且未暴露为 window 全局；无 token 的 `appendBlobChunk` 返回 `false`；有效 token 的主题切换可改变系统状态栏。release x64 卸载后全新安装，经 `scripts/emulator-smoke.sh` 91.4 秒通过（DshService 前台、3080 端口监听），DSH 官方 UI 正常加载。构建产物 `versionCode 24 / versionName 0.12.1`。CI：Build APK run `52772118467`、Pages run `52772115511`、Release 自动触发的 Emulator Smoke run `52773277133`（2 分 37 秒）均通过。
- **WebView bridge 残余风险（0.12.1）**：继续使用 `addJavascriptInterface`，因此对象仍对所有 frame 可见；token 使外部 / 跨源 frame 无法调用，但没有迁移到 `WebViewCompat.addWebMessageListener`。同源 XSS 或本地 DSH UI 被攻陷不在 token 防护范围内。第三方 Cookie 与 mixed content 设置未改。
- **0.12.0 验证**：JVM 63 个、仪器测试 13 个全部通过，Android Lint 0 issues。模拟器真实 UI 验证工作区导入落盘、导出到 SAF 新建目录（含 Inbox 子目录）、系统分享文本进入 Inbox、加密备份解密后的预览与恢复范围单选、仅登录与设置恢复后工作区保持不变；另验证分享文件、未签名运行时包拒绝与选择性恢复自动化测试。0.11.0 的加密备份 / 日志轮转、0.10.1 的 `.l2s` 修复继续保留。构建产物 `versionCode 23 / versionName 0.12.0`。
- 运行时在 `filesDir/runtime/rootfs`，用户数据在 `filesDir/userdata`；卸载 App 会全部丢失。
- 首次解压约 1.2–1.3 GB，需要约 2 GB 可用空间；0.13.3 release APK 为 173.58 MiB（arm64）/ 182.80 MiB（x86_64），相比 0.9.4 减小约 13 MB。

## 旧会话在“未分组”时移回 workspace

DSH 0.4.0-rc.2 的官方 UI 不支持把已有会话移到另一个 workspace（拖动仅在同一组内排序），也没有对应 API。0.13.0 读取失败时被 DSH 从 workspace 归属中过滤掉的会话，在 0.13.1 恢复可读性后会位于“未分组”。0.13.2 起直接用设置页按钮：

1. 打开 DSH Lite 设置页（通知栏“DSH Lite 运行中”通知 → “设置”，或长按应用图标 → “运行状态”）。
2. 点“修复未分组会话…” → “继续”。引擎会先停止并显示预览：将挂回哪些会话、各自属于哪个 Workspace，以及跳过原因计数（已归档 / 空会话 / 已属于 Workspace / cwd 未匹配 / 缺少或损坏的会话日志）。
3. 确认无误后点“应用并重启”（原本未运行则显示“应用”）。它只改 `workspace.json` 中的会话归属与 `updatedAt`，不碰会话日志、标题和归档状态；写前在同目录生成 `workspace.json.bak-<时间戳>`，原子替换并重新解析校验，失败自动恢复原文件。完成后自动重启引擎。
4. 应用后回到侧栏，会话会出现在匹配的 workspace 组内。如果预览后 `workspace.json` 又发生变化，应用会被拒绝并要求重新预览。

仍然保留命令行脚本作为备用（[docs/repair-workspace.mjs](docs/repair-workspace.mjs)），逻辑相同，适合排查或自动化：

1. 在 DSH 打开一个旧会话 → 右上角“打开右侧边栏” → “New terminal” → 选择 `bash`。
2. 在终端下载并预览：

   ```bash
   node -e 'fetch("https://maizioo123.github.io/dsh-lite-android/repair-workspace.mjs").then(r=>{if(!r.ok)throw Error(r.status);return r.text()}).then(t=>require("fs").writeFileSync("/tmp/repair-workspace.mjs",t))'
   node /tmp/repair-workspace.mjs
   ```

   第一行用单引号包裹整个 Node 脚本，避免交互式 bash 把 `!` 当成历史展开（`!r.ok: event not found`）。脚本会列出将挂回的未归档、非空会话；归档会话、空会话、已属于其他 workspace 的会话会被跳过。若手机终端里不方便输入长命令，也可以把脚本下载到手机的 `Download`，在 DSH Lite 设置页用“导入文件到工作区（SAF）”导入，再在终端运行 `node r.mjs`（预览）和 `node r.mjs --apply`。
3. 确认列表无误后应用并立即重启引擎：

   ```bash
   node /tmp/repair-workspace.mjs --apply
   ```

   回到 DSH Lite 设置页点击“重启”（或停止后启动），期间不要做新建会话 / 归档 / 置顶等 workspace 操作。重启后会话会出现在匹配的 workspace 组内。
4. 脚本会在 `storages/workspace.json` 同目录写一个 `workspace.json.bak-<时间戳>`；如需回退可用它。脚本源码：[docs/repair-workspace.mjs](docs/repair-workspace.mjs)。

## 项目工作区

0.13.2 起设置页有“项目工作区…”。项目就是 `/root/workspace/projects/<名称>` 下的普通目录（宿主 `files/userdata/workspace/projects/<名称>`），不新增 bind，仍使用现有工作区根、沙箱授权、备份和导出。

- 新建项目：输入名称（允许中文和空格；不能为空、`.`、`..`，不能包含 `/`、`\` 或控制字符，不能以 `.l2s.` 开头）。创建后可复制 guest 路径。
- 添加为 DSH Workspace：到 DSH 官方 UI 侧栏 → 添加项目 / Workspace → 选择页面显示的路径，例如 `/root/workspace/projects/我的项目`。Workspace 记录由官方 UI 创建和维护，App 不写 `workspace.json`。
- 导入文件：项目行 → “导入文件”，支持多选；同名不覆盖，按现有规则追加 `-1`、`-2`；导入期间设置页的数据操作会互斥。
- 重命名：仅尚未加入 DSH Workspace 的项目可以改目录名。已加入的项目请在官方 UI 改标题；无法读取 `workspace.json` 时会拒绝改目录名，以免 Workspace 找不到目录。
- 项目包含在工作区的备份、仅工作区恢复和导出的数字里；本页不提供删除，也不改会话。

## 存储占用（只读）

设置页“存储占用（只读）…”在后台计算并显示：运行时 rootfs、旧/临时残留（`rootfs.old` / `rootfs.tmp`）、日志、缓存/临时、WebView 数据、DSH 配置/会话/凭据、工作区（含 Inbox 与项目）、其中项目目录、旧集中式 `.l2s`（如仍存在）以及设备可用/总空间。页面不提供清理按钮，不会修改或删除任何文件；不跟随符号链接、不访问 `/sdcard`。同目录 `.l2s` 条目计入所在目录，不在这里分析或清理孤儿条目。

## 安装

1. 到 [Releases](https://github.com/MaizioO123/dsh-lite-android/releases) 下载对应 APK：手机 / 平板选 `arm64`，x86_64 模拟器选 `x86_64`。
2. 允许“未知来源”安装，或 `adb install -r -t DSH-Lite-0.13.3-arm64.apk`。
3. 首次启动等待解压（模拟器上约 74 秒），随后进入官方 DSH UI；点 **Add API Key** 或 **Sign in**。

系统要求：Android 8.0+（minSdk 26）。targetSdk 28 是刻意选择，为了让 App 私有目录里的自带二进制可以执行；这个包不面向 Google Play。

## 应用内更新

0.13.3 起，已安装 0.13.3 或更高版本后可以直接在 App 内更新 APK；0.13.2 及更早版本还没有更新器，需先手动安装一次 0.13.3。

- **检查时机**：DSH 页面加载完成且引擎运行时自动检查；回到前台也会检查。成功检查后 24 小时内不重复，失败后 4 小时再试；跳过的版本在出现更高 `versionCode` 前不再自动提示。设置页“应用更新（检查更新…）”手动检查不受节流限制；自动检查开关默认开启，关闭后仍可手动检查。
- **更新清单**：`docs/update.json` 随 GitHub Pages 发布（<https://maizioo123.github.io/dsh-lite-android/update.json>），包含 `schema`、`versionCode`、`versionName`、`releaseNotes`、`releaseUrl` 与两个 ABI 的 `name`、`url`、`size`、`sha256`。只发匿名 GET；正式版固定使用 HTTPS Pages 清单，APK 只允许 `github.com/MaizioO123/dsh-lite-android/releases/download/` 或 `maizioo123.github.io/dsh-lite-android/` 下的 HTTPS 地址。检查与下载的 URL 白名单在 `UpdateManifest.kt`。
- **下载与安装**：独立前台服务 `UpdateDownloadService` 下载（通知进度、取消、空间检查 `size*2+32MB`），完成后写 `UpdatePrefs` 并由 `UpdateManager` 再次校验 SHA-256、APK 包名、versionCode 与签名。通过后启动 `PackageInstaller` 会话，由系统弹确认框；应用声明 `REQUEST_INSTALL_PACKAGES`，没有权限时用 `ACTION_MANAGE_UNKNOWN_APP_SOURCES` 引导并保存待继续状态。不用 FileProvider，不新增第三方依赖。安装结果由 `UpdateInstallReceiver` 接收：成功删除缓存；取消或失败保留 APK 供手动重试。
- **边界**：只做 APK 更新，不含运行时 rootfs 自动更新；不静默安装；不下载清单之外的地址；不跟随更新流程修改 DSH 官方 Web UI。首次安装/更新到本版后，后续版本即可使用应用内更新。
- **发版顺序**：常规版本先上传两个 APK 与运行时包到 GitHub Release，确认资产可下载，再推送包含新 `docs/update.json` 的 Pages 部署，避免客户端看到新版本但下载 404。0.13.3 是首次引入更新器，清单与 Release 同批发布；旧版客户端没有更新器，不会触发下载。用 `scripts/update_manifest.py` 生成清单（自动读取 Gradle 版本并从 APK 计算大小与 SHA-256），`scripts/check_version.py` 会校验清单中的版本、文件名、URL、大小与哈希格式。
- **调试**：仅 debuggable 构建可用私有 SharedPreferences `dsh_update_debug` 的 `manifest_url` 覆盖清单地址，并允许 `127.0.0.1 / localhost / 10.0.2.2` 的 http(s) 更新源用于模拟器端到端；release 构建忽略该覆盖。正式清单地址为 `https://maizioo123.github.io/dsh-lite-android/update.json`。

## 技术架构

```text
┌──────────────────────── Android App (Kotlin) ────────────────────────┐
│ MainActivity：解压进度 / 错误页 / 重试 → 全屏 WebView 官方 DSH UI     │
│ DshService（前台服务）：启动/停止 proot，绑定 userdata，写脱敏日志    │
│ DeviceInfoMcp：原生 MCP 服务（设备信息/手机操控，127.0.0.1 + token）  │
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

push 到 `main` 或手动触发 `Build APK`：工作流先并行运行三个检查（`version-check` 版本一致性、`unit-test` JVM 单测、`lint` Android Lint），三者都通过后才会进入 `build`。`build` 会恢复按 `runtime/**` 哈希缓存的 `runtime-out/arm64-v8a` 与 `runtime-out/x86_64`，命中时跳过运行时生成，再编译 debug APK，并在运行记录底部上传 `dsh-lite-debug-apks` artifact。检查失败时仍会上传单元测试 / lint 报告。

### 发布前模拟器烟测

`Emulator Smoke` workflow 在 Release 发布或手动指定 tag 时运行：先按 android-emulator-runner 文档添加 udev 规则，使 runner 用户可访问 `/dev/kvm`，再在 GitHub-hosted Ubuntu 24.04 的 API 30 AOSP x86_64 模拟器上安装下载的 x86_64 Release APK，用 `scripts/emulator-smoke.sh` 检查 DshService 前台和 `/proc/net/tcp` 的 3080 端口监听。GitHub-hosted runner 的 `/dev/kvm` 默认不属于 runner 用户；缺少该规则时 action 会退化为纯软件 TCG，首次 1.2 GB 运行时解压会超出等待窗口。2026-12-30 的 run `52760172834` 启用 KVM 后 2 分 34 秒通过。本地也可以对已连接的 x86_64 模拟器直接运行同一脚本。

`PRoot Regression` workflow 另在 push 到 `main`（相关路径变化）或手动触发时运行：恢复 / 构建运行时缓存，编译 x86_64 debug APK，在 API 35 `google_apis` x86_64 模拟器（KVM）上运行 `scripts/prroot-regression-emulator.sh`。脚本有模拟器 / `adb root` 守卫，拒绝在实体设备上运行；首次启动的 Preview Notice / Get started 弹窗与全新安装空 `workspaceIds` 都已在脚本中处理，结束时恢复原 `workspace.json` 并清理 fixture。

### 发布前检查（本地，建议每次发版前跑）

```bash
python3 scripts/check_version.py
./gradlew :app:testArm64DebugUnitTest :app:lintArm64Debug --stacktrace --no-daemon

# 仪器测试前先断开真机，并只指定模拟器串口，避免测试卸载真机上的 App
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedX64DebugAndroidTest --stacktrace --no-daemon

# 已连接的 x86_64 模拟器：安装 release APK，确认 DshService 前台且 3080 端口监听
bash scripts/emulator-smoke.sh app/build/outputs/apk/x64/release/app-x64-release.apk
```

- JVM 单测 93 个（本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例按宿主能力跳过，Linux CI 运行），覆盖文件名 / SAF 路径校验、敏感规则、主题解析、组件 ID、Landlock 探测、无障碍恢复、l2s 持久化迁移、备份加密、日志轮转、签名验签、生产 arm64 签名 fixture、设置页导出状态，以及更新清单解析 / 版本与 ABI 选择 / 节流 / URL 白名单 / 偏好设置（0.13.3）。仪器测试 19 个，覆盖操控策略、数据备份 / 选择性恢复、l2s 迁移与不可读 bind 占位目录、工作区导入 / 分享、运行时包签名 / 未签名拒绝，以及更新包解析 / 签名比对（0.13.3）。
- Lint 已设置 `abortOnError = true`；`ExpiredTargetSdkVersion` 因 targetSdk 28 是有意选择而禁用，其余错误必须修复。当前为 `No issues found`（0 errors / 0 warnings）。
- `scripts/check_version.py` 校验 `app/build.gradle.kts` 的 `versionName` / `versionCode` 与 README、GitHub Pages、CHANGELOG、安装包文件名一致，并校验 `docs/update.json` 的 schema、版本、ABI 文件名、GitHub Release URL、大小与 SHA-256 格式。

### 本地

要求：JDK 17、Android SDK Platform 36 / build-tools 36.1.0、Gradle wrapper（随仓库提供）；运行时构建需要 Linux x86_64（WSL2 或 Ubuntu 容器）以及 Node.js/npm、python3、curl、xz、dpkg-deb。

```bash
# 1) 在 Linux（或 WSL）里生成运行时并放进 flavor 资源目录
bash runtime/build-runtime.sh arm64-v8a x86_64
bash runtime/install-assets.sh
# 运行时包签名私钥通过 RUNTIME_SIGNING_KEY 指定，默认 ~/.config/dsh-lite/runtime-signing-key.pem
bash runtime/make-pack.sh

# 2) 编译 APK（Windows 的 PowerShell 里同样可执行 gradlew.bat）
./gradlew :app:assembleArm64Debug :app:assembleX64Debug
```

产物在 `app/build/outputs/apk/<flavor>/debug/app-<flavor>-debug.apk`。运行时资产（约 170–180 MB/ABI）不进 Git，首次构建约需下载 500 MB。`make-pack.sh` 额外生成带 `manifest.sig` 的 `runtime-pack-<abi>.zip`，可通过设置页导入，无需重装 APK；未配置签名私钥时脚本会明确失败，私钥不进入仓库。

> **构建注意（2027-01-02）**：0.13.1 已将 PRoot 固定版本升级为 `5.1.107.107`（Termux 已下架旧的 `5.1.107.106`），并同步更新两个 ABI 的 deb SHA-256。干净缓存的 `runtime/build-runtime.sh` 现在会下载 `5.1.107.107`，不再因 404 失败；`runtime-out` 缓存 key 随 `runtime/**` 变化，CI 会从零重建运行时。0.13.0 的 `runtime/README.md` 历史 `.l2s` 说明已纠正。

本地 Android 15 x86_64 硬件加速模拟器上，卸载后全新安装 release x64，到脚本确认 DshService 前台、3080 端口监听：0.13.0 实测 73.0 秒，0.12.1 为 91.4 秒，0.12.0 为 71.2 秒（均包含安装和首次运行时解压，存在模拟器启动波动）。

发布时将 APK 与已签名运行时包放进同一目录（APK 文件名必须是 `DSH-Lite-<version>-<arm64|x86_64>.apk`），先用真实 APK 生成更新清单，再生成校验和：

```bash
python3 scripts/update_manifest.py \
  --arm64 DSH-Lite-0.13.3-arm64.apk --x86_64 DSH-Lite-0.13.3-x86_64.apk \
  --notes-file /path/to/update-notes.txt
python3 scripts/check_version.py
python3 scripts/release_checksums.py <asset-dir>
cd <asset-dir> && sha256sum -c SHA256SUMS
```

签名：仓库不包含签名密钥。要在本地用固定签名，复制 `keystore.properties.example` 为 `app/keystore.properties` 并填入自己的 keystore；没有该文件时 debug 构建使用 Android 默认 debug keystore。没有 `keystore.properties` 的 release 构建不会签名。

更细的运行时步骤见 [runtime/README.md](runtime/README.md)。

## 目录

```text
app/                         Android App（Kotlin，单 module）
  src/main/java/...           MainActivity / DshService / SettingsActivity / 设备工具与读取器
  src/test/java/...           纯逻辑 JVM 单元测试（JUnit 4）
  src/androidTest/java/...    仪器测试（策略、备份/恢复、运行时包）
  scripts/emulator-smoke.sh   发布前 x86_64 模拟器启动烟测脚本
  scripts/prroot-regression-emulator.sh  PRoot fakelink + 真实 DSH 会话列表回归脚本
  scripts/release_checksums.py 生成发布资产 SHA256SUMS
runtime/                     运行时构建脚本与 DNS 预加载
  build-runtime.sh           下载并组装 Ubuntu + Node + DSH + PRoot
  install-assets.sh          把 runtime-out 复制到 app/src/<flavor>
  make-pack.sh               生成可导入的运行时更新包（ZIP）
docs/                        GitHub Pages 宣传页与截图
scripts/check_version.py      发版前版本号与 update.json 一致性检查
scripts/update_manifest.py    从两个正式 APK 生成 docs/update.json（大小 / SHA-256）
docs/update.json              应用内更新清单（随 Pages 发布）
.github/workflows/            CI（构建、运行时缓存、PRoot Regression）与 release 触发的 Emulator Smoke
```

## 路线图

- 手机端更多体验细节（按真机反馈）
- 手机操控的更多场景与安全细化（更多应用策略/确认细项）
- 运行时更新包的在线下载与增量更新（当前支持本地可信 ZIP 导入）

## 许可证与致谢

- 本仓库代码以 [AGPL-3.0](LICENSE) 发布（其中 `runtime/direct/dns.mjs`、`proot-dns.mjs` 来自 [DSH Go](https://github.com/ccch1mneyyy/dsh-go)，同为 AGPL-3.0）。
- [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness) 及其 npm 依赖、Node.js、Ubuntu Base、Termux PRoot（GPL-2.0）等第三方组件各有自己的许可，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 公开分发或二次分发构建产物前，请自行确认所有第三方许可与源码提供义务；本项目不包含 DSH Go 的商标或素材。
