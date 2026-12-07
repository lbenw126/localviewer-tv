# LocalViewer TV 版（Android 9 / Android TV）

> **代码来源**：本项目基于 [zmz125000/LocalViewer](https://github.com/zmz125000/LocalViewer) 修改而来。
> 在此感谢原作者及所有贡献者。本项目沿用上游的开源许可证（见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)）。
>
> 本分支的目标是让 LocalViewer 能够安装运行在 **Android 9.0（API 28）的 Android TV 电视/盒子上**，
> 并支持**遥控器（D-pad）操作**。

---

## 一、与上游项目的主要改动

| # | 改动 | 说明 |
|---|------|------|
| 1 | **降低最低系统版本** | `minSdk` 从 31/32 降到 **28（Android 9.0）**；`settings.gradle.kts`、`app/build.gradle.kts`、`build-logic` 同步调整 |
| 2 | **Android TV 遥控器适配** | 新增 `TvInitialFocus()` 初始焦点锚点、透明焦点框与方向键导航辅助（见 `.../ui/tv/TvFocus.kt`），在 `setMD3Content` 中接入 |
| 3 | **Leanback 启动器支持** | Manifest 增加 `LEANBACK_LAUNCHER` 类别与 `android:banner`，可被 TV 桌面识别 |
| 4 | **高版本 API 兼容修复** | `SDKUtils.kt` 中 `SdkExtensions.getExtensionVersion()` 加 API 30 版本守卫，修复 Android 9 打开图片时 `NoClassDefFoundError` 崩溃 |
| 5 | **主题兼容** | API 31+ 才调用 `UiModeManager.setApplicationNightMode()` 与动态配色；Android 9 回退静态配色 |
| 6 | **Manifest 冲突处理** | 为 `media3-ffmpeg` 添加 `tools:overrideLibrary`，解决其 minSdk 31 与项目 minSdk 28 的合并冲突 |
| 7 | **精简原生依赖，支持离线编译** | 原项目原生依赖全部用 `git clone`（本环境代理拦截 git 协议）。改为预下载 tarball 到本地 `app/src/main/cpp/.deps_vendor/`，Rust 的 git 依赖 vendor 到 `app/src/main/rust/vendor/`，并配置 rsproxy 镜像 |
| 8 | **关闭重型 HDR 编解码链** | 关闭 JXR / AVIF / UltraHDR / Raw / HEVC 的 C++ 编解码链（走轻量 stub），大幅缩短依赖链，使 Android 9 上可编译 |
| 9 | **JXL 精简 SDR 解码** | 复用内置的纯 Rust 解码器（jxl-rs），新增 JNI `decodeJxlToRgba`，Kotlin 侧把 RGBA 组装为 Bitmap 并压缩为 PNG 显示；覆盖整页/缩略图/网络缓存/文件描述全部 4 个入口，消除 `HDR file convert failed` 报错 |
| 10 | **限定 TV 主流架构** | 仅构建 `arm64-v8a` 与 `armeabi-v7a` 两个 ABI |
| 11 | **32 位编译专项修复** | 安装 `thumbv7neon-linux-androideabi` Rust target；nettle 在 32 位下加 `--disable-assembler` 规避 NEON 指令不兼容；`rxing` 锁定 0.9.0 修复 API 类型不匹配 |
| 12 | **修复 zip 内 JXL 首次报错与翻页卡顿** | 字节路径（本地压缩包/RAM 页）此前以全分辨率解码，导致内存飙升、第 3 张起排队变慢；现统一限制长边 3000。缓存命中增加 PNG 魔数与结构校验，损坏缓存自动重建，消除首次打开的 `unimplemented` 报错 |
| 13 | **修复 WebDAV/SMB 远程 zip 内 JXL 卡顿与闪退** | 远程压缩包页面走文件路径（`encodeBufferUhdr`），此前仍按 4096 长边全尺寸解码，单次转换内存超 200MB，双并发时在 TV 上 OOM 闪退且第 3 张起严重排队；现文件路径同样限制长边 3000，并把全页转换并发从 2 降为 1，同一时刻仅一份转换占用内存，兼顾速度与稳定 |
| 14 | **修复遥控器方向键无法翻页** | `KeyEventHandler` 此前只映射了上下键与音量键，遥控器最常用的左右键无响应；新增 `DirectionLeft`/`DirectionRight` 到上一张/下一张的映射（保留上下键兼容） |
| 15 | **修复 JXL 图片完全无法显示（回退 PNG）** | 第 12 条曾把 JXL 缓存改为 JPEG 编码，但其 EOI 校验在读掉 33 字节头后 `skip(len-2)` 实际最多跳 `len-33`，判断恒成立导致所有 JPEG 缓存被误判损坏 → 转换失败 `HDR file convert failed`、Coil 回退原始 JXL 报 `BitmapFactory returned a null bitmap`。先回退为纯 PNG 编码恢复显示 |
| 16 | **修复 JPEG 缓存校验 bug 并恢复 JPEG 提速** | 定位到第 15 条的根因是校验函数而非 JPEG 编码本身：改用 `RandomAccessFile.seek(len-2)` 正确读取 JPEG 尾部 EOI（`FF D9`），彻底修复误判。不透明漫画页重新改用 JPEG q92 编码（约为无损 PNG 的 10 倍速、缓存更小），透明页仍用 PNG，缓存版本升到 4 强制旧 PNG 缓存重建，显著改善 zip/WebDAV 中 JXL 的翻页速度；长边 3000 与并发 1 保留 |
| 17 | **修复每个压缩包首次打开 JXL 报 `unimplemented`** | `DisplaySource.ensureReady` 是 reader 在动画解码/lib-direct 均失败后的唯一兜底入口，返回给用户前必须保证是 Coil 可读格式。但它内部的 `keepReaderContainer` 提前返回会在首次（`.jpg` sibling 尚不存在、native 动画解码失败）时把原始 JXL 直接交回 Coil，ImageDecoder 解不开报 `unimplemented`；重试时因后台已生成 sibling 命中缓存才正常。现移除该提前返回，兜底路径一律把 lib 容器转换为 JPEG/PNG |
| 18 | **速度优先：全页 JXL 转换并发 1→2** | 之前为防 TV 盒子 OOM 把全页转换串行化（并发 1），导致翻页明显变慢。现按速度优先恢复为并发 2，长边保持 3000 不进一步降采样以维持清晰度；缓存版本号保持 4 不变，避免已有缓存失效重建反而拖慢首次打开。低内存盒子可能偶发 OOM/首页封面转换失败（重试可恢复）——这是速度优先的已知取舍 |
| 19 | **App 内可见 TV 版本号** | `versionName` 由上游的 `1.14.1-SNAPSHOT` 改为 `1.14.6-tv`（versionCode 46），「设置 → 关于 → 版本号」显示「LocalViewer Android 9 TV 版 1.14.6-tv」，便于确认 TV 版及具体版本；更新检查用的 `RAW_VERSION_NAME` 仍固定为上游基准 `1.14.1`，避免误触发下载不兼容的原版 APK |
| 20 | **顺序预读：JXL 转换提前到 extract 之后** | 远程 zip/WebDAV 中 JPG 快、JXL 慢的根因是 Android 9 无原生 JXL 解码：JPG 走系统 `BitmapFactory` 一次解码，JXL 必须软件解码成 RGBA 再重编码 JPEG/PNG，这段耗时此前发生在翻页瞬间的 decode 阶段。现利用顺序浏览特性，在 `StreamArchivePageLoader` 把页字节落盘后（`extractToCache`）即调度后台预转换 `HdrConvertCache.warmupArchivePage`，提前把 JXL 转成 Coil 可读缓存；翻页时 decode 通过 `resolvePagePath`/`ensureCoilReady` 直接命中缓存，只剩普通 JPEG 解码。预转换与交互 decode 走同一函数、共享 `fullConvertSlots(2)` 与按输出文件加锁，天然不重复转换、总并发不超 2（不增加 OOM 风险）；非交互、按阅读窗口取消（`onNavigation` 取消窗外任务），失败或取消均安全回退到按需转换。`close`/`onForeground`/`finally` 显式取消预转换 job，避免退出时 coroutineScope 等待排队转换导致卡顿、以及切换 zip 时旧预转换抢占新 zip 转换槽。仅覆盖默认 cache-on 路径；`versionCode` 48、`versionName` 1.15.0-tv |
| 21 | **JXL 直解成 Bitmap：去掉落盘重编码 + Coil 二次解码** | 对照纯端侧运行的 CloudDrive2 发现，JXL 慢的另一大浪费在解码之后的链路：TV 版 `EHVIEWER_HDR_CODECS=OFF`，`decodeJxlBytesToDirect`/`decodeJxlBufferToDirect` 都是返回 null 的 stub，所以 JXL 永远走不进「直解成 Bitmap」的 `LibDirectDecode` 路径，只能回退到 `HdrConvertCache.jxlBytesToCache`：把 RGBA 先在内存里做成 Bitmap，却又 `compress` 成 JPEG/PNG 落盘，再交给 Coil 用 `BitmapFactory` 二次解码显示。现新增 `LibDirectDecode.decodeJxlSdrBitmap`：用已验证的 `decodeJxlToRgba` 得到 RGBA 后直接组装 ARGB_8888 Bitmap 并返回 `LibDirectResult`，由 `Image.fromLibDirect` 直接送显，**砍掉一次 JPEG 编码 + 一次磁盘写 + 一次 Coil 解码**；在 `decodeUnlocked` 里 JXL native 直解返回空时接入，仍受 `withHeavyDecode` 门控串行约束，不增加并发/OOM 风险。带 gain map 的 JXL 有意返回 null 回退到旧转换路径，保留 HDR 重建；降采样上限沿用 3000 长边防全分辨率 OOM。`versionCode` 49、`versionName` 1.16.0-tv |
| 22 | **启用独立版本号体系 1.0.x** | 此前 TV 定制版沿用上游 localviewer 的 1.14.x 编号，易与别人作品/原版混淆。现从 `1.0.1-tv` 起启用本定制版独立编号体系，后续顺序递增（1.0.2、1.0.3…）。用户可见的 `versionName` 改为 `1.0.1-tv`；`versionCode` 必须单调递增以保证覆盖安装，故由 49 递增到 50（内部值，用户不可见，不影响对外编号）；`RAW_VERSION_NAME` 仍固定上游基准 `1.14.1` 用于更新检查，避免误下载不兼容原版 APK。`versionCode` 50、`versionName` 1.0.1-tv |
| 23 | **安装包体积优化：debug 构建开 R8 + 资源压缩** | 体积分析显示 138 MB 的 APK 中 DEX 占 110.5 MB（80%），根因是 debug 构建跳过了 R8 代码压缩（release 本就开启）。现给 debug buildType 开启 `isMinifyEnabled`+`isShrinkResources`（复用同一份 `proguard-rules.pro`），但**不指定 signingConfig**，仍用默认 debug 签名，保证已装版本可直接覆盖。稳妥起见补齐 JNI 反向调用的 keep：native 层 `still_exif_input.h` 通过 `GetMethodID` 反调 `EncodedExifInput.readAt(JI)[B`，此前仅靠类级 `@Keep` 不足以保证方法名不被 R8 改动，现显式 keep；`ArchiveStreamBridge.nativeRead/nativeSeek`、smbj 反射字段原本已 keep。其余 native 反调均为平台类（ByteBuffer/String/Bitmap），安全。`versionCode` 51、`versionName` 1.0.2-tv |
| 24 | **WebDAV zip 磁盘镜像加速 + 直解去冗余** | 用户反馈 WebDAV 读 zip 内 JXL 连续翻页远慢于 CloudDrive2。根因：云端 FUSE 挂载靠内核页缓存+顺序预读零网络往返，而 App 每个 zip seek 都是一次 HTTP 206 Range GET。改为 A+C 组合：**A** 新增 `WebDavMirrorCache`/`MirroredArchiveByteSource`，打开 WebDAV zip 后台单 GET 顺序下载整包到本地镜像，`readAt` 命中已镜像前缀走本地文件、未就绪走 Range 补洞（不阻塞首屏），连续翻页逐渐全部本地读；不吃内存（256 KiB buffer，无内存 LRU），缓存键含 size+mtime 自动失效，LRU 上限 2 GB，小于 8 MiB 不镜像，开关 `webDavZipMirror` 默认开。**C** 直解模式下跳过 JXL 的 `ensureCoilReady` JPEG 编码落盘（`resolvePagePath` 直解时本就忽略该 jpg，纯属 CPU 浪费，`persistTo=primary` 时甚至覆盖原文件），直解关时保留预转换。新增 3 个设置项。`versionCode` 52、`versionName` 1.0.3-tv |
| 25 | **JXL 按屏幕分辨率直解 + 消除 Java 逐像素循环** | 1.0.3 镜像解决 I/O 后用户实测翻页仍慢，确认瓶颈在解码。用户曾提「minSdk 13 + 硬件解码 + 只出 32 位」，经核实否决：Android 系统全版本无 JXL 硬解（官方 ImageDecoder/MediaCodec 格式列表无 JXL），minSdk 13 无助于 JXL；32 位禁用部分 native 直解路径且内存更紧。改为软解优化：`jxl_decode.rs` 新增 `decode_jxl_argb8`，JXL 用解码器 2 幂降采样后再 box area 缩放**精确到屏幕物理长边**（不再固定 3000 上限），同一次遍历把 RGBA 打包成 BGRA（小端 ARGB_8888 内存序）；JNI `decodeJxlToArgb8` → Kotlin `decodeJxlSdrBitmap` 用 `Bitmap.copyPixelsFromBuffer` 一次填充，删除 2400 万次 Java 逐像素循环与 IntArray 分配。解码耗时与内存近似按像素数下降，大图收益最大。旧 `decodeJxlToRgba` 保留给 HdrConvertCache warmup。两 ABI 均含新符号，minSdk 仍 28。`versionCode` 53、`versionName` 1.0.4-tv |
| 26 | **修颜色偏蓝 + 解码分辨率上限 + 扩大预取 + 解码结果落盘缓存** | 用户实测 1.0.4 图片偏蓝且翻页仍慢（「两页一组前后页快，再往下等待长」）。**颜色 bug**：`copyPixelsFromBuffer(ByteBuffer.wrap(bgra))` 中 ByteBuffer 默认 BIG_ENDIAN，把 `[B,G,R,A]` 字节错读导致红蓝错位；改为 `.order(LITTLE_ENDIAN).asIntBuffer()` 还原标准 0xAARRGGBB（与旧版 setPixels 一致），仍一次 bulk copy、无逐像素循环。**分辨率上限**：新增 `TV_JXL_MAX_EDGE=1920`，4K 屏不再按 3840 软解，像素数降约 4 倍。**扩大预取**：`preloadImage`/`readerDecodeAhead` 默认 3→5 并换 key 确保老用户生效。**落盘缓存**：新增 `image/hdr/JxlDecodeDiskCache.kt`，解码后的 BGRA 字节按 `sha256(路径\|size\|edge\|ver)` 落盘，翻页命中直接读字节跳软解，回翻/重开/位图被逐出时受益；只缓存 PathSource（WebDAV/SMB zip 页），RAM 页跳过；1.5 GiB LRU 按 mtime 淘汰；内存不增加（load 只分配一份 w*h*4，save 异步）。`versionCode` 54、`versionName` 1.0.5-tv（**此版有闪退 bug，勿用**） |
| 27 | **修打开图片闪退** | 1.0.5 修颜色时改用 `copyPixelsFromBuffer(asIntBuffer())`，`asIntBuffer()` 是 ByteBuffer 视图、非 direct 且无 backing `int[]`（`hasArray()=false`），Android 9 native `copyPixelsFromBuffer` 取无效指针 → SIGSEGV 进程崩溃（Java catch 抓不住）。改回 `setPixels(int[])`：`asIntBuffer().get(intArray)` 批量拷贝还原 0xAARRGGBB（颜色仍正确、无逐像素循环）+ 真 int[] 供 native 安全读取。因多了 `IntArray` 分配，预取从 5 回退 4（key 改名生效），降内存峰值。`versionCode` 55、`versionName` 1.0.6-tv |
| 28 | **修复落盘缓存从未生效 + 后台预解码落盘** | 用户反馈颜色/首页正常但连续播放仍慢。根因：TV 默认 `disableReaderNetworkCache=true` 且 `wantsDisk(JXL)=false` → WebDAV zip 内 JXL 页一直走 RAM（`ByteBufferSource`），而落盘缓存只认 `PathSource` → 1.0.5 引入的落盘缓存**从未写入**。修复：新增 `jxlNeedsDisk(index)=readerLibDirectBitmap && ext==jxl`，在 `prefetchPages`/`skipDisk`/`scheduleWarmup` 三处让 JXL 页走磁盘；JXL 原始字节不再常驻 RAM，TV 内存反降。新增 `LibDirectDecode.precacheJxlPage(path)`：解压落盘后由 `scheduleWarmup` 调起，`heavyDecodeGate(parallel=false)` 与前台严格串行、不抢 CPU，软解成 BGRA 同步落盘；命中跳过现场软解。`preloadImage` 4→5（换 key）。`versionCode` 56、`versionName` 1.0.7-tv |
| 29 | **落盘缓存改 JPEG + 打开漫画批量预热前 16 页 + 并发解码默认 1** | 用户 1.0.7 实测有改善，选「批量预热 + JPEG 落盘」（画质/分辨率不动）。**JPEG 落盘**：`JxlDecodeDiskCache` 升 `VERSION=2`、换目录 `jxl_decode_cache_v2`，解码后 `compress(JPEG,95)` 落盘（10 MiB→约 0.4 MiB/页，体积降约 25 倍），命中走 `BitmapFactory.decodeByteArray` 省掉 int[] 分配与软解；现场解码复用已构造 bitmap 落盘（`saveBitmapAsync`）。**批量预热**：新增 `StreamArchivePageLoader.scheduleOpeningWarmup()`，首次导航启动独立 Job（不受 `cancelOutside` 影响）逐页 extract+预解码前 16 页，页间 `yield()`、共用独占解码锁，不抢前台/不加内存；断线重连后重预热、关闭时取消并 join。**并发解码默认 1**：`heavyDecode` 换 key `heavy_decode_serial` 默认 1（老用户升级生效），前台解码严格串行降内存峰值。`versionCode` 57、`versionName` 1.0.8-tv |
| 30 | **WebDAV 镜像尾部优先 + 分段并行下载（大包提速）** | 用户 2026-12-03 问「大包是否有限制、>500MB 感觉慢」，确认无阅读大小硬限制（100/128MB 仅下载确认、64MB 单页/目录上限、2GB 镜像配额），慢因镜像从头单 GET 而 ZIP 目录在尾部。改 `WebDavMirrorCache.MirrorEntry`：单一水位线→**已下载区间集合**（`CopyOnWriteArrayList<Pair>` + 合并相邻区间），`readAt` 按区间命中本地、未命中回退 Range（非阻塞）。新增 `WebDavClient.downloadMirroredRange(start,end)`（校验 206/Content-Range、offset=0 容 200、按 want 限长防覆盖其它段）。`downloadSegmented()` 用 `coroutineScope{async}` 并行下 **tail 段(EOCD+CD，优先)→head 段(首页)→middle 按 `webDavDownloadSlots`(2–8) 切片**，`downloadGate()` 限并发；边下边 `markRange`，尾段完成即让目录读取命中本地→首页更快。server 拒 Range 则降级单条顺序 GET。不增 TV 内存（每段 256KiB buffer、≤8 并发），磁盘仍是同一镜像文件走 2GB LRU。`versionCode` 58、`versionName` 1.0.9-tv |
| 31 | **TV 界面放大 + 遥控器操作完整适配（底层逻辑零改动）** | 用户反馈「显示元素太小看不清、操作逻辑要适配遥控器」，参考 TV 文件管理器的大图标/焦点高亮风格，**仅改 UI 展示层与输入处理层，解码/缓存/网络/文件逻辑一律不动**。① **文字放大**：`EhTheme` 此前未传 `typography`，全项目用 M3 默认（正文约 12sp）；新增 `TvTypography`（每个 TextStyle 的 fontSize+lineHeight ×1.4）注入 `MaterialTheme`，所有 `typography.*` 消费者统一放大，无需改每个调用点。② **卡片/图标放大**：封面网格默认 `GRID_CELL_DEFAULT_DP` 100→160 并加 TV 下限 160dp（老用户也生效）、Browse 网格 `Adaptive(140→200dp)`、收藏卡高度 120→160dp、列表缩略图默认 40→56、内联星标 18→24sp、文件浏览器图标 20/32→28/44dp、阅读器叠层元数据 16/22→20/26sp、页码徽章放大。③ **焦点可见**：`TvFocusableItem` 原为死代码，新增 `Modifier.tvFocusRing()`（4dp 边框+12% 主色背景高亮，不新增焦点节点），追加到 Library/Browse 网格卡片；`TvInitialFocus` 初始抢焦点延迟 300→600ms 避免与阅读器/搜索框争焦点。④ **遥控器操作**：`KeyEventHandler` 新增 `pageKeysEnabled` 门控——菜单可见时方向键不再翻页、交还 Compose 焦点系统，可移动到按钮/滑块；绑定 `Enter`/`NumPadEnter`（菜单隐藏时开菜单、可见时让焦点按钮响应）与 `Menu`（始终切换）键呼出/收起菜单；菜单关闭时 `LaunchedEffect` 把焦点还给阅读页根框恢复翻页。保留左右/上下/PageUpDown/音量键翻页与换本逻辑。设置页 UI 不改动。`versionCode` 59、`versionName` 1.1.0-tv |
| 32 | **修复文件夹内 zip/图片文件遥控器选中不变色（原版即有的问题）** | 用户反馈「文件夹中有多个 zip 压缩包，遥控器选中的当前文件本应变色显示选中态，但不变色，看不出选中的是哪个」。根因三条：① zip 文件条目从未接入焦点高亮——列表行 `BrowseFolderListItem`、网格卡片 `BrowseGridCellCard`、无卡片帧 `CaptionBelowGridFrame` 均无 `tvFocusRing()`；② 唯一接入的三处（目录网格、Library 网格）旧 `tvFocusRing` 把 background/border 画在内容**下层**，被卡片自身不透明 `containerColor` 覆盖，等于白画；③ 代码里的 `secondaryContainer` 变色只在**多选模式**（长按进入）生效，D-pad 焦点不走该分支。修复：重写 `Modifier.tvFocusRing()` 改用 `drawWithContent` 在**内容之上**画 20% 主色高亮块 + 4dp 主色描边（卡片底色盖不住），焦点判定 `isFocused || hasFocus` 兼容不可聚焦容器；接入 `BrowseFolderListItem`(列表全部行)、`BrowseGridCellCard`(gridCards=true)、`CaptionBelowGridFrame`(gridCards=false，补 import)。设置页与其他逻辑不动。`versionCode` 60、`versionName` 1.1.1-tv |
| 33 | **JXL 显示速度优化（三项，底层架构与内存上限不变）** | 用户确认「按前面方向改」。基于对 JXL 慢的根因分析（TV 无硬解只能 Rust 软解为架构决定；慢主要来自多遍拷贝 + 串行门控 + 预热抢锁），做三项低风险优化：① **缓存命中免锁**：`LibDirectDecode.decode()` 进独占 `heavyDecodeGate` 之前，对已知 JXL route 的 PathSource 先查 `JxlDecodeDiskCache`（命中即 BitmapFactory 返回）。此前连缓存命中也要排队等独占软解锁；命中路径无 native scratch/F16，免锁安全（缓存只写 SDR，gain map 从不入缓存）。② **预热让锁 + 可取消**：`DecodeConcurrencyGate` 新增 `tryRunExclusive`（`Mutex.tryLock`，锁忙立即返回 null 不排队）；`precacheJxlPage` 改用它——预热是优化，跳过仅损失一次缓存命中，绝不阻塞前台翻页。opening 16 页预热新增 `warmupWindowPages` 读窗口快照，翻过的页 break 停止，不再为无人看的窗口烧 CPU/IO。③ **RGBA→BGRA 单遍**：jxl-rs 原生支持 `JxlColorType::Bgra`（save.rs 对 Bgra swap 通道 0/2 输出 B,G,R,A），新增 `jxl_rs_set_format_bgra` 让解码器直接输出 BGRA，`decode_jxl_argb8` 删掉第二遍全图 RGBA→BGRA 交换与双缓冲（不缩放时零后处理直接返回；缩放时从 BGRA 采样直出 B,G,R,A）。**颜色正确性实证**：用官方 `bicycles.jxl`（646144 像素、631739 个 R≠B 彩色像素）逐字节断言 Bgra == Rgba 交换 R/B，零不匹配，排除偏蓝复发；并修正 `sample_bytes=1`（U8 每采样 1 字节，误设 4 会导致 buffer 校验失败解码全废）。设置页不变，不增加 TV 内存。`versionCode` 61、`versionName` 1.1.2-tv |
| 34 | **JXL 预热提速（不增内存/不降画质）** | 用户先选「只做扩大预热」、再选「持续滚动预热」。分析：JXL 连续翻页速度取决于「翻到时软解缓存是否已落盘」——命中读 JPEG 几十 ms，未命中现场软解几百 ms；降采样已做，故只优化预热。① 首屏预热 16→40 页。② 首屏预热批次改为跟随阅读窗口：翻过的页跳过、前方页继续预热，不再一翻页就整批中断（旧逻辑 `index !in 窗口 → break` 导致越翻越冷）。③ 新增持续滚动预热：按阅读方向把前方 30 页提前软解落盘，每次翻页重排、已缓存页快速跳过、逐页让锁不阻塞前台。decode 内核/分辨率/内存上限零改动。`versionCode` 62、`versionName` 1.1.3-tv |
| 35 | **WebDAV 大包提速（>500MB 10 秒一张）** | 用户反馈：纯顺序读、无随机跳，包越大越慢。根因是镜像整包下载与前台翻页读页共用 downloadGate（4 permit），大包镜像长期占满闸门，前台 Range GET 排队。A：新增镜像专用 mirrorGate(2)，镜像下载不再占前台槽；D：中段改 4MB 小块从文件头顺序下载，镜像前沿跟随顺序翻页、热页先落盘。不改解码/内存/画质。`versionCode` 63、`versionName` 1.1.4-tv |
| 36 | **诊断版 ReadTrace（定位大包慢在哪）** | 1.1.4 实测无改善，用户要求加打开状态记录。确认设置-高级-导出日志会把 crash 目录文件打包：`ReadTrace` 写 `crash/read-trace.log`（append-only、2MB 封顶、线程安全）。埋点：PAGE 单页端到端、RANGE 前台 GET 的等闸门/网络耗时拆分、MIRROR MISS 回退网络、MIRROR_DL 镜像段耗时、DECODE 缓存命中 vs 软解、JXL_WARM 预热软解。无功能优化。`versionCode` 64、`versionName` 1.1.5-tv |
| 37 | **诊断版日志改到公共目录（adb 可拉）** | 1.1.5 的导出页在电视上打不开、adb 也读不到 `Android/data/<pkg>/`。环境 targetSdk 37 强制分区存储且无存储写权限，故改走 MediaStore：日志写到公共 `Download/localviewer-read-trace.log`（应用写自己 MediaStore 行无需权限），`openOutputStream("wa")` 追加、每 128 行查 SIZE 超 2MB 截断。埋点 tag 不变，主链路零改动。`versionCode` 65、`versionName` 1.1.6-tv |
| 38 | **JXL 降采样提速测试版（长边 960）** | 用户发来 read-trace 日志：685MB 包 JXL 软解一张中位 10s/最大 16.7s，等解码门 9.4s，而网络仅 271ms、解压几百 ms——真凶是 jxl-rs 全分辨率软解的 TV 弱 CPU 算力。铁证：525x790 小图仅 1.6s。jxl-rs 只能 2 的幂降采样，1920→1280/1600 无效（仍全解再缩），故长边上限 1920→960 触发 1/2 降采样、软解像素量降 4 倍（预估 2-4s/张）。仅改 TV_JXL_MAX_EDGE，前台/预热缓存 key 自动一致。清晰度略降，测试版待实测。`versionCode` 66、`versionName` 1.1.7-tv |
| 39 | **关预热测试版（验证等门瓶颈）** | 1.1.7 第二轮日志：edge=960 生效但预热软解仍 8.8s（降采样未减 codestream 解码量）、现场 decode 仅 13ms 却等门 7-20s——瓶颈转为预热与前台抢独占解码门。加 JXL_WARMUP_ENABLED=false 一次关掉首屏/滚动/单页三条预热路径，验证关预热后等门是否消失；冷页仍现场软解一次。保留 960 与日志。另记录：arm64 比 armv7 快是因 NEON 寄存器翻倍(32 vs 16)+64 位运算+大缓冲分配；JXL 无法硬件解码，Android 无 JXL codec。`versionCode` 67、`versionName` 1.1.8-tv |
| 40 | **关键修复：Rust/JXL 解码库 debug→release 编译** | 用户选 B（换更快解码），探查发现更深元凶：所有历史 APK 的 Rust 库都是 cargo debug 未优化编译（ninja 命令无 --release、产物在 debug/、libehviewer_rust.a 236MB），Cargo.toml 的 lto=true/codegen-units=1/strip 从未生效——这才是软解 10s 的主因（未优化 Rust 比 release 慢 3-10 倍）。给 corrosion_import_crate 加 PROFILE release，Debug APK 也用 release profile 编 Rust。libehviewer_rust.a 236M→14M、APK 内 libehviewer.so 23M→4.5M、APK 58M→40M，优化全部生效。不动解码算法。保留 960+关预热。`versionCode` 68、`versionName` 1.1.9-tv |
| 41 | **采样率提高：JXL 长边 960→1920 恢复全分辨率画质** | 用户实测 1.1.9 后速度已没问题（read-trace.log：JXL 软解 `decode` 降到 223–453ms/张，均值约 350ms；解码门 `gate` 1–6ms、等门 `waitLock` 稳定后 0ms，真凶 release 编译修复已被日志证实），主动要求提高采样率换画质。960 是 1.1.7 在「debug 10s/张」时代为触发 jxl-rs 1/2 降采样定的妥协值；release 后已有充足余量。因 jxl-rs 只能 2 的幂降采样、任何 >960 的长边都会退化为全 1920 解码再 box-scale（成本相同但 1920 画质最好），用户选「1920 全分辨率」。`TV_JXL_MAX_EDGE` 960→1920，前台/预热缓存 key 自动一致，仅此一处常量改动；解码内核/闸门/内存上限零改动。预计约 1–1.5s/张，待实测。`versionCode` 69、`versionName` 1.2.0-tv |
| 42 | **移除 JXL 解码结果落盘缓存（速度达标后简化）** | 1.2.0 实测（read-trace log 5）全分辨率软解仅 503–927ms/张、相邻翻页间隔约 4.7s、等门全 1ms、零 CACHE-HIT——落盘缓存「避免翻页等软解」的初衷已失效，只剩回翻/重开秒开一点收益，却要持续付 1.5GiB 磁盘 + 每页 JPEG q95 编码写盘的 CPU。用户是纯顺序阅读、回翻极少，选「彻底砍掉」。删除：① `JxlDecodeDiskCache.kt` 整个文件；② `LibDirectDecode.decode()` 的 CACHE-HIT fast-path、`decodeJxlSdrBitmap()` 的 load 块与 `saveBitmapAsync`、只服务落盘的 `precacheJxlPage()` 整个函数；③ `StreamArchivePageLoader` 三处 precache 调用改为 no-op 空桩（保留调度框架与状态变量，改动面最小）。**保留**：`jxlNeedsDisk` 让 JXL 页走磁盘以省 TV 内存（与落盘缓存无关）、解码内核/闸门/1920 分辨率/ReadTrace 诊断埋点全不动。收益：省 1.5GiB 磁盘与每页编码写盘 CPU、代码更干净；代价：回翻/重开需重新软解 0.5–0.9s（顺序阅读几乎无感）。`versionCode` 70、`versionName` 1.3.0-tv |
| 43 | **ReadTrace 日志加总开关、默认关闭（保留代码便于后续调试）** | 用户看 log 6 确认去落后速度基本不受影响，要求 log 记录代码先不删、加开关关闭以便后续调试。`ReadTrace.kt` 新增编译期常量 `ENABLED=false`，`e()` 开头 `if (!ENABLED) return` 短路——9 处埋点调用点原样保留、一处开关即可恢复；关闭时不查 MediaStore、不建文件、不写盘，TV 上零诊断开销。日志代码（公共 Download 写入、2MB 封顶、PAGE/RANGE/MIRROR/DECODE 埋点）全部保留，后续要抓日志只需把 `ENABLED` 改 true 重编译。其余解码/缓存/网络逻辑零改动。`versionCode` 71、`versionName` 1.3.1-tv |

---

## 二、编译

环境要求：JDK 25、Gradle 9.8、Android SDK（platform/build-tools 37、NDK 29、CMake 3.22.1）、Rust nightly（`rust-toolchain.toml` 指定版本）。

仓库已内置全部离线依赖，无需联网拉取 git 依赖即可编译：

```bash
./gradlew assembleDefaultDebug
```

产物位于 `app/build/outputs/apk/default/debug/`，按 ABI 分为 `arm64-v8a` 与 `armeabi-v7a` 两个 APK。

关键配置文件：
- `app/build.gradle.kts` —— ABI、minSdk、JXL encoder 开关
- `app/src/main/cpp/CMakeLists.txt` —— HDR 开关、离线依赖路径、nettle 配置
- `app/src/main/rust/Cargo.toml` / `Cargo.lock` —— Rust 依赖与 feature
- `app/src/main/rust/.cargo/config.toml` —— crates.io 镜像

---

## 三、已知限制

- JXL 以 **标准 SDR 画质**显示，**不支持 HDR 高动态范围**效果（普通 JXL 照片不受影响）。
- 上游支持的 **JXR / AVIF / Raw / HEVC 等其他格式暂不支持**（走 stub，无法解码）。
- 本分支针对 Android 9 TV 场景做了精简，**未做上游全部功能的回归测试**。

---

## 四、下载

编译好的两个 APK 在本仓库的 [Releases](../../releases) 页面：

- `arm64-v8a`：64 位 TV 盒子（主流）
- `armeabi-v7a`：32 位老款 TV 盒子

两者均为 debug 构建（可直接安装，体积偏大），签名一致，可直接覆盖安装。
