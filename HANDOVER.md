# 随身沙虫 源代码交接包（2026.12.31-1849 · 语音输入 零旧名版）

这是「随身沙虫」的源代码交接快照，包含 Android App 和电脑端服务。新版包名/签名是 `app.suishen.shachong`；和旧版 App 是两个包名，不会覆盖旧版。**本包对应 2026.12.31-1849 语音输入版。**

**本版是清理副本，不是对原源码的修改。** 原源码仍然保留旧名/旧兼容；本包把文档和旧兼容代码清零旧名。下面列出了副本相对原源码的改动，接收人可以按需差分。

## 本包相对原源码的改动

- `README.md`：去掉 3 处旧品牌名/旧包名的展示文字（保留“旧版 App”“旧链接前缀”等不含旧名的说明）。
- `app/app/src/main/assets/changelog.md`：改写 5 条历史条目，删除旧品牌名/旧下载文件夹/旧 scheme 字面量；历史顺序为可读性做了轻微调整。
- `app/app/src/main/java/app/suishen/shachong/AppModel.kt`：删除旧的自定义 scheme 兼容及其常量/注释；现在只认 `shachong://setup`。**旧版二维码/链接不再可用**，新版二维码正常。
- 增加 `server/projects.example.json`、`server/settings.example.json`、`HANDOVER.md`、`MANIFEST.sha256`。
- 其余源文件与原源码逐字节一致（已比对）。

## 包里有什么

- `app/`：Kotlin + Compose App 源码、资源、单元测试、Gradle 包装
- `server/`：Python aiohttp 服务、测试、`run.sh`
- `deploy/`：安装服务、添加手机公钥、生成二维码、发布 APK 的脚本
- `build_apk.sh`：打包脚本
- `README.md` / `使用手册.md` / `app/app/src/main/assets/guide.md` / `changelog.md`：说明和开发日志
- `logo/`：图标设计源图
- `HANDOVER.md` / `MANIFEST.sha256`：本交接说明和文件清单

## 没有包含什么（以及为什么）

- `toolchain/`：JDK / Android SDK / Gradle 和签名钥匙。太大，且含签名私钥，不能分发。
- `server/data/`：配对令牌、二维码、会话/备份、本机部署记录。含敏感运行时数据。
- `server/projects.json`、`server/settings.json`：真实项目名/路径和本机安全设置（含 `allow_bypass`/`terminal`）。包里给的是 `*.example.json`。
- `app/local.properties`：本机 Android SDK 路径。构建时自己创建。
- `design/`：截图里含电脑名/入口名，未包含。
- `dist/`：已发布的 APK，不是源代码。
- `build/`、`.gradle/`、`__pycache__/`、`.venv/`：生成物/环境。

## 接收人要准备什么

1. JDK 17、Android SDK（platform 35、build-tools 35.0.0）、Gradle 8.11.1。或者按 `build_apk.sh` 要求的 `toolchain/` 布局提供：`toolchain/jdk`、`toolchain/android-sdk`、`toolchain/gradle-home`。
2. 创建 `app/local.properties`，内容如 `sdk.dir=/path/to/android-sdk`，或设置 `ANDROID_HOME`。
3. 签名：本包不含签名钥匙。要能覆盖升级已装 App，必须使用原来的 `release.jks` + `release.pass`（或等效的 `PHONE_CLAUDE_KEYSTORE` / `PHONE_CLAUDE_KS_PASS`）。钥匙和密码通过安全渠道单独给构建人，不要放进本包。没有同一把钥匙，APK 只能当全新 App 安装，已装的不能升级。
4. 服务端：`python3 -m venv .venv && .venv/bin/pip install claude-agent-sdk aiohttp 'qrcode[pil]'`；把 example 复制成 `server/projects.json` / `server/settings.json` 并按自己需要修改；运行 `server/run.sh`，或按 `deploy/install_services.sh` 装 systemd 用户服务。首次运行会生成 `server/data/token`；用 `deploy/setup_qr.sh` 生成二维码配手机。
5. 打包：`NO_PUBLISH=1 ./build_apk.sh` 只构建；`./build_apk.sh` 构建并发布到 `dist/SuishenShachong.apk` + `dist/version.json`。版本号/VC 可预先设 `PHONE_CLAUDE_VC`/`PHONE_CLAUDE_VN`；不设则按日期/分钟生成。
6. 测试：`app/run_tests.sh`（App 单元测试）；`server/tests/run_sandbox.sh [unit|claude|hermes]`（沙箱服务，不碰正在用的端口/配置）。

## 构建/发布注意

- 包名 `app.suishen.shachong`，显示名「随身沙虫」；新包名/新签名 = 另一个 App。安装后需重新加手机公钥、扫码。
- `build_apk.sh` 没有正式签名钥匙会直接失败，不会回退 debug 钥匙。保留 `release.jks`/`release.pass` 两个文件（权限 600），缺一个以后都无法在线升级。
- 服务只监听 127.0.0.1；不要把 8846 端口放到公网。手机通过 SSH 端口转发连接；服务器指纹/项目白名单/配对令牌是安全边界。
- 零旧名版移除了旧 scheme 兼容；如果还有旧 App/旧二维码需要让新 App 识别，不能从本包获得该兼容，需单独评估。
- 本包的 `README.md`、`changelog.md` 和 `AppModel.kt` 已按零旧名规则处理；原源码未改。
