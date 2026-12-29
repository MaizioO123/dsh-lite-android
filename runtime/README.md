# 运行时构建

`build-runtime.sh` 在 x86_64 Linux（WSL / GitHub Actions ubuntu-24.04）上生成两个 ABI 的 PRoot 运行时：

- `arm64-v8a`：Ubuntu Base 24.04.5 arm64 + Node 24.22.3 linux-arm64 + `@deepseek-ai/dsh@0.4.0-rc.1` + Termux PRoot 5.1.107.106
- `x86_64`：同上 amd64 / x64 版本，用于 Android 模拟器

主机需要：`bash`、`curl`、`python3`、`xz`、`dpkg-deb`、Node.js/npm（用于在主机上按目标架构安装 npm 包，脚本使用 `--cpu=<arch> --os=linux --ignore-scripts`，不会执行目标架构代码）。

```bash
bash runtime/build-runtime.sh arm64-v8a x86_64
bash runtime/install-assets.sh
./gradlew :app:assembleArm64Debug :app:assembleX64Debug
```

产物：

- `runtime-out/<abi>/rootfs-<abi>.tar.xz`（约 185–200 MB，解压后约 1.3 GB）
- `runtime-out/<abi>/manifest.json`
- `runtime-out/<abi>/jniLibs/<abi>/lib{proot,proot-loader,talloc,android-shmem}.so`

说明：

- 运行时资产不进 Git（单文件超过 GitHub 限制），需要在本地或 CI 中生成。
- `runtime/direct/dns.mjs`、`proot-dns.mjs` 来自 DSH Go（AGPL-3.0），用于修正 PRoot 下 Node 的 DNS 解析，见 `THIRD_PARTY_NOTICES.md`。
- 首次构建需要下载 Ubuntu Base、Node、Termux 的 PRoot 相关 deb 以及 npm 依赖，总计约 500 MB；之后会复用 `~/dsh-lite-build/cache`。
