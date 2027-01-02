# ToRDP 开发规范

## 项目定位与硬性约束

- 本仓库是 **ToRDP**：基于 vento 代码库独立演进的 Android RDP 客户端，**不再跟踪上游 vento**，不合并 `upstream`（远端已移除），也不维护「相对上游变更清单」。
- **仅保留 FreeRDP 后端**：不得重新引入 IronRDP、RFB、LibVNC、TigerVNC、RealVNC、SPICE、RustDesk 等协议模块、端口、补丁、子模块或脚本。
- **仅保留 Android 平台**：不得恢复 `linux/`、`plugins/`、桌面构建或相关 CI。
- **触摸交互按 `docs/` 设计文档实现 RT 与 TP 两种模式**：RT（RDPEI 远端触摸）不得增加鼠标回退、滚轮模拟或本地手势兜底；TP（触摸板）只走鼠标输入路径，不发送 RDPEI 触点。`TouchMode` / `TouchModes` 是模式扩展点，新增模式沿用枚举与分发器接入，不复用 RT 的 RDPEI 通道，也不得让 RT 回退为鼠标。
- **设计文档优先级最高**：`docs/` 中的交互设计优先于现有实现；文档未涉及的音视频、传输等能力沿用现有工程实现。
- 应用名 `ToRDP`，`applicationId` 为 `com.haiyiya.tordp`，Gradle rootProject 为 `tordp`。内部 Java 包名暂保留 `net.pgaskin.remotedesktop.*`，避免破坏 JNI 与生成代码。
- 设计文档位于 `docs/`：实现前先核对 `docs/project.md` 与相关设计文档；文档与代码冲突时以用户确认的目标为准，并同步修正文档。
- **实施后必须更新实施情况**：任何功能、交互、设置或行为变更实施完成后，必须在 `docs/` 对应交互设计文档的「实施情况」章节同步更新已实现、未实现、与设计的差异及验证情况；仅改代码不更新实施情况视为未完成。

## Commit

- **格式**：标题行 + 空行 + 分点正文，模板：

```
{type}: {提交总结}

- {分点描述，每点一行}
- {分点描述，每点一行}
```

- **type**：`feat` / `fix` / `build` / `docs` / `chore` / `refactor` 中选一个，后接 `: ` 与单行中文总结
- **正文**：每点一行 `- ` 分点，内容与 diff 一一对应，避免空泛
- **禁止**以 `@` 开头，禁止在 commit message 两端使用 `@'...'@` 包裹
- **Windows 多行正文**：先写入临时文件再 `git commit -F <文件>`，直接传多行字符串会被 shell 截断
- **推送前**检查 `git log -1 --format=%B` 确认格式正确

### 提交与推送授权

- **默认禁止 `git commit` / `git push`**：除非用户明确要求提交或推送，一律不得执行；代码改完并本地验证后停下汇报，等用户指示
- 用户要求推送时，**默认不持续跟踪 GitHub Actions 执行结果**，除非用户明确要求观察
- 未明确持续性时，提交 / 推送 / 观察 CI 的授权仅对当次操作有效；用户明确授予阶段性或持续性授权（如“自行提交推送并观察 CI 构建”“阶段性工作完成后提交推送”）时，在该阶段内对后续相关改动持续有效，直至用户撤销或阶段结束

### 多人协作与同步（master 分支）

- `master` 可能有其他协作者同时提交：每次提交 / 推送前先 `git fetch origin master`，用 `git log HEAD..origin/master` 检查远端新提交；有更新时先 `git merge origin/master` 集成，再提交或推送，禁止覆盖、丢弃或改写他人提交。
- 只暂存本次任务相关文件（提交前用 `git status` 与 `git diff --cached` 核对），不要把工作树中其他人的未提交改动带入提交。
- 推送被拒绝（non-fast-forward）时重新 fetch 并 merge 后重试；**未经用户明确许可，禁止任何形式的强推**（`git push --force`、`--force-with-lease`、`+refs/...` 等），也不得通过 `rebase`、`amend`、`reset --hard` 改写已推送的公共分支历史。
- 合并冲突时保留双方有效改动，解决后重新本地验证再提交，不得直接以本地版本覆盖对方修改。
- 推送后核对 `git rev-parse HEAD origin/master` 一致；若远端再次前进，按上述流程继续合并，不强行推送。

## Tag Release

### 版本号格式

- `app/build.gradle` 中的 `versionName` 与 `versionCode` 必须一致，release 工作流会校验两者的字符串值相等。
- 当前为 `versionName "1"`、`versionCode 1`，对应 tag `v1`。Tag 格式为 `v<versionName>`；若未来改用语义化版本，需要同步调整 release 工作流的版本校验。
- 每个版本需提供 `app/fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`，release 工作流会读取它作为更新日志。

### Tag Message 规范

**内容范围**：描述**上一个 Tag 到本次 Tag 之间的全部 commit**（`git log <上一个tag>..<新tag> --oneline`），采用“总—分”结构——首行版本 + 简短标题，随后按分类列出变更。GitHub Release 页面直接展示它，读者只需知道“这次比上次多了什么”，因此不要写与本区间无关的历史内容。

必须包含分类变更列表，格式如下：

```
vX — 简短标题

[Category] 分类名
- 变更条目1
- 变更条目2

[Category] 分类名
- 变更条目1
```

分类名使用英文标签（Docs / UI / Features / Fix / Assets），内容使用中文。

### 多行文本处理（Windows 必读）

`git tag -m "多行字符串"` 在 Windows shell 中会**截断多行内容**，仅保留第一行。**正确做法**：将 message 写入临时文件，用 `-F` 读取：

```powershell
# 错误（Windows 下会截断）
git tag -a v1 -m "v1 — 标题
- 第一行
- 第二行"

# 正确
# 1. 写入文件
echo "v1 — 标题
- 第一行
- 第二行" > /tmp/tag_msg.txt

# 2. 用 -F 读取
git tag -a v1 -F /tmp/tag_msg.txt
```

### 推送命令

```bash
# 推送 tag（首次）
git push origin v1

# 如需覆盖已有 tag（⚠️ 慎用）
git push origin v1 --force
```

推送后校验 tag 指向已推送的 HEAD：`git ls-remote --tags origin` 中 `refs/tags/<tag>` 与 `refs/tags/<tag>^{}` 两行都应存在，后者的 sha 即 tag 指向的 commit，应等于远端分支 HEAD。

### GitHub Release

- `.github/workflows/release.yml` 在 tag push 时校验版本并使用 `environment: release` 的签名 Secrets 构建已签名的 Android release APK，上传 `app-release.apk` artifact；不自动创建 GitHub Release。
- 如需发布 Release，使用 `gh release create vX --title vX --notes-file 更新日志.md`，正文与 Tag Message 同源；事后修正正文用 `gh release edit <tag> --notes-file <文件>`。
- **资产命名保持稳定**（如 `app-release.apk`），文档与 App 内下载入口只引用固定名字，不要把带时间戳的临时产物名写进长期文档。
- **不覆盖已发布资产**：已分享出去的 Release 默认不替换资产或改名；确需修正时新建 Tag 发布，避免历史链接指向的内容漂移。
- 文档中的下载链接指向本仓库 Releases 页面，不指向具体 tag。

### 发布流程

1. 更新 `app/build.gradle` 的 `versionName` 与 `versionCode`，并新增 `app/fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`。
2. 提交版本变更并推送分支。
3. 写入 Tag Message 临时文件，执行 `git tag -a vX -F tag_msg.txt`，再 `git push origin vX`。
4. 推送后按上文校验 tag 指向；用户未明确要求时不持续跟踪 Actions 结果。

## CI 构建与签名

- 所有 CI 构建的 APK 必须使用 `release` 环境配置的固定 Android 签名，只构建正式 release APK（`:app:assembleRelease`），不得上传 debug 或 unsigned APK。
- `.github/workflows/ci.yml` 的 App 任务与 `.github/workflows/release.yml` 的 Android 任务必须声明 `environment: release`，从该环境读取 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_PASSWORD`、`ANDROID_KEY_ALIAS`。
- 禁止打印这些 Secrets，禁止把任何 Secret、keystore 或解码内容写入 Git、Workflow 普通文本、日志或持久化文件；keystore 只解码到 `$RUNNER_TEMP/release.jks`，并在步骤结束用 `if: always()` 清理。
- 构建前必须先用 `.github/scripts/release_signing.py verify` 校验 store 密码、alias 与 key 密码；构建通过 `.github/scripts/release_signing.py gradle ./gradlew :app:assembleRelease` 传入规范化后的环境变量；构建后用 `apksigner verify` 校验已签名 APK。
- 详细流程、Secret 配置、本地验证与排障见 [docs/CI构建说明.md](docs/CI构建说明.md)。

## 本地验证与 CI 构建

- 本地只做快速检验，不执行完整构建；正式构建统一通过 GitHub Actions CI（`.github/workflows/ci.yml`、`.github/workflows/release.yml`）完成。
- 本地快速检验使用 `./gradlew :control:test :app:processDebugResources -x :backends:freerdp:patchCheck`，用于尽早发现控制层单元测试与 Android 资源、清单问题；该命令不代表完整构建通过。
- 不在本地执行 `:app:assembleRelease`、Rust 全量构建或签名 APK 构建，也不为本地完整构建保留或恢复完整 Rust、Android release 工具链；完整构建与验证以 CI 的 Rust、Control、App 任务结果为准。
- 推送后是否持续跟踪 Actions 按「提交与推送授权」执行；需要确认构建结果时，以 CI 任务状态为准。

## Code Structure（模块化设计）

- **按职责分文件**：一个文件只承担一个关注点，禁止把整块功能揉杂进单个文件；目录内按「接口 / 实现 / 平台胶水 / 工具函数」分层，新增能力先想清楚落在哪个模块。
- **沿用仓库既有分层**，新代码放对位置，不要继续往已有的大文件里堆：
  - `backends/api`：`Backend` trait、事件、选项、catalog 与 C vtable 适配
  - `backends/runtime`：协议编写所依赖的运行时层（handler、events、会话线程、TLS、`media`）
  - `backends/modules/freerdp`：唯一的协议 crate，只依赖 api / runtime
  - `backends/platform/android`：平台胶水（JNI、MediaCodec、AAudio 与 Java backend 接口）
  - `control/`：纯 Java 输入栈与控件（`TouchRouter`、`TouchMode`/`TouchModes`、`StrictTouch`、`Contacts`、`Viewport` 等）
  - `app/src/main/java/**`：Android UI、会话、设置与传输，按职责拆分
  - `docs/`：项目说明与设计文档
- **规模软阈值**：单个源文件超过约 800 行，或一个 `mod` / 类里混入两类以上互不相关的职责时应当拆分；生成代码、`backends/platform/android/ports/*/gen/**` 与 `third_party/` 内容除外。
- **依赖方向单向**：协议 crate 不得指名平台（只能在 target cfg 下依赖平台 crate），上层不得反向依赖下层实现细节；跨模块共用的逻辑抽到 `api` / `runtime`，不在多个 crate 里复制粘贴。
- **收紧对外边界**：新模块只 `pub`（Java 侧用包内可见性）暴露必要接口，实现细节留在私有子模块。
- **重构不夹带**：拆分或整理时改动范围只限当前任务相关文件，不借重构之名做无关重排或批量改名。

## 安全与脱敏规范（强制，对人与 AI 代理同样生效）

任何代码、文档、示例配置、测试数据、提交信息、Release notes 中**禁止**出现真实凭据与个人标识，包括：

| 类别 | 禁止项 | 文档/测试应使用 |
|------|--------|-----------------|
| 用户名 | Windows/Linux 真实登录名，含 `C:\Users\...` 路径中的真名 | 文档 `<用户名>`；测试数据 `myuser` / `otheruser` |
| 密码 | RDP、代理、网络服务等真实口令 | `<Windows 登录密码>` 类占位符 |
| MAC 地址 | 真实网卡地址 | `AA:BB:CC:DD:EE:FF` |
| 域名 | 个人/私有域名 | `example.com` / `example.net`（RFC 2606） |
| 公网 IP | 个人服务器、路由器 WAN 地址 | `198.51.100.x` / `203.0.113.x`（RFC 5737） |
| Token/密钥 | API key、访问令牌、私钥 | `<访问令牌>`、`your-secret-token` |

补充条款：

1. 设备主机名等可识别个人的信息同样脱敏（如 `DESKTOP-EXAMPLE`）；内网示例 IP 可用 `192.168.x.x`。
2. 路径示例优先 `C:\Users\myuser` / `%USERPROFILE%` / `~`，不写死真实用户目录。
3. 提交前自查：对 `git diff --cached` 输出做脱敏 grep（真实用户名、主机名、12 位以上随机 token、完整 MAC 均不得命中）。
4. 发现真实凭据已进公开仓库时处置顺序固定：**①先在设备上轮换真实凭据 → ②修 HEAD 提交 → ③ git filter-repo 清洗全历史 → ④ force push 分支与全部受影响 tag → ⑤通知协作者/清 CI 缓存**。历史清洗不能替代轮换（GitHub GC 滞后、fork 与搜索缓存不受控）。
5. 本仓库代理指令入口为 `AGENTS.md`；对读不到 `AGENTS.md` 的代理工具，本节同样生效。
