# 更新日志

## [0.13.3] - 2027-01-02

### 新功能
- **APK 应用内更新（仅 APK，不含运行时）**：新增 `UpdateManifest` / `UpdateChecker` / `UpdatePrefs` / `UpdateManager` / `UpdateDownloadService` / `UpdateInstaller` / `UpdateUi`，原生壳层实现检查、提示、下载、校验与系统安装确认，不改 DSH 官方 Web UI。
  - **检查**：DSH 页面加载完成且引擎运行 4 秒后自动检查；回到前台也会检查。成功检查后 24 小时内不重复，失败后 4 小时再试；默认开启，可在设置页“应用更新”关闭。设置页“检查更新…”手动检查不受节流限制。读取 Pages 静态清单 `docs/update.json`，按 `versionCode` 判断是否有新版本，按当前安装 APK 的 ABI 选择 `arm64-v8a` / `x86_64` 资源；不调用 GitHub API，不携带账号或设备标识。
  - **提示**：发现新版本弹原生对话框，显示当前版本、新版本、versionCode 与更新说明，按钮“立即更新 / 跳过此版本 / 稍后”。跳过的版本在出现更高 `versionCode` 前不再自动提示；手动检查仍会提示。
  - **下载**：独立前台服务 `UpdateDownloadService` 下载到 `cacheDir/updates/<asset>.part`，通知与对话框显示进度、支持取消；下载前检查可用空间（`size*2+32MB`），校验预期大小与 SHA-256，成功后原子改名并写入待安装偏好；取消或失败删除 `.part`。
  - **安装**：下载完成后在后台重新计算 SHA-256，并用 `PackageManager.getPackageArchiveInfo` 检查包名、versionCode 与签名证书；通过后用 `PackageInstaller` 会话（`MODE_FULL_INSTALL`）把 APK 流式写入 `base.apk` 并提交系统确认。首次缺少权限时弹“需要允许安装应用”，通过 `ACTION_MANAGE_UNKNOWN_APP_SOURCES` 跳到系统授权页，返回后自动继续；结果由非导出 `UpdateInstallReceiver` 接收。系统确认始终保留，不静默安装，不需要 FileProvider。成功后删除缓存并清理下载偏好；取消或失败保留已校验安装包供手动重试。
  - **安全边界**：正式构建清单固定为 `https://maizioo123.github.io/dsh-lite-android/update.json`；APK 只允许 HTTPS 且属于 `github.com/MaizioO123/dsh-lite-android/releases/download/` 或 `maizioo123.github.io/dsh-lite-android/`。仅 debuggable 构建可通过私有 SharedPreferences `dsh_update_debug.manifest_url` 使用 `127.0.0.1 / localhost / 10.0.2.2` 的本地更新源做测试，release 忽略覆盖。新增 `REQUEST_INSTALL_PACKAGES` 特殊访问，不新增危险权限、第三方依赖或 FileProvider。
  - **边界**：不含运行时 rootfs 自动更新；DSH 新版本仍通过新的 DSH Lite APK 一起发布或走现有签名运行时 ZIP 导入。0.13.2 及更早版本没有更新器，需要最后一次手动安装 0.13.3。

### 发布与工具
- 新增 `scripts/update_manifest.py`：从两个正式 APK 读取实际大小与 SHA-256，结合 `app/build.gradle.kts` 的 `versionCode` / `versionName` 生成 `docs/update.json`（schema 1、releaseNotes、releaseUrl、两个 ABI 的 name/url/size/sha256）。
- `scripts/check_version.py` 新增校验 `docs/update.json` 的 schema、版本号、发布页 URL、ABI 安装包文件名、GitHub Release 下载 URL、正整数大小与 64 位小写十六进制 SHA-256，并校验 Gradle 的 `versionCode`。
- `docs/update.json` 随现有 Pages workflow 发布；发版顺序为先上传 Release 资产（APK、运行时 ZIP、SHA256SUMS），再发布更新清单，避免客户端看到新版本却下载 404。发布资产清单移除旧 0.13.2 APK，`SHA256SUMS` 重新生成（运行时 ZIP 未改动）。
- 版本：`versionCode 28 / versionName 0.13.3`，minSdk 26 / targetSdk 28；包名、签名证书与 0.13.2 相同（证书 SHA-256 `15756aaf3f5901135972de0f3e0be6a72e328eb1b50bf78508de4a0069194fae`），可覆盖安装保留数据。

### 测试与验证
- JVM 单测 93 个：新增 `UpdateManifestTest`（5 个：清单解析、畸形清单拒绝、版本 / ABI / URL 评估、域名与本地调试白名单、节流与失败重试）与 `UpdatePrefsTest`（3 个：自动检查默认值与持久化、检查时间与跳过版本、下载状态与待安装标志一起清理）。本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例跳过，Linux CI 运行。
- 仪器测试 19 个：新增 `UpdateInstallerInstrumentedTest`（2 个：检查已安装 APK 的包名 / versionCode / 签名，拒绝非 APK 文件）；本地 Android 15 x86_64 模拟器 `connectedX64DebugAndroidTest` 全部通过，0 失败 0 跳过。Android Lint 0 errors / 0 warnings。
- 本地 API 35 x86_64 模拟器端到端（debug 0.13.3 versionCode 28 → 临时测试 APK 0.13.4 versionCode 29）：引擎就绪后自动弹出“发现新版本 0.13.4”；点“立即更新”后前台服务下载 192,417,050 字节并校验 SHA-256；首次无权限时弹引导，“去开启”进入系统授权页，允许后返回自动继续并弹出系统“Do you want to update this app?”确认页；确认后实测升级到 versionCode 29 / 0.13.4，缓存目录与更新偏好清理。另验证设置页手动“检查更新…”（含缓存复用路径）与更新后“已是最新版本”提示；release x64 全新安装可正常加载 DSH UI。
- 修复端到端发现的两个时序问题：进度对话框关闭后窗口焦点异步恢复，导致下载完成/失败提示被跳过（`onWindowFocusChanged` / 短延迟重查）；关闭“去开启”对话框时焦点短暂回到 Activity，误清待授权标志（拆分 `onWindowFocusGained` 与 `onResume` 的授权处理）。
- release 构建：arm64 182,012,674 字节（sha256 `6e5d1642ca085e6a9b3301df854d1e9bb3203200fb8bf07888aebe87bea4bbdd`）、x86_64 191,682,146 字节（sha256 `f7da6259cb9d088897af34b4f5857d541e7308f67409ccbea2f29629af8de22c`）；`aapt2` 确认 versionCode 28 / versionName 0.13.3、targetSdk 28、非 debuggable；`apksigner` 确认两个 APK 证书 SHA-256 与 0.13.2 相同。
- CI：Build APK run `53290435749` 成功（version-check / unit-test / lint / build；runtime 缓存命中，`Build bundled runtimes` skipped）；Pages run `53290434175` 成功（线上 `update.json` 与本地一致）；PRoot Regression run `53290435771` 成功（约 6 分 32 秒，API 35 `google_apis` x86_64）；Release `v0.13.3` 已发布（Latest，非 Pre-release，5 资产）；Release 自动触发的 Emulator Smoke run `53291394930` 在约 2 分 9 秒通过。本地模拟器安装 release x64 后用线上 Pages 清单手动检查显示“已是最新版本 / 当前版本 v0.13.3”，清单中两个 APK URL 均返回 HTTP 200。

## [0.13.2] - 2027-01-02

### 新功能
- **修复未分组会话（设置页按钮）**：新增 `WorkspaceRepair` 纯逻辑与 `SettingsRepair` 流程。停止引擎后预览要挂回的会话（按 header `cwd` 精确匹配 `workspaceIds` 顺序中的第一个 Workspace 默认环境主目录），并统计跳过原因：已归档、空会话、已属于 Workspace、cwd 未匹配、缺少/损坏会话日志。只处理未归档、非空、当前未归属的会话；只修改 `workspace.json` 的 `sessionIds` 与 `updatedAt`，不改会话日志、标题与归档状态。应用前校验 `workspace.json` SHA-256（预览后变化即拒绝），先写同目录 `workspace.json.bak-<时间戳>`，再临时文件 + fsync + 原子替换；替换后重新解析并核对每条归属，失败恢复原文件。完成后自动重启引擎。zstd 会话日志用 `zstd-jni` 流式读取 header 与第二条非空行，不解压整份日志。
- **项目工作区（简化方案）**：新增 `Projects` 逻辑与 `ProjectsActivity`。项目是现有 `files/userdata/workspace/projects/<名称>`（guest `/root/workspace/projects/<名称>`）下的普通目录，**不新增 bind、不放宽 `workspaceRoot`、不写 Workspace 记录**，因此自动落在现有工作区沙箱授权、备份、仅工作区恢复与导出范围内。支持新建（名称校验，允许中文/空格）、复制 guest 路径、SAF 导入文件（复用不覆盖规则与互斥）、重命名尚未加入 DSH Workspace 的项目；已加入或 `workspace.json` 不可读时拒绝物理改名。DSH 官方 UI 可以直接把该嵌套路径添加为 Workspace，新建会话默认 cwd 即项目目录。
- **存储占用（只读）**：新增 `StorageReport` 与 `StorageActivity`，后台统计运行时 `rootfs`、旧 / 临时残留（`rootfs.old`、`rootfs.tmp`）、日志、缓存 / 临时、WebView 数据、`userdata/dsh`、`workspace`（含 Inbox 与项目）、其中 `projects`、旧集中式 `userdata/l2s`（如存在）以及设备可用 / 总空间。不跟随符号链接、不访问 `/sdcard`、不提供清理按钮，不修改或删除任何文件；同目录 `.l2s` 条目计入所在目录，不做孤儿分析或删除。

### 防回归与构建
- 新增 `scripts/prroot-regression-emulator.sh` 与 `scripts/fixtures/prreg-session.v4.jsonl.zstd`：在模拟器上把合成 DSH 会话日志布置成同目录 PRoot fakelink 链（可见链接 → `.l2s` 中间链接 → `.l2s` 最终文件）并加入 `workspace.json`，用 App 自带 `libproot.so` 读取整份日志并逐字节比对，再重启 App 验证真实 DSH 侧栏会话列表增加。脚本带模拟器 / `adb root` 守卫，完成后恢复原 `workspace.json`、清理 fixture。
- 新增 `PRoot Regression` workflow（push main + 手动触发）：恢复/构建运行时缓存，编译 x86_64 debug APK，在 API 35 `google_apis` x86_64 模拟器（KVM）运行同一回归脚本。API 30 AOSP 镜像的 WebView 把 DSH UI 渲染为空白且 uiautomator 只暴露 WebView 节点，因此 `Emulator Smoke`（Release 触发）保持原有 release APK 引擎烟测，不追加 UI 回归。
- 新增依赖 `com.github.luben:zstd-jni:1.5.7-12`（Android AAR，BSD-2-Clause；host JVM 单测使用同版本 plain jar）。注意 DSH 的 `.jsonl.zstd` 约定第一帧只包含 header 一行；整体多行压缩会被 DSH 视为损坏并隐藏会话。

### 测试与验证
- JVM 单测 85 个：新增 `WorkspaceRepairTest`（6）、`ProjectsTest`（5）、`StorageReportTest`（4）；本机 Windows 有 3 个需要宿主符号链接的 `L2sStoreTest` 用例跳过，Linux CI 运行全部。
- 仪器测试 17 个：本地 Android 15 x86_64 模拟器 `connectedX64DebugAndroidTest` 全部通过，0 失败 0 跳过；Android Lint 0 errors / 0 warnings。
- 模拟器真实 UI 端到端：修复按钮预览 2 个挂回 + 3 类跳过各 1 个 → 应用并重启 → 侧栏回到 workspace；项目页新建 / 导入 / 重命名，已注册保护，DSH 侧栏出现项目 Workspace 并以 `/root/workspace/projects/test-renamed` 为新会话 cwd；只读存储页计算与跳过计数。
- PRoot 回归脚本在本地通过（WSL 调用 Windows adb 的路径适配包装）：PRoot 读取 fixture 字节一致，真实 DSH 侧栏 session action 标记 4→6。
- CI：Build APK run `53282840629` 成功（version-check / unit-test / lint / build；runtime 缓存命中）；Pages run `53282839029` 成功；PRoot Regression run `53282840544` 成功（约 4 分 55 秒，API 35 `google_apis` x86_64；API 30 AOSP 镜像 WebView 渲染空白且 uiautomator 无 DOM，诊断 run `53281664164`）；Release `v0.13.2` 已发布（Latest，非 Pre-release，5 资产）；Release 自动触发的 Emulator Smoke run `53283648894` 在 2 分 11 秒通过。

## [0.13.1] - 2027-01-02

### 数据恢复与 `.l2s` 回归修复
- **旧会话消失的根因**：0.13.0 把 PRoot `--link2symlink` 的集中存储放到 `files/userdata/l2s` 并通过 `PROOT_L2S_DIR` 指定。该路径位于 rootfs 和所有 bind 挂载之外；PRoot 对位于 bind 挂载（`/root/.dsh`）中的 fakelink 仍能用 `lstat` 伪装成普通文件，但解析 `open` 时会走 guest 路径翻译，目标不可达并返回 ENOENT。DSH 因此列不出旧会话，后续 workspace 写入还会过滤掉未能索引的会话 ID。数据字节没有丢失。
- **修复方案**：`L2sStore` 改为在引擎启动和运行时切换前，把指向旧 `rootfs/root/.l2s` 或 0.13.0 集中 `files/userdata/l2s` 的可见 fakelink 实体化为普通文件（用宿主解析最终字节、原子替换），验证用户数据无残留后删除旧存储目录。`DshService` 不再设置 `PROOT_L2S_DIR`；之后 PRoot 默认把中间/最终 l2s 文件放在原文件同目录，DSH 会话与 l2s 链一起留在 userdata 的 bind 挂载内，重建运行时不再影响它们。
- 恢复后的旧会话若在 0.13.0 已被 DSH 从 workspace 归属中过滤，会出现在“未分组”（或归档）中；本版不自动改写 `workspace.json` 的归属/归档状态。
- 备份/恢复继续展开旧的外部 l2s 链接；同根内的 PRoot 默认 l2s 链（用户链接、中间链接、最终文件）随备份保留并在恢复后可解析。

### 构建修复
- PRoot 固定版本升级为 **5.1.107.107**，同步更新 arm64 / x86_64 deb 的 SHA-256。修复 Termux 下架旧 `5.1.107.106` 后全新 clone / 干净缓存运行 `runtime/build-runtime.sh` 会 404 的问题。
- 新运行时不再创建 `rootfs/root/.l2s` 占位目录；两个 ABI 的运行时重新构建并用原 ECDSA 密钥重新签名。运行时代码/DSH 版本保持不变（0.4.0-rc.2 / Node 24.22.3 / Ubuntu 24.04.5）。
- `runtime/README.md` 更新为准确的 0.13.1 `.l2s` 说明。

### 测试与验证
- JVM 单测 70 个：`L2sStoreTest` 5 个（缺失/空存储、userdata 与旧 rootfs 存储实体化、普通符号链接保留、不可实体化时保留旧存储；本机 Windows 上 3 个需符号链接的用例按宿主能力跳过，Linux CI 运行）。仪器测试 17 个：`L2sStoreInstrumentedTest` 2 个、`DataBackupInstrumentedTest` 新增同根 PRoot l2s 链备份往返 1 个、`RuntimePackInstrumentedTest` 改为验证导入运行时前实体化。Android Lint 0 issues。
- 模拟器用真实备份数据复现并验证 0.13.0 → 0.13.1 升级：0.13.0 中一个会话是集中 l2s fakelink、另一个是普通文件，侧栏只显示普通文件会话；升级后迁移日志记录实体化，侧栏“未分组”恢复两个旧会话。
- 直接用 App 自带 PRoot 验证：集中 `files/userdata/l2s` 的链接 `lstat` 显示 818743 字节普通文件但 `head` 返回 `No such file or directory`；取消 `PROOT_L2S_DIR` 后 PRoot 默认布局在 userdata bind 与 rootfs 中创建/读取同目录硬链接均成功。
- CI：Build APK run `53248578236` 成功（version-check / unit-test / lint / build；runtime 缓存未命中，`Build bundled runtimes` 实际执行并成功）；Pages run `53248577022` 成功。Release v0.13.1 已发布（Latest，非 Pre-release，5 资产）；Release 自动触发的 Emulator Smoke run `53250027796` 在 2 分 35 秒通过。

## [0.13.0] - 2027-01-02

### 数据安全与迁移
- **`.l2s` 持久化**：`PROOT_L2S_DIR` 从可替换的 `files/runtime/rootfs/root/.l2s` 迁到 `files/userdata/l2s`。新增 `L2sStore`：复制旧链接存储、重写 userdata 与当前 rootfs 中的绝对符号链接、验证不再引用旧目录后才删除旧 `.l2s`。userdata 扫描失败会中止迁移；rootfs 扫描忽略 PRoot bind 占位目录（如 `rootfs/system`）的不可读错误，避免阻断引擎启动。
- 引擎启动、内置运行时重建和运行时包导入都在 rootfs 切换前准备持久 l2s；`RuntimeInstaller` 不再调用旧的 `RuntimeL2s.preserve` 复制逻辑。旧 rootfs `.l2s` 目录删除；新运行时里出现的空 `.l2s` 占位目录不再承载任何数据。
- **备份/恢复适配**：`DataBackup` 的内部链接判定从整个 `files/userdata` 改为当前导出的 `dsh/` 或 `workspace/` 根。持久 l2s 中的会话 / 附件链接会展开为普通文件内容，删除 l2s 目标后备份仍可完整恢复；同一根内的相对符号链接保持原行为。

### 安全与发布
- **SettingsActivity 不再导出**：`android:exported="false"`。静态快捷方式由 LauncherApps 以发布者身份启动，实测长按图标的“运行状态”快捷方式仍可打开设置页。
- **发布校验和**：新增 `scripts/release_checksums.py`，发布目录生成 `SHA256SUMS`（覆盖 APK 与已签名运行时包）；Release 附带该文件，可用 `sha256sum -c SHA256SUMS` 校验。

### 测试与验证
- JVM 单测 69 个：移除旧的 `RuntimeL2sTest`（3 个），新增 `L2sStoreTest`（4 个：复制并删除旧目录、合并与幂等、空目录、冲突保护）与 `ManifestSecurityTest`（1 个，SettingsActivity 非导出）。
- 仪器测试 16 个：新增 `L2sStoreInstrumentedTest`（2 个：链接重写与链式存储、不可读 bind 占位目录）和 `DataBackupInstrumentedTest.persistentL2sUnderUserdataIsExportedAsPortableFileContent`；`RuntimePackInstrumentedTest` 改为验证导入运行时前迁移旧 l2s 并重写用户链接。
- 模拟器端到端：旧布局注入后启动，日志 `l2s migrated to userdata: files=1 links=3 legacyRemoved=true`；旧目录删除、userdata/workspace/rootfs 链接改写到持久目录、字节可读；运行中的 Proot 环境 `PROOT_L2S_DIR` 为 `files/userdata/l2s`；删除 `.complete` 强制重建运行时后持久 l2s 与会话链接仍有效。SettingsActivity `exported=false` 后快捷方式实测成功。
- release x64 卸载后全新安装：`scripts/emulator-smoke.sh` 73.0 秒通过，DSH 官方 UI 正常加载；fresh Proot 环境确认 `PROOT_L2S_DIR=files/userdata/l2s`，持久目录中有 DSH native 模块链、rootfs `.l2s` 为空。release 下 Launcher “运行状态”静态快捷方式仍打开设置页。
- CI：Build APK run `53242506958`（runtime 缓存命中，`Build bundled runtimes` skipped）、Pages run `53242505527`、Release 自动触发的 Emulator Smoke run `53243088092`（smoke job 2 分 34 秒）均成功。
- 构建注意：Termux 上游已把固定的 proot 5.1.107.106 替换为 5.1.107.107；干净缓存构建会 404，当前 CI 依赖既有 runtime-out 缓存。升级 PRoot 并重建/重签运行时包属于后续单独事项；`runtime/README.md` 的 `.l2s` 段落暂保持旧说明，以主 README / DEVELOPMENT 为准。

## [0.12.1] - 2026-12-30

### 安全
- **WebView 精确 origin 白名单**：WebView 顶层导航与引擎返回的界面 URL 只允许 `http://127.0.0.1:<EngineState.port>`。其他本地端口、`localhost` 别名、其他 scheme 和外部 host 不再加载进 WebView；外部链接仍交给系统浏览器。`onPageFinished` 的 monitor 脚本注入也只在精确 origin 成立时执行。
- **JS bridge token**：每个 MainActivity / WebView 会话用 `SecureRandom` 生成 256 位随机 token；`DSHLiteUI.setDark` 与 `DSHLiteDownload.appendBlobChunk` / `finishBlob` / `failBlob` 每个方法先校验 token，缺失或错误直接忽略。token 只通过 native 注入的闭包参数传给 monitor 包装脚本与 Blob 下载脚本，不放到 `window` 全局、DOM、URL 或 Cookie。外部 iframe 仍能看到 bridge 对象，但没有 token 无法调用。
- 保留 `addJavascriptInterface`（尚未迁移到 `WebViewCompat.addWebMessageListener`），未改动第三方 Cookie 与 mixed content 设置。

### 测试
- JVM 单测 67 个：新增 `WebViewSecurityTest` 4 个，覆盖精确 origin 接受 / 拒绝（含端口、scheme、`localhost`、userinfo 与畸形 URL）、token 随机性与精确匹配。
- 仪器测试 13 个全部通过；lint `No issues found`。
- 调试构建真实 WebView 运行时验证：monitor 脚本收到的 bridge token 为 64 位十六进制、未出现在任何 `window` 全局；无 token 的 `appendBlobChunk` 返回 `false`；有效 token 的主题切换可改变系统状态栏，页面与引擎正常加载。
- release x64 卸载后全新安装，`scripts/emulator-smoke.sh` 91.4 秒通过（DshService 前台且 3080 监听），官方 DSH UI 正常加载。
- CI：Build APK run `52772118467`（运行时缓存命中，`Build bundled runtimes` skipped）、Pages run `52772115511`、Release 自动触发的 Emulator Smoke run `52773277133`（KVM 下 2 分 37 秒）均成功。

## [0.12.0] - 2026-12-30

### 新增
- **工作区文件导入 / 导出**：设置页新增“导入文件到工作区（SAF）”与“导出工作区文件（SAF）”。导入支持多文件，同名自动追加 `-1`、`-2`，从不覆盖；导出把 `/root/workspace` 的普通文件与目录写入所选目录下新建的 `dsh-lite-workspace-<时间戳>` 文件夹，跳过符号链接，不把工作区外内容带到共享存储。
- **Android 分享入口**：DSH Lite 作为系统分享目标（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`，支持文本与任意文件 type）。分享内容保存到 `files/userdata/workspace/Inbox`（文本保存为 `shared-<时间戳>.txt`），随后打开 App；无需先启动引擎。分享入口为 `ShareImportActivity`。
- **备份预览与选择性恢复**：选择备份并在需要时输入口令后，先显示创建时间、App 版本、文件/目录数、登录设置文件数（是否含凭据）、工作区文件数与会话文件数，再选择“全部恢复 / 仅恢复登录与设置 / 仅恢复工作区”。仅登录与设置替换 `.credentials.yaml`、`.anonymous-user-id` 和 `profiles/`；仅工作区只替换 `workspace/`；未选数据保持不变。选择性恢复以当前数据（硬链接优先）为底、叠加所选范围后原子切换，失败/中断仍回滚。
- **运行时更新包签名**：ZIP 增加 `manifest.sig`，为 `manifest.json` 原始字节的 ECDSA P-256 / SHA-256 签名。App 内置公钥（SPKI 指纹 `abaeb1c057283efe0ef61063eb848c6c24a206c9b492f871fc12118f58005b1f`）；导入前先验签再校验 rootfs SHA-256/大小。0.12.0 起**未签名包或签名不匹配的包会被拒绝**；Release 附带用本地私钥重新签名的运行时包。`runtime/make-pack.sh` 默认从 `RUNTIME_SIGNING_KEY` 或 `~/.config/dsh-lite/runtime-signing-key.pem` 读取签名私钥。
- **手机操控辅助**：
  - `tap` 除 x/y 外支持 `text`、`view_id`、`content_desc` 查找唯一的可见节点并点击其中心；文本/描述优先精确匹配，无精确匹配时接受唯一包含匹配，多个匹配会报错；仍走原有总开关、逐次确认、敏感界面拦截与审计。
  - `input_text` 在 `ACTION_SET_TEXT` 失败时回退到“临时设置剪贴板 → 聚焦 → `ACTION_PASTE`”，确认框明确说明；可读时恢复原剪贴板，否则清空，避免输入文本残留。
- **设置页拆分**：`SettingsActivity` 从 1969 行降到约 1114 行；用户数据/工作区、日志、数据权限/无障碍分别抽到 `SettingsUserData.kt`、`SettingsLogs.kt`、`SettingsPermissions.kt`（同包扩展函数），生命周期与运行时操作保留在 Activity。
- **CI 优化**：`Build APK` 缓存 `runtime-out/arm64-v8a` 与 `runtime-out/x86_64`（key 含 `runtime/**` 哈希），缓存命中跳过运行时重建（实际运行中 `Build bundled runtimes (arm64 + x86_64)` 步骤为 skipped）；新增 `scripts/emulator-smoke.sh` 与 `Emulator Smoke` workflow（release published / 手动 tag）。workflow 先用 udev 规则让 runner 用户可读写 `/dev/kvm`，再在 GitHub-hosted Ubuntu 24.04 的 API 30 AOSP x86_64 模拟器（pixel_2）安装 x64 Release APK，启动并检查 DshService 前台与 127.0.0.1:3080 监听。

### 测试与验证
- JVM 单测 63 个（新增 `RuntimeSignatureTest` 共 4 个：验签、篡改/错误 key 拒绝、内置公钥、生产 arm64 签名 fixture）；仪器测试 13 个（新增选择性恢复、工作区导入/分享文本/分享文件、签名运行时包；签名测试包含未签名包拒绝）。
- 模拟器 UI 实测：工作区导入文件落盘、导出到 SAF 新目录成功（含子目录 Inbox）；系统分享文本保存到 Inbox；备份加密文件进入预览对话框，修复了“长 message + 单选项列表”不显示选项的问题（改为自定义 ScrollView + RadioGroup），仅恢复登录与设置后工作区保持不变。
- 签名运行时包已用 `openssl` 与 App 内置公钥 fixture 验证。
- 模拟器烟测：本地卸载后全新安装 release x64，执行 `scripts/emulator-smoke.sh` 71.2 秒后 DshService 前台且 3080 监听；CI `Emulator Smoke` run `52760172834` 启用 KVM 后 2 分 34 秒通过。GitHub-hosted runner 的 `/dev/kvm` 默认不属于 runner 用户，未加 udev 规则时 action 会退化为 TCG，首次 1.2 GB 运行时解压过慢；workflow 已包含该规则。

## [0.11.0] - 2026-12-30

### 新增
- **口令加密的用户数据备份**：设置页可选择“加密备份（推荐）”，为新备份设置至少 8 个字符的口令和确认口令；导出为 `.dshenc` 文件。使用 PBKDF2-HMAC-SHA256（20 万次）从口令派生 AES-256 密钥，每次随机生成 16 字节盐与 12 字节 nonce，以 AES-GCM 对整个 ZIP 做认证加密，备份头作为 AAD 校验。口令不保存；错误口令、密文篡改或截断均被拒绝，错误口令不会改动当前用户数据。旧版明文 ZIP 仍可在独立警告后恢复；仍可选择“明文 ZIP（不推荐）”。备份/恢复确认弹窗补充敏感信息与加密说明，恢复文件选择器接受任意文件以保证旧备份可选。
- **统一日志轮转**：新增 `LogFiles`，`dsh.log`（4 MB）、`control.log`（2 MB）、`accessibility.log`（2 MB）、`extract.log`（1 MB）全部通过同一写入器限制大小；达到上限时保留文件尾部、从完整行开始，避免截断 UTF-8 字符或半行，并串行化并发写入。
- **Robolectric 单测接入**：新增 `BackupCryptoTest`（4）、`LogFilesTest`（3）、`DshServiceRobolectricTest`（2，覆盖保持唤醒偏好与 null 启动意图不启动引擎）；当前共 59 个 JVM 单测。Robolectric 的下载锁与缓存被放到 `app/build/robolectric-home`，不依赖用户主目录写权限。
- **加密备份仪器测试**：`DataBackupInstrumentedTest` 新增加密导出、解密恢复、旧明文 ZIP 兼容与错误口令拒绝测试；当前 8 个仪器测试。

### 测试与状态
- `versionName` 0.11.0 / `versionCode` 22。
- 模拟器 UI 验证通过：真实加密导出生成 `.dshenc`（头为 `DSHLITE-ENC` v1）；错误口令提示重试且原数据不变；正确口令恢复标记文件与会话文件；旧版明文 ZIP 恢复凭据成功。

## [0.10.1] - 2026-12-30

### 修复（重要）
- **修复 0.10.0 重建 / 导入运行时导致旧会话和附件丢失**：PRoot 使用 `--link2symlink`，实际文件存放在 rootfs 内的 `root/.l2s`；0.10.0 替换 rootfs 时删除了旧存储，使 `files/userdata` 中的会话日志与附件符号链接变成断链。0.10.1 在切换 rootfs 前把旧 `root/.l2s` 复制到新 rootfs 的同一绝对路径；旧 rootfs 保留到切换成功，因此失败仍可回滚。重建内置运行时和导入运行时包都会执行保留。
- **修复用户数据 ZIP 备份遗漏外部链接目标内容**：导出时会把指向 `files/userdata` 之外且目标存在的符号链接（例如 `.l2s` 中的会话日志、附件）展开为实际文件 / 目录内容，恢复后不再依赖原运行时；失效的外部链接不再写入无法恢复的绝对符号链接，并在备份结果中报告跳过数量。0.10.0 生成的、外部目标已被删除的旧备份不包含这些字节，无法由本版恢复。
- v0.10.0 Release 已标记为 **Pre-release**。升级到 0.10.1 只能防止再次发生，不能还原 0.10.0 已经删除的会话日志 / 附件对象；残留的投影缓存可能保留标题和轮次摘要，但不是完整会话。建议所有用户直接使用 0.10.1。

### 测试
- 新增 `RuntimeL2sTest`（3 个 JVM 单测）与外部符号链接备份回归（1 个仪器测试）；JVM 单测共 50 个，仪器测试共 7 个。

## [0.10.0] - 2026-12-30

### 新增
- **升级内置 DSH 运行时**：`@deepseek-ai/dsh` 从 0.4.0-rc.1 升级到 **0.4.0-rc.2**（Node 24.22.3 / Ubuntu 24.04.5 / PRoot 5.1.107.106 不变）。
- **用户数据备份 / 恢复**：设置页可将 DSH 配置、登录凭据、会话与 `/root/workspace` 导出为 ZIP，或从 ZIP 恢复；操作前自动停止引擎，完成后按原状态启动。保留符号链接与可执行位，拒绝路径穿越、未知条目和恢复目录外的符号链接；失败时保留旧数据。
- **运行时更新包（独立更新）**：设置页可导入 `manifest.json` + `rootfs-<abi>.tar.xz` 组成的 ZIP 运行时包，无需重装 APK。校验 ABI、SHA-256、大小与清单，停止引擎后原子替换 rootfs；失败自动回滚。只替换 rootfs，PRoot 原生库仍随 APK；导入版本保持有效直到用户点击“重建运行时”。
- **vivo / iQOO 无障碍 App 内引导**：Android 13+ 的 vivo / iQOO 设备会在设置页显示专门提示，说明手动无障碍授权可能被系统清空，并提供“复制自动恢复授权命令（ADB）”按钮；无障碍弹窗也提示优先使用自动恢复 + `WRITE_SECURE_SETTINGS`。
- **手机操控策略**：
  - 新增“手机操控策略”页，可维护额外的允许 / 禁止应用清单，并可开启“仅允许清单内应用”模式；内置敏感应用（系统设置、权限/安装器、支付/银行/验证器等）始终禁止，不能通过白名单放行。
  - 确认策略可分别控制“截图”“点击 / 滑动”“文本输入”“系统按键 / 打开应用”是否需要逐次原生确认，默认四类全部开启。关闭某类确认后，总开关、频率限制、敏感界面、应用策略和审计日志仍生效。
  - 操控审计日志可导出为 TXT 文件；`ui_dump` / `current_app` / 打开应用也会执行应用策略拦截。

### 优化与工程
- 运行时移除 Node 头文件、文档、source map 等非运行必需内容，减小 APK 和首次解压量；运行时解压缓冲区增大到 256 KB。
- Android Lint 清理至 **0 errors / 0 warnings**（升级为 0 warnings 的抑制项仅针对有意的 targetSdk/依赖版本固定）。
- 新增 6 个 JVM 单测（`DeviceHintsTest`、`RuntimeSpecTest`）和 6 个仪器测试（手机操控策略、备份/恢复、运行时包导入与校验）。
- AndroidX Test 依赖与 `AndroidJUnitRunner` 接入，支持 `connectedX64DebugAndroidTest`。

### 修复
- 恢复/重建/导入等数据操作的互斥保护；运行时与用户数据切换均在失败时回滚。
- 操控日志导出不再只依赖分享，可直接保存到 SAF 选择的位置。

## [0.9.4] - 2026-12-29

### 变更
- 移除 0.9.3 在 WebView 上方新增的可拖动“⚙ 设置”悬浮按钮：用户反馈平板横屏后按钮位置容易找不到。设置入口继续通过：启动加载页的“应用设置”、通知栏“DSH Lite 运行中”通知的“设置”动作、长按应用图标“运行状态”快捷方式（`shortcuts.xml`）。
- 无其他行为变更。

### 2026-12-30 无障碍补充（无代码变更）

- **定位 vivo / Android 17 无障碍问题**：在 vivo V2546A 手机和 iQOO Pad Pro 8.8 平板上复现——系统设置详情页内打开 DSH Lite 无障碍时服务能绑定，但按返回离开详情页或应用退到后台后，vivo 会立即清空 `enabled_accessibility_services` 并置 `accessibility_enabled=0`；DSH Lite 进程存活、不崩溃。`ACCESS_RESTRICTED_SETTINGS` 已是 allow；Bitwarden（Play 商店安装）可手动重开，DSH Lite（侧载）不行。现象高度吻合 OriginOS 清理侧载应用无障碍设置的公开报告（WorkingState/DelayGC；具体内部机制未在本机直接证实）。手动开启因此不可靠，0.9.2 的 release 构建与配置对齐也未解决。
- **已验证规避方案（使用本版现有功能）**：通过 ADB 或 Shizuku 授予 `WRITE_SECURE_SETTINGS`，在 DSH Lite 设置页开启“自动恢复无障碍”，并保持引擎运行。模拟系统清空后，平板约 3 秒、手机约 1 秒自动恢复为 `enabled=1`、列表含 DSH Lite、`Bound=1`。**0.9.4 仍是当前版本，APK 与 App 代码均未改变，无需重装。**
- **限制**：自动恢复只在引擎运行（`DshService` 存活）时生效；停引擎、划掉任务或强停 App 后需重新打开 DSH Lite 并启动引擎；用户明确不需要独立常驻保活。`WRITE_SECURE_SETTINGS` 授权重启后保留，但 App 不会开机自启。系统无障碍页可能短暂显示关闭，以实际绑定或手机操控为准；要在系统设置关闭无障碍，需先在 DSH Lite 设置页关闭自动恢复。

## [0.9.3] - 2026-12-29

### 修复
- 无障碍诊断入口始终可用：此前“屏幕读取（无障碍）”处于未开启状态时，点击只会弹出“去开启 / 打开应用信息 / 取消”，没有诊断入口；用户无法在系统拒绝开启的状态下拿到系统设置和日志。0.9.3 在设置页新增固定按钮“无障碍诊断（始终可用）”，未开启弹窗的“取消”改为“诊断”。
- 修复无障碍状态误报：真机诊断显示系统 `accessibility_enabled=0`、`AccessibilityManager.isEnabled=false`、服务未连接，但 `enabled_accessibility_services` 仍留着服务名时，旧 `isEnabled()` 只看列表会误报“综合判断：true”。现改为：已连接实例直接 true，否则必须 `AccessibilityManager.isEnabled == true` 才接受列表; 系统总开关关闭时返回 false。
- App 内设置入口：此前“应用设置”只在启动加载页的 overlay 中，进入 WebView 后整个加载层隐藏，就找不到设置入口（只能靠通知栏“设置”动作或长按应用图标的“运行状态”快捷方式）。0.9.3 在 WebView 之上新增可拖动的“⚙ 设置”悬浮按钮，初始位于右上区域，点击打开原生设置页；加载页按钮及通知/快捷方式入口保留。这是实现遗漏，不是有意隐藏。
- 修复手动划掉最近任务后引擎/通知仍存在：`DshService` 原来没有 `stopWithTask`/`onTaskRemoved`，划掉任务不会停止前台服务（不是自动重启）。0.9.3 设置 `android:stopWithTask="true"`，在 `onTaskRemoved` 中停止引擎、释放 WakeLock、移除前台通知并 `stopSelf`；`onStartCommand` 对系统 null intent 直接停止，不再启动引擎。
- 无障碍诊断新增 `AccessibilityManager 已启用服务` ID 列表；受限设置状态读取增加 raw / rawBare / typed / typedUpper 四种方式回退，并把失败原因显示出来。
- `DshAccessibilityService` 的 connected / interrupted / unbound / destroyed 日志追加状态快照：`pid`、`sysEnabled`、`amEnabled`、原始 `enabled_accessibility_services`、`AccessibilityManager` 服务 ID。

### 说明
- 0.9.2 的 release 构建与无障碍配置对齐 DSH Go 已由用户真机确认**没有解决问题**：覆盖安装后首次打开无障碍直接是已授权可用状态，杀一次进程后就再也打不开；因此 release/debug 与无障碍配置差异不是根因。
- 本版不宣称修复手动开启问题，只修复诊断可见性并补充排查数据；继续按 Android 17 / vivo 的受限设置、系统安全策略方向排查。

## [0.9.2] - 2026-12-29

> 排查 Android 17 手动开启无障碍后立即被系统解除的问题：发布包改为 release（不可调试）构建，无障碍服务配置对齐 DSH Go，诊断新增构建类型与受限设置状态。自动恢复暂不作为本版重点。

### 变更
- **发布构建改为 release**：此前 0.8.x–0.9.1 的 GitHub Release APK 实际是 debug 构建（`application-debuggable=true`）；0.9.2 起改用 `assembleArm64Release` / `assembleX64Release`，不可调试，仍使用同一预览签名（证书 SHA-256 `15756aaf...9194fae`），可覆盖安装旧版并保留数据。CI 继续构建 debug APK 用于检查。
- **无障碍服务配置对齐 DSH Go**（DSH Go 也是 minSdk 26 / targetSdk 28）：
  - `android:isAccessibilityTool="false"` 显式声明；
  - `notificationTimeout="0"`；
  - 事件类型增加 `typeWindowsChanged|typeViewTextChanged|typeViewTextSelectionChanged|typeViewScrolled`；
  - Android 13+ 的 `res/xml-v33` 增加 `flagInputMethodEditor`；
  - `DshAccessibilityService.onServiceConnected()` 调用 `super.onServiceConnected()`。
- **无障碍诊断新增**：`构建类型：debug / release`、`受限设置状态`（`ACCESS_RESTRICTED_SETTINGS` AppOp 模式 + packageSource）；仍保留原始 `enabled_accessibility_services`、`inSettingsList`、`reportedByManager`、`isConnected`。
- 0.9.1 的自动恢复功能保留（默认关闭）；本版不以其为排查重点。

### 验证
- Android 15 x86_64 模拟器：release x64 APK 覆盖安装成功，正常启动引擎与前台服务；`dumpsys accessibility` 显示新配置已生效（`notificationTimeout=0`、6 种事件类型、capabilities=161）；诊断显示“构建类型：release（不可调试）”，受限设置状态在模拟器上为 `未知（mode=null）`（未崩溃）。
- `aapt2 dump badging` 确认 release APK 无 `application-debuggable`、targetSdk 28、versionCode 17 / versionName 0.9.2；签名指纹与旧版一致。
- JVM 单测 41 个、lint 检查通过（以发版前命令结果为准）。
- vivo V2546A / Android 17 手动开启是否改善仍待用户真机确认。

### 说明
- 用户 2026-12-29 的真机诊断显示：原始服务名是完整格式，`inSettingsList / reportedByManager / instance!=null` 均为 true；`accessibility.log` 中服务 `connected` 后 0.5–1 秒即 `unbound`/`destroyed`，约 9–18 秒后重连。**撤回“短格式误判”作为该现象的根因结论**。
- 此次改动是排查实验，不代表根因已经确定。

## [0.9.1] - 2026-12-29

> 无障碍自动恢复：对齐 DSH Go 的 A11yKeeper，新增 WRITE_SECURE_SETTINGS 授权（ADB 命令 / Shizuku 一键）与自动写回 / 重绑。

### 新增
- `AccessibilityKeeper` + `KeeperPlan`（默认关闭，偏好键 `a11y_auto_restore`）：系统把本服务从 `enabled_accessibility_services` 删除时写回完整组件名并置 `accessibility_enabled=1`；仍在列表但超过 10 秒未连接时移除、等 1 秒再写回以强制重绑；连续写退避 5s→10min，服务稳定 60s 后清零；保留其他无障碍服务并兼容短格式条目。触发点：MainActivity.onCreate、SettingsActivity.onResume、DshService 每 5 秒循环；恢复记录写入 `accessibility.log`（`keeper: ...`）。
- 设置页新增“自动恢复无障碍”按钮与状态（未开启 / 已开启 / 已开启但缺少系统设置权限）；授权弹窗可复制 `adb shell pm grant com.dshlite.preview android.permission.WRITE_SECURE_SETTINGS`，或点“通过 Shizuku 授予”。
- 接入 Shizuku 13.1.5（`dev.rikka.shizuku:api/provider`）：清单声明 `WRITE_SECURE_SETTINGS`、`moe.shizuku.manager.permission.API_V23`、`ShizukuProvider`；AIDL `ISecureSettingsGrant` + `SecureSettingsGrantService`（Shizuku UserService，shell/root 进程）执行 `pm grant`，仅允许本应用 UID 调用并仅授权本包。Shizuku 未运行时不崩溃，显示 ADB 命令提示。
- 开启后：系统移除/长时间未连接会自动写回重绑；**在系统设置里关闭无障碍也会被自动重新打开**，要在 DSH Lite 设置页关闭自动恢复；强制停止后系统会清除无障碍，重新打开 DSH Lite 才恢复（与 DSH Go 的说明一致）。
- 新增 `KeeperPlanTest`（6 个用例），JVM 单测共 41 个。

### 验证
- Android 15 x86_64 模拟器：`adb shell pm grant com.dshlite.preview android.permission.WRITE_SECURE_SETTINGS` 后，在设置页开启自动恢复；`adb shell am force-stop` 使系统把 `enabled_accessibility_services` 清为 null、`accessibility_enabled=0`；重新打开 DSH Lite 后 keeper 自动写回完整服务名、置 `accessibility_enabled=1`，`dumpsys accessibility` 显示服务已绑定，`accessibility.log` 记录 `keeper: re-added ...`。撤销权限后设置页正确显示“已开启，但缺少系统设置权限”，授权弹窗显示 ADB 命令与 Shizuku 未运行提示，App 未崩溃。
- Shizuku 一键授予的实际流程需要设备启动 Shizuku，真机未实测；APK 编译与打包通过。
- 对比 DSH Go：`A11yKeeper.kt` 同样依赖 `WRITE_SECURE_SETTINGS`（经 Shizuku / 自连 ADB / root 授予）且只在其手机操控总开关开启时自动写回/重绑；0.9.1 因手机操控总开关按设计不持久化，使用独立、默认关闭的持久开关作为同意。

### 说明
- 未授予 `WRITE_SECURE_SETTINGS` 时自动恢复不会生效，行为与 0.9.0 相同；这是 Android 的系统权限限制，普通弹窗无法授予。

## [0.9.0] - 2026-12-29

> 沙盒隔离：探测并启用 DSH 的 Landlock 文件写入限制，并在 PRoot 下用自定义 runner 适配 `PROOT_LOADER` 与绑定挂载。

### 新增
- 启动时用内置 `landlock-run --probe`（子进程）探测 Landlock：Android 16+ GKI 内核且系统 seccomp 放行时，新会话默认 `workspace-write`；不支持的内核 / 系统自动回退 `danger-full-access`，审批策略保持 `ask`。探测失败不会影响 App 进程（Android 15 模拟器上探测子进程被 seccomp 以 SIGSYS 结束，exit 159）。
- `SandboxSupport` / `SandboxProbeOutput`：探测、输出解析与启动模式选择；`dsh.log` 记录 `sandbox: landlock=... detail=... permissionMode=...`，设置页显示“沙盒隔离：可用 / 不可用”。
- 自定义沙盒 runner `/opt/dsh-lite/bin/sandbox-runner`（每次引擎启动生成）：把 DSH 的 bwrap 兼容 profile（`--ro-bind` / `--dev` / `--proc` / `--tmpfs` / `--bind` 等）转换为内置 `landlock-run` 的 `--ro` / `--rw`，未知参数失败关闭。将 `nativeLibraryDir` 绑定到 guest `/.dsh-lite-native` 并加入 Landlock 授权，解决 PRoot 实际 `execve` 的是 `PROOT_LOADER` 导致的 `exec failed: Permission denied`；额外放行 `/dev`、`/proc`、`/sys`、按存在的 `/system` `/apex` `/dev/ptmx` `/dev/pts`、`/root/workspace`、`/dev/null`、`/tmp`（后者仅在 DSH 传入 `--tmpfs /tmp` 时可写）。
- web patch 动态化：`sandbox-policy.workspaceRoot` 与 `working-directory.defaultDirectory` 固定为 `/root/workspace`；沙盒可用时权限预设提供 read-only / workspace-write / danger-full-access（均 approval=ask），不可用时只提供 danger-full-access，避免选到必然失败的受限模式。
- 新增 `SandboxProbeOutputTest`（6 个用例），JVM 单测共 35 个。

### 验证
- Android 15 x86_64 模拟器：探测子进程被 seccomp 结束（SIGSYS，exit 159），App 正常存活并自动回退 `danger-full-access`；设置页显示“沙盒隔离：不可用”。引擎和 MCP 正常启动。
- WSL（内核 6.18，Landlock 可用）用真实 rootfs + PRoot + 显式 loader 授权验证 runner：`workspace-write` 下工作区写入成功，工作区外与 `/root/.dsh` 写入被拒，`/proc`、`/dev/urandom` 可读，沙盒内 Node crypto 可运行；`read-only` 下工作区与 `/tmp` 写入被拒、工作区可读；未授权 loader 时复现 `exec failed: Permission denied`，加入 loader 授权后通过。
- 用户 vivo OriginOS 7 真机沙盒效果待验证（取决于内核 Landlock 与系统 seccomp）。

### 已知限制
- 沙盒只限制文件写入（DSH 的 bash 与文件工具），不提供网络、PID、挂载或进程可见性隔离；PRoot 下不使用 bwrap。
- 旧会话的权限选择不自动改写；如旧会话停留在旧预设，请在会话权限选择器切换一次或新建会话。沙盒开启时 bash 不能读取 `/root/.dsh`（含凭据 / 会话）；DSH 自身的文件读取工具仍可读。

## [0.8.2] - 2026-12-29

### 修复
- 修复无障碍状态判断：原逻辑只用完整格式字符串去比较 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`，并可能把已启用/已连接的服务判为“未开启”（`current_app` / `ui_dump` 返回 `permission required: accessibility`）。0.8.2 改用 `ComponentIds` 解析全/短两种格式并比较组件，同时参考 `AccessibilityManager` 的已启用列表和实际连接状态。
- 通知监听授权判断同步兼容短格式。
- 无障碍诊断新增“设置列表兼容匹配”“AccessibilityManager 已启用列表包含本服务”“综合判断”三项；服务连接日志会记录系统原始 `enabled_accessibility_services`。

### 测试
- 新增 `ComponentIdsTest`（6 个用例），覆盖完整格式、短格式、空白、其他包/服务与异常格式；JVM 单测共 29 个。

### 更正（后续）
- 当时把原因归结为“系统以短格式保存、App 误判”，这是基于其他项目类似 issue 的推断，**没有拿到用户 vivo 上原始 `enabled_accessibility_services` 作为证据**。后续对照 vivo Android 16/15 的 DSH Go 问题报告（如 #1451、#1329），其 `enabled_accessibility_services` 保存的是完整格式。0.8.2 让状态恢复正常的更可能原因是新增的“已连接实例 / AccessibilityManager”兜底，或系统时序，而非短格式本身。短格式兼容作为防御性处理仍保留，但根因待真机诊断确认。

## [0.8.1] - 2026-12-29

> 无障碍排障增强（vivo OriginOS 等）：自启动 / 后台管理设置快捷入口、应用信息入口、无障碍连接诊断与日志；同时包含 0.8.0 之后的工程检查。

### 新增
- 设置页新增“打开自启动 / 后台管理设置（厂商入口）”和“打开应用信息（允许受限设置 / 权限）”按钮；`OemSettings` 尝试 vivo/iQOO、小米/Redmi/POCO、华为/荣耀、OPPO/一加/realme、三星等常见自启动页面，找不到时回退到应用信息。
- 无障碍连接诊断：点击“屏幕读取（无障碍）”可查看系统 `accessibility_enabled`、`enabled_accessibility_services`、无障碍管理器状态、服务是否连接、设备与版本，以及 `files/logs/accessibility.log` 末尾；支持复制 / 刷新。
- `DshAccessibilityService` 记录 connected / interrupted / unbound / destroyed 生命周期日志（`accessibility.log`）。
- 状态区分：无障碍显示“已开启（已连接）/ 已开启（服务未连接）/ 未开启”；`system_info_permissions` 也会显示连接状态。
- 后台保活指引更新：明确 Android 没有标准“自启动权限”可被 App 声明/弹窗申请，vivo/iQOO 需手动允许自启动、后台高耗电、忽略电池优化、锁定最近任务，并提示可能被系统限制名单拦截。

### 工程 / 质量（原 Unreleased）
- 新增 JVM 单元测试（JUnit 4，23 个用例）：`FileNames`、`SafePaths`、`SensitiveRules`、`StartupTheme`；把对应纯逻辑从 Android 代码中抽成可测试对象。
- 开启 Android Lint 的 `abortOnError = true`（`ExpiredTargetSdkVersion` 因 targetSdk 28 是有意选择而禁用）；修复/标注 5 个 lint 错误，当前 0 errors / 27 warnings。
- 新增 `scripts/check_version.py`，校验 Gradle versionName 与 README、docs、CHANGELOG、APK 文件名一致。
- CI 新增 `version-check`、`unit-test`、`lint` 三个并行 job，`build` 依赖它们全部通过；失败时上传测试 / lint 报告。
- 新增 `DEVELOPMENT.md`：功能状态、MCP 工具表、权限与安全模型、关键决策、发布检查清单与待办。
- 更新项目介绍与 MCP 指令文案：不再将整个项目描述为“只读设备信息工具”，改为设备信息/数据读取 + 可选的手机操控（默认关闭、原生确认、敏感界面拦截）。

### 说明
- 无障碍开关在解除受限设置后仍被系统立即弹回时，常见原因仍是厂商后台清理或安全/限制名单；本版提供诊断日志用于确认服务是否曾连接。vivo 的自启动/后台高耗电需手动在系统设置中允许，App 无法静默获取。

## [0.8.0] - 2026-12-29

> V2 手机操控第一阶段 + 第二阶段：无障碍读屏、悬浮确认窗、截图、点击/滑动/输入/系统按键/打开应用，以及总开关、敏感界面拦截、审计日志和紧急停止。

### 新增
- `DshAccessibilityService`（`res/xml/accessibility_service_config.xml`）：可读窗口内容、执行手势、截图；设置页“数据权限”新增“屏幕读取（无障碍）”，带侧载受限设置提示。
- 新增 8 个 MCP 工具（总数 21）：只读 `ui_dump`（界面节点树，屏蔽密码文本，拦截敏感界面）、`current_app`；动作 `screen_shot`（Android 11+，返回 JPEG 图片内容块）、`tap`、`swipe`、`input_text`、`press_key`（home/back/recents）、`open_app`。
- 悬浮确认窗（`SYSTEM_ALERT_WINDOW` + `TYPE_APPLICATION_OVERLAY`）：每次截图/动作弹出原生确认框（允许本次 / 拒绝 / 紧急停止），60 秒超时自动拒绝；在操作其他应用时也能显示。设置页新增“悬浮确认窗”授权项。
- `ControlGuard` 手机操控总开关（仅内存、默认关闭、进程重启自动复位）；开启时显示常驻通知（紧急停止按钮）与审计；10 秒内最多 12 次动作的频率限制；紧急停止会拒绝挂起确认并关闭总开关。
- 安全拦截：系统设置、权限控制器、安装器、SystemUI、常见银行/支付/验证器应用，以及包含支付、密码、验证码、转账等关键词的界面；禁止模型操控 DSH Lite 自身界面；密码框不返回文本。
- `ControlAudit` 本地审计日志（`files/logs/control.log`），设置页可查看 / 复制 / 分享。
- MCP 服务支持图片内容块返回（`DeviceToolResult`）；设备 MCP `toolCallTimeoutMs` 提升到 90 秒以等待用户确认。
- 设置页“手机操控”区：总开关、审计日志入口；无障碍与悬浮窗授权项。

### 验证
- Android 15 x86_64 模拟器：`ui_dump` 读取桌面节点、`current_app` 正确；Settings 等敏感应用被 `ui_dump` / `tap` / `screen_shot` 拦截；`tap` 自我操控被拒绝。
- `screen_shot` 返回 1600x2560 JPEG（约 153 KB base64 长度输出，重试后可稳定成功）。
- `tap` 点击 Chrome 图标成功启动 Chrome；`swipe` 执行成功；`input_text` 把桌面搜索框改为 “hello dsh”；`press_key home` 返回桌面；`open_app` 打开 Chrome。
- 每次动作均出现悬浮确认框；点击“紧急停止”后挂起操作失败、总开关关闭、通知移除，后续动作报“总开关已关闭”。
- 审计日志记录请求确认、允许/拒绝、成功/失败与紧急停止。

## [0.7.0] - 2026-12-29

> 保活与自动重启、下载进度/取消与大文件支持、键盘/旋转/主题同步等交互细节；CI 升级到 Node 24 版本的 actions。

### 新增 / 变更
- `DshService`：引擎运行期间默认持有 `PARTIAL_WAKE_LOCK`（设置页可切换，停止 / 退出时释放）；新增 `ACTION_SYNC_WAKE` 立即同步开关。
- 引擎异常退出后等待 3 秒自动重启一次；自动重启后仍失败才进入错误页并显示原因；每次手动启动重置计数；日志记录异常退出与自动重启。
- 设置页新增“保持唤醒（运行期间）”开关、“后台保活指引”（按厂商给出自启动 / 后台运行建议）。
- 新增 `DownloadService` 前台下载服务：HTTP(S) / content URI / 本地临时文件 → SAF 目标，通知栏显示进度（百分比与大小；未知长度显示不确定进度），通知动作可取消；取消与失败通过 `DocumentsContract.deleteDocument` 删除未完成文件。
- WebView 下载：HTTP(S) / content URI 交给 `DownloadService`；Blob 改为 1 MB 分块经 JS Bridge 写入临时文件，取消 50 MB 限制；Data URL 分块解码；准备阶段 Toast，正式保存阶段通知进度 + 取消；同一时间只允许一个下载。
- 交互：MainActivity 在 `onConfigurationChanged` 重新布局（旋转保留 WebView 状态）；JavaScript 监测 DSH 界面深浅色并同步状态栏 / 导航栏 / WebView 底色；确认 `adjustResize` 下软键盘不遮挡输入框；手机宽度下官方 UI 无横向溢出。
- CI：`actions/checkout@v7`、`actions/setup-java@v6`、`actions/setup-node@v7`、`gradle/actions/setup-gradle@v6`、`actions/upload-artifact@v7`，消除 Node 20 与 setup-java v4 弃用警告。

### 验证
- Android 15 x86_64 模拟器：`dumpsys power` 确认运行期间持有 `DSH Lite:engine` PARTIAL_WAKE_LOCK，设置页关闭后释放、重新开启后恢复。
- 杀掉 node 进程后日志出现 `auto-restart in 3s`，约 3 秒后重新启动并就绪；再次杀掉后不再自动重启，设置页显示“自动重启后仍失败”。
- 8 MB HTTP 下载：通知显示进度（观察到 82%，6.6 MB / 8.0 MB），完成后文件 8,388,608 字节；取消下载后服务停止且未完成文件被删除。
- 3 MB Blob 分块下载：文件 3,145,728 字节，MD5 与预期一致；Data URL 下载内容正确。
- 键盘：软键盘弹出后 WebView 视口高度从 1224 降到 888 CSS px，底部输入框随之上移且可见；横屏下输入内容保留；手机宽度（393 CSS px）下 DSH UI `scrollWidth == innerWidth`。
- 主题：页面背景改为浅色/深色后，状态栏背景分别同步为白色 / `#111318`。

## [0.6.0] - 2026-12-29

> 运行时与用户数据分离、可靠切换；WebView 文件上传与下载选择器。

### 变更
- 用户数据移出运行时：`files/userdata/dsh` 绑定到 `/root/.dsh`，`files/userdata/workspace` 绑定到 `/root/workspace`；运行时保留在 `files/runtime/rootfs`。
- 升级首次启动自动迁移旧 `rootfs/root/.dsh` 与 `rootfs/root/workspace`：优先同盘 rename，失败则复制后再切换；只在用户数据目录为空时迁移，不覆盖已有数据；迁移失败会阻止替换运行时。
- 运行时重建/升级：先完整解压到 `rootfs.tmp` 并写入 `.complete`，再 rename 原子切换；旧运行时保留为 `rootfs.old` 直到切换成功，失败回滚，中断后下次可恢复。重建运行时不再备份/恢复用户数据。
- 设置页显示用户数据位置；重建确认文案更新为“只替换运行时，用户数据独立保留”。
- 启动页外观优先读取 `userdata/dsh` 中的 `ui-theme.preference`，兼容升级前后的旧路径。
- WebView 文件上传：支持 `<input type=file>`，系统文件选择器、accept MIME/扩展名、多选；取消回调 null，销毁时释放回调。
- WebView 文件下载：系统“另存为”（SAF）选择器，无需存储权限；支持 HTTP(S)（Cookie、User-Agent、Content-Disposition）、Blob（≤50 MB，JS 捕获文件名）、Data URL、content URI；失败删除未完成文件并提示，防止重复发起。
- `monitor.js` 记录 `<a download>` 的下载文件名，供保存对话框预填。

### 验证
- Android 15 x86_64 模拟器：从 0.5.0 覆盖安装 0.6.0 后，旧 `.dsh`（凭据、dark 主题配置、测试标记）与 `workspace/rebuild-test.txt` 自动迁移到 `files/userdata/`，旧 rootfs 位置变为空占位目录；引擎正常就绪，WebView 仍为深色主题。
- 重建运行时：rootfs 全新解压，`files/userdata` 内凭据、主题配置、测试标记与 workspace 文件保持不变，引擎重新就绪；设置页显示 `用户数据：userdata/`。
- WebView 测试页（adb reverse 本地 HTTP）：上传 `hello.txt` 后页面回显 `hello.txt (59 bytes)`；HTTP 下载按 Content-Disposition 保存为 `from-header.txt`；Blob 下载保存为 `blob-test.txt`（中文内容正确）；Data URL 下载保存为 `data-test.txt`；均经系统“另存为”选择器确认。

## [0.5.0] - 2026-12-29

> 新增 5 个需运行时权限的只读工具：联系人、日历、定位、短信、通话记录。

### 新增
- `contacts_search`：按姓名或号码关键词搜索联系人；`query` 必填，避免全量导出通讯录；`limit` 1–100。
- `calendar_events`：读取未来 N 天日历事件（Instances 表，包含重复事件实例）；`days` 1–365，`limit` 1–100。
- `location`：单次定位（精确或大致位置均可），`timeout_ms` 2–12 秒，超时回退到最近已知位置；不做后台持续定位。
- `sms_search`：按关键词/最近天数搜索短信，正文截断 1000 字符；`limit` 1–100。
- `call_log`：读取最近通话记录（号码、联系人、类型、时间、时长）；`limit` 1–100。
- 设置页“数据权限”区新增通讯录、日历、位置、短信、通话记录 5 项，复用“说明弹窗 → 系统权限弹窗 → 实时状态 + 未授权提醒通知”的流程。

### 验证
- Android 15 x86_64 模拟器：5 个工具未授权时全部返回 `isError=true` 且无数据；通讯录通过设置页系统权限弹窗授权成功。
- 写入测试数据后：`contacts_search`（Test → 13800138000）、`calendar_events`（DSH_Test_Meeting）、`sms_search`（10086 验证码短信）、`call_log`（Alice 呼入 1 分 5 秒）均返回正确结果；`location` 通过 emulator `geo fix` 返回经纬度与精度（gps，刚获取）。

## [0.4.0] - 2026-12-29

> 新增多工具只读设备信息与数据权限框架：通知、应用列表、使用统计、相册、剪贴板、共享文件。

### 新增
- MCP 服务支持多工具：新增 `installed_apps`、`notifications`、`usage_stats`、`clipboard`、`shared_files`、`photos`、`system_info_permissions`，并扩展 `device_info`（CPU 核心数/型号、内核版本、屏幕刷新率、传感器列表）。
- 权限框架：默认全部关闭；每次工具调用实时检查授权，未授权时返回 `isError` 与明确指引，不返回任何数据；同一项 10 分钟内最多发一条本地提醒通知，点击通知直达设置页对应项。
- 设置页“数据权限”区：实时显示状态；授权前先弹说明；运行时权限走系统弹窗，通知监听 / 使用情况访问跳转系统页面，共享文件用 SAF 选目录并持久授权；支持清除目录授权、打开应用设置撤销。
- 新增“应用通知（授权提醒）”项：解决 Android 13+ 应用通知未授权导致提醒通知发不出的问题。
- 相册权限按 targetSdk 28 使用 `READ_EXTERNAL_STORAGE`；相册工具只返回图片元数据；共享文件通过 SAF 只读访问，支持列目录与读取 ≤2 MB 文本并拒绝路径穿越；通知仅内存保留最近 50 条。

### 验证
- Android 15 x86_64 模拟器：8 个工具均可列出；`installed_apps`、`device_info`、`notifications`（adb 发布测试通知）、`usage_stats`、`photos`（push 测试图片并扫描）、`clipboard`（App 前台读取日志复制内容）、`shared_files`（SAF 选择 `Download/dsh-lite-test`，列出、读取中文文本、拒绝 PNG 与 `..` 路径）均正常。
- 未授权的 `notifications` / `usage_stats` / `photos` / `shared_files` 均返回 `isError=true` 且无数据；本地提醒通知正常弹出，点开后跳转到设置页。
- 相册运行时权限：设置页说明弹窗 → 系统授权弹窗 → 允许 → 工具可读。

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
