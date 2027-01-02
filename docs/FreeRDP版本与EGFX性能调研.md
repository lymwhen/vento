# FreeRDP 版本与 EGFX/H.264 性能调研

- 日期：2027-01-02
- 对象：本仓库 `third_party/freerdp` 固定的 FreeRDP **3.32.2**（`97eff6ddfbbfaa8e42a126d362686bd001ff8bdc`）与上游最新版 **3.35.1**（`99feb58123c83346e5135378928383dd556ade0b`）
- 性质：**只读调研**，未升级、未改代码；本文件只记录结论，供后续决定是否升级或优化时参考
- 方法：读取本仓库代码与上游 3.32.2 / 3.35.1 源码对比、上游 release notes 与 GitHub 安全公告；未做本地构建、未连接真实服务端或真机实测。文中"需实测"的收益均为源码推算或第三方数据，不是本机测量结果

## 1. 结论摘要

1. **FreeRDP 不是最新**：当前 pin 为 3.32.2（2026-10-12 发布，2026-10-25 的 `40056ab` 升级，当时确为最新）；上游最新为 3.35.1（2026-12-28），中间有 7 个 release。
2. **EGFX 没有独立版本**：它就是 FreeRDP 的 `channels/rdpgfx` 通道加 gdi/codec 管线，随 FreeRDP 走。本项目自己维护的 EGFX 相关组件只有外部 H.264 解码子系统（补丁 `patches/freerdp/0001` 的 `WITH_H264_EXTERNAL` + `backends/modules/freerdp/cpp/h264_vento.c` + Android MediaCodec）。
3. **停在 3.32.2 不是有意锁定**，是升级后没有跟进（fork 为 ToRDP 时 3.35.1 刚发布一天，文档中也没有版本政策）。实际摩擦是两件事：手写的 Meson 源文件清单要跟着上游增补，以及补丁 0001 要 rebase。
4. **3.32.2 之后上游修复了 67 条覆盖本版本的 GHSA（17 high / 41 medium / 9 low）**，多条落在本项目实际编译的客户端路径上（GDI、Progressive/RFX、RDPDR、WinPR、NLA/SSPI、输入）。
5. **EGFX/H.264 路径的参数与实现整体接近最优**，没有发现错误配置或明显浪费；有 2 个配置项值得实测、1 个稳定性缺陷建议修、1 条每帧多一次整屏拷贝的呈现链可优化（3.35.1 已把 MediaCodec 解码改为零拷贝发布）。

## 2. 版本现状

### 2.1 当前 pin 与上游时间线

| 版本 | 日期 | 备注 |
|---|---|---|
| 3.32.2（当前 pin） | 2026-10-12 | `97eff6dd`；仓库 `40056ab`（2026-10-25）升级 |
| 3.33.0 | 2026-11-02 | 修复 13 条公告 |
| 3.33.1 | 2026-11-10 | 修复 10 条公告 |
| 3.34.0 | 2026-11-30 | 修复 45 条公告 |
| 3.34.1 | 2026-12-01 | 补丁版本 |
| 3.34.2 | 2026-12-07 | 补丁版本 |
| 3.35.0 | 2026-12-18 | H.264/EGFX 重构 |
| 3.35.1（最新） | 2026-12-28 | `99feb581`，`stable-3.0` HEAD；master HEAD 版本串 `3.35.1-dev0`，无更新主版本 |

3.32.2 → 3.35.1 共约 2960 个提交。

### 2.2 EGFX 与自有组件

- EGFX（MS-RDPEGFX）在 FreeRDP 中由 `channels/rdpgfx`、`libfreerdp/gdi/gfx.c`、`libfreerdp/codec/h264.c` 等组成，没有独立上游或版本号，**"EGFX 升级"等价于"FreeRDP 升级"**。
- 本项目自有的外部 H.264 解码子系统是唯一需要单独跟进的 EGFX 相关组件：
  - `patches/freerdp/0001`：给 FreeRDP 增加 `WITH_H264_EXTERNAL`，让应用提供 `g_Subsystem_external` 解码子系统（上游 3.35.1 仍没有通用的外部解码子系统槽位，该补丁仍需保留）。
  - `backends/modules/freerdp/cpp/h264_vento.c` + Android MediaCodec 解码器（`backends/platform/android/src/mediacodec.rs` 等）。
- 其余补丁：`0002`（rdpei 取消未发送的 touch down）、`0003`（NLA 接受显式空密码）。

## 3. 为什么留在 3.32.2，升级要动什么

不是技术障碍，而是可预期但不小的工作量（约 25–30 个文件）。以下为静态分析结论，未做本地构建：

- 现有 Meson 清单引用的 340 个上游文件在 3.35.1 **零删除、零改名**。
- shim 用到的 69 个 settings 名、107 个常量、54 个 API 签名、49 个结构字段在 3.35.1 全部存在且兼容（`gdi_graphics_pipeline_init` 签名不变，`RdpgfxClientContext` 新增字段为尾部追加）。
- 需补齐 **22 个新源文件**（被 3.35.1 已有代码直接引用，遗漏会在链接阶段暴露）：`gateway.c`、`plugin_services.c`、`aad_cloud.c`、`remote_shadow.c`、`tsssp.c`、`channels/video/client/video_reassembly.c`、`codec/sse/planar_sse2.c`、`primitives/neon/prim_add_neon.c`、`primitives/neon/prim_shift_neon.c`、`primitives/sse/prim_YUV_avx2.c`、`client/common/rail_ipc.c`、`winpr/libwinpr/utils/{com,i18n,config-readers}.c`、`winpr/libwinpr/sspi/CredSSP/{ntlm_rguard,tsrequest}.c`、`winpr/libwinpr/sspi/TSSSP/tsssp.c`、`winpr/libwinpr/sspicli/{lsa,lsa_transport,lsa_proto}.c`、`winpr/libwinpr/ndr/ndr.c`、`winpr/libwinpr/timezone/TimeZoneIanaAliases.c`；另有编译参数 `-msse2` / `-mavx2` 内核。
- 新增编译宏 `-DWINPR_THREAD_DEFAULT_STACK_SIZE=8388608`（3.35.1 的 `thread.c` 无 fallback，缺失会编译失败）；`winpr/include/config/build-config.h.in` 新增模板变量 `CMAKE_INSTALL_FULL_LOCALEDIR`。
- 补丁：`0002`、`0003` 干净 apply；**`0001` 有 4 处冲突**（`CMakeLists.txt`、`cmake/ConfigOptions.cmake`、`include/config/config.h.in`、`libfreerdp/codec/h264.h`），`h264.c` 的 hunk 可打上；需保留 `WITH_H264_EXTERNAL`。
- `backends/ports/freerdp/generate.py` 在 3.35.1 输入上可跑通（生成 510 个 settings key）。
- 风险主要在行为回归而非编译：EGFX 10.7 与新的 CapsConfirm 校验、阻塞写 30 s 无进展超时（`FreeRDP_TcpAckTimeout`，弱网下可能触发重连）、drdynvc 版本协商变化，需要实机回归（Windows Server 2022 / Windows 11、NLA、RDPEI、rdpsnd、剪贴板）。

## 4. 3.35.1 相对 3.32.2 的主要更新

### 4.1 安全修复

- 3.32.2 之后公布的 advisory 中，修复于 3.33.0 / 3.33.1 / 3.34.0 且版本范围覆盖 3.32.2 的共 **67 条**：17 high / 41 medium / 9 low（另有 40 条 `fixed:3.32.2` 的公告于 10 月 19–20 日事后公布，3.32.2 已含修复）。
- 与本 Android 客户端直接相关（实际编译、客户端路径可达）的重点：
  - GDI OpaqueRect 边界整数溢出越界写（GHSA-2hm9-2h5q-x525，high）
  - Progressive codec 陈旧帧标识导致堆损坏（GHSA-v7hr-xh82-79p7，high）
  - RDPDR 异步 IRP 的 wStream 引用计数竞态（GHSA-9p9c-p3g6-fg7j，high）
  - brush cache 悬垂指针 UAF（GHSA-fw6x-h8gw-778w）、patblt/polygon NULL 解引用（GHSA-v57c-65hw-v6vr）
  - WinPR LinkedList UAF（GHSA-76c4-7552-ffhv）、Progressive/RFX tile x 断言中止（GHSA-23fv-6wrf-5hfq、GHSA-f6v9-vx5q-vjpf）
  - SSPI `ContextBufferAllocTableGrow`（影响 NLA，GHSA-57j3-mvp3-mv9h）、RDPDR + DRDYNVC 并发 double-free（GHSA-jjh5-2wqf-563h）、window-state 内存泄漏（GHSA-52h3-ghq9-mp86）、RCG 凭据处理（GHSA-hhfh-fvm7-7w65，条件性）
- 3.34.1–3.35.1 还有一批非公告加固（fuzz、stream shrink、HTTP 证书主机名校验、clear codec、xcrush 等）。

### 4.2 EGFX / H.264

- **无缩放构建下最高能力集从 10.4 提到 10.7**：3.35.1 把 10.7 与 11.x 移出 scaling 分支（10.7 带 `SCALEDMAP_DISABLE`）。当前 Android 构建广告 8 到 10.7，但服务端最高只到 10.6 时（如 Windows Server 2022）仍落在 10.4，与现在一致。
- `caps10Flags` 要求 AVC420 与 AVC444 同时支持；CapsConfirm 新增 flags 校验、`CAPSRESET`、CapsConfirm 之前的 PDU 过滤。
- H.264 编解码重构：新增 NV12 / yuv444 / HEVC 路径与 `h264_set_decoded_*` helper；`H264_CONTEXT_SUBSYSTEM` 结构未变，`h264_vento.c` 现有写法兼容。上游的 `h264_mediacodec.c` 改为**原地发布 MediaCodec 输出缓冲**（I420/NV12 零拷贝）并新增 NV12→RGB 转换路径。
- H.264 区域矩形上限提高到 139264 并加入工作量限制；gdi/gfx 输出边缘裁剪；SoftwareGdi 硬件解码标志修正；连接时只为 legacy GDI 准备 codec。
- 3.35.1 修复了 3.35.0 引入的 AVC444 reset 同尺寸回归（3.32.2 不受影响）。

### 4.3 性能与其他

- 性能：planar SSE2、RGBToI444 的 AVX2/NEON、NEON RGBToYUV420/AVC444、RFX 批量编码与栈上 scratch、YUV 小矩形成批转换、ZGFX 加速、WinPR 默认线程栈 8 MiB、每次 wake 发送队列中全部通道消息。
- 行为变化：阻塞写无进展超时（`FreeRDP_TcpAckTimeout`，本项目 shim 设 30 s）；drdynvc 版本协商钳制到 3 并拒绝 version 0；rdpsnd 客户端行为若干调整；settings 无改名无删除，新增 21 个 key。
- 未实现（上游两版皆然）：Progressive v2（`CAPROGRESSIVE_V2`）在客户端只告警并忽略。

## 5. EGFX/H.264 性能审计

### 5.1 已是最优/合理的部分（有仓库内实测依据）

- `freerdp_session.c`：`SupportGraphicsPipeline`；`RemoteFxCodec`（EGFX 混合 CAVIDEO 需要 RFX 解码）；`GfxH264` 与 `GfxAVC444` 成对开关（3.32.2 下两者同时为真才进入 10+ 能力分支，缺一退回 8.1）；`BitmapCacheEnabled=FALSE`（注释记录旧路径缓存命中差，0.97 vs 0.77 MiB）；`SoftwareGdi=TRUE`；gdi 用 `PIXEL_FORMAT_BGRX32`（改为 RGBX 会让 FreeRDP 通用转换器占解码线程 1/5）；连接类型 balanced→LAN；`NetworkAutoDetect=TRUE`；失焦抑制输出；TCP_NODELAY 用库默认（已开）。
- 解码：MediaCodec 硬件解码，`color-format=COLOR_FormatYUV420Flexible`、`low-latency=1`、`max-input-size` 合理；按序读取输出缓冲、`owed` 计数丢超时欠帧；缓冲过小 1.25× 重启、非关键帧丢弃并请求关键帧。
- 呈现：双 framebuffer 避免绘制线程等解码；`onEndPaint` 合并格式交换与 alpha；512 像素 tile 呈现（注释记录整屏单 Bitmap 在 3840×2400 下 85% 卡顿帧，改 tile 后 render thread 占用 39.2%→25.4%）；只读可见脏 tile；`postInvalidateOnAnimation` 合并到 vsync。
- 构建：`-O2 -g -DNDEBUG`（`debugoptimized`），`b_ndebug=true`，LTO 为可复现性显式关闭；`WITH_SIMD`、`WITH_AVX2`、`WITH_GFX_H264`、`WITH_H264_EXTERNAL`；FreeRDP 自带 NEON YUV 转换与线程池（`YUV_TILE_SIZE=512` 与上游一致）。

### 5.2 可改进项（按性价比排序）

| 排序 | 项目 | 类型 | 改动量 | 预期收益 | 风险/前置 |
|---|---|---|---|---|---|
| 1 | `GfxThinClient` 目前为 FALSE，未启用 `AVC_THINCLIENT`（`freerdp_session.c` 图形设置块） | 配置 | 小 | 第三方在无 GPU 的 Windows Server 2022 上实测：开启后约 23→43 fps、跳帧 15→0/s、码率 13.3→5.3 Mbit/s、服务端 CPU 104%→77%；代价是彩色文字降为 4:2:0 略软 | 需在无 GPU 服务端与 Windows 11 桌面各做 A/B；`catalog.rs` 中对 ThinClient/SmallCache 的说明与 MS-RDPEGFX 规范不符，需一并修正 |
| 2 | `GfxSmallCache=FALSE`（偏离上游默认 TRUE）：向服务端广告 100 MB / 25600 槽缓存而非 16 MB / 4096 槽 | 配置 | 极小 | 手机上可能降低客户端缓存内存与开销；对 H.264 视频带宽影响有限（缓存主要服务 UI 位图） | 需实测内存与带宽；`catalog.rs` 中"缓存内存是服务端的"注释与规范不符 |
| 3 | 稳定性：`mediacodec.rs` 输入缓冲超时丢帧与输出格式解析失败（置 `failed`）时未请求关键帧；`h264_vento.c` `openDecoder` 失败后同尺寸永久拒绝、无重试 | 稳定性 | 小 | 避免偶发持续花屏/黑屏直到重连 | 低 |
| 4 | 呈现链每帧 3 次拷贝（surface→primary、primary→`s->fb`、`s->fb`→Bitmap tile）；EGFX 解码不在 BeginPaint/EndPaint 之间，锁可只覆盖 paint 范围，去掉第二帧缓冲降到 2 次 | 呈现 | 中 | 1080p 每帧省约 8.3 MB 读写，4K 约 33 MB，并省一份桌面大小内存 | 中：锁与尺寸竞态敏感（onDesktopResize、suppressOutput、旧路径），需先做耗时分解 |
| 5 | 解码链：`decode_planes` 把 MediaCodec 输出整帧拷进带 32 样本边距的 I420，NV12 色度去交织为标量循环 | 解码 | 中 | 1080p 每帧约 3.1 MB 拷贝、4K 约 12.4 MB；**优先随升级 3.35.1 获得**（上游已改原地发布）；不升级则先给 `i420.rs` 色度拷贝加 NEON，或尝试 `COLOR_FormatYUV420Planar` | 低（NEON/格式尝试）；零拷贝改造在 3.32.2 上受 AVC444 双码流限制，不建议自行重写 |
| 6 | 未显式设 MediaCodec `priority=0`（上游自带解码器有设，带 API 28 守卫） | 解码 | 极小 | 实时优先级，低端设备/高负载下减少抖动 | 低，需真机验证与 `low-latency=1` 组合的兼容性 |
| 7 | FreeRDP YUV 转换走 WinPR 线程池（4–16 线程、512 tile），手机上可能不如单线程 NEON | 解码 | 小（实验） | 可能降低每帧调度开销 | 需实测后决定 |
| 8 | 注释修正：`backends/ports/freerdp/meson.build` 中"Android has no scaler and is 10.4"不准确（实际广告到 10.7，服务端最高 10.6 时落 10.4）；`GfxProgressive`/`GfxPlanar` 在客户端是 no-op | 文档 | 小 | 避免后续误判 | 无 |
| 9 | 升级到 3.35.1（见 §3、§4） | 升级 | 中（约 25–30 文件） | 67 条安全修复；MediaCodec 原地发布与 NV12 路径；H.264 区域上限等 | 中：需实机回归 EGFX 10.7 协商、NLA、RDPEI、rdpsnd、剪贴板、弱网超时 |
| 10 | 评估 `-O3` / LTO、裁剪未用通道与编码器 | 构建 | 小 | 预期很小；主要是 APK 体积与构建时间；LTO 影响可复现性 | 低 |

### 5.3 需实测才能确认的事项

1. `GfxThinClient` 开/关：在无 GPU 的 Windows Server 与有 GPU 的 Windows 11 上对比帧率、跳帧、流量、服务端 CPU、文字清晰度。
2. `GfxSmallCache` 开/关：对比进程内存（native + Java）与带宽。
3. 每帧耗时分解：`onEndPaint`、FreeRDP YUV 转换、`op_read_region`、Bitmap 拷贝；确认 `onEndPaint` 内层循环是否已被 `-O2` 自动向量化。
4. MediaCodec 实际输出格式（I420 还是 NV12）与 `decode_planes` 耗时；请求 `COLOR_FormatYUV420Planar(19)` 的效果。
5. YUV 转换线程池开/关在目标机型上的耗时与抖动。
6. `priority=0` 与 `low-latency=1` 组合在目标机型上的稳定性。
7. 日志中是否出现 `CAPROGRESSIVE_V2` 警告（服务端是否下发）。
8. 4K 桌面尺寸下整条链路的帧时间与发热。

## 6. 建议与未实施事项

- 若决定升级，推荐直接升到 3.35.1（路径清晰：改 pin、补 22 个源文件与宏/模板变量、rebase 补丁 0001 的 4 处冲突、重新生成生成物、同步 `backends/UPGRADING.md` 与本文档）；若暂不升级，至少回移 3.33.0 / 3.33.1 / 3.34.0 中客户端可达的高危修复（GDI OpaqueRect、Progressive、RDPDR、brush cache、WinPR LinkedList、Progressive/RFX 断言、SSPI、RDPDR+DRDYNVC 等）。
- 性能相关可独立推进：`GfxThinClient` / `GfxSmallCache` 的实测对比、`mediacodec.rs` 与 `openDecoder` 的稳定性修复、注释修正。
- 本次**均未实施**：未改 pin、未改代码、未提交；完整清单与逐条证据见两份调研报告原文（Capy 产物 `reports/VENT-6.md`、`reports/VENT-7.md`）。
