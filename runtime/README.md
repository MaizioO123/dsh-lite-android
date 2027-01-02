# 运行时构建

`build-runtime.sh` 在 x86_64 Linux（WSL / GitHub Actions ubuntu-24.04）上生成两个 ABI 的 PRoot 运行时：

- `arm64-v8a`：Ubuntu Base 24.04.5 arm64 + Node 24.22.3 linux-arm64 + `@deepseek-ai/dsh@0.4.0-rc.2` + Termux PRoot 5.1.107.106
- `x86_64`：同上 amd64 / x64 版本，用于 Android 模拟器

主机需要：`bash`、`curl`、`python3`、`xz`、`dpkg-deb`、Node.js/npm（用于在主机上按目标架构安装 npm 包，脚本使用 `--cpu=<arch> --os=linux --ignore-scripts`，不会执行目标架构代码）；生成运行时包还需要 `openssl` 与签名私钥。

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
- `runtime-out/runtime-pack-<abi>.zip`（由 `make-pack.sh` 生成：`manifest.json` + `manifest.sig` + `rootfs-<abi>.tar.xz`，可在 0.12.0+ 设置页“导入运行时更新”）

说明：

- 运行时资产不进 Git（单文件超过 GitHub 限制），需要在本地或 CI 中生成。
- 运行时只移除 Node 头文件、文档和 `.map` source map 等非运行必需内容；保留 `node_modules` 的 TypeScript 声明和依赖源码。
- 导入包只替换 rootfs（Node / DSH / Ubuntu），PRoot 原生库仍随 APK；如更新了 PRoot 或 ABI 支持，需要发布新的 APK。
- **运行时包签名（0.12.0）**：`make-pack.sh` 用 ECDSA P-256 私钥对 `manifest.json` 原始字节做 SHA256withECDSA，生成 Base64 `manifest.sig`；App 内置公钥（SPKI SHA-256 指纹 `abaeb1c057283efe0ef61063eb848c6c24a206c9b492f871fc12118f58005b1f`）验签。未签名或签名不匹配的包会被拒绝；0.11.0 及更早的旧包不再适用。私钥通过 `RUNTIME_SIGNING_KEY` 指定（默认 `~/.config/dsh-lite/runtime-signing-key.pem`），绝不进入仓库；公钥/私钥备份丢失后无法再为已有 App 签发新包，需随 APK 更换公钥。
- PRoot 使用 `--link2symlink`。**0.13.0 起 App 把 `PROOT_L2S_DIR` 指向 `files/userdata/l2s`，不再放在 rootfs**；DSH 会话日志 / 部分附件在 userdata 中的链接指向该持久目录。运行时包中的 `root/.l2s` 只是空占位（如果存在），运行时不包含用户数据或 l2s 内容。从旧版本升级时 App 会自动迁移旧 `rootfs/root/.l2s`。0.10.0 曾因替换 rootfs 删除旧 l2s 导致数据丢失，必须配套 0.10.1 或更高版本的 APK。
- `runtime/direct/dns.mjs`、`proot-dns.mjs` 来自 DSH Go（AGPL-3.0），用于修正 PRoot 下 Node 的 DNS 解析，见 `THIRD_PARTY_NOTICES.md`。
- 首次构建需要下载 Ubuntu Base、Node、Termux 的 PRoot 相关 deb 以及 npm 依赖，总计约 500 MB；之后会复用 `~/dsh-lite-build/cache`。
