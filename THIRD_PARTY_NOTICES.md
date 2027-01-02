# Third-Party Notices

DSH Lite for Android 打包了以下第三方组件；完整许可文本以各组件自身分发物为准。

| 组件 | 版本 / 来源 | 许可 | 说明 |
|---|---|---|---|
| DeepSeek Harness (`@deepseek-ai/dsh` 及其 npm 依赖) | `0.4.0-rc.2`，npm 上游包 | 以各包 `LICENSE` 为准（DSH 核心为 MIT） | 运行时 `dsh --profile web` 使用，未合入 DSH Go 补丁 |
| DSH Go `runtime/direct/dns.mjs`、`proot-dns.mjs` | [ccch1mneyyy/dsh-go](https://github.com/ccch1mneyyy/dsh-go) | AGPL-3.0 | 仅作为 Node.js `--import` 预加载，修复 PRoot 下的 DNS 解析；未使用其名称/Logo/素材 |
| Termux PRoot | `5.1.107.107`，[termux/proot](https://github.com/termux/proot) | GPL-2.0 | 以 `libproot.so`、`libproot-loader.so` 形式打包 |
| libtalloc | `2.6.0`，Termux 包 | LGPL-3.0-or-later | PRoot 依赖 |
| libandroid-shmem | `0.7`，Termux 包 | 见 Termux 包内说明 | PRoot 依赖 |
| Node.js | `24.22.3` linux-arm64 / linux-x64 官方构建 | MIT 及第三方许可 | 随官方 tarball 分发，附带 `LICENSE` |
| Ubuntu Base | `24.04.5` arm64 / amd64 base rootfs | 各软件包自身许可（多为 GPL/LGPL/BSD 等） | 由 Ubuntu 官方/镜像站 rootfs 解包 |
| xz for Java (`org.tukaani:xz`) | `1.10` | Public Domain / Apache-2.0 | App 内解压 `.tar.xz` |
| Apache Commons Compress | `1.27.1` | Apache-2.0 | App 内解包 tar |
| zstd-jni (`com.github.luben:zstd-jni`) | `1.5.7-12`，[luben/zstd-jni](https://github.com/luben/zstd-jni) | BSD-2-Clause（内含 libzstd 的 BSD 许可） | App 内流式读取 DSH 的 `.jsonl.zstd` 会话头与判断空会话（只读前两行，不解压整份日志） |

## 源码与再分发

- 本仓库：<https://github.com/MaizioO123/dsh-lite-android>（AGPL-3.0）。
- Termux PRoot 对应源码：<https://github.com/termux/proot>（GPL-2.0）。
- DSH Go 对应源码：<https://github.com/ccch1mneyyy/dsh-go>（AGPL-3.0）。
- DeepSeek Harness 源码：<https://github.com/deepseek-ai/deepseek-harness>。
- zstd-jni 源码：<https://github.com/luben/zstd-jni>。

如果你分发打包了运行时的 APK 或 rootfs，请自行确保随附上述组件的许可文本与源码获取方式。
