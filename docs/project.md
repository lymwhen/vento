# ToRDP 项目说明

ToRDP 是基于 [vento](https://github.com/pgaskin/vento) 代码库独立演进的 Android RDP 客户端。项目只保留 Android 应用、FreeRDP 集成与音视频管线，移除其他协议与其他触摸模式；**不再跟踪上游 vento**，也不合并 `upstream`。

## 范围与硬性约束

| 方面 | 决定 |
| --- | --- |
| 协议 | 仅 FreeRDP。IronRDP、RFB、LibVNC、TigerVNC、RealVNC、SPICE、RustDesk 的模块、端口、补丁、子模块与脚本均已移除。 |
| 平台 | 仅 Android。Linux 客户端、其平台 crate、FFmpeg/dav1d/libva/winit 子模块与 Linux CI 任务均已移除。 |
| 触摸 | 仅远端触摸（RDPEI）。触摸板手势识别器与直接点按模式已移除；`TouchMode` 与 `TouchModes` 保留为未来模式的扩展点。 |
| 身份 | 应用名 `ToRDP`，`applicationId` 为 `com.haiyiya.tordp`，Gradle rootProject 为 `tordp`。内部 Java 包名暂保留 `net.pgaskin.remotedesktop.*`，以保持 JNI 类名与生成代码稳定。 |
| 上游 | 不跟踪上游 remote，不维护「相对上游变更清单」；仓库以 ToRDP 身份独立开发。 |

## 仓库结构

- `app/` — Android 应用：首页、连接编辑、会话 Activity、设置、剪贴板、镜像与绘制。
- `control/` — 纯 Java 输入栈与控件（JVM 单元测试）：`TouchRouter`、`TouchMode`/`TouchModes`、`StrictTouch`、`Contacts`、`Viewport`、`CursorController`、工具栏、鼠标覆盖层、扩展键盘与物理输入。
- `backends/api/` — `Backend` trait、事件、选项、catalog 与 C vtable 适配。
- `backends/runtime/` — 协议运行时、TLS、媒体解码/转换/音频队列。
- `backends/modules/freerdp/` — FreeRDP 适配 crate、C shim（`freerdp_session.c`）、H.264 与 rdpsnd 桥接、Android provider。
- `backends/platform/android/` — JNI 层、MediaCodec 视频解码、AAudio 输出、Android Java backend 接口。
- `backends/ports/freerdp/` — 从 `third_party/freerdp` 构建 FreeRDP 的 Meson 端口。
- `backends/platform/android/ports/openssl/` — Android 的 OpenSSL 端口。
- `patches/freerdp/` — 由 `patch.sh` 应用到 FreeRDP 子模块的补丁。
- `docs/` — 项目说明与设计文档，入口见 [docs/README.md](./README.md)。

## 触摸模式架构

`TouchMode` 当前只有一个值 `TOUCH`。`TouchModes` 是 `TouchRouter` 唯一的 `TouchRouter.Listener`，负责把事件分发给当前模式，也是后续新增模式的接入点。`StrictTouch` 是 RDPEI 模式：

- **无客户端手势**：`StrictTouch` 与 `Contacts` 中没有阈值或定时器。手指按下/移动/抬起对应 `DOWN`/`MOTION`/`UP`，取消的触摸流对应 `CANCEL`。
- **坐标**：屏幕坐标在事件入口经 `Viewport` 转换并向下取整一次；FreeRDP shim 再将其钳位到桌面范围。
- **条带**：工具栏/点击区域条带在 `TouchRouter` 中先被抢占，不会进入触摸通道，因此条带点击不会变成触点。
- **通道状态**：`Contacts` 有四种状态：`UNAVAILABLE`、`INITIALIZING`、`READY`、`PAUSED`。只有 `READY` 才发送触点；暂停时冻结触点，恢复时补发欠下的闭合；通道丢失时取消触点并清空记录。
- **容量**：最多 10 个触点（`FREERDP_MAX_TOUCH_CONTACTS`）。超出上限的手指被丢弃并上报 `OVERFULL`。
- **无鼠标回退**：`StrictTouch.Desktop` 没有按键、滚轮或光标方法。FreeRDP shim 直接调用 `RdpeiClientContext.TouchBegin/TouchUpdate/TouchEnd/TouchCancel`，而不是 `freerdp_client_handle_touch`——后者在 RDPEI 缺失时会模拟鼠标。

### 后端契约

`backends/api/include/vento/backend.h` 增加可选的会话操作：

- `touch(session, flags, finger, x, y) → VENTO_TOUCH_OK | NO | FULL | ERROR`
- `touch_state(session) → VENTO_TOUCH_UNAVAILABLE | INITIALIZING | READY | PAUSED`

以及 `touch_state(user, state, why)` 回调，原因包括 `NONE`、`NOT_OFFERED`、`CLOSED`、`SEND`、`VIEW_ONLY`、`SUSPENDED`。

FreeRDP shim 在连接后 3 秒内通道仍未打开时上报 `UNAVAILABLE/NOT_OFFERED`，通道关闭时上报 `UNAVAILABLE/CLOSED`，服务端挂起或只读会话时上报 `PAUSED`。

## FreeRDP 集成

- `backends/modules/freerdp/cpp/freerdp_session.c` 是 FreeRDP 客户端的 shim：协商 `MultiTouchInput`、关闭 `MultiTouchGestures`、接管 RDPEI 客户端上下文、安装挂起/恢复处理器并驱动触摸通道。
- `h264_vento.c` 通过 `vento/video.h` 把 H.264 画面交给平台解码器。
- `rdpsnd_vento.c` 通过 `vento/audio.h` 播放远端音频。
- `backends/modules/freerdp/catalog.rs` 定义连接选项：NLA、旧版 TLS、桌面尺寸、方向、显示缩放、显示器、图形模式、视觉效果、声音、压缩与只读。
- `backends/platform/android/` 提供 MediaCodec 视频解码与 AAudio 输出。

## 设计文档

[docs/README.md](./README.md) 是设计文档索引，包含：

- [会话管理与设置实现方案](./会话管理与设置实现方案.md)
- [会话工具栏、虚拟按键与画面摇杆实现方案](./会话工具栏、虚拟按键与画面摇杆实现方案.md)
- [RT 模式实现方案](./RT模式实现方案.md)
- [TP 模式实现方案](./TP模式实现方案.md)

这些文档描述后续交互设计。当前代码只实现 RT（RDPEI）路径；设计文档中的 TP 模式、悬浮工具栏、虚拟按键条与画面摇杆等交互尚未按这些文档实现，新增模式时沿用 `TouchMode` 枚举与 `TouchModes` 分发器。

## 构建与 CI

- Gradle 模块：`:app`、`:control`、`:backends`、`:backends:freerdp`。
- Cargo workspace 成员：`backends/runtime`、`backends/api`、`backends/platform/android`、`backends/platform/android/codegen`、`backends/modules/freerdp`。
- 子模块：`third_party/freerdp`、`third_party/openssl`。
- CI（`.github/workflows/ci.yml`）运行 Rust 检查/测试/clippy、control 单元测试与 Android debug 构建。
- 原生代码由 Meson 从锁定的 FreeRDP 与 OpenSSL 源码构建；`patch.sh -n` 应用 `patches/freerdp`。
- 发布工作流（`.github/workflows/release.yml`）在 `v*` tag 上校验 `versionName`/`versionCode` 并构建 Android release APK。

## 已知限制

- 只有 FreeRDP 后端；连接记录若指定其他后端，会显示为不支持。
- 远端触摸要求服务端接受 RDPEI（触摸重定向）。不提供 RDPEI 的服务器或网关会报告 `UNAVAILABLE/NOT_OFFERED`，没有回退模式。
- 内部 Java 命名空间仍为 `net.pgaskin.remotedesktop`；本轮只改了应用名与 applicationId。
- Playground 与手势 fixture 测试已随触摸板/直接点按模式移除；新增交互测试应随未来的 `TouchMode` 值一起补充。

## 许可与归属

ToRDP 源自 [vento](https://github.com/pgaskin/vento)（作者 Patrick Gaskin 及贡献者）。

- 应用与后端代码采用 GPL-3.0-or-later，见 [LICENSE](../LICENSE)。
- `control/` 模块采用 MIT，见 [control/LICENSE](../control/LICENSE)。
