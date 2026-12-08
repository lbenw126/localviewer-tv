# LocalViewer TV 版

面向 **Android 9.0 / Android TV 电视盒子** 的 LocalViewer 定制版。

## 来源

基于 [zmz125000/LocalViewer](https://github.com/zmz125000/LocalViewer) 修改而来，感谢原作者及所有贡献者。沿用上游开源许可证（见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)）。

## 功能

- **支持 Android 9**：最低系统版本降到 API 28，老电视/盒子也能安装。
- **遥控器操作**：方向键翻页、确认/菜单键呼出菜单、焦点高亮可见；界面元素放大适配大屏。
- **JXL 图片**：内置纯 Rust 解码器，支持 ZIP 压缩包及 WebDAV 在线包内的 JXL 图片，全分辨率显示、顺序翻页流畅。
- **多种来源**：本地文件、ZIP 压缩包、WebDAV、SMB。
- **双架构**：提供 `arm64-v8a`（64 位）与 `armeabi-v7a`（32 位）安装包。

## 下载

编译好的 APK 见 [Releases](../../releases)：64 位盒子选 `arm64-v8a`，老款 32 位盒子选 `armeabi-v7a`。两者签名一致，可直接覆盖安装。

更多细节见 [README-TV.md](README-TV.md)。
