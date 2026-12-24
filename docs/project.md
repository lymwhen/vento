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
| `control/.../control/input/DirectSink.java` | 直接点按模式对宿主的接口：定位、按钮（继承 MouseSink）、平移、控制条带、机会式触摸（RDPEI 标志 + touch，默认 false→滚轮兜底） |
| `control/.../control/input/DirectTouch.java` | 直接点按的状态机（鼠标优先）：抬起即点击、越过滑动阈值先问一次 RDPEI（被拒则该指改走滚轮）、长按右键并可右键拖动、双指、三指平移、区域让位。**带客户端阈值与鼠标兜底，非严格路径** |
| `control/.../control/input/TwoFinger.java` | 直接点按模式下的双指：缩放与滚动（沿用上游比例阈值与 WheelSteps，滚动先对指） |
| `control/.../control/input/TouchModes.java` | 三种模式的分发器（TouchRouter 只能有一个 Listener），触摸板/直接点按在对端接管光标时退回触摸板，严格触摸不受该门（触点不是指针） |
| `control/.../control/input/Contacts.java` | 严格触摸的触点模型（零阈值、零定时器）：触点 ID 生命周期、DOWN/MOTION/UP/CANCEL 保序、暂停冻结而不取消、断线取消并清空、容量按后端 FOUR 码分别上报；只发触点，结构上无法发鼠标 |
| `control/.../control/input/StrictTouch.java` | 严格模式 = TouchRouter.Listener + Claim + Contacts.Sink：逐事件转桌面像素后原样转发，条带在入通道前抢占；不解释点击/双击/长按/滚动/拖拽/缩放（全部交远端 Windows 判定） |
| `control/.../control/input/PointerEffects.java` | 点击涟漪的纯模型（位置/按钮/起始时间），不画任何东西 |
| `control/.../control/ui/ClickRipples.java` | 涟漪绘制：左蓝、右橙、中紫，画在桌面之上、控件之下 |
| `control/.../control/ui/PanKnob.java` | 平移控件：圆盘模型 + 自绘，TouchRouter.Claim 抢指针，拖动经 viewport.panBy 移动画面 |
| `app/.../remotedesktop/SessionOrientation.java` | 连接级屏幕方向（auto/portrait/landscape）→ Activity 的锁定常量 |
| `app/.../remotedesktop/session/DirectPointer.java` | SessionView 侧的 DirectSink 实现：屏幕坐标→桌面坐标、独立按钮源、条带命中；`touch` 适配 `Backend.touch` 的整数应答（==TOUCH_OK） |
| `app/.../remotedesktop/session/TouchChannel.java` | SessionView 侧的严格通道桥：`StrictTouch.Desktop/Bands/Contacts.Events` 三合一，坐标只经 Viewport 一次，状态文案取 strings.xml，条带命中转 regionClaims/regionActivate |
| `control/src/test/.../harness/FakeDirectSink.java` | 测试替身：DirectSink + ZoomSink + RegionSink 的日志记录 |
| `control/src/test/.../harness/DirectHarness.java` | 两种模式一起接好的测试台（虚拟时钟 + TouchRouter） |
| `control/src/test/.../input/DirectTouchTest.java` | 直接点按：抬起点击、触摸/滚轮两条拖动路径、长按右键、双指、三指、条带、清理（30 例） |
| `control/src/test/.../harness/FakeTouchDesktop.java` | 严格通道的对端替身：可控缩放/偏移的屏幕↔桌面映射 + 一次性应答（OK/NO/FULL/ERROR），触点与上报共用一条日志便于断顺序 |
| `control/src/test/.../input/StrictTouchTest.java` | 严格通道 25 例：单指/多指 DOWN-MOTION-UP 保序与触点 ID 生命周期、UPDATE 不越过 UP/CANCEL、四态迁移、暂停冻结恢复补 UP、断线补 CANCEL、REFUSED 触发不可用、容量满逐指上报、条带抢占、缩放偏移映射、不产生鼠标事件 |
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
| `app/.../remotedesktop/session/SessionView.java` | 接线：TouchRouter 改挂 `TouchModes`；构造 `DirectPointer`/`DirectTouch`/`ClickRipples`/`PanKnob`/`TouchChannel`（严格通道，作第三个 Claim）；`state(CONNECTED)` 转 `touch.prime()`；`touchStateChanged` 转发给 TouchChannel；`touchState()/touchNotice()` 读当前态与最近提示；mode 键三态循环（触摸板→直接点按→远端触摸）并在非触摸板时点亮；`onCursorChanged` 按按钮边沿喂涟漪；`onDraw` 画涟漪与平移盘、严格模式不画本地指针；实现 `DirectPointer.Host` | 必要 |
| `app/.../remotedesktop/AppOptions.java` | 既有连接级 `app.TouchMode` 选项增第三个候选 `touch`（远端触摸 RDPEI），取自 `TouchMode.TOUCH.value()` | 必要 |
| `app/.../remotedesktop/SessionActivity.java` | 连接建立时按连接选项设定触摸模式并锁定屏幕方向；实现 `SessionView.Host.touchProblem`，把通道状态变化提示成一条 Toast（不弹面板、不提供鼠标兜底入口） | 必要 |
| `app/.../remotedesktop/InputSettings.java` | 新增 7 行偏好（移速、抬起滑行、双指滚动速度、双指方向自然、长按时长、长按右键开关、点击反馈开关） | 必要 |
| `app/src/main/res/values/strings.xml` | 新增触摸模式第 3 项文案 + 通道状态 10 条文案（就绪/暂停/初始化/不可用 + 服务端不支持/已断开/发送失败/只读/挂起 + 容量满带 %1$d） | 必要 |
| `backends/api/src/rdp.rs` | 新增 `Orientation` / `orientation()` / `orient_size()` / `is_portrait()` 及两个单元测试（纯函数，两个 RDP 后端共用，但目前只有 FreeRDP 用） | 必要 |
| `backends/modules/freerdp/catalog.rs` | 新增连接级 `Orientation` 选项行（自动 / 竖屏 / 横屏，默认 auto），并把该键补进 `the_keys_are_the_ones_records_hold` | 必要 |
| `backends/modules/freerdp/src/lib.rs` | 连接前按 `Orientation` 交换桌面宽高；日志带上方向 | 必要 |
| `backends/api/include/vento/backend.h` | 会话 vtable 末尾追加两个可选成员 `touch(session, flags, finger, x, y) → int`（返回 VENTO_TOUCH_*）与 `touch_state(session) → int`（旧表按 size 判定自动视为无通道）；`vento_callbacks` 末尾追加 `touch_state(user, state, why)` 回调（READY 以外不发触点、不发鼠标）；新增 `VENTO_TOUCH_*` / `VENTO_TOUCH_WHY_*` 两组枚举 | 必要 |
| `backends/api/src/backend.rs` | `Backend` trait 新增 `touch → TouchSend`（默认 Unavailable）与 `touch_state → Touch`（默认 Initializing） | 必要 |
| `backends/api/src/c.rs` | `CSession::touch/touch_state` 走 `optional!` 读表 + `CBackend` 转发；`vento_callbacks::touch_state` 填 `cb_touch_state` 入队 `Event::Touch{state,why}` | 必要 |
| `backends/platform/android/src/backend.rs`、`src/surface.rs`、`java/NativeBackend.java`、`java/Backend.java` | JNI 表新增 `touch (JIIII)I` 与 `touchState (J)I` 两项，四处一一对应；Native 侧新增 `onTouchState(II)`，`Backend.Listener` 新增 `touchStateChanged(int state,int why)` | 必要 |
| `backends/modules/freerdp/cpp/freerdp_session.c` | 两处写死的 landscape（`buildLayout()` 的 `m->Orientation`、连接序列监视器块的 `m->attributes.orientation`）改为按 `height > width` 推导，不新增 `vento_freerdp_config` 字段（避免重跑 bindgen）；接入 RDPEI **严格**通道：`applySettings` 只置 `MultiTouchInput`、显式关 `MultiTouchGestures`（后者仅本地开关、不上线，开着会伪造客户端手势）；收养 `client.rdpei` + `atomic rdpei/rdpeiState/rdpeiPaused/rdpeiContacts`；`onRdpeiSuspend/Resume` 装进 `context->custom`（远端暂停/恢复）；`syncTouchState` 四态（INITIALIZING→READY/PAUSED/UNAVAILABLE，附 why）经 `cb.touch_state` 上报，连上后 `touchDue = monoMs+3000` 定时器把「一直没开通道」定为 UNAVAILABLE/NOT_OFFERED，断线定 UNAVAILABLE/CLOSED；`doTouch` 改调 `TouchBegin/TouchUpdate/TouchEnd/TouchCancel`（不再经 `freerdp_client_handle_touch`——它无 RDPEI 时会退回鼠标），坐标 clamp 进桌面，`rdpeiContacts` 满则回 FULL；`op_touch/op_touch_state` 同步读状态；环里同指连续 MOTION 合并、UP/CANCEL 永不丢弃 | 必要 |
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
| Remote touch（远端触摸 RDPEI，fork 新增） | 连接选项 `app.TouchMode = touch` | 与前两者互斥；手指=RDPEI 触点，无任何鼠标模拟；控件（条带）仅在模式内抢占 |

互斥的原因是物理性的：一根手指不可能既是一段相对位移、一个绝对坐标、又是一个远端
触点，而对端只有一个指针、一套触摸。工具条/点击区域/鼠标覆盖层/扩展键盘/物理外设不属于这个选择，它们在
`TouchRouter` 里先抢走指针，两种模式下都照常工作。

工具栏（含 `mode` 一键切换与 `pan` 平移控件开关）在两种模式下都照常可用，切换
不打断会话；`mode` 按钮的点亮表示请求的是直接点按——对端接管光标时实际会退回
触摸板，但灯仍表示所求，光标交还后自动恢复。切换只影响当前会话，不回写连接
记录里的 `app.TouchMode`。

## 远端触摸（RDPEI，严格直通）

需求：Android 触摸经 FreeRDP 的 RDPEI 通道直达远端 Windows，点击/双击/长按/右键
菜单/列表滚动/惯性滚动/拖动/框选/文字选择/多指手势**全部由远端 Windows 与应用
判定**；RDPEI 不可用时触摸就不可用，**不得**退化成鼠标键、鼠标移动或滚轮。仅
FreeRDP 后端（IronRDP 等一律答 Unavailable）。

- **三态门 + 就绪后才发**：后端 `vento_callbacks.touch_state(user, state, why)` 把
  通道状态实时报上来，`op_touch_state` 供 `SessionView` 首次 `prime()` 同步查询。
  `INITIALIZING → READY`（`onChannelConnected`）→ `PAUSED`（`onRdpeiSuspend` /
  本端 `viewOnly`）→ `READY`（Resume / 交还控制）→ `UNAVAILABLE`（Disconnect /
  `op_touch` 返回非 OK / 连上后 3 秒仍未开）。**只有 READY 才发触点**；`Contacts`
  在 `INITIALIZING / UNAVAILABLE / PAUSED` 下直接丢触点，绝不碰鼠标（无鼠标接口）。
- **触点 ID 生命周期**：Android `pointer id` 直接当 RDPEI `externalId`（`Contacts`
  按 `ids[]` 记录，UP/CANCEL 即释放槽位，不与活动触点冲突）；每根手指 DOWN 到
  UP/CANCEL 期间 `externalId` 稳定，FreeRDP `rdpei_contact(externalId, active)`
  据此复用同一 contact slot。`ACTION_POINTER_UP` 只结束对应那一根，其余继续。
- **顺序与合并不丢闭合**：环满时 `CMD_TOUCH` 的 DOWN/UP/CANCEL 走 `touchesEdge`
  受保护（永不为挤占而丢弃，丢=远端挂一根不存在的 finger），仅同指连续 MOTION
  合并且不能越过已入队的 DOWN（`post()` 先扫到同指 DOWN 才肯替换 MOTION 之前的
  MOTION 会停在 DOWN 前 break）。
- **容量（硬上限，不降级）**：`doTouch` 里 `rdpeiContacts >= FREERDP_MAX_TOUCH_CONTACTS`
  回 `VENTO_TOUCH_FULL`（`Contacts.down` 释放槽位并逐指上报 `dropped(OVERFULL)`，
  文案带 %1$d 上限）；`TouchBegin` 未给 contactId 也按 FULL 计——远端 RDPEI 声明多
  少触点，此处就是多少，绝不把多出的触点转成鼠标。
- **暂停是冻结不是抬起**：`setChannel(PAUSED)` 不发 CANCEL、不清 `live`，只是
  `motion/up` 暂存；恢复 READY 时 `flushOwedCloses` 按原序补发 UP/CANCEL，触点 ID
  仍不变（远端仍持有该触点，贸然 CANCEL 等于替远端决定手指离开）。
- **断线清理**：`UNAVAILABLE`（含 `op_touch` 被拒）→ `dropAll` 给每个 `sent` 触点补
  一次 CANCEL（尽力而为、不再计数）后 `forget`；`forgetSession()` 把状态打回
  `INITIALIZING` 并清空，重连后须重新 `READY` 才再接受触摸。
- **坐标变换一致**：触点 x/y 与 `pointer` 同一坐标系（[MS-RDPEI] 虚拟桌面绝对坐标），
  `StrictTouch` 在事件边缘调 `Desktop.toDesktopX/Y`（`TouchChannel` 原样转 `Viewport`）
  并 floor 取整一次，与画面渲染变换同一条路径——缩放、留白、旋转、远端分辨率变化都跟着 Viewport，不会画在一处点落在
  另一处；越界不在 Java 夹，`doTouch` 用 `fbW/fbH` clamp 进桌面（鼠标也停在同一边）。
- **压力/接触区/方向不伪造**：`TouchRawEvent` 存在但不用（Android 触屏压力/尺寸多为
  设备伪造，喂给远端等于伪造测量值）；只送位置，其余交给远端默认。
- **严格模式零阈值**：`StrictTouch`/`Contacts` 无任何客户端手势阈值——双击间隔、
  长按时长、右键判定、滚动启动距离、惯性、拖起距离、框选、多指缩放全归远端；传输队列
  合并与发送频率属性能参数，非手势阈值。
- 实测注意：RDPEI 协商失败（服务器未启用触摸重定向 / 经 Gateway）→ 状态停在
  UNAVAILABLE/NOT_OFFERED，界面提示文案（Toast + HUD 行），**不做任何鼠标兜底**（体验即
  不可用，语义也不可用，这是设计而非缺陷）。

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
  build-tools;36.0.0 + Meson 1.11+）上做；Java 侧 391 个 control 单测全绿（含严格触摸 25 例）。
- 平移控件按会话计：每次会话默认关，`pan` 键即开即关，不做持久化（与
  mode 切换同一取舍）；开启时画面先自动保证可平移（<100% 拉到 100%，
  否则 zoomToFill；仍无法平移的桌面不开盘，避免一个不动的控件说谎）。