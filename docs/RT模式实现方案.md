# RT 模式实现方案

适用范围为 Android 客户端通过 FreeRDP 连接 Windows 远程桌面。本文定义触摸输入、视口坐标、异常处理和验收标准。文中参数为产品设计初值，接口以项目实际集成的 FreeRDP 版本为准。

**触点范围**：下文的手指数、全部抬起及 Android 动作均基于分发后的远程画面区域。工具栏、虚拟按键条、输入法和摇杆上的触点不计入。控件归属、键盘状态与视口边界见 [会话控件实现方案](./会话工具栏、虚拟按键与画面摇杆实现方案.md)。

| 阶段 | 交付内容 | 行为 |
| --- | --- | --- |
| 核心功能 | 原生触摸透传、触点管理、坐标映射、取消及通道状态管理 | 单指和多指均立即通过 RDPEI 送往远端 |

## 设计约束

1. **RT 仅通过 RDPEI 发送远端触摸。** 初始化失败、暂停、断开、发送失败或缺少必要能力时，停止相应远端输入。任何情况下都不模拟鼠标按键、移动、拖动或滚轮，不回退、不降级。
2. **每一根手指都不等待。** 第一指及后续手指的 DOWN 都立即提交。不缓存首指等待第二指，不设置多指判定时间窗口，不延迟抬起等待双击。
3. **远端手势由 Windows 和应用识别。** 客户端不判断点击、双击、右键、列表滚动、惯性、框选、文件拖动、文本选择、捏合或旋转。
4. **RT 默认并始终支持远端多点触控。** 所有画面触点都完整透传给 RDPEI，不提供本地双指缩放、本地双指平移或第二指接管，也不提供远端多指开关或会话选项。
5. **RT 不改变本地视口倍率。** 本地画面缩放属于 TP 模式；RT 下只能通过独立摇杆或原点控件平移本地画面，不改变远端分辨率、DPI、应用内容缩放比例或 RDPEI 通道配置。画面平移后，新触点按最新视口矩阵映射。

## 1. 输入链路与职责

```mermaid
flowchart LR
    A[Android MotionEvent] --> B[触点生命周期管理]
    B --> C[视口坐标逆变换]
    C --> D[JNI 与有序事件队列]
    D --> E[FreeRDP RDPEI]
    E --> F[Windows 输入系统]
    F --> G[远端应用与控件]
```

| 用户操作 | 远端可能产生的效果 | 客户端职责 |
| --- | --- | --- |
| 单指轻触、双击 | 选中、打开文件 | 逐次提交完整的按下与抬起 |
| 单指长按 | 右键菜单或文本选择 | 保持触点生命周期，不添加右键定时器 |
| 立即滑动、快速滑动后抬起 | 列表滚动、惯性滚动 | 提交触点轨迹，不合成滚轮事件 |
| 略微停顿后移动 | 框选、拖动文件、选择文本 | 保留真实输入顺序，不判断拖动意图 |
| 多指触摸 | 页面缩放、应用自定义交互 | 所有手指完整透传，不在本地解释手势 |

实际效果随 Windows 版本、系统设置、应用和命中区域变化。验收时先验证触摸输入流，再对照同一应用的原生触摸表现。

### 2. RDPEI 初始化与连接状态

构建时启用 `CHANNEL_RDPEI_CLIENT`，连接前设置 `FreeRDP_MultiTouchInput` 为 TRUE，命令行对应 `+multitouch`。分别确认构建包含通道、动态虚拟通道已打开、协议初始化已完成。仅配置成功或取得非空上下文不足以判定就绪。

```mermaid
stateDiagram-v2
    [*] --> Disconnected
    Disconnected --> Initializing: 建立连接
    Initializing --> Ready: 完成 SC_READY 和 CS_READY 交换
    Initializing --> Unavailable: 初始化失败
    Ready --> Suspended: Suspend
    Suspended --> Ready: Resume 且触点状态已同步
    Ready --> Unavailable: 通道失效或提交失败
    Suspended --> Unavailable: 通道失效或状态无法同步
    Unavailable --> Initializing: 重新初始化
    Ready --> Disconnected: 断开
    Suspended --> Disconnected: 断开
    Unavailable --> Disconnected: 断开
```

- **未连接或初始化中**：关闭触摸发送入口，不缓存待重放的触摸。
- **就绪**：允许从新的 DOWN 开始发送。通道在一组触摸中途就绪时，等该组结束后再接收下一组。
- **暂停**：停止提交触摸帧，使未提交的旧事件失效。记录尚未结束的远端触点，恢复后按当前库的通道状态完成清理。无法确认状态一致时保持不可用，重新初始化。
- **不可用或断开**：关闭发送入口，使旧连接的上下文、事件和触点映射失效。界面显示原因，不自动切换输入方式。
- **重连**：使用新的连接标识隔离旧队列，重新完成协议初始化。不得沿用旧触点或补发旧触摸。

### 3. 触点事件及状态流转

| Android 事件 | RDPEI 接口 | 处理范围 |
| --- | --- | --- |
| `ACTION_DOWN` | `TouchBegin()` | 立即建立第一触点 |
| `ACTION_POINTER_DOWN` | `TouchBegin()` | 按 action index 建立新增触点 |
| `ACTION_MOVE` | `TouchUpdate()` | 遍历活动触点，按稳定 ID 更新坐标 |
| `ACTION_POINTER_UP` | `TouchEnd()` | 只结束本次抬起的触点 |
| `ACTION_UP` | `TouchEnd()` | 结束最后一根手指的触点 |
| `ACTION_CANCEL` | `TouchCancel()` | 取消全部仍在远端活动的触点，结束本组 |

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Active: DOWN
    Active --> Active: UPDATE
    Active --> Released: UP
    Active --> Canceled: CANCEL
    Released --> Idle: 释放映射
    Canceled --> Idle: 清理映射
```

- 通过 `getActionMasked()` 和 `getActionIndex()` 找到变化的指针，以 `getPointerId()` 跨事件追踪。pointer index 会变化，不能用作持续标识。
- 每个活动触点保存所属连接、Android pointer ID、FreeRDP external ID、接口返回的 contact ID、当前状态及最后一次成功提交的远端坐标。按所用接口约定传入 ID，避免混用外部标识和协议内部编号。
- 接触期间映射稳定、活动 ID 唯一。每个成功建立的触点只允许一次正常结束或取消，之后不得提交旧 UPDATE、UP 或 CANCEL。
- 同时触点上限受设备、FreeRDP 实现和客户端 CS_READY 声明的容量限制。超限触点记录后忽略到该指抬起，不挤占已有触点，不在途中补建。
- 同一连接串行提交事件。优先保留原始轨迹及顺序，初版不额外合并 MOVE。不可丢弃 DOWN、UP 或 CANCEL，不得让延迟到达的移动事件跨过终止事件。
- 接口支持且设备提供真实信息时，可映射压力、接触区域和方向。缺失的可选字段不伪造，不从这些字段推断手势。

### 4. 坐标与画面边界

渲染和输入共用一套变换矩阵。渲染使用正向变换把远端桌面映射到本地视口，触摸使用同一时刻的逆变换还原远端坐标。

- 基准视口扣除系统安全区域。停靠输入法和虚拟按键条只缩小可用视口，不改变基准适配倍率。悬浮工具栏、摇杆与浮动输入法不整边扣除。坐标转换使用当前已生效的视口矩阵（包含适配、居中留白、裁切、旋转及本地缩放和平移）。
- 坐标保留浮点精度，提交前才整数化并限制在远端有效像素范围内。黑边上的初始按下不建立远端触点。已建立的触点移出画面后限制在边界，并保证能结束。
- 远端尺寸或方向发生变化时，若无法连续映射现有触点，在更新变换前取消活动触点，等待下一组触摸。跨线程传递时使用事件采集时对应的矩阵快照，避免用更新后的画面位置解释旧事件。

### 5. 阈值与延迟

| 项目 | 客户端设定 |
| --- | --- |
| 首指 DOWN 等待、多指加入等待 | 0 ms |
| 单击时间、双击间隔及位置容差 | 不设置 |
| 长按右键、拖动和框选启动时间 | 不设置 |
| 远端触摸移动容差、滚动启动距离 | 不设置 |
| 速度阈值、惯性衰减、远端捏合判定 | 不设置 |

0 ms 表示客户端不主动等待。Android 调度、FreeRDP 组帧、网络和远端处理仍有耗时。远端触摸路径禁用本地点击、双击、长按、滚轮与拖动模拟，不通过 Android 手势识别器过滤原始触点。

### 6. FreeRDP 接入位置

| 位置或 API | 集成职责 |
| --- | --- |
| `include/freerdp/client/rdpei.h` | 核对 `RdpeiClientContext` 接口、返回值与 ID 约定 |
| `channels/rdpei/client/rdpei_main.c` | 核对通道初始化、暂停恢复、触点帧发送及取消释放 |
| `client/common/cmdline.c` | 多点触摸配置和通道加载 |
| `client/common/client.c` | 检查公共输入路径的鼠标模拟分支 |
| `SessionView.java`、`SessionInputManager.java` | 在旧鼠标手势识别前分发 RT 事件，保证同一事件只分发一次 |
| `android_freerdp.c`、`android_event.c` | JNI 接入和有序事件队列，按连接生命周期管理上下文 |
| `TouchBegin()`、`TouchUpdate()`、`TouchEnd()`、`TouchCancel()` | 直接操作就绪的 RDPEI 上下文 |
| `SuspendTouch`、`ResumeTouch` | 对接远端输入暂停与恢复通知 |

RT 使用独立的 RDPEI 发送入口，避免进入 `freerdp_client_handle_touch()` 中可能触发鼠标模拟的公共分支。集成前核对实际版本的编译开关、接口实现和取消能力。不得用普通 UP 代替取消。

### 7. 取消与异常清理

触摸被系统取消、应用转入后台、视图销毁、退出 RT、坐标变换无法连续映射时，若通道可写，取消已经提交且尚未结束的远端触点。

- 对每个活动触点使用最后提交的远端坐标调用 `TouchCancel()`。核对所用版本发送 `RDPINPUT_CONTACT_FLAG_UP | RDPINPUT_CONTACT_FLAG_CANCELED` 并释放触点。普通 `TouchEnd()` 可能形成点击，不用于取消。
- 为取消和触点更新使用同一有序队列。若 DOWN 尚在队列中，保证取消不会越过它。提交失败时禁用远端触摸，记录原因并隔离旧状态，不补发普通 UP。
- 通道已失效时不再调用旧上下文。区分“本地已清理”“取消已提交”和“远端已处理”，不能根据本地调用成功推断远端操作已撤销。

### 8. 验收

| 验收项 | 通过条件 |
| --- | --- |
| 连接与恢复 | 握手完成后才接受新触摸，暂停、重连与断开不重放旧输入 |
| 单指与多指 | 所有手指的 DOWN 即时提交，ID 稳定，各触点按序更新并且只结束一次 |
| 原生交互 | 在桌面、资源管理器、浏览器、文本区域和多点应用中检查触摸输入，远端可通过 `WM_POINTERDOWN` 与 `GetPointerType()` 核验 `PT_TOUCH` |
| 坐标 | 适配、黑边、横竖屏、动态分辨率及边界位置命中正确 |
| 异常中断 | 取消后无遗留移动或普通抬起，重新进入时从新触摸组开始 |
| 严格输入路径 | 正常和异常场景下，RT 触摸产生的模拟鼠标事件均为零 |

## 多指、视口与模式切换

### 1. 多指事件归属

RT 画面区域的所有触点沿用同一套透传流程。不提供远端多指开关，也不在客户端识别双指缩放或双指平移。

| 操作 | RT 行为 |
| --- | --- |
| 单指轻触、双击、长按、滑动、停顿后拖动 | RDPEI 立即透传 |
| 双指捏合 | RDPEI 完整透传，不在本地缩放 |
| 双指同向移动 | RDPEI 完整透传，不在本地平移画面 |
| 双指轻触 | RDPEI 完整透传 |
| 三指及以上 | RDPEI 完整透传 |
| 独立摇杆或原点控件 | 只平移本地视口，不发送 RDPEI 触点 |

独立摇杆和原点控件在触摸模式之前抢占自己的触点，不进入 RDPEI。点摇杆不会导致 RT 首指被取消；正在推动摇杆时若画面出现首指，立即停止推动并按最新矩阵进入首指处理。工具栏和虚拟按键条同样不进入 RT 触点组。

### 2. 视口矩阵与边界

画面保持原始宽高比。1.0× 表示完整桌面适配未显示按键条和输入法时的基准视口，不代表远端和本地像素一一对应。本地缩放由 TP 双指捏合调整；RT 只通过独立摇杆或原点平移，不改变倍率。

设基准视口宽高为 Wv、Hv，远端桌面宽高为 Wr、Hr，用户倍率为 Z，当前两指间距为 D，画面偏移为 T。以下公式在已处理方向、以视口左上角为原点的坐标系中使用。适配倍率使用基准视口，平移限位使用当前可用视口，按键条出现后即使在 1.0× 也可能有平移余量。

| 计算量 | 计算方式 |
| --- | --- |
| 适配倍率 | Sfit = min(Wv / Wr, Hv / Hr) |
| 用户倍率 | Znew = clamp(Zold × Dnew / Dold, 1, 4) |
| 实际倍率 | S = Sfit × Z |
| 变换前的远端锚点 | P = (Cold - Told) / Sold |
| 新偏移 | Tnew = Cnew - P × Snew |
| 远端触摸坐标 | Premote = (Plocal - T) / S |

Cold、Cnew 分别为前后两次采样的双指中心（仅 TP 使用）。使用限幅后的实际倍率计算新偏移，再做边界约束。间距无效、手指组合变化或视口发生重排时先重建基准。复杂裁切和旋转统一使用完整矩阵及其逆矩阵。

某一轴画面尺寸不超过视口时，该轴居中并禁止平移。

某一轴画面尺寸大于视口时，偏移限制在“视口尺寸减画面尺寸”到 0 之间。

两个方向独立限制。触及边界时以不暴露额外空白为先，允许锚点受限。

双指松开后保留当前视口，不启用回弹或惯性平移。新一组单指触摸立即按最新画面矩阵计算远端位置。

### 3. 本地控制参数

| 参数 | 建议初值 | 作用范围 |
| --- | --- | --- |
| 第一指提交、后续手指提交、取消提交等待 | 0 ms | 不增加人为延迟 |
| RT 本地多指接管 | 关闭 | 所有画面触点透传 RDPEI |
| 缩放启动 | Android 系统缩放识别规则 | 仅 TP 本地倍率 |
| 双指平移启动 | `getScaledTouchSlop()` | 仅 TP 双指中心点位移，过滤轻微抖动 |
| 初始倍率、最小倍率 | 1.0× | 适合屏幕 |
| 最大倍率 | 4.0× | 产品初值，按设备和可读性实测调整 |
| 缩放和平移响应系数 | 1.0 | 连续等比例缩放、跟手移动 |
| 惯性平移、回弹 | 关闭 | 便于精确定位 |
| 本地单指双击缩放、双击后拖动缩放 | 关闭 | 保留远端双击和拖动 |

### 4. Android 与界面接入

只统计画面区域的 pointer ID。若使用 `MotionEvent.getPointerCount()`，事件必须已按区域拆分。处理 `ACTION_POINTER_UP` 时扣除本次抬起的指针，再判断剩余触点数。

- RT 通过 `StrictTouch` 直接把所有手指送往 RDPEI，没有第二指接管分支，也不注册本地缩放识别器。
- TP 使用 `ScaleGestureDetector` 跟踪缩放，`getScaleFactor()` 获取比例变化，`getFocusX()` 和 `getFocusY()` 获取焦点。用 `setQuickScaleEnabled(false)` 关闭双击拖动缩放。独立跟踪两指中心位移，让纯平移无需先触发捏合；缩放、平移在同一次矩阵更新中合成，避免重复累加中心位移。
- `Matrix.invert()` 和 `Matrix.mapPoints()` 用于坐标变换。渲染与输入共享同一份已生效的视口状态。
- 本地缩放仅通过 TP 画面手势完成，不提供工具栏放大、缩小或适合屏幕按钮。工具栏自身的触摸不进入远端输入路径。
- 切换 RT / TP 时，若画面触点组正在进行，等本组结束后再应用新模式；RT 已建立触点按取消规则收尾，TP 清理自身手势状态。切换不清空用户倍率与视口位置。

### 5. 验收

| 场景 | 通过条件 |
| --- | --- |
| 单指点击、双击、长按、滑动、拖动 | 首指提交不等待定时器或本地识别器 |
| 双指、三指及以上操作 | 所有手指按序透传 RDPEI，本地视口不随触摸变化 |
| 双指变单指、再次加入一指 | 每个触点独立维护，ID 稳定，不触发本地接管或取消 |
| 全部抬起后重新点击 | 使用当前逆矩阵，平移后的控件命中正确 |
| 倍率及边界（TP） | 1.0× 到 4.0× 可控，不越界，适合屏幕可复位 |
| 首指在画面，另一指操作按键条或摇杆 | 不触发 RT 取消，活动触点下的视口保持稳定 |
| 独立摇杆或原点移动后轻触控件 | 控件自身不产生 RDPEI 事件，下一组按最新矩阵准确命中 |
| 取消失败、通道断开 | 远端输入不可用，不补发普通 UP，不产生模拟鼠标输入 |

## 整体架构与实施顺序

```mermaid
flowchart TD
    A[Android MotionEvent] --> B{按落点分配}
    B -->|画面触点| R[StrictTouch 触点管理]
    B -->|工具栏 / 按键条| C[本地控件]
    B -->|摇杆 / 原点| L[本地视口平移]
    R --> P[视口坐标逆变换]
    P --> J[有序事件队列与通道状态检查]
    J -->|就绪| E[RDPEI]
    E --> W[Windows 触摸输入系统]
    L --> M[渲染变换矩阵]
    M --> N[本地画面]
    M -.逆变换.-> P
```

1. 完成通道配置和就绪通知，再接入 Android 原始事件、JNI 和独立 RDPEI 队列。
2. 实现触点映射、统一坐标矩阵、取消和异常清理，通过原生触摸与无回退验收。
3. 验证多指完整透传、本地摇杆/原点平移、RT/TP 切换清理与取消时序。
4. 从 Android 收到 DOWN 到提交 RDPEI 的耗时不得因本地手势识别增加人为等待；分别记录首指提交、后续手指提交和远端响应，区分输入延迟与画面延迟。

## 实施情况

更新日期：2026-12-30。以下为当前仓库实际状态；未列出的设计细节以实现为准，后续变更必须同步更新本节。

### 已实现

- `StrictTouch` 与 `Contacts` 实现 RT 通道：画面区域所有触点按 DOWN/MOTION/UP/CANCEL 直接送往 RDPEI，不增加阈值、定时器、本地双指缩放/平移、第二指接管或鼠标回退；触点数量上限与 `OVERFULL` 上报在控制层处理。
- `TouchChannel`、`SessionView` 与 FreeRDP shim 接入 RDPEI 客户端上下文和 `touch`/`touch_state` 回调，支持 `UNAVAILABLE`、`INITIALIZING`、`READY`、`PAUSED` 状态及暂停/恢复/断开清理。
- 坐标经 `Viewport` 逆矩阵转换后由 FreeRDP shim 钳位；RT 与 TP 共用视口矩阵，但 RT 只通过独立摇杆/原点平移，不改变本地倍率。
- `TouchRouter` / `TouchModes` 在工具栏、按键条、摇杆/原点先抢占触点；RT/TP 切换等待当前触摸组结束，取消/异常清理与重连清理已接入现有会话流程。
- 已移除旧鼠标/触摸兜底路径；RDPEI 不可用时保留桌面和工具栏，仅提示不可用，由用户主动切换 TP。

### 未实现或与设计存在差异

- 未发现设计与代码的重大结构差异；设计中的首指提交与远端响应延迟的实机测量数据尚未记录。

### 验证情况

- 控制层单元测试与 CI Rust/Control/App 构建通过；RDPEI 通道真实 Windows 行为（`WM_POINTERDOWN`/`GetPointerType()`、暂停/恢复、多指应用）尚未在真实设备上完成验收。

## 参考资料

- [微软 MS-RDPEI 协议初始化及运行流程](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-rdpei/eff22485-b00b-4483-95c4-9253cfa36dd8)
- [微软 MS-RDPEI 触点状态与标志](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-rdpei/797930c0-d5ca-4da5-a801-97813d3b750e)
- [FreeRDP RDPEI 客户端接口](https://github.com/FreeRDP/FreeRDP/blob/master/include/freerdp/client/rdpei.h)
- [FreeRDP RDPEI 通道实现](https://github.com/FreeRDP/FreeRDP/blob/master/channels/rdpei/client/rdpei_main.c)
- [FreeRDP 公共客户端输入处理](https://github.com/FreeRDP/FreeRDP/blob/master/client/common/client.c)
- [Android 多指事件处理](https://developer.android.com/develop/ui/views/touch-and-input/gestures/multi)
- [Android ScaleGestureDetector](https://developer.android.com/reference/android/view/ScaleGestureDetector)

上游源码链接指向 master 分支。项目确定依赖版本后，应按对应版本核对取消接口、通道状态通知及触点释放行为。本文件为设计与验收依据，不代表已通过实机测试。
