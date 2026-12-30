# CI 构建说明

本仓库的 GitHub Actions 构建统一使用固定 Android release 签名，所有 CI 产出的 APK 都是可覆盖安装的正式 release APK；不再上传 debug APK 或 unsigned APK。

## 工作流与产物

| 工作流 | 触发 | 任务 | APK 产物 |
| --- | --- | --- | --- |
| `.github/workflows/ci.yml` | push 任意分支、pull_request | Rust、Control、App | App 任务构建并上传已签名的 `app-release.apk` |
| `.github/workflows/release.yml` | push `v*` tag、`workflow_dispatch` | Version、Android | Android 任务构建并上传已签名的 `app-release.apk`（artifact 名 `android-release`） |

App 与 Android 任务都声明了 `environment: release`，从该环境读取签名 Secrets。缺少环境声明或缺少任意 Secret 时构建会失败，不会回退为 unsigned 或 debug 构建。

## Secrets 配置

在 GitHub 仓库的 `release` Environment 中配置以下 Secrets（只列名称，不记录值）：

| Secret | 用途 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | release keystore 文件的 Base64 编码 |
| `ANDROID_KEYSTORE_PASSWORD` | keystore store 密码 |
| `ANDROID_KEY_PASSWORD` | key 密码 |
| `ANDROID_KEY_ALIAS` | key alias |

注意：

- 不要打印 Secret，不要把 Secret 写入 Git、Workflow 普通文本、文档、日志或持久化文件。
- 从 Windows 文本编辑器复制 Secret 时避免带入 UTF-8 BOM（U+FEFF）和多余空白；当前 workflow 会做防御性规范化，但 Secret 保持干净更可靠。
- 如果 `release` Environment 配置了部署保护规则，需要允许构建所在的分支或 tag 使用该环境。

## 构建流程

`ci.yml` 的 App 任务与 `release.yml` 的 Android 任务使用同一套签名步骤，并且把 keystore 校验放在 SDK/NDK 安装和 Rust 编译之前：

1. **Check signing secrets**：检查 4 个 Secret 均非空；只输出缺失的变量名，不输出值。
2. **Restore Android keystore**：将 `ANDROID_KEYSTORE_BASE64` 解码到 `$RUNNER_TEMP/release.jks`，使用 `umask 077` 限制权限；解码前移除 UTF-8 BOM 与空白，兼容 data URI 前缀、字面量转义换行、Base64URL 和缺失 padding。
3. **Verify Android keystore**：运行 `.github/scripts/release_signing.py verify`，用 `keytool` 验证 store 密码、alias 和 key 密码；尝试 `clean` / `no_bom` / `strip` / `raw` 几种规范化变体，失败时只输出长度、BOM/空白统计和变体结果，不输出 Secret 内容。
4. **安装构建依赖**：安装 NDK、build-tools、ninja、应用 FreeRDP 补丁、安装 Rust toolchain 与 `cargo-ndk`。
5. **Build release**：运行 `.github/scripts/release_signing.py gradle ./gradlew :app:assembleRelease`，把校验通过的规范化环境变量传给 Gradle 子进程。
6. **Verify signed APK**：确认 `app/build/outputs/apk/release/app-release.apk` 存在且没有 `app-release-unsigned.apk`，再运行 `apksigner verify --verbose`。
7. **上传产物**：上传已签名的 `app-release.apk`。
8. **Cleanup keystore**：使用 `if: always()` 删除 `$RUNNER_TEMP/release.jks`，即使前面的步骤失败也会清理。

## Gradle 签名配置

`app/build.gradle` 的 `signingConfigs.release` 从环境变量读取签名材料，`buildTypes.release` 使用该签名配置：

```groovy
signingConfigs {
    release {
        storeFile = file(System.getenv("RUNNER_TEMP") + "/release.jks")
        storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
        keyAlias = System.getenv("ANDROID_KEY_ALIAS")
        keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
    }
}

buildTypes {
    release {
        signingConfig = signingConfigs.release
    }
}
```

因此 release 构建必须提供上述环境变量和 `$RUNNER_TEMP/release.jks`；本地 debug 构建不受影响。签名固定后，后续 CI 构建的 APK 可以覆盖安装旧版本，不会因每次构建签名变化而无法升级。

## 本地验证

本地需要先准备好与 CI 相同的临时目录和 keystore 文件（路径为 `$RUNNER_TEMP/release.jks`），然后执行：

```bash
export RUNNER_TEMP='<临时目录>'
export ANDROID_KEYSTORE_PASSWORD='<keystore 密码>'
export ANDROID_KEY_PASSWORD='<key 密码>'
export ANDROID_KEY_ALIAS='<key alias>'

python3 .github/scripts/release_signing.py verify
python3 .github/scripts/release_signing.py gradle ./gradlew :app:assembleRelease
```

不要把真实密码、keystore 内容或 Base64 写入脚本、文档或命令历史。

## 故障排查

| 现象 | 原因与处理 |
| --- | --- |
| `missing required release secret` | `release` 环境缺少对应 Secret，或任务没有声明 `environment: release`。 |
| `base64: error: invalid input` / `keystore decode failed` | Base64 内容带 BOM、空白或其他非 Base64 字符；检查 Secret 内容，workflow 会输出安全诊断。 |
| `keystore verification failed` 且 `store_password_failed` | `ANDROID_KEYSTORE_PASSWORD` 与 keystore 不匹配，或密码带 BOM/首尾空白；检查 Secret。 |
| `alias_or_key_password_failed` | `ANDROID_KEY_ALIAS` 或 `ANDROID_KEY_PASSWORD` 不匹配，或别名不存在。 |
| `packageRelease` 报 `keystore password was incorrect` | 传给 Gradle 的签名环境变量不正确；正常情况下前置校验会先失败。 |
| 出现 `app-release-unsigned.apk` | `signingConfigs.release` 未生效或环境变量缺失；`Verify signed APK` 会直接失败。 |

## 实测记录

- 2026-12-29：`ci` run `52573056113`（commit `48e0103`）的 Rust、Control、App 任务全部通过；App 任务通过 keystore 预检并生成已签名 `app-release.apk`，`apksigner` 验证 APK Signature Scheme v2 通过，产物已上传。
- 2026-12-30：清理 4 个 Secrets 的 BOM/首尾空白后，重跑 `ci.yml`（run `52575593083`，Rust/Control/App）与 `release.yml`（run `52658065629`，Version/Android）均全部通过；keystore 预检不再出现失败变体，release 产物为已签名 `app-release.apk`。
