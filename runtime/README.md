# 运行时构建

`build-runtime.sh` 在 x86_64 Linux（WSL / GitHub Actions ubuntu-24.04）上生成两个 ABI 的 PRoot 运行时：

- `arm64-v8a`：Ubuntu Base 24.04.5 arm64 + Node 24.22.3 linux-arm64 + `@deepseek-ai/dsh@0.4.0-rc.2` + Termux PRoot 5.1.107.107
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
- PRoot 使用 `--link2symlink`。**0.13.1 起 App 不设置 `PROOT_L2S_DIR`**，PRoot 默认把中间/最终 l2s 文件放在原文件同目录。DSH 会话/附件位于 userdata 的 bind 挂载内，其 l2s 文件也在同一目录，因此重建/替换 rootfs 不影响它们；rootfs 内运行时自己的 l2s 文件随 rootfs 一起替换。0.13.0 的集中 `files/userdata/l2s` 和旧 `root/.l2s` 会在启动/切换前实体化为普通文件，运行时包自身不包含用户数据，也不再创建 `root/.l2s` 占位目录。**0.10.0 曾因 rootfs 替换删除 l2s 导致会话断链；请配套使用 0.13.1 或更高版本 APK。**
- `runtime/direct/dns.mjs`、`proot-dns.mjs` 来自 DSH Go（AGPL-3.0），用于修正 PRoot 下 Node 的 DNS 解析，见 `THIRD_PARTY_NOTICES.md`。
- 首次构建需要下载 Ubuntu Base、Node、Termux 的 PRoot 相关 deb 以及 npm 依赖，总计约 500 MB；之后会复用 `~/dsh-lite-build/cache`。
