# LocalViewer Android 9 TV 版 — 项目交接文档

> 本文件用于把对话中的关键上下文固化下来，供新会话/新接手者快速恢复。
> 详细改动流水见 [README-TV.md](README-TV.md)（22 条改动表）。本文件讲「为什么」和「怎么接着做」。

---

## 1. 项目背景

- **来源**： forks 自 GitHub `zmz125000/localviewer`（上游原版要求较新 Android）。本仓库 `lbenw126/localviewer-tv` 是面向 **Android 9.0 / API 28 电视盒** 的定制版。
- **目标设备**：Android 9 TV 盒（弱 CPU、小内存），用遥控器 D-pad 操作；用户也在手机上测试。
- **两个 ABI**：`arm64-v8a`（主流 64 位）、`armeabi-v7a`（老款 32 位），各自单独打包，同为 debug 签名，可覆盖安装。
- **用户偏好（重要）**：改完先上传光鸭；每次改动递增版本号；追求速度但担心 OOM/闪退；问题现象会发截图。

---

## 2. 当前交付基线

| 项 | 值 |
|---|---|
| versionName（用户可见） | **1.3.1-tv** |
| versionCode（内部） | **71** |
| RAW_VERSION_NAME | `1.14.1`（固定上游基准，用于更新检查，避免误下载不兼容原版 APK） |
| 最新 APK | `/workspace/LocalViewer-TV-v1.1.9-relrust-arm64-v8a.apk` / `...-armeabi-v7a.apk`（**关键修复**：Rust 库从 debug 改 release 编译，lto/strip 生效，libehviewer.so 23M→4.5M；含 960 降采样 + 关预热） |
| 大小 | arm64 约 57 MB / armeabi 约 48 MB（R8 压缩） |
| 光鸭状态 | 1.0.2 在 `myprom/LocalViewer-TV-Android9/1.0.2/`；1.0.3 在 `.../1.0.3/`；1.0.4 在 `.../1.0.4/`；1.0.5 在 `.../1.0.5/`（有闪退 bug，勿用）；1.0.6 在 `.../1.0.6/`；1.0.7 在 `.../1.0.7/`；1.0.8 在 `.../1.0.8/`；1.0.9 在 `.../1.0.9/`（两个 ABI 已上传，2026-12-03 11:58）；源码包 `LocalViewer-TV-v1.0.9-tv-source.zip` 也在 `.../1.0.9/`（2026-12-06）；1.1.0 在 `.../1.1.0/`（两个 ABI 已上传，2026-12-07 09:02）；1.1.1 在 `.../1.1.1/`（两个 ABI 已上传，2026-12-07 14:24）；1.1.2 在 `.../1.1.2/`（两个 ABI 已上传，2026-12-07 15:28）；1.1.3 在 `.../1.1.3/`（两个 ABI 已上传，2026-12-07 20:56；目录 ID `1977020524114190418`）；1.1.4 在 `.../1.1.4/`（两个 ABI 已上传，2026-12-07 21:32；目录 ID `1977029949096972322`）；1.1.5 诊断版在 `.../1.1.5/`（两个 ABI 已上传，2026-12-07 22:54；目录 ID `1977050913826402392`）；1.1.6 诊断版在 `.../1.1.6/`（两个 ABI 已上传，2026-12-07 23:44；目录 ID `1977063431479205890`）；1.1.7 在 `.../1.1.7/`（两个 ABI 已上传，2026-12-08 00:50；目录 ID `1977080044358201381`）；1.1.8 在 `.../1.1.8/`（两个 ABI 已上传，2026-12-08 01:21；目录 ID `1977087765413359703`）；1.1.9 在 `.../1.1.9/`（两个 ABI 已上传，2026-12-08 01:43；目录 ID `1977093333733597267`）；1.2.0 在 `.../1.2.0/`（两个 ABI 已上传，2026-12-08 02:18；目录 ID `1977102253638262825`）；1.3.0 在 `.../1.3.0/`（两个 ABI 已上传，2026-12-08 02:38；目录 ID `1977107112152244255`）；1.3.1 在 `.../1.3.1/`（两个 ABI 已上传，2026-12-08 06:53；目录 ID `1977171105655033864`） |

**版本号规则（用户 2026-12-02 明确要求）**：从 `1.0.1` 起启用独立编号体系，后续依次 `1.0.2`、`1.0.3`……不再跟随上游 1.14.x，避免与别人作品混淆。`versionName` 是对外编号；`versionCode` 必须单调递增以保证覆盖安装（不能重置为 1），当前 68。

历史版本对照：1.14.6-tv(c46) → 1.14.7 → 1.15.0-tv(c48, 预转换) → 1.16.0-tv(c49, 直解) → 1.0.1-tv(c50, 新编号起点) → 1.0.2-tv(c51, GitHub 干净起点) → 1.0.3-tv(c52, WebDAV zip 磁盘镜像加速) → 1.0.4-tv(c53, JXL 按屏幕分辨率直解 + 消除 Java 逐像素循环) → 1.0.5-tv(c54, 修颜色偏蓝 + 分辨率上限 1920 + 预取 5 + 落盘缓存【**闪退，废弃**】) → 1.0.6-tv(c55, 修 1.0.5 打开图片闪退：setPixels 替代 asIntBuffer 直灌 + 预取回退 4) → 1.0.7-tv(c56, 修复落盘缓存从未生效：JXL 页改走磁盘 + 后台预解码落盘 + 预取谨慎加到 5) → 1.0.8-tv(c57, 落盘缓存改 JPEG 体积降 25 倍 + 打开漫画一次性批量预热前 16 页 + 并发解码默认 1) → 1.0.9-tv(c58, WebDAV 镜像改尾部优先 + 分段并行下载：ZIP 目录/首页先落盘，大包填满更快) → 1.1.0-tv(c59, TV 界面放大 1.4 倍 + 网格/图标放大 + 遥控器焦点与 Enter/Menu 键完整适配，底层逻辑零改动) → 1.1.1-tv(c60, 修复文件夹内 zip/图片文件遥控器选中不变色) → 1.1.2-tv(c61, JXL 三项优化：缓存命中免锁 + 预热让锁可取消 + 解码直出 BGRA 单遍；颜色经官方图逐字节实证) → 1.1.3-tv(c62, JXL 提速：首屏预热 16→40 页 + 预热批次跟随阅读窗口不再一翻就断 + 新增持续滚动预热前方 30 页；不增内存/不降画质/只增磁盘) → 1.1.4-tv(c63, WebDAV 大包提速：镜像下载与前台读页闸门分离 + 中段改 4MB 小块从文件头顺序下载；解决 500MB+ 包 10 秒一张，纯顺序读场景) → 1.1.5-tv(c64, 诊断版：ReadTrace 写 crash/read-trace.log，经设置-高级-导出日志打包，定位大包翻页各阶段耗时；无功能优化) → 1.1.6-tv(c65, 诊断版修正：日志改经 MediaStore 写到公共 Download/localviewer-read-trace.log，adb 可直接拉；电视打不开导出页 + Android 11+ adb 读不到 Android/data；无功能优化) → 1.1.7-tv(c66, JXL 提速实测：read-trace 证实软解 10-17s/张是真凶、网络仅 271ms；jxl-rs 只能 2 的幂降采样，长边上限 1920→960 触发 1/2 降采样，软解像素量降 4 倍，预估 2-4s/张；清晰度略降，测试版) → 1.1.8-tv(c67, 关预热测试版：关预热后 gate 从 7-20s 降到 1-3ms，排队消失；但软解仍 9.6s/张、预热软解 0 条——确认瓶颈是 jxl-rs 软解本身，edge=960 仅降 12%) → 1.1.9-tv(c68, 关键修复：查 CMake ninja 命令发现所有历史 APK 的 Rust/JXL 解码库都是 cargo debug 未优化编译（输出到 debug/、无 --release、lto/strip 从未生效）。给 corrosion_import_crate 加 PROFILE release，Debug APK 也用 release profile 编 Rust；libehviewer_rust.a 236M→14M、APK 内 libehviewer.so 23M→4.5M、APK 58M→40M。日志证实提速生效：软解 223-453ms/张、等门 1-6ms) → 1.2.0-tv(c69, 速度已达标后按用户要求提高采样率换画质：TV_JXL_MAX_EDGE 960→1920 恢复全分辨率（jxl-rs 只能 2 幂降采样，>960 一律全解 1920 再缩，故直接取 1920 画质最优且成本相同）；解码内核/闸门/内存零改动，仅一常量；实测软解 503-927ms/张、翻页间隔 4.7s) → **1.3.0-tv(c70, 移除 JXL 解码结果落盘缓存：log5 证实落盘初衷已失效，纯顺序阅读下只剩回翻秒开一点收益却持续付 1.5GiB 磁盘+每页 JPEG 编码 CPU；删 JxlDecodeDiskCache.kt + LibDirectDecode 的 CACHE-HIT/load/save/precache + StreamArchivePageLoader 三处 precache 调用改 no-op；保留 jxlNeedsDisk 省内存逻辑、解码内核/闸门/1920/诊断埋点全不动) → **1.3.1-tv(c71, ReadTrace 日志加总开关默认关闭：ENABLED=false，e() 开头短路，9 处埋点调用点原样保留、一处开关即可恢复；关闭时不查 MediaStore/不建文件/不写盘零开销；日志代码全保留便于后续调试，其余逻辑零改动)**。

### 2.0g 1.1.2 JXL 显示速度三项优化（用户 2026-12-07 确认「按前面分析方向改」；架构与 TV 内存上限不变）
- **慢的根因（分析，已确认）**：架构决定项——TV 盒子无 JXL 硬解，jxl-rs 纯 CPU 软解（上游原版本也是软解，但走 C++ 直解一次到底；改版降 Android 9 后链路变长）。可优化项——每页多次全图拷贝/遍历、默认 `heavyDecode=1` 全局独占、连缓存命中也排队、16 页 opening 预热不可取消且用 `yield` 不释放锁抢当前页、RGBA→BGRA 第二遍全图 + 双缓冲。
- **① 缓存命中免锁**：`LibDirectDecode.decode()` 在 `withHeavyDecode` 之前，对 `knownRoute == Lib(Jxl)` 且 PathSource 先 `JxlDecodeDiskCache.keyFor/load/bitmapFromCached`，命中即 `return@withContext`（无 native scratch/F16，缓存只写 SDR 故命中无歧义）。
- **② 预热让锁 + 可取消**：`DecodeConcurrencyGate.kt` 新增 `tryRunExclusive`（`exclusive.tryLock()`，锁忙返回 null 不排队；拿到则持满 2 permit）；`precacheJxlPage` 改用它——预热是优化，跳过仅损失一次命中，绝不阻塞翻页。`StreamArchivePageLoader` 新增 `warmupWindowPages`（onNavigation 发布 `demand.sourcePages` 快照），opening warmup 循环遇 `index !in snapshot` 即 break，翻过的页不再预热。
- **③ BGRA 单遍**：jxl-rs 支持 `JxlColorType::Bgra`（`vendor/.../jxl/src/render/save.rs` 对 Bgra `channels.swap(0,2)` 输出 B,G,R,A）。`jxl_decode.rs` 新增 `jxl_rs_set_format_bgra`（注意 `decoder.sample_bytes=1`，U8 每采样 1 字节；误设 4 会让 jxl_rs_next 的 `pixel_size=plane_size*4` 校验失败、解码全废）。`decode_jxl_argb8` 改直出 BGRA：不缩放直接返回无后处理；缩放时从 BGRA 采样直出 B,G,R,A。彻底删掉第二遍全图交换与双缓冲。
- **颜色正确性实证**：临时集成测试用官方 `resources/test/conformance_test_images/bicycles.jxl`（646144 像素、631739 个 R≠B 彩色像素）逐字节断言 `Bgra == Rgba 交换 R/B`，**零不匹配**（测试文件已删，不留交付）。这排除了 v1.0.5 那种偏蓝复发。
- **编译注意**：同 2.0f，用 `/tmp/lv-tools/gradle-9.8.0` + `-Porg.gradle.java.installations.paths=/opt/jdk25`。本次完整重编 Rust 库，APK 带调试符号偏大（arm64 约 84MB），功能无影响。

### 2.0h 1.1.3 JXL 预热提速（用户 2026-12-07 选「只做扩大预热」→ 再选「持续滚动预热」；不增 TV 内存/不降画质/只增磁盘）
- **瓶颈判断**：JXL 页连续翻页速度 = 翻到时解码缓存是否已落盘。命中→BitmapFactory 读 JPEG 几十 ms；未命中→jxl-rs 现场软解 1920 长边几百 ms。降采样（jxl-rs 内建 2 幂 + 精确边 box 缩放，见 `jxl_decode.rs decode_jxl_argb8`）已做，故提速核心是「让软解发生在翻到之前」。
- **改动（仅 `StreamArchivePageLoader.kt`）**：① `OPENING_WARMUP_PAGES` 16→40。② opening warmup 循环原 `if (index !in demandSourcePagesSnapshot()) break`（翻一页整批停）改为跟随窗口：`windowStart>=count` 才 break，`index<windowStart` 跳过、前方页继续预热。③ 新增 `ROLLING_WARMUP_PAGES=30` + `rollingWarmupJob`：`onNavigation` 调 `scheduleRollingWarmup(demand)`，按 `demand.direction` 从可见窗口边缘往前 30 页，`extractToCache`+`precacheJxlPage`，逐页 yield、tryRunExclusive 让锁；已缓存页 precache 内部 has() 快速跳过，故每次翻页重启不重复劳动。close/onForeground/finally 三处取消该 job。
- **不在本次范围**：内存 Bitmap 缓存、2 页并行解码（都碰 TV 内存红线，用户未选）；降分辨率（用户排除）。
- **编译**：`bash /tmp/lv_build.sh` 成功（5m24s），versionCode 62 / versionName 1.1.3-tv。APK 58M/49M，已上传光鸭 `.../1.1.3/`。

### 2.0i 1.1.4 WebDAV 大包提速（用户反馈「>500MB 压缩包 10 秒一张图，包越大越慢，纯顺序读、无随机跳」）
- **根因（静态代码分析，非解码慢）**：`WebDavClient.downloadGate()`（前台页 Range GET 与整包镜像下载共用，默认 4 permit）。打开大包后 `WebDavMirrorCache.downloadSegmented()` 把整包切成若干大段并行下载、每段持有一个 downloadGate permit；500MB+ 包镜像下载持续数分钟，长期占满全部 4 个 permit → 前台翻页 `readAt` 未命中镜像时回退的 Range GET（`readRange` 同样 `downloadGate().withPermit`）只能排队等 permit → 10 秒一张。包越大镜像下载越久、闸门占用越满 → 越大越慢。之前 1.1.3 的 JXL 预热无效：预热读页字节同样抢这个闸门，和前台互相排队。
- **改动 A（闸门分离，核心）**：`WebDavClient.kt` 新增 `mirrorGate = Semaphore(2)`，把 `downloadMirrored`（顺序兜底，910 行）与 `downloadMirroredRange`（分段，974 行）从 `downloadGate()` 切到 `mirrorGate`；前台 `readRange`（1377 行）及 list/stat/文件下载仍用 `downloadGate()`。镜像下载最多占 2 个独立 permit，前台永远有自己的 4 个槽，翻页不再被后台下载拖住。
- **改动 D（顺序小块）**：`WebDavMirrorCache.downloadSegmented()` 中段策略从「按 `webDavDownloadSlots` 切 N 个大 slice 并行铺开」改为「尾部目录（EOCD+CD）先下，正文从 byte 0 起按 4MB 固定小块顺序 async」。纯顺序翻页 + ZIP 成员顺序布局 ⇒ 镜像已下载区间形成从头部推进的连续前沿，翻到的页恰好已落盘；配合 mirrorGate FIFO（仅 2 块在飞）不会有突发并发抢前台。并发下载数设置不再影响镜像（固定 2），只影响前台。
- **验证**：`bash /tmp/lv_build.sh` BUILD SUCCESSFUL（3m54s），versionCode 63 / versionName 1.1.4-tv，APK 58M/49M，aapt 核验版本正确。两个 ABI 已上传光鸭 `.../1.1.4/`（2026-12-07 21:32；目录 ID `1977029949096972322`；远端核对无误）。
- **待用户实测**：真机 TV 上 500MB+ WebDAV 压缩包连续翻页速度；若仍慢，需考虑抓 logcat 排查 WebDAV 服务器端限速（本次为静态分析，未排除服务端瓶颈）。
- **实测结果（2026-12-07 22:39）**：用户反馈 1.1.4 **没有改善**，要求加诊断记录看慢在哪 → 做 1.1.5 诊断版。

### 2.0j 1.1.5 诊断版（定位 WebDAV 大包翻页慢在哪；无功能优化）
- **用户诉求**：先不改优化逻辑，做记录文件记录打开状态；提出走「设置-高级-导出日志」导出。
- **导出通道确认**：`AdvancedScreen.dumplog()` 把 `AppConfig.externalCrashDir` 下**所有文件** + `logcat -d` 打包成 zip。故诊断日志写 `crash/read-trace.log` 即可随该导出带走，无需新增 UI。
- **新增 `util/ReadTrace.kt`**：append-only 写 `externalCrashDir/read-trace.log`；每行 `序号 +相对毫秒 [tag] 消息`；线程安全；超 2MB 保留最新 1.5MB 尾部截断；全程 runCatching 不影响主链路；额外 RAM 仅几个计数器。
- **埋点（tag → 含义）**：
  - `PAGE` idx/ext/waitLock/extract/total —— 单页从请求到解压落盘的端到端耗时（StreamArchivePageLoader.extractToCache）。
  - `RANGE` off/len/gate/net/got —— 前台每次 HTTP Range GET，明确拆出「等 downloadGate 闸门」vs「实际网络往返」耗时（WebDavClient.readRange）。
  - `MIRROR MISS` off/miss/local/netMs —— 镜像未覆盖、回退网络的字节区间与耗时（MirroredArchiveByteSource.readAt）。
  - `MIRROR START/REUSE/ALL` —— 镜像开始/复用本地完整镜像/全部下载完成及耗时。
  - `MIRROR_DL begin/done` —— 每段镜像下载区间与耗时。
  - `DECODE JXL CACHE-HIT` / `DECODE route/gate/decode` —— JXL 磁盘缓存命中 vs 现场软解 + 等解码门耗时（LibDirectDecode）。
  - `JXL_WARM` key/尺寸/edge/decode/save —— 预热软解与落盘耗时。
- **验证**：`bash /tmp/lv_build.sh` BUILD SUCCESSFUL（5m31s；首次因 AtomicLong 未 import 失败，已修）。versionCode 64 / versionName 1.1.5-tv，APK 58M/49M，两个 ABI 已上传光鸭 `.../1.1.5/`（2026-12-07 22:54；目录 ID `1977050913826402392`）。
- **用户操作指引**：装诊断版 → 复现慢速大包翻页 → 设置-高级-导出日志 → 把 zip 发回 → 从 `read-trace.log` 的 RANGE gate/net、MIRROR MISS、PAGE extract、DECODE decode 各阶段定位瓶颈。

### 2.0k 1.1.6 诊断版修正（日志改到公共 Download 目录）
- **用户反馈**：电视系统打不开「设置-高级-导出日志」页面；且 adb 拉取 `Android/data/<pkg>/files/crash/` 无权限（Android 11+ 分区存储限制）。
- **环境确认**：`targetSdk=37`（强制分区存储），Manifest 无 `WRITE_EXTERNAL_STORAGE` 权限 → 直接用 File 写公共目录不可行，须走 MediaStore。
- **改动**：仅改 `util/ReadTrace.kt` 的 `target()`/`e()`：用 `MediaStore.Downloads.getContentUri(VOLUME_EXTERNAL_PRIMARY)` 按 DISPLAY_NAME 查/建一行，写公共 `Download/localviewer-read-trace.log`；`ContentResolver.openOutputStream(uri, "wa")` 追加写，无需任何存储权限；每 128 行查一次 SIZE，超 2MB 以 `"wt"` 打开截断一次。埋点 tag 与 2.0j 完全一致，主链路零改动。
- **验证**：`bash /tmp/lv_build.sh` BUILD SUCCESSFUL（5m15s）。versionCode 65 / versionName 1.1.6-tv，APK 58M/49M，aapt 核验版本正确。两个 ABI 已上传光鸭 `.../1.1.6/`（2026-12-07 23:44；目录 ID `1977063431479205890`；远端核对无误）。
- **用户操作指引**：装 1.1.6 → 复现慢速大包翻页十几页 → `adb pull /sdcard/Download/localviewer-read-trace.log` → 发回日志。不再需要电视上的导出页面。

### 2.0l 1.1.7 JXL 提速（read-trace 定位真凶 → 降采样 960，测试版）
- **日志分析（用户提供 read-trace.log，685MB 包）**：JXL 软解一张中位 **10024ms**、最大 16684ms；等解码门 gate 中位 9355ms；网络 RANGE 中位仅 271ms；解压 extract 几百 ms。铁证：`525x790` 小图软解 1641ms vs `1920x1280` 10-16s——耗时随像素量线性，纯 TV 弱 CPU 软解瓶颈。之前所有预热/闸门优化在此量级软解面前失效（预热一张也要 10+s，追不上翻页；且与前台抢同一把解码锁）。
- **关键技术约束**：jxl-rs 只能 2 的幂降采样。长边 1920→1280/1600 无效（仍全解 1920 再 box 缩放）；必须 ≤960 才触发内建 1/2 降采样（`decode_jxl_argb8` 的 factor）。960 放大到 1920 电视屏清晰度略降。
- **改动**：仅 `LibDirectDecode.kt` 的 `TV_JXL_MAX_EDGE` 1920→960（含注释说明实测依据）。前台解码与预热均经 `jxlScreenEdge()` 取该值，缓存 key 自动一致；旧 1920 缓存失效重落 960 缓存（预期）。用户选「先 A 测试速度」。
- **验证**：`bash /tmp/lv_build.sh` BUILD SUCCESSFUL（5m32s）。versionCode 66 / versionName 1.1.7-tv，APK 58M/49M，aapt 核验版本正确。两个 ABI 已上传光鸭 `.../1.1.7/`（2026-12-08 00:50；目录 ID `1977080044358201381`；远端核对无误）。
- **待用户实测**：软解是否降到 2-4s/张、清晰度是否可接受。若嫌糊，下一步可做 C（960 快显 + 后台 1920 补清）。
- **实测反馈（第二轮 read-trace）**：用户报「速度似乎有改善」。日志显示 `edge=960` 全部生效（输出 960x640），但预热软解 JXL_WARM 中位仍 **8820ms**（仅降 12%，jxl-rs 的 downsample 未真正减少 codestream 解码量，省的是内存/缩放不是 CPU）；关键反转：现场 `route=Lib` 的 `decode` 仅 **8-20ms**（缓存命中读盘），但 `gate`（等解码门）中位 **7272ms**、最大 20184ms。明文 `CACHE-HIT=0` 说明免锁快路径（要求 `knownRoute==Jxl && src is PathSource`）未命中，缓存命中实际发生在门内 `decodeUnlocked`——即命中也要排队等门。根因：后台预热每次软解 8.8s 全程独占 heavy-decode 门，前台命中缓存也被堵在门后。

### 2.0m 1.1.8 关预热测试版（验证瓶颈是否为预热抢解码门）
- **用户决策**：先做 B（关掉预热）试一下，再讨论高分辨率解码能否转 JPEG 走硬件解码。
- **技术结论（硬件解码问题）**：现有 `JxlDecodeDiskCache` 已是「JXL 软解一次→存 JPEG→后续读盘」；标准 Android 解 JPEG 走软件 skia/libjpeg（有 SIMD 优化故快），非专用硬件；Android MediaCodec 不支持 JXL，首次软解无法硬件加速。唯一能用硬件/换格式的正解是在源头离线把 JXL 转 JPEG（改数据源，非 App 内）。
- **64 位版本明显更快的原因（用户实测现象）**：jxl-rs 软解是计算密集型；arm64 有 32 个 128 位 NEON 寄存器（armv7 仅 16 个），SIMD 中间量更多留在寄存器、减少内存吞吐；64 位整数/地址运算少几条指令；66MB F16 大缓冲区在 64 位地址空间分配更高效；32 位在 64 位 CPU 上跑 AArch32 兼容态。结论：电视务必装 arm64-v8a。
- **改动**：`StreamArchivePageLoader.kt` 新增总开关 `JXL_WARMUP_ENABLED=false`，在 `scheduleOpeningWarmup`/`scheduleRollingWarmup`/`scheduleWarmup` 三个入口 `return`，一次关掉首屏/滚动/单页三条预热路径。保留 960 降采样、ReadTrace 日志、解码内核零改动。预期：门里不再有后台 8.8s 软解长期占用，前台等门应从 7-20s 降到接近 0；代价是冷页首次翻到仍需现场软解一次（之后命中磁盘 JPEG）。
- **验证**：`bash /tmp/lv_build.sh` BUILD SUCCESSFUL（4m28s）。versionCode 67 / versionName 1.1.8-tv，APK 58M/49M，aapt 核验版本正确。两个 ABI 已上传光鸭 `.../1.1.8/`（2026-12-08 01:21；目录 ID `1977087765413359703`；远端核对无误）。
- **实测结果（第三轮日志）**：关预热完全验证判断——`gate` 中位从 7272ms 降到 **1ms**（最大 3ms），排队彻底消失；`JXL_WARM` 0 条确认预热关闭。但现场软解 `decode` 中位 **9629ms**（7.8~10.8s），页间隔仍约 10-12s；`MIRROR REUSE local complete size=685083952` 说明 685MB 镜像已完整落盘、排除网络。结论：瓶颈是 jxl-rs 软解本身，960 降采样几乎无效（8.8s vs 10s，downsample 未减 codestream 解码量）。
- **用户选 B（换更快解码实现）**：探查后发现更深元凶——所有 APK 的 Rust/JXL 库都是 cargo **debug 未优化**编译。

### 2.0n 1.1.9 关键修复：Rust 库 debug → release 编译
- **决定性发现**：查 `app/.cxx/Debug/*/arm64-v8a/build.ninja` 第 54/373 行，cargo 命令为 `cargo rustc --lib ...`（**无 `--release`**），产物路径 `.../cargo/rust_adcfb/aarch64-linux-android/**debug**/libehviewer_rust.a`（236MB）。`Cargo.toml` 的 `[profile.release] lto=true / codegen-units=1 / strip=true` 从未生效。CMakeLists 第 206/208 行的 `--release` 相关优化 flag 是 `$<$<NOT:$<CONFIG:Debug>>:...>`，而历史 APK 全用 `assembleDefaultDebug`，导致 Rust 侧一直是未优化 dev profile——这才是 jxl-rs 软解 10s 的最大嫌疑（未优化 Rust 常比 release 慢 3-10 倍）。
- **改动**：`app/src/main/cpp/CMakeLists.txt` 的 `corrosion_import_crate(...)` 加 `PROFILE release`，强制 Debug APK 也用 release profile 编 Rust。不动任何解码算法/参数。
- **生效证据**：`libehviewer_rust.a` 236MB→**14MB**；APK 内 `libehviewer.so` 23MB→**4.5MB**；APK 58MB→**40MB**。lto/strip/codegen-units 全部生效，坐实之前是未优化构建。
- **验证**：`bash /tmp/lv_build.sh` BUILD SUCCESSFUL（6m44s，Rust 全量 release 重编 + LTO）。versionCode 68 / versionName 1.1.9-tv，aapt 核验版本正确。两个 ABI 已上传光鸭 `.../1.1.9/`（2026-12-08 01:43；目录 ID `1977093333733597267`；远端核对无误）。
- **实测结论（用户 2026-12-08 发来 log (4)）**：release 修复确认生效——JXL 软解 `DECODE decode=` 223–453ms/张（均值约 350ms，对比此前 9.6–10s），解码门 `gate=` 1–6ms、等门 `waitLock=` 稳定后 0ms；剩余耗时主要是 WebDAV 网络波动（个别 `net=` 861/1940ms），解码不再是瓶颈。

### 2.0o 1.2.0 采样率提高：JXL 长边 960→1920 恢复全分辨率画质（用户实测速度达标后主动要求提画质）
- **背景**：1.1.9 日志证实 release 修复后软解仅约 350ms/张、等门归零，速度不再是问题。用户主动要求「把采样率提高试试」，选定「1920 全分辨率」。
- **技术权衡**：960 是 1.1.7 在「debug 10s/张」时代为触发 jxl-rs 1/2 降采样（1/4 像素）定的妥协值。但 jxl-rs 只能按 2 的幂降采样，目标长边只要 >960 就会退化为「全分辨率 1920 解码 + box-scale 到目标」，解码成本与直接取 1920 相同，而 1920 画质最好且正好匹配 1080p 大屏（此前 960 是被拉伸显示的）。1280/1600 属中间值，成本同 1920 但画质更低，性价比差。
- **改动**：`LibDirectDecode.kt` 唯一常量 `TV_JXL_MAX_EDGE` 960→1920（含注释更新）；`jxlScreenEdge()` 取 `min(屏幕长边,1920)`，前台/预热缓存 key 自动一致，无需改其它。解码内核/闸门/预热/内存上限零改动。预计约 1–1.5s/张（4 倍像素），待用户实测确认可接受。
- **验证**：Gradle `assembleDefaultDebug` BUILD SUCCESSFUL（5m02s，Rust 仍 `release profile [optimized]`）。versionCode 69 / versionName 1.2.0-tv，aapt 核验正确；APK arm64 40M / armv7 39M（维持 1.1.9 体积）。两个 ABI 已上传光鸭 `.../1.2.0/`（2026-12-08 02:18；目录 ID `1977102253638262825`；远端 batch_state=SUCCEEDED 核对无误）。

### 2.0p 1.3.0 移除 JXL 解码结果落盘缓存（速度达标后简化，用户选「彻底砍掉」）
- **依据**：1.2.0 的 read-trace log (5)——全分辨率软解 `decode` 503–927ms/张、相邻翻页间隔约 4.7s、等门 `gate` 全 1ms、**零 CACHE-HIT / 零 JXL_WARM**。落盘缓存当初为解决「翻页瞬间等软解」而生，该问题已被 1.1.9 release 编译修复彻底消除；预热也早已关（JXL_WARMUP_ENABLED=false）。落盘如今只剩回翻/重开秒开一点收益，却持续付 1.5GiB 磁盘 + 每页 JPEG q95 编码写盘 CPU。用户纯顺序阅读、回翻极少，选彻底删除。
- **删除**：① `image/hdr/JxlDecodeDiskCache.kt` 整文件；② `LibDirectDecode.decode()` 的 JXL CACHE-HIT fast-path、`decodeJxlSdrBitmap()` 的 cacheKey/load 块与末尾 `saveBitmapAsync`、只服务落盘的 `precacheJxlPage()` 整个函数；③ `StreamArchivePageLoader` 三处 `precacheJxlPage` 调用——因整条 warmup 链已被 `JXL_WARMUP_ENABLED=false` 短路，保守起见保留调度框架/状态变量，将 `scheduleOpeningWarmup`/`scheduleRollingWarmup`/`scheduleWarmup` 改为 no-op 空桩（改动面最小、编译最稳），并更新相关注释。
- **保留（关键）**：`jxlNeedsDisk` 让 JXL 页走磁盘页缓存以省 TV 内存（与落盘解码缓存无关，1.0.7 的胜利）；JXL 解码内核、独占门、1920 全分辨率、ReadTrace 诊断埋点（PAGE/RANGE/MIRROR/DECODE 等）全不动。
- **收益/代价**：省 1.5GiB 磁盘与每页编码写盘 CPU、代码更干净；回翻/重开需重新软解 0.5–0.9s（顺序阅读几乎无感）。
- **验证**：Gradle `assembleDefaultDebug` BUILD SUCCESSFUL（5m18s）。versionCode 70 / versionName 1.3.0-tv，aapt 核验正确；APK arm64 40M / armv7 39M（与 1.2.0 持平）。两个 ABI 已上传光鸭 `.../1.3.0/`（2026-12-08 02:38；目录 ID `1977107112152244255`；远端 batch_state=SUCCEEDED、文件名/大小核对无误）。
- **实测反馈（用户 log 6，2026-12-08）**：去落后速度基本不受影响。正向连续翻页软解 380–873ms、等门 0–2ms；回翻会重新软解（同一 file hash 出现多次、gate 偶有 300–690ms），但用户明确「基本不影响」，故不再恢复缓存。

### 2.0q 1.3.1 ReadTrace 日志加总开关、默认关闭（用户要求日志代码先留着、加开关便于后续调试）
- **背景**：log 6 确认去落后速度达标，用户要求 log 记录代码不要删，做个开关先关闭、方便后续调试。
- **改动**：`util/ReadTrace.kt` 新增编译期常量 `private const val ENABLED = false`，`e()` 开头 `if (!ENABLED) return` 短路。所有 9 处 `ReadTrace.e` 调用点原样保留、15 处 `now()`（仅取时钟）不动——后续要抓日志只需把 `ENABLED` 改 true 重编译，一处开关全恢复。
- **关闭态行为**：`e()` 立即返回，不查 MediaStore、不建/写文件、不查 SIZE，TV 上零诊断开销；旧的 `localviewer-read-trace.log` 文件仍留在用户 Download 目录（不影响使用，需要可手动删）。
- **保留**：ReadTrace 全部能力（MediaStore 公共 Download 写入、2MB 封顶截断、PAGE/RANGE/MIRROR/MIRROR_DL/DECODE/SESSION 埋点、线程安全追加）源码完整保留。
- **验证**：Gradle `assembleDefaultDebug` BUILD SUCCESSFUL（4m52s）。versionCode 71 / versionName 1.3.1-tv，aapt 核验正确；APK arm64 40M / armv7 39M。两个 ABI 已上传光鸭 `.../1.3.1/`（2026-12-08 06:53；目录 ID `1977171105655033864`；远端 batch_state=SUCCEEDED、文件名/大小/parentId 核对无误）。

### 2.0f 1.1.0 TV 界面放大 + 遥控器完整适配（用户 2026-12-07 反馈「元素太小、操作要适配遥控器」，选「较大 + 完整适配」；底层逻辑零改动）
- **范围**：只改 UI 展示层与输入处理层；解码/缓存/镜像/WebDAV/JXL 一律未动；设置页 UI 不改动。
- **文字**：`ui/theme/Theme.kt` 新增 `TvTypography`（M3 默认每个 TextStyle 的 fontSize+lineHeight ×1.4），在 `EhTheme` 的 `MaterialTheme` 注入，所有 `typography.*` 消费者统一放大。
- **尺寸**：`Settings.kt` `GRID_CELL_DEFAULT_DP` 100→160、`list_tile_size` 40→56；`GalleryGrid.kt` 加 TV 下限 160dp + 页码徽章放大；`BrowseScreen.kt` 网格 `Adaptive(140→200dp)`、收藏卡高 120→160dp；`BrowseListItems.kt` 内联星标 18→24sp；`ExplorerSidePanel.kt` 图标 20/32→28/44dp；`ReaderScreenWidget.kt` 元数据 16/22→20/26sp。
- **焦点**：`ui/tv/TvFocus.kt` 新增 `Modifier.tvFocusRing()`（4dp 边框 + 12% 主色背景高亮，不新增 focusable 节点），接到 `LocalGalleryItem.kt` / `BrowseListItems.kt` 网格卡片；`TvInitialFocus` 初始抢焦点延迟 300→600ms。
- **遥控器**：`reader/KeyEventHandler.kt` 新增 `pageKeysEnabled`（菜单可见时方向键不翻页，交还焦点系统）+ `Enter`/`NumPadEnter`/`Menu` 呼出菜单；`ReaderScreen.kt` 传 `pageKeysEnabled={!appbarVisible}`、`onToggleMenu`，并在菜单关闭时把焦点还给根框恢复翻页。保留上下左右/PageUpDown/音量键原有语义。
- **编译注意**：wrapper 缓存损坏时会尝试联网下 Gradle 失败，直接用本地 `/tmp/lv-tools/gradle-9.8.0/bin/gradle assembleDefaultDebug --no-daemon -Porg.gradle.java.installations.paths=/opt/jdk25`（JDK 25 在 `/opt/jdk25`）。

### 2.0e 1.0.9 大包镜像提速（用户 2026-12-03 反馈「超过 500MB 较慢」，选做尾部优先 + 分段并行；无大小硬限制）
- **澄清**：当前版本对压缩包大小**没有阅读硬限制**（打开仅判断 size>0）。代码里 100/128MB 只是"下载/另存"确认阈值，64MB 是单页解压上限/ZIP 目录上限，8MB 是镜像下限，2GB 是镜像总配额（LRU，可调 256–8192MB）——都不是阅读限制。
- **大包慢的根因**：WebDAV 镜像是**从头单条顺序 GET**（`downloadMirrored`），而 ZIP 的 EOCD/中央目录在**文件尾部**。镜像水位线未覆盖尾部前，首页列目录/读页要走网络 Range GET；500MB 填满耗时久，期间大量回退网络。加上 2GB 配额存不下几本大书、易 LRU 淘汰重下整包。
- **改造 `WebDavMirrorCache.MirrorEntry`**：把单一 `mirroredUpTo` 水位线升级为**已下载区间集合**（`CopyOnWriteArrayList<Pair<start,end>>` + `rangeLock` 合并相邻区间）。`readAt` 只从命中区间读本地，未命中回退网络 Range（安全降级，非阻塞）。
- **尾部优先 + 分段并行**：新增 `WebDavClient.downloadMirroredRange(start,end)`（校验 206/Content-Range，offset=0 允许 200，按 want 限长避免覆盖其它段）。`downloadSegmented()` 用 `coroutineScope { async }` 并行下载：**tail 段**（含 EOCD+CD，最高优先级）→ **head 段**（首页）→ **middle 按 `webDavDownloadSlots`(2–8) 切片**；`downloadGate()` 信号量限制并发。区间边下边 `markRange`，尾段完成即让目录读取命中本地 → 首页打开更快。
- **Range 不支持降级**：server 拒绝 Range（200 at offset>0）抛 `RemoteRangeNotSupportedException` → `start()` catch 后 `ranges.clear()` 并回退单条顺序 `downloadMirrored`（保留旧行为）。
- **不增加 TV 内存**：每段仅一个 256KiB buffer（并发 ≤8，峰值约 2MB buffer，瞬时、用完即弃），无内存块 LRU；磁盘占用不变（同一镜像文件，2GB LRU）。断点续传放弃（分段写入无法知道哪些区间有效；size+mtime 变则换新 key，旧文件按配额淘汰）。

### 2.0d 1.0.8 连续翻页再提速（用户 2026-12-02 选「批量预热 + JPEG 落盘」，画质分辨率不动）
- **落盘缓存 v2 改 JPEG**：1.0.7 缓存的是裸 BGRA 字节（1920 长边约 10 MiB/页），读盘慢、命中还要 10 MiB byte[] + 10 MiB int[] 两份内存峰值。`JxlDecodeDiskCache` 升 `VERSION=2`、换独立目录 `jxl_decode_cache_v2`（旧 v1 裸字节缓存不混用，交 OS 清理）：解码后 Bitmap `compress(JPEG, 95)` 落盘（约 0.4 MiB/页，体积降约 25 倍、同样 1.5 GiB 配额可缓存约 25 倍页数、读盘大降）；命中走 `BitmapFactory.decodeByteArray` 直接得位图，**省掉 int[] 分配**、跳过 JXL 软解。现场解码路径复用刚构造的 bitmap 落盘（`saveBitmapAsync`），后台不再重复 BGRA→int[]。q95 保证画质，分辨率上限仍 1920（用户要画质优先、不降分辨率）。带 SOI/EOI 校验，损坏缓存绝不破环显示。
- **打开漫画一次性批量预热前 16 页**：新增 `StreamArchivePageLoader.scheduleOpeningWarmup()`，首次导航时启动**独立 Job**（不放 `warmupJobs`，故每次翻页的 `cancelOutside` 杀不掉它），逐页 `extractToCache` + `precacheJxlPage` 预解码落盘，每页间 `yield()`、与其他解码共用 `heavyDecodeGate` 独占锁 → 不抢前台 CPU/内存、不让首翻卡顿。网络断线 `onForeground` 重连后重新预热；`close`/finally 取消并 join，避免 source 关闭后仍 extract。根因：1.0.7 的预热只覆盖预取窗口约 5 页，快速连翻超出窗口就要现场软解。
- **并发解码默认 1**：`heavyDecode` 换 key `heavy_decode_serial` 默认 1（老用户升级生效），前台 JXL 解码严格串行，降低 TV 内存峰值；设置界面经 `Settings.heavyDecode` 自动读新值。

### 2.0c 1.0.7 连续翻页提速（用户 2026-12-02 反馈 1.0.6 颜色/首页正常但仍需连续播放提速）

- **关键根因（此前几版落盘缓存从未生效）**：TV 默认 `disableReaderNetworkCache=true`，且 `RawNetworkPageCache.wantsDisk()` 只对相机 RAW 返回 true、JXL 返回 false。两者叠加 → WebDAV/SMB zip 内 JXL 页**一直走 RAM 路径**，`StreamArchivePageLoader.openSource()` 返回 `ByteBufferSource`；而 `JxlDecodeDiskCache.keyFor()` 只认 `PathSource`（RAM 页无稳定路径）→ 直接返回 null。结果：1.0.5 引入的"解码结果落盘缓存"在 TV 默认配置下**从没写入过**，后台 `scheduleWarmup` 也因条件不满足从不触发，`prefetchPages` 里 JXL 页被跳过。这解释了为何前几版"落盘"感受不到。用户判断正确：CloudDrive2 快就快在把内容落盘。
- **修复（精准，只针对 lib-direct 模式 JXL 页，不动其他格式、不全局改设置）**：新增 `StreamArchivePageLoader.jxlNeedsDisk(index)` = `readerLibDirectBitmap && ext=="jxl"`，在三处应用：① `prefetchPages` 允许 JXL 页预取；② `skipDisk` 判断让 JXL 页走 `extractToCache`（磁盘）而非 `extractToRam`；③ `scheduleWarmup` 调用点允许触发。走磁盘后 `openSource()` 返回 `PathSource`，落盘缓存 key 生效；同时 JXL 原始字节不再常驻 `ramPages`，**TV 内存反而下降**（仅按已接受的磁盘额度多占少量空间）。
- **后台预解码落盘**：`LibDirectDecode.precacheJxlPage(path)`（新）：页面解压落盘后由 `scheduleWarmup` 调起，用 `heavyDecodeGate.run(parallel=false)` **与前台翻页解码严格串行、绝不抢 CPU**，把 JXL 软解成 BGRA 后用 `JxlDecodeDiskCache.save()` **同步**落盘（保证缓存就位再释放门控槽）。gain-map 页跳过（走 legacy HDR 路径）、已缓存页跳过。翻到时 `decodeJxlSdrBitmap` 命中缓存直接构造位图，跳过现场软解 → 连续下翻提速。
- **预解码页数谨慎增加**：`preloadImage` 4→5（key 改 `preload_image_5` 保证升级生效），只增加预取/预解码页数；`readerDecodeAhead` 保持 4 不动，避免增加解码位图内存。
- **落盘缓存健壮性**：`JxlDecodeDiskCache` 新增 path-based `keyFor(path,edge)`、`has(key)`、同步 `save()`（异步 `saveAsync` 改为委托它）；1.5 GiB LRU 不变。

### 2.0 1.0.6 闪退修复（用户 2026-12-02 反馈 1.0.5 打开图片闪退）
- **根因**：1.0.5 修颜色时用 `Bitmap.copyPixelsFromBuffer(view.asIntBuffer())`。`asIntBuffer()` 返回的 IntBuffer 是 ByteBuffer 的**视图**：heap-backed、既非 direct 也无 backing `int[]`（`hasArray()=false`）。`copyPixelsFromBuffer(IntBuffer)` 的 native 实现（`nativeCopyPixelsFromBuffer` 经 JNI 取数组地址）在此类 buffer 上拿到无效指针 → **SIGSEGV，进程直接崩溃**，Java 层的 `catch(Throwable)` 抓不住（这就是"闪退"而非"图片显示错误"）。v1.0.4 用 heap ByteBuffer 有 backing array 所以只颜色错、不崩。
- **修复**：`LibDirectDecode.cachedBitmapResult` 改为 `val pixels = IntArray(w*h); ByteBuffer.wrap(bgra).order(LITTLE_ENDIAN).asIntBuffer().get(pixels); it.setPixels(pixels, 0, w, 0, 0, w, h)`。`asIntBuffer().get(intArray)` 是**批量 native 拷贝**（无 Java 逐像素循环），setPixels 用真正的 int[] 数组（有 backing array，native 路径安全）。颜色语义与 1.0.3 一致（标准 0xAARRGGBB），既保住颜色修复又不闪退。
- **预取回退到 4**：因新方案多了 `IntArray(w*h)` 分配（1920 长边约 10 MB），把 `preloadImage`/`readerDecodeAhead` 从 5 降到 4（key 改名 `preload_image_4`/`pref_reader_decode_ahead_3` 确保升级生效），降低内存峰值；仍高于 1.0.4 的 3。用户不接受增加 TV 内存。
- **保留**：分辨率上限 1920、JXL 解码结果落盘缓存（1.0.5 引入，本身无闪退问题）。

### 2.0b 1.0.5 修复（已被 1.0.6 取代，用户 2026-12-02 反馈 1.0.4 颜色偏蓝 + 翻页仍慢）
- **颜色偏蓝（bug）**：1.0.4 用 `Bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(bgra))`，`ByteBuffer` 默认 BIG_ENDIAN，把 Rust 输出的 `[B,G,R,A]` 字节错读成非标准 0xAARRGGBB → 红蓝通道错位。1.0.5 改 asIntBuffer（LITTLE_ENDIAN）还原 0xAARRGGBB，但触发上述闪退；1.0.6 用 setPixels(int[]) 最终解决。
- **解码分辨率上限**：1.0.4 按屏幕物理长边解码，4K TV 达到 3840 时软解过慢。新增 `TV_JXL_MAX_EDGE=1920`，`screenEdge = min(屏幕长边, 1920)`，像素数降约 4 倍，文字仍清晰。
- **JXL 解码结果落盘缓存**（新文件 `image/hdr/JxlDecodeDiskCache.kt`）：解码后的 BGRA 字节按 `sha256(路径|size|edge|ver)` 落盘到 `{dataDir}/cache/jxl_decode_cache`，翻页命中直接读字节跳过软解，回翻/重开/内存位图被逐出时尤其有效。只缓存 PathSource（WebDAV/SMB zip 页面路径稳定），RAM 页跳过。1.5 GiB LRU（按 mtime 淘汰到 90%）。load 只分配一份 w*h*4 字节；save 异步 off critical path。

### 2.1 JXL 软解提速（1.0.4，用户 2026-12-02 决策）

背景：1.0.3 的磁盘镜像解决了 WebDAV I/O 往返，但用户实测翻页仍慢。排查确认瓶颈在**解码**而非 I/O。用户一度提出「minSdk 升 13 + 硬件解码 + 只出 32 位」，经核实后否决：
- **Android 系统全版本都不支持 JXL 硬解**（官方 ImageDecoder/MediaCodec 格式列表无 JXL；Chrome 155+ 的 JXL 支持是 Chromium 自带 libjxl 软解，非系统硬解）。minSdk 13 对 JXL 解码无帮助。
- 32 位会禁用部分 native 直解路径（`Process.is64Bit()` 门槛），内存更紧；JXL 直解走 Rust jxl-rs，两个 ABI 都能用。

最终方案（用户选「软解优化」+「严格屏幕分辨率」）：
- `jxl_decode.rs::decode_jxl_argb8`：JXL 先用解码器 2 幂降采样到 ≥ 屏幕长边，再做一次 box area 缩放**精确**到屏幕物理长边；同一次遍历把 RGBA 打包成 **BGRA（小端 ARGB_8888 内存序）**。
- JNI `decodeJxlToArgb8` → Kotlin `decodeJxlSdrBitmap` 用 `Bitmap.copyPixelsFromBuffer` 一次填充，**彻底删除 2400 万次 Java 逐像素循环**（旧 `decodeJxlToRgba` 保留给 HdrConvertCache 的 warmup 用）。
- 目标分辨率取 `displayMetrics` 长边（不再固定 3000）；不会超过屏幕像素，解码耗时与内存近似按像素数下降。

### 2.1 v1.0.3 WebDAV zip 加速（2026-12-02）
用户反馈：同样硬件，WebDAV 读 zip 内 JXL 仍远慢于 CloudDrive2；痛点是**连续翻页**（首屏慢可接受）。根因：云端是 FUSE 挂载（内核页缓存+顺序预读，零网络往返），而 App 每个 EOCD/CD/member seek 都是一次 HTTP 206 Range GET。采用 A+C 组合：

- **A 磁盘镜像**（`webdav/WebDavMirrorCache.kt` + `library/MirroredArchiveByteSource.kt`）：打开 WebDAV zip 时后台单 GET 顺序下载整包到本地 `{dataDir}/cache/webdav_mirror/{key}.bin`；`readAt` 命中已镜像前缀走本地 `RandomAccessFile`，未就绪部分走原 Range 源补洞（不阻塞首屏）。**不吃内存**（仅 256 KiB buffer，无内存 LRU）。缓存键 = sha256(sourceId|path|size|mtime)，远端更新自动失效；LRU 上限默认 **2 GB**（`Settings.webDavMirrorQuotaMb`）；小于 8 MiB 的 zip 不镜像。开关 `Settings.webDavZipMirror`（默认开）。
  - 复用 `WebDavClient.downloadMirrored`（单连接 GET + Range 续传 + 进度回调）。
  - 接入点：`ReaderScreen.kt` WebDavStreamArchive 分支传 `mirror=!document&&!solid&&!tar`；`WebDavArchiveByteSource` 内懒加载（首次 IO read 才 stat+acquire，避免主线程网络）。
- **C 直解去冗余**（`StreamArchivePageLoader.scheduleWarmup`）：直解开关 `readerLibDirectBitmap` 默认开，`resolvePagePath` 此时优先原始 jxl、忽略 warmup 生成的 jpg，故直解模式下跳过 JXL 的 `ensureCoilReady` JPEG 编码落盘（TV 软解 CPU 浪费；`persistTo=primary` 时甚至会覆盖 reader 需要的原文件）。直解关时保留预转换，避免首次翻页变慢。
- 新增 Settings：`webDavZipMirror` / `webDavMirrorMinSizeMb` / `webDavMirrorQuotaMb`。

---

## 3. 构建与发布命令（可直接复用）

### 3.1 编译
```bash
cd /workspace/localviewer
export JAVA_HOME=/root/.sdkman/candidates/java/current
export ANDROID_HOME=/opt/android-sdk
/tmp/lv-tools/gradle-9.8.0/bin/gradle assembleDefaultDebug --no-daemon \
  -Dorg.gradle.java.installations.paths=/opt/jdk25 2>&1 | tee /workspace/build_xxx.log
```
- **坑 1**：toolchain 要求 JDK 25，Gradle 不会自动发现 `/opt/jdk25`，必须加 `-Dorg.gradle.java.installations.paths=/opt/jdk25`，否则会尝试联网下载失败。
- **坑 2**：不要用 `gradlew`（SSL 失败）；用本地 `/tmp/lv-tools/gradle-9.8.0/bin/gradle`。
- 输出：`app/build/outputs/apk/default/debug/app-default-{abi}-debug.apk`，复制重命名到 `/workspace`。

### 3.2 验证
```bash
BT=/opt/android-sdk/build-tools/37.0.0/aapt2   # build-tools 28 的 aapt2 不认新格式
$BT dump badging <apk> | grep -E "versionCode|versionName"
unzip -l <apk> | grep -oE "lib/(arm64-v8a|armeabi-v7a)/" | sort -u
```

### 3.3 光鸭上传
- Skill 目录：`/root/.codebuddy/skills/guangyapan-drive`，先 `node bin/guangyapan.mjs prepare`。
- 固定参数：`--skill-version 1.0.3+28 --agent-name WorkBuddy --agent-instance-id 2be6ae39-0377-4189-b5fd-85b4d1de9b6b`（实例 ID 存在 `/root/.codebuddy/guangyapan_drive_instance_id`，**每次从该文件读取**，不要写死），环境变量 `GUANGYAPAN_DRIVE_LOGIN_MODE=device`。
- 目标目录 ID：`1974808330131128350`（`myprom/LocalViewer-TV-Android9`）。
- 流程：`login-status` 确认 → `run`（scene=upload，operations 里 `local_path` + `remote_parent_id`，request_id/user_task_id 用 UUID）→ `status --batch-id` 轮询到 `batch_state=SUCCEEDED`。
- **二维码登录**：若登录失效需重新扫码，用 `present_files` / 内联 widget / `mobile_share_image` 把码显示给用户（用户曾反馈看不到码）。

### 3.4 GitHub
- 仓库：`lbenw126/localviewer-tv`。remote URL 里嵌有 PAT（已脱敏，不写入本文档）；需要时从 `.git/config` 读取或让用户重新提供。
- **2026-12-02 已重置为干净起点**：丢弃上游 10926 次提交历史，用 orphan root commit（单一提交，无父）force push 覆盖 main；删除旧 `v1.14.1-tv` Release/tag，新建 `v1.0.2-tv` Release 并上传两个 APK。从此仓库历史与版本号都从 TV 版重新开始。
- **PAT 无 workflow scope**：不能通过 PAT 在仓库根 `.github/workflows/` 创建/更新文件（push 会被拒）。已从提交中移除根 workflows 并加入 `.gitignore`（`/.github/workflows/`，仅根目录）；vendor 子目录里的 workflow 不受限、保留。
- 沙箱网络对 `github.com` 的 git 端点**间歇 502**（`zeroproxy.local` 代理），push/API 需多次重试才成功；`api.github.com` 带 UA 更稳。遇到 502 不要判定失败，重试即可。
- **2026-12-08**：旧 PAT 失效（401/403，无 scope），用户重新生成带 `repo` scope 的 PAT。更新 remote URL 并推送 `tv-clean` 分支全部提交到 main（1.0.3→1.3.1 共 24 提交，HEAD `613dff06b`）；同时把 README.md / README-TV.md 从 264/96 行简化为来源+功能+下载各 21 行（详细迭代历史仍在本文档）。
- **2026-12-08 GitHub Release**：新建 `v1.3.1-tv` Release（id `473494779`，target `613dff06b`），上传两个 ABI：`LocalViewer-TV-v1.3.1-arm64-v8a.apk`（41,385,890 字节）、`LocalViewer-TV-v1.3.1-armeabi-v7a.apk`（39,942,608 字节），均 `state=uploaded` 核验通过。页面 `https://github.com/lbenw126/localviewer-tv/releases/tag/v1.3.1-tv`。此前仅有干净的起点 Release `v1.0.2-tv`。

---

## 4. 关键技术架构：JXL 为什么慢（最有价值的上下文）

这是理解一切改动的核心。用户反复问「为什么 zip 里 JPG 快、JXL 慢」，结论是**架构性差距**：

| | JPG | JXL |
|---|---|---|
| Android 9 支持 | 系统原生 `BitmapFactory` 一次解码 | 完全无原生支持 |
| 解码链路 | zip 读字节 → 系统解码 → 显示 | zip 读字节 → JNI 调 Rust 软解成 RGBA → 重编码 JPEG/PNG 落盘 → Coil 二次解码 → 显示 |
| 谁在算 | 系统 C/Skia，可硬件 | 第三方 Rust 库纯 CPU，跑在弱盒子上 |

「原版」（未降 Android 版本）快，是因为高版本系统自带 JXL 解码，链路短。降到 Android 9 后只能用户态补齐。

**当前 JXL 底座**（已确认最优，不必换库）：
- `jxl-rs` 0.8.0（libjxl 官方纯 Rust 实现，Chrome 2025-12 已合入 third_party）
- NEON SIMD 已开（`features = ["neon", "sse42"]`）
- rayon 多线程（最多 4 线程，>512K 像素并行）
- 内建 `set_downsample_factor`，长边限 3000（降采样）
- 与 CloudDrive2 / 浏览器的差距不在库，而在「重编码落盘 + 二次解码」这一步和 zip 的并行访问方式。

---

## 5. 历次修复与代码位置（问题 → 病因 → 改动）

| 现象 | 病因 | 改动文件 / 机制 |
|---|---|---|
| JPG 在 Android 9 崩溃 | `SdkExtensions.getExtensionVersion()` 无版本守卫 | 加 `SDK_INT >= S` 检查 |
| JXL 报错 / HDR file convert failed | `isUsableCachedImage` 读掉 33 字节头后 `skip(len-2)` 恒真，所有 JPEG 缓存误判损坏 | 改 `RandomAccessFile.seek(len-2)` 正确读 EOI `FF D9` |
| 首次打开 zip 报 `unimplemented` | 兜底路径把原始 JXL 交回 Coil（不认） | `DisplaySource.ensureReadyPath` 移除 `keepReaderContainer` 提前返回，一律转换成 Coil 可读格式 |
| 遥控器左右键不能翻页 | `KeyEventHandler` 没映射左右 | 新增 `Key.DirectionLeft/Right` → 上一张/下一张 |
| 首页概率 bitmap 错误 | 缓存校验 / 并发时序 | 缓存魔数 + IHDR 校验，失败删除并回退 |
| zip 中 JXL 慢（顺序浏览） | 转换发生在翻页瞬间 | **预转换**：`StreamArchivePageLoader.extractToCache` 落盘后调度 `HdrConvertCache.warmupArchivePage`，提前转好；与 decode 共享 `fullConvertSlots(2)`+`pathLocks`，天然去重、总并发≤2 |
| zip 中 JXL 仍慢（链路浪费） | `EHVIEWER_HDR_CODECS=OFF`，`decodeJxlBytesToDirect`/`decodeJxlBufferToDirect` 是返回 null 的 stub，JXL 永远走落盘绕路 | **直解**：`LibDirectDecode.decodeJxlSdrBitmap` 用 `decodeJxlToRgba` 得 RGBA → 直接组装 ARGB_8888 Bitmap → `Image.fromLibDirect` 送显，砍掉「一次 JPEG 编码 + 一次磁盘写 + 一次 Coil 解码」；带 gain map 的 JXL 返回 null 回退旧路径保留 HDR 重建 |

**并发权衡历史**：`fullConvertSlots` 在 1（稳定但慢）和 2（快但易 OOM）之间反复调，最终定 2（用户选速度优先）。`JXL_FULL_MAX_EDGE=3000`。`COLOR_PIPELINE_REVISION=4`（改它会使缓存失效）。

**预转换的边界**：只覆盖默认 cache-on 路径；cache-off（禁用网络缓存，页数据仅在 RAM、走 ByteBuffer 路径）未改动。

---

## 6. 另一个项目：TvClockWeather（时钟天气 App）

- 路径：`/workspace/TvClockWeather`，交付 `/workspace/TvClockWeather_v1.9-bigfont.apk`（versionCode 10）。
- Android TV 9 时钟天气：大字体时间/日期、实时天气（Open-Meteo）、5 日预报、深色防烧屏、分时段亮度。
- v1.8 新增软件遮罩调光（黑色全屏 View + alpha），应对「某些环境系统亮度无法调节」；设置里可选软件遮罩/系统亮度/窗口亮度/不调节。
- v1.9 字体：时间 143sp（+30%）、日期 48sp（+20%），`AutoFitTextView` 不会把目标字号压回。
- 已上传光鸭。GitHub 也发过 release。

---

## 7. 版本发布检查清单

> **发布规则（用户 2026-12-02 明确要求，务必遵守）**：以后所有结果直接存光鸭盘 `myprom` 下**对应项目的子目录**里，并在该项目子目录下**按版本号再建一层子目录**存放每次改动。即 `myprom/<项目>/<版本号>/`。LocalViewer 项目目录为 `myprom/LocalViewer-TV-Android9`（ID `1974808330131128350`）；时钟天气为 `myprom/` 下对应项目目录。用 `create_folder`（`remote_parent_id`=父目录 ID、`name`=版本号如 `1.0.2`）建子目录，再把 APK 上传到该子目录。

1. 改 `app/build.gradle.kts`：versionName 递增（1.0.x）、versionCode +1。
2. README-TV.md 改动表追加一行。
3. 编译双 ABI → aapt2 验证版本号/ABI → 复制到 `/workspace` 用新版本号命名。
4. 光鸭：在项目目录下用 `create_folder` 建 `<版本号>` 子目录（若不存在），上传 APK 到该子目录，确认 `batch_state=SUCCEEDED`。
5. `present_files` 展示两个 APK。

---

## 8. 未完成 / 待办（新会话接手重点）

### 8.1 安装包体积优化（2026-12-02 已完成，用户选「稳妥优先」）
- 用户反馈：「手机上测试这一版速度不错，安装包有些大能优化吗」。
- 体积分析：APK 138 MB 中，**DEX 110.5 MB（80%）= debug 构建未开 R8**；native so 24 MB（`libehviewer.so` 约 23.5 MB）；res/assets 仅 2 MB。
- **已执行（稳妥方案）**：保持默认 debug 签名（可覆盖安装），只给 debug buildType 开 `isMinifyEnabled=true` + `isShrinkResources=true`，不改 release/签名，不加激进 `-optimize`。
- **已补 keep**：`EncodedExifInput.readAt(JI)[B`（native `still_exif_input.h` 反调，类级 `@Keep` 不足以保证方法名）已显式加入 `proguard-rules.pro`；`ArchiveStreamBridge.nativeRead/nativeSeek`、smbj 反射字段原本已 keep；其余 native 反调均为平台类，安全。
- 结果体积见下方交付记录。**R8 版未在真机跑过——用户上手后需点开几张 JXL 和 zip 验证 EXIF/显示是否正常**，若有异常回退到 1.0.1（未开 R8）。
- 若日后想进一步压：可在 R8 基础上加 `-optimize`，但 JNI/反射风险更高，非稳妥选择。

### 8.2 其它可选优化方向（用户问过、未实施）
- **渐进式解码**：jxl-rs 支持 `JxlProgressiveStatus`/`Pass1x`，可先解 1/4 低清秒出图、后台补清晰——这是浏览器「感觉快」的核心手段，风险低、见效明显。
- **加大降采样**：`JXL_FULL_MAX_EDGE` 从 3000 降到 2000，解码像素减半，但牺牲清晰度。
- **zip 读取并行化**：把串行 `extractMutex` 改成有界并行，但需防 OOM 回潮。
- 结论：以上都仍是软件解码，无法达到原生 JXL 版的绝对速度，属架构差距。

---

## 9. 已知坑速查

- 构建必须指定本地 JDK25（`-Dorg.gradle.java.installations.paths=/opt/jdk25`）。
- 验证 APK 用 build-tools 37 的 aapt2，28 的不认新格式。
- 光鸭上传后必须轮询到 `SUCCEEDED` 才算完成；登录失效要重新显示二维码给用户。
- 改 `COLOR_PIPELINE_REVISION` 会使所有转换缓存失效（变慢），非必要不要动。
- 用户明确要求：修改完成**再**上传光鸭；不要在改到一半时上传中间版本。
- GitHub remote 含明文 PAT，交接/分享时脱敏。
