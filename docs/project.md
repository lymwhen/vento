# ToRDP 项目说明

ToRDP 是基于 [vento](https://github.com/pgaskin/vento) 代码库独立演进的 Android RDP 客户端。项目只保留 Android 应用、FreeRDP 集成与音视频管线，移除其他协议与其他触摸模式；**不再跟踪上游 vento**，也不合并 `upstream`。

## 范围与硬性约束

| 方面 | 决定 |
| --- | --- |
| 协议 | 仅 FreeRDP。IronRDP、RFB、LibVNC、TigerVNC、RealVNC、SPICE、RustDesk 的模块、端口、补丁、子模块与脚本均已移除。 |
| 平台 | 仅 Android。Linux 客户端、其平台 crate、FFmpeg/dav1d/libva/winit 子模块与 Linux CI 任务均已移除。 |
| 触摸 | 按设计文档实现 RT（RDPEI 远端触摸）与 TP（触摸板）两种模式；RT 仅走 RDPEI，TP 仅走鼠标输入路径；直接点按模式已移除，`TouchMode` 与 `TouchModes` 保留为扩展点。 |
| 身份 | 应用名 `ToRDP`，`applicationId` 为 `com.haiyiya.tordp`，Gradle rootProject 为 `tordp`。内部 Java 包名暂保留 `net.pgaskin.remotedesktop.*`，以保持 JNI 类名与生成代码稳定。 |
| 上游 | 不跟踪上游 remote，不维护「相对上游变更清单」；仓库以 ToRDP 身份独立开发。 |

## 仓库结构

- `app/` — Android 应用：首页、连接编辑、会话 Activity、设置、剪贴板、镜像与绘制。
- `control/` — 纯 Java 输入栈与控件（JVM 单元测试）：`TouchRouter`、`TouchMode`/`TouchModes`、`StrictTouch`、`Contacts`、`Viewport`、`CursorController`、工具栏、扩展键盘与物理输入。
- `backends/api/` — `Backend` trait、事件、选项、catalog 与 C vtable 适配。
- `backends/runtime/` — 协议运行时、TLS、媒体解码/转换/音频队列。
- `backends/modules/freerdp/` — FreeRDP 适配 crate、C shim（`freerdp_session.c`）、H.264 与 rdpsnd 桥接、Android provider。
- `backends/platform/android/` — JNI 层、MediaCodec 视频解码、AAudio 输出、Android Java backend 接口。
- `backends/ports/freerdp/` — 从 `third_party/freerdp` 构建 FreeRDP 的 Meson 端口。
- `backends/platform/android/ports/openssl/` — Android 的 OpenSSL 端口。
- `patches/freerdp/` — 由 `patch.sh` 应用到 FreeRDP 子模块的补丁。
- `docs/` — 项目说明与设计文档，入口见 [docs/README.md](./README.md)。

## 触摸模式架构

`TouchMode` 当前有 `TOUCH`（RT）与 `TOUCHPAD`（TP）两个值。`TouchModes` 是 `TouchRouter` 唯一的 `TouchRouter.Listener`，负责把事件分发给当前模式，并在画面触点组结束后应用待切换的模式；它也是后续新增模式的接入点。

- **RT（`TOUCH`）**：`TouchModes` 直接持有 `StrictTouch`。画面区域的所有手指（含多指）立即完整透传到 RDPEI，不做本地双指缩放/平移，也不做第二指接管或提供远端多指开关。RT 没有鼠标回退路径。
- **TP（`TOUCHPAD`）**：`GestureRecognizer` 实现相对移指、轻点/双击/左键拖动、长按与双指右击、双指滚动/捏合与本地画面缩放、指针加速与惯性滚动，通过 `CursorController` 发送鼠标事件，不发送 RDPEI 触点。指针先在当前可见画面内移动，热点进入可用视口各轴约 1/5 的边缘带后才平移画面；双击按住拖动到边缘时 bump scroll 持续朝该方向移动鼠标直至远端桌面边缘（上下左右同理）。加速使用滑动窗口逐事件计算，惯性缩短启动延迟并放缓衰减；远端光标按最长边 20 dp 上限缩放并开启过滤，避免高密度屏发虚。
- **画面移动控件**：`Joystick` 作为 `TouchRouter.Claim` 在触摸模式之前抢占自己的触点，只平移本地视口；支持摇杆与原点两种模式（默认原点）、自动/显示/关闭、双击换位；工具栏移动方式只切换图标、不再高亮某一模式；位置仅在当前会话内存中保留，每次新会话从窗口横向 25%、纵向 50% 开始。摇杆基座/上片/热区为 42/32/60 dp，恒速推动；原点为与摇杆基座同尺寸的圆片加实心四向箭头十字图标，位移超过抖动容差后按手指位移一比一拖动且自身不随拖动移动。
- **工具栏与虚拟按键条**：`Toolbar` 默认收起为单个模式图标，收起时沿吸附边减少内边距，展开后提供模式、键盘、移动方式（摇杆/原点）、信息与断开；模式按钮不再用普通/高亮区分 RT 与 TP，而是按当前模式显示手指（RT）或指针（TP）图标；无独立拖拽把手，按住按钮移动超过容差即可拖动，松手后吸附最近边缘并紧贴屏幕边缘；`ExtensionKeyboard.virtualKeys()` 提供设计文档中的虚拟按键条，IME/关闭固定在右侧，不随左侧按键滚动；宽键左右内边距由 12 dp 降至 10 dp、最小键宽由 32 dp 降至 28 dp（普通键内边距保持 8 dp、图标宽 18 dp），单行键高由 46 dp 调整为 36 dp（上下各 1 dp）、组间分隔线上下留白 8 dp（单行线长 20 dp），虚拟键盘与工具栏背景统一为 `#000000`、50% 不透明度，修饰键按下与锁定使用满不透明度强调色背景和深色图标、单次状态使用 60% 强调色背景和白色图标以增强按下反馈，Windows 徽标按 0.80 比例绘制，Shift 描边略细，空格使用常见无顶边的槽形图标，粘贴图标放大，输入法开关图标垂直居中；底部系统导航条可见时（兼容手势与按键导航）按键条上移至导航条上方、背景延伸至导航条下方，导航条显隐时带上下移动动画，输入法显示时按键条位于输入法上方且背景不覆盖输入法；会话窗口关闭系统导航条对比度 scrim，导航条区域只在未被按键条背景覆盖时补绘，避免导航条区域与按键条背景出现色差。
- **断开提示**：连接中状态只显示 Material 3 五边形旋转加载动画和下方同色“连接中...”文字，无背景面板与遮罩；系统返回回到 App 首页并保留会话继续运行，不弹确认框（连接中与已连接一致）；断开连接由工具栏、连接面板或首页已连接卡片右下角的断开按钮显式触发；连接断开或失败后使用原生 Material 弹窗显示原因，提供 Reconnect / View log / Close。

`StrictTouch` 是 RDPEI 模式：

- **无客户端手势**：`StrictTouch` 与 `Contacts` 中没有阈值或定时器。手指按下/移动/抬起对应 `DOWN`/`MOTION`/`UP`，取消的触摸流对应 `CANCEL`。
- **坐标**：屏幕坐标在事件入口经 `Viewport` 转换并向下取整一次；FreeRDP shim 再将其钳位到桌面范围。
- **工具栏**：工具栏在 `TouchRouter` 中先被抢占，不会进入触摸通道，因此工具栏点击不会变成触点。
- **通道状态**：`Contacts` 有四种状态：`UNAVAILABLE`、`INITIALIZING`、`READY`、`PAUSED`。只有 `READY` 才发送触点；暂停时冻结触点，恢复时补发欠下的闭合；通道丢失时取消触点并清空记录。连接后仅在通道已就绪且实际变为不可用时提示，暂停状态不弹 Toast。
- **容量**：最多 10 个触点（`FREERDP_MAX_TOUCH_CONTACTS`）。超出上限的手指被丢弃并上报 `OVERFULL`。
- **无鼠标回退**：`StrictTouch.Desktop` 没有按键、滚轮或光标方法。FreeRDP shim 直接调用 `RdpeiClientContext.TouchBegin/TouchUpdate/TouchEnd/TouchCancel`，而不是 `freerdp_client_handle_touch`——后者在 RDPEI 缺失时会模拟鼠标。

### 后端契约

`backends/api/include/vento/backend.h` 增加可选的会话操作：

- `touch(session, flags, finger, x, y) → VENTO_TOUCH_OK | NO | FULL | ERROR`
- `touch_state(session) → VENTO_TOUCH_UNAVAILABLE | INITIALIZING | READY | PAUSED`

以及 `touch_state(user, state, why)` 回调，原因包括 `NONE`、`NOT_OFFERED`、`CLOSED`、`SEND`、`VIEW_ONLY`、`SUSPENDED`；另新增 `clipboard_ack(user)` 回调，在远端接受本端剪贴板格式列表后通知客户端，用于确认远端剪贴板已就绪。

FreeRDP shim 在连接后 3 秒内通道仍未打开时上报 `UNAVAILABLE/NOT_OFFERED`，通道关闭时上报 `UNAVAILABLE/CLOSED`，服务端挂起或只读会话时上报 `PAUSED`。

## FreeRDP 集成

- `backends/modules/freerdp/cpp/freerdp_session.c` 是 FreeRDP 客户端的 shim：协商 `MultiTouchInput`、关闭 `MultiTouchGestures`、接管 RDPEI 客户端上下文、安装挂起/恢复处理器并驱动触摸通道。
- 弱网连接健壮性：`applySettings()` 将 FreeRDP 的 `TcpAckTimeout`（socket 的 `TCP_USER_TIMEOUT` 与连接激活等待）由默认 9 秒调整为 30 秒，keep-alive 调整为 15 秒空闲、5 秒间隔、3 次重试，避免约 9–11 秒的短暂丢包或切网直接以 `The connection transport layer failed.` 断开；初连或会话中的传输层失败/激活超时由 `reconnectSession()` 按退避自动重试（最多 5 次，总窗口约 45 秒，单次拨号超时 10 秒，复用 FreeRDP `freerdp_reconnect` 保留会话与帧缓冲），重连期间丢弃旧输入与旧触点、不重放旧触摸，成功后释放仍按下的按键与鼠标按钮并重新上报连接；认证失败、证书拒绝、协议错误和用户取消不重试，重试耗尽后才进入原有的断开弹窗流程。
- 无密码 Windows 连接：凭据弹窗在需要用户名时要求用户名非空并允许密码留空；Rust JNI 只把 null 视为取消，空字符串作为真实空密码传给后端；FreeRDP shim 保存并复用本次会话已回答的凭据（包括空密码），取消后忽略迟到回答；`patches/freerdp/0003-core-nla-accept-explicit-empty-password.patch` 让 FreeRDP 区分未提供密码与显式空密码，并把 NLA 挑战阶段登录失败映射为登录失败，避免误报传输层失败并触发 5 次重连。凭据弹窗勾选“记住密码”后，空密码同样使用 Android Keystore 加密保存（非空密文用于区分未保存密码），下次连接直接读取已保存空密码并认证，不再弹出凭据框；连接编辑器清除凭据、设置中清除密码以及导出导入均区分“未保存密码”和“已保存空密码”。
- `h264_vento.c` 通过 `vento/video.h` 把 H.264 画面交给平台解码器。
- `rdpsnd_vento.c` 通过 `vento/audio.h` 播放远端音频。
- `backends/modules/freerdp/catalog.rs` 定义连接选项：NLA、旧版 TLS、分辨率模式与等比/固定分辨率、显示缩放、方向、显示器、图形模式、视觉效果、声音、压缩与只读；Android 端通过 `OptionText` 提供中文/英文选项文案。
- `backends/platform/android/` 提供 MediaCodec 视频解码与 AAudio 输出。

## 设计文档

[docs/README.md](./README.md) 是设计文档索引，包含：

- [会话管理与设置实现方案](./会话管理与设置实现方案.md)
- [会话工具栏、虚拟按键与画面摇杆实现方案](./会话工具栏、虚拟按键与画面摇杆实现方案.md)
- [输入交互设计与实施情况](./输入交互设计与实施情况.md)
- [RT 模式实现方案](./RT模式实现方案.md)
- [TP 模式实现方案](./TP模式实现方案.md)

交互设计（RT、TP、悬浮工具栏、虚拟按键条、画面摇杆与相关设置项）已按这些文档接入现有 Android 应用。界面提供简体中文与英文两套资源并默认跟随系统语言；首页搜索按钮使用与其他工具栏图标一致的 Material Symbols 图标；连接中只保留一个 Material 3 五边形旋转加载动画（约 72 dp，按图形包围盒居中，绕视觉中心旋转）及其下方同色“连接中...”文字，无背景面板与遮罩；应用图标为粉色渐变背景与暖白屏幕主体的自适应图标并带单色层，图标主体已放大且底部深色横条与上方屏幕间距加宽；会话超时默认 5 分钟，首次启动申请忽略电池优化且设置页提供手动入口；系统返回回到 App 首页并保留会话继续运行（首页已连接卡片右下角提供断开按钮，未连接时不占位），键盘弹出时画面避让并在收起后自动移回且不改变缩放；原生输入确认返回会话时按实际可见状态同步输入法请求标记，避免已显示输入法被继续记为待显示而导致关闭输入法后虚拟键盘不收起、输入法按钮首次点击失效；系统 IME 输入由 `TextSession` 维护有界影子文本和光标/选区/组合区，组合文本按差异后缀同步，移动光标后用方向键同步远端光标，选区替换和任意范围替换按目标位置发送退格/删除与文本，组合期间选区更新不结束组合，触摸画面/实体或虚拟键/粘贴/失焦/IME 收起时清空影子并延迟重启输入法，影子为空时退格仍继续向远端发送以支持长按连续删除；`TextInput` 延迟批编辑期间的选区更新、提供 `getExtractedText` 与 API 33+ `takeSnapshot`、复用编辑连接并在重建时通过 `EditorInfo` 提供初始选区与周围文本；虚拟按键条分组之间使用带上下边距的竖向细分隔线，滚动区裁剪到固定区左侧，左/右仍有超出时在对应端显示小阴影并在滚到该端后隐藏；虚拟按键条方向键后提供原生输入（仅在开启发送剪贴板时显示，同窗口输入面板保留标题、去掉输入框 placeholder、清空/取消/输入使用小型按钮，可拖动标题栏移动、右下角可缩放，输入框随面板高度填充且最小高度保证完整显示一行，位置与大小按会话目标持久化记忆并在下次连接沿用，未清空或输入的草稿按会话目标暂存并在再次打开时恢复，悬浮输入法无底部 inset 时默认顶部居中，停靠输入法时默认位于 IME 上方；确认后复制到本机剪贴板、同步远端剪贴板，统一等待远端确认剪贴板格式列表后延迟 60 ms 再发送 Ctrl+V 粘贴（800 ms 内未确认则回退逐字键入，换行以 Shift+Enter 输入；本机剪贴板写入失败时提示且不发送），避免 Windows 丢弃 Unicode CR 或裸 Return 触发聊天应用发送，成功不提示）以及始终可用的复制、粘贴（远端 Ctrl+C / Ctrl+V）；虚拟键盘粘贴图标放大并改为圆角风格，空格使用无顶边的常见槽形图标，Shift 描边略细，宽键内边距和最小键宽略缩窄（普通键内边距恢复 8 dp）；设置页默认关闭“将桌面视为密码输入框”与动态颜色，并整理为会话行为、连接默认值、键盘与输入、触控与指针、外观等分组，二级页面内部按主题再次分组，单选行摘要只显示当前值，列表弹窗仅显示选项，输入项弹窗显示范围或说明（避免 AppCompat 列表弹窗的 message 与选项冲突），应用内触控模式统一使用全称“远端触控 / 触摸板”（英文 Remote Touch / Touchpad），会话表单继承值显示为“默认（…）”而非“应用默认：”前缀；深色模式采用 AMOLED 纯黑风格（页面与窗口背景 `#000000`、卡片与设置分组 `#121212`、对话框 `#1C1C1C`、最高层控件 `#262626`，中性浅灰文字与描边），动态颜色开启时通过 `ThemeOverlay.RemoteDesktop.Amoled` 在动态色之后覆盖表面角色，保持纯黑表面、仅强调色随壁纸变化；`SessionActivity` 在 `attachBaseContext` 中应用应用显式浅色/深色主题并在 `onResume` 检测主题偏好变化后重建，避免普通 Activity 与 AppCompat 弹窗的夜间配置错位导致信息面板深色字压深色底；信息面板、置顶排序、会话编辑、原生输入与设置输入弹窗的主文字显式使用 `?attr/colorOnSurface`，`SessionLog` / `PromptDialogs` 自定义视图改用对话框主题上下文，会话错误页在固定黑色背景上使用固定浅色文字与珊瑚色按钮，夜间补齐 `tordp_loading` / `tordp_session_text`；工具栏 RT/TP 按钮改用手指（Material Symbols Outlined `touch_app`）与指针图标且不再高亮区分，画面移动十字标缩短箭头两撇并改为与其他工具栏图标一致的圆角描边风格；编辑页底部删除与置顶使用统一的图标按钮样式、颜色与 Material You 间距；会话窗口返回会回到 App 首页而不是直接退出到桌面启动器，并保持会话继续运行；首页大卡片的声音角标为 24dp 圆形主色 Material You 样式，已连接时右下角提供 Material 3 断开按钮；横屏会话在系统开启自动旋转时允许左右横屏，关闭自动旋转时保持固定横屏。外层页面与持久化仍沿用现有 XML/Material 与 SharedPreferences/JSON 架构；设计文档中的 Compose Material 3 页面重写、Room/DataStore 存储与完整会话管理迁移尚未实施。新增模式时沿用 `TouchMode` 枚举与 `TouchModes` 分发器。各交互设计文档末尾的「实施情况」章节记录当前已实现项、未实现项与验证状态；实施或行为变更后必须同步更新对应章节。

## 构建与 CI

- Gradle 模块：`:app`、`:control`、`:backends`、`:backends:freerdp`。
- Cargo workspace 成员：`backends/runtime`、`backends/api`、`backends/platform/android`、`backends/platform/android/codegen`、`backends/modules/freerdp`。
- 子模块：`third_party/freerdp`、`third_party/openssl`。
- CI（`.github/workflows/ci.yml`）运行 Rust 检查/测试/clippy、control 单元测试与 Android 已签名 release APK 构建；App 任务使用 `environment: release`。
- 原生代码由 Meson 从锁定的 FreeRDP 与 OpenSSL 源码构建；`patch.sh -n` 应用 `patches/freerdp`。
- 发布工作流（`.github/workflows/release.yml`）在 `v*` tag 上校验 `versionName`/`versionCode`，并使用 `environment: release` 签名构建 Android release APK。
- CI 签名与构建流程见 [CI 构建说明](./CI构建说明.md)。

## 已知限制

- 只有 FreeRDP 后端；连接记录若指定其他后端，会显示为不支持。
- 远端触摸要求服务端接受 RDPEI（触摸重定向）。不提供 RDPEI 的服务器或网关会报告 `UNAVAILABLE/NOT_OFFERED`，没有回退模式。
- 内部 Java 命名空间仍为 `net.pgaskin.remotedesktop`；本轮只改了应用名与 applicationId。
- 设计文档中的 Compose Material 3 页面、Room/DataStore 存储与完整会话管理迁移尚未实施；当前外层页面仍为现有 XML/Material 实现。
- 会话记录仍沿用现有 JSON 结构：独立端口字段、按上次成功连接时间排序/分组尚未实现；地址仍以 `host:port` 形式保存。
- 键盘输入策略的“优先 Unicode”已影响 IME 提交文本的发送路径，但后端仍会优先把可打印字符映射为 US 扫描码，尚未实现强制 Unicode 模式。

## 许可与归属

ToRDP 源自 [vento](https://github.com/pgaskin/vento)（作者 Patrick Gaskin 及贡献者）。

- 应用与后端代码采用 GPL-3.0-or-later，见 [LICENSE](../LICENSE)。
- `control/` 模块采用 MIT，见 [control/LICENSE](../control/LICENSE)。
