# 项目说明（vento fork）

本仓库 Fork 自 <https://github.com/pgaskin/vento>（远端名 `upstream`）。上游是一个把
RealVNC Viewer 的输入栈、以及 RDP/VNC/SPICE/RustDesk 等后端移植到 Android/Linux 的
远程桌面客户端；本 fork 在其之上做本地化与交互定制。

## 分支与跟版

- `origin` = <https://github.com/lymwhen/vento>（本 fork），`upstream` = pgaskin/vento。
- 定制版本号见 `AGENTS.md`：`v<上游版本>-c<n>`。
- 任何对上游文件的改动都必须写进下面的「相对上游变更清单」，并在改动处留下可 grep 的
  `vento:` 注释；跟版合并 `upstream/master` 之前先 `git diff upstream/master --stat`
  逐条复核。

## 相对上游变更清单

当前工作树与 `upstream/master` 的偏离由三部分组成：本文件与 `AGENTS.md`（fork 自有的
说明文档）、**新增文件**（功能主体）、以及**改动过的上游文件**（只为把新增功能接进去
的局部插入）。新功能一律先落在新增文件里，上游文件只做必要的接线。

### 新增文件

| 路径 | 内容 |
|------|------|
| `control/.../control/input/TouchMode.java` | 触摸模式枚举（TOUCHPAD / DIRECT）与宽容解析 |
| `control/.../control/input/DirectSink.java` | 直接点按模式对宿主的接口：定位、按钮（继承 MouseSink）、平移、控制条带、触摸通道（RDPEI 标志常量 + touch，默认 false=降级） |
| `control/.../control/input/DirectTouch.java` | 直接点按的状态机：抬起即点击、拖动走 RDPEI 触摸（被拒时滚轮降级）、长按右键并可右键拖动、双指、三指平移、区域让位 |
| `control/.../control/input/TwoFinger.java` | 直接点按模式下的双指：缩放与滚动（沿用上游比例阈值与 WheelSteps，滚动先对指） |
| `control/.../control/input/TouchModes.java` | 两种模式的分发器（TouchRouter 只能有一个 Listener），并在对端接管光标时退回触摸板 |
| `control/.../control/input/PointerEffects.java` | 点击涟漪的纯模型（位置/按钮/起始时间），不画任何东西 |
| `control/.../control/ui/ClickRipples.java` | 涟漪绘制：左蓝、右橙、中紫，画在桌面之上、控件之下 |
| `control/.../control/ui/PanKnob.java` | 平移控件：圆盘模型 + 自绘，TouchRouter.Claim 抢指针，拖动经 viewport.panBy 移动画面 |
| `app/.../remotedesktop/SessionOrientation.java` | 连接级屏幕方向（auto/portrait/landscape）→ Activity 的锁定常量 |
| `app/.../remotedesktop/session/DirectPointer.java` | SessionView 侧的 DirectSink 实现：屏幕坐标→桌面坐标、独立按钮源、条带命中；`touch` 经 floor 取整转 `Backend.touch`（RDPEI 直通入口） |
| `control/src/test/.../harness/FakeDirectSink.java` | 测试替身：DirectSink + ZoomSink + RegionSink 的日志记录 |
| `control/src/test/.../harness/DirectHarness.java` | 两种模式一起接好的测试台（虚拟时钟 + TouchRouter） |
| `control/src/test/.../input/DirectTouchTest.java` | 直接点按：抬起点击、触摸/滚轮两条拖动路径、长按右键、双指、三指、条带、清理（30 例） |
| `control/src/test/.../input/TouchModesTest.java` | 模式互斥、切换时释放、对端拥有光标时不可用（10 例） |
| `control/src/test/.../input/PointerEffectsTest.java` | 涟漪模型：只记三个键、滚动不算点击、槽位淘汰（10 例） |
| `control/src/test/.../input/TouchpadLongPressTest.java` | 触摸板长按改右键的边界（9 例） |
| `control/src/test/.../ui/PanKnobTest.java` | 平移控件：开关、抢占、1:1 平移、第二指吞并、退出清理、insets（7 例） |
| `control/src/test/.../input/InputGainsTest.java` | 移速 / 抬起滑行 / 滚动速度三个倍率，以及物理鼠标不受影响（8 例） |

### 改动过的上游文件

| 文件 | 变更说明 | 必要性 |
|------|----------|--------|
| `AGENTS.md`、`docs/project.md` | fork 自有说明（本文件为新增，AGENTS.md 未被上游跟踪） | Fork 适配 |
| `.gitattributes` | 追加 `control/src/test/fixtures/** text eol=lf`：金样本按字节比较，`core.autocrlf=true` 的 Windows 检出会把它们变成 CRLF，导致 46 个 fixture 全部因行尾而“失败” | 必要 |
| `control/.../control/input/Config.java` | 新增 `padSpeed` / `padMomentum` / `scrollSpeed` / `longPressMs` / `longPressRight` / `clickFeedback` / `twoFingerNatural` 七个字段、`scrollStepPx()`；`faithful()` 关长按并回到滚轮约定的双指方向 | 必要 |
| `control/.../control/input/PointerAccel.java` | 出口乘 `cfg.padSpeed`（触摸板移速） | 必要 |
| `control/.../control/input/PointerInertia.java` | 滑行的每帧位移乘 `cfg.padSpeed * cfg.padMomentum`（抬起后的惯性单独可调） | 必要 |
| `control/.../control/input/GestureRecognizer.java` | 记 `upTime`；单指静止超过 `longPressMs` 时右键而非左键；两滚轮步长改用 `cfg.scrollStepPx()`；emitWheel 的方向开关改读 `twoFingerNatural` | 必要 |
| `control/.../control/CursorController.java` | 新增 `placeAt(dx, dy)`：放置光标但**不**让视口跟着居中（直接点按的前提，`setPosition` 会滑动画面） | 必要 |
| `app/.../remotedesktop/session/SessionView.java` | 接线：TouchRouter 改挂 `TouchModes`；构造 `DirectPointer`（含 backend 供 RDPEI 通道）/ `DirectTouch` / `ClickRipples` / `PanKnob`；工具栏加 mode/pan 两键（viewOnly 隐藏）；`onCursorChanged` 按按钮边沿喂涟漪；`onDraw` 画涟漪与平移盘、点按模式不画本地指针；`pointerMode` 通知模式可用性；平移盘加入手势排除区；实现 `DirectPointer.Host` | 必要 |
| `app/.../remotedesktop/AppOptions.java` | 新增连接级 `app.TouchMode` 选项（触摸板 / 直接点按） | 必要 |
| `app/.../remotedesktop/SessionActivity.java` | 连接建立时按连接选项设定触摸模式并锁定屏幕方向 | 必要 |
| `app/.../remotedesktop/InputSettings.java` | 新增 7 行偏好（移速、抬起滑行、双指滚动速度、双指方向自然、长按时长、长按右键开关、点击反馈开关） | 必要 |
| `app/src/main/res/values/strings.xml` | 新增触摸模式选项的 4 条文案 | 必要 |
| `backends/api/src/rdp.rs` | 新增 `Orientation` / `orientation()` / `orient_size()` / `is_portrait()` 及两个单元测试（纯函数，两个 RDP 后端共用，但目前只有 FreeRDP 用） | 必要 |
| `backends/modules/freerdp/catalog.rs` | 新增连接级 `Orientation` 选项行（自动 / 竖屏 / 横屏，默认 auto），并把该键补进 `the_keys_are_the_ones_records_hold` | 必要 |
| `backends/modules/freerdp/src/lib.rs` | 连接前按 `Orientation` 交换桌面宽高；日志带上方向 | 必要 |
| `backends/api/include/vento/backend.h` | 会话 vtable 末尾追加可选成员 `touch(session, flags, finger, x, y)`（RDPEI 直通；旧表按 size 判定自动视为无通道） | 必要 |
| `backends/api/src/backend.rs` | `Backend` trait 新增 `touch`，默认 false（多数后端没有触摸通道，这就是降级答案） | 必要 |
| `backends/api/src/c.rs` | `CSession::touch` 走 `optional!` 读表 + `CBackend::touch` 转发 | 必要 |
| `backends/platform/android/src/backend.rs`、`src/surface.rs`、`java/NativeBackend.java`、`java/Backend.java` | JNI 表新增 `touch (JIIII)Z` 一项，四处一一对应（surface 的 NATIVES 是 codegen 的清单源，backend.rs 是手写的注册表，与 NativeBackend 的 Natives 接口/实现配对） | 必要 |
| `backends/modules/freerdp/cpp/freerdp_session.c` | 两处写死的 landscape（`buildLayout()` 的 `m->Orientation`、连接序列监视器块的 `m->attributes.orientation`）改为按 `height > width` 推导，不新增 `vento_freerdp_config` 字段（避免重跑 bindgen）；另接入 RDPEI 触摸通道：`applySettings` 置 `MultiTouchInput/Gestures`，channel handler 收养 `client.rdpei` 并置原子旗标，`op_touch` 同步回答可否走触摸并在队列里合并同指 MOTION（关闭事件的指令永不被丢弃） | 必要 |
| `control/src/test/fixtures/hold-still-long.expected` | 金样本更新：静止长按由 LEFT 变 RIGHT（本次行为变更的唯一受影响 fixture） | 附带 |
| `control/.../control/input/TapRegions.java` | 仅加两个名字常量 `MODE` / `PAN`（工具栏新按钮的宿主词，不是点击区域） | 必要 |
| `control/.../control/ui/KeyIcons.java` | 新增 `mode`（箭头光标+触点圆环）与 `pan`（四向箭头）两个字形，风格与既有工具栏图标一致 | 必要 |
| `control/src/test/fixtures/scroll-{up,down-fast,down-slow,left,right}.expected`、`lift-first-finger-continue-drag.expected` | 金样本再生成：双指方向由 `twoFingerNatural` 接管后，上/下两向的 WHEEL 步符号翻转（左右不变，见 GestureRecognizerTest 的对角线用例） | 附带 |

改动都遵守上游文件改动最小化：只在既有结构里局部插入，不重排、不改名、不动 import
顺序、不把上游函数搬进新文件；每处都带 `// vento:` 注释。

## 输入模式说明（三种操作方式的关系）

| 方式 | 打开位置 | 与别的模式能否同时 |
|------|----------|--------------------|
| Touchpad（触摸板，原版） | 连接选项 `app.TouchMode = touchpad`（默认） | 与 Direct 互斥 |
| Toolbar / 点击区域（控件） | 设置里的 toolbar 与 tap-region 开关 | 与两种模式都能同时工作（它们自己抢占指针） |
| Direct touch（直接点按，fork 新增） | 连接选项 `app.TouchMode = direct` | 与 Touchpad 互斥；控件、鼠标覆盖层、物理鼠标键盘照旧 |

互斥的原因是物理性的：一根手指不可能既是一段相对位移又是一个绝对坐标，而对端只有一
个指针。工具条/点击区域/鼠标覆盖层/扩展键盘/物理外设不属于这个选择，它们在
`TouchRouter` 里先抢走指针，两种模式下都照常工作。

工具栏（含 `mode` 一键切换与 `pan` 平移控件开关）在两种模式下都照常可用，切换
不打断会话；`mode` 按钮的点亮表示请求的是直接点按——对端接管光标时实际会退回
触摸板，但灯仍表示所求，光标交还后自动恢复。切换只影响当前会话，不回写连接
记录里的 `app.TouchMode`。

## 直接点按的触摸通道（RDPEI）与降级

仅 FreeRDP 后端；其他后端的 `touch` 一律答 false，即永远走降级路径。

- 协商：`applySettings` 置 `FreeRDP_MultiTouchInput` / `MultiTouchGestures`，
  FreeRDP 在连接前的 `LoadChannels` 里据此自动挂上 rdpei DVC，无需手工加通道
  （`CHANNEL_RDPEI_CLIENT` 已在编译配置内）。
- 收养：`onChannelConnected` 把接口指针写进 `client.rdpei` 并置原子旗标，断开
  时清掉；坐标是桌面像素，与 `pointer` 同一坐标系（[MS-RDPEI] 的 x/y 为虚拟桌面
  绝对坐标）。
- 同步回答：`op_touch` 在入队线程即回答（已连接、非只看、旗标在、ACTIVE），
  降级从第一次越阈值就成立，不等事件绕队列；环里同指连续 MOTION 合并，且
  UP/CANCEL 永不成为挤占丢弃的牺牲品（丢一个=远端挂着一根不存在的 finger）。
- 降级切换条件（DirectTouch 侧）：单指越过滑动阈值问一次 `touch(DOWN)`——
  答 true：后续 MOTION/UP 直通，抬起不发鼠标键、不出涟漪；答 false：该手指
  整条笔画改发滚轮（距离→WheelSteps，方向与双指同受 `twoFingerNatural`），
  绝不发“左键按住拖动”。第二指落下、手势取消、模式切换都先发 CANCEL 放掉
  活动触点。
- 实测注意：RDPEI 协商失败常见于服务器未启用触摸重定向或经 Gateway；此时行为
  等于 Windows App 触摸不可用时的滚轮兜底——体验降级，语义不降级。

## 已知未做

- 服务器光标位置回同步：FreeRDP 的 `onPointerPosition` 只写日志，协议层也没有
  `Event::PointerPosition`，所以直接点按无法在对端自报光标位置时校正本地估计。
- 相对模式（对端拥有光标，如 IronRDP）下直接点按不可用，自动退回触摸板。
- 直接点按时打开扩展键盘/鼠标覆盖层（inset 变化）会触发 `CursorController.setInsets`
  末尾的 `centreOn`：缩小状态下画面会以最后一次的指针位置重新居中。要改掉它得动上游的 inset 逻辑，本轮没做。
- HUD 仍只读触摸板状态机（`SessionHud` 收的是 `GestureRecognizer`），直接点按下的
  手指数、当前按钮没有读数。
- 涟漪位置取指针（也就是被点的位置）而不是手指：触摸板模式下二者本就不在一起，指针平时
  在画面正中，所以涟漪也在正中——那是点击真正发生的地方。
- 设备/服务器实测未做：本机没有 NDK/meson/链接器，`:app:assembleDebug` 与
  `freerdp_session.c` 的重编须在 Linux x86_64 主机（ndk;28.2.13676358 +
  build-tools;36.0.0 + Meson 1.11+）上做；Java 侧 366 个 control 单测全绿。
- 平移控件按会话计：每次会话默认关，`pan` 键即开即关，不做持久化（与
  mode 切换同一取舍）；开启时画面先自动保证可平移（<100% 拉到 100%，
  否则 zoomToFill；仍无法平移的桌面不开盘，避免一个不动的控件说谎）。