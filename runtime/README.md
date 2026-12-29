# 运行时构建

`build-runtime.sh` 在 x86_64 Linux（WSL / GitHub Actions ubuntu-24.04）上生成两个 ABI 的 PRoot 运行时：

- `arm64-v8a`：Ubuntu Base 24.04.5 arm64 + Node 24.22.3 linux-arm64 + `@deepseek-ai/dsh@0.4.0-rc.2` + Termux PRoot 5.1.107.106
- `x86_64`：同上 amd64 / x64 版本，用于 Android 模拟器

主机需要：`bash`、`curl`、`python3`、`xz`、`dpkg-deb`、Node.js/npm（用于在主机上按目标架构安装 npm 包，脚本使用 `--cpu=<arch> --os=linux --ignore-scripts`，不会执行目标架构代码）。

```bash
bash runtime/build-runtime.sh arm64-v8a x86_64
bash runtime/install-assets.sh
bash runtime/make-pack.sh
./gradlew :app:assembleArm64Debug :app:assembleX64Debug
```

产物：

- `runtime-out/<abi>/rootfs-<abi>.tar.xz`（约 170–180 MB，解压后约 1.2–1.3 GB）
- `runtime-out/<abi>/manifest.json`
- `runtime-out/<abi>/jniLibs/<abi>/lib{proot,proot-loader,talloc,android-shmem}.so`
- `runtime-out/runtime-pack-<abi>.zip`（由 `make-pack.sh` 生成：`manifest.json` + `rootfs-<abi>.tar.xz`，可在 0.10.0+ 设置页“导入运行时更新”）

说明：

- 运行时资产不进 Git（单文件超过 GitHub 限制），需要在本地或 CI 中生成。
- 运行时只移除 Node 头文件、文档和 `.map` source map 等非运行必需内容；保留 `node_modules` 的 TypeScript 声明和依赖源码。
- 导入包只替换 rootfs（Node / DSH / Ubuntu），PRoot 原生库仍随 APK；如更新了 PRoot 或 ABI 支持，需要发布新的 APK。
- PRoot 使用 `--link2symlink`，其实际文件存储是 rootfs 内的 `root/.l2s`；DSH 会话日志 / 部分附件在 userdata 中的符号链接指向它。0.10.1 起 App 在重建 / 导入运行时前会把旧 `root/.l2s` 复制到新 rootfs 的相同路径；运行时包自身不包含用户数据，也不包含 `.l2s` 内容。**0.10.0 没有保留该目录，使用本目录生成的包更新时请配套 0.10.1 或更高版本的 APK。**
- `runtime/direct/dns.mjs`、`proot-dns.mjs` 来自 DSH Go（AGPL-3.0），用于修正 PRoot 下 Node 的 DNS 解析，见 `THIRD_PARTY_NOTICES.md`。
- 首次构建需要下载 Ubuntu Base、Node、Termux 的 PRoot 相关 deb 以及 npm 依赖，总计约 500 MB；之后会复用 `~/dsh-lite-build/cache`。
