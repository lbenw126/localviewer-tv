# LocalViewer TV 版（Android 9 / Android TV）

## 来源

基于 [zmz125000/LocalViewer](https://github.com/zmz125000/LocalViewer) 修改而来，感谢原作者及所有贡献者。沿用上游开源许可证（见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)）。

本分支让 LocalViewer 可安装运行在 **Android 9.0（API 28）的 Android TV 电视/盒子** 上，并完整支持遥控器操作。

## 功能

- **支持 Android 9**：最低系统版本降到 API 28；高版本 API 做兼容守卫，并对 Leanback 桌面启动做了适配。
- **遥控器操作**：方向键翻页（左右/上下/PageUpDown）、确认键与菜单键呼出菜单、焦点高亮可见；界面文字、图标、卡片整体放大适配大屏。
- **JXL 图片**：内置纯 Rust 解码器直接解码 JXL，支持 ZIP 压缩包内及 WebDAV 在线包内的图片，全分辨率显示；WebDAV 大包采用磁盘镜像与分段下载加速，顺序翻页流畅。
- **多种来源**：本地文件、ZIP 压缩包、WebDAV、SMB。
- **双架构**：提供 `arm64-v8a`（64 位）与 `armeabi-v7a`（32 位）安装包，签名一致可直接覆盖安装。

> 已知限制：JXL 以标准 SDR 画质显示，不支持 HDR；上游的 JXR / AVIF / Raw / HEVC 等格式暂不支持。

## 下载

编译好的 APK 见 [Releases](../../releases)：64 位盒子选 `arm64-v8a`，老款 32 位盒子选 `armeabi-v7a`。
