# 一蔬一饭 0.6.4 发布记录

2026-12-16 · Android 版本码 227 · 发布提交 `2baf5abbbdc705e34ccba1b0839518272fffbf49`

## 正式版

- [GitHub v0.6.4](https://github.com/CYNIC-CREEP/Eat_record/releases/tag/v0.6.4) 已公开并设为 latest。标签指向上述提交，源码包由该提交生成。发布记录和校验清单在后续文档提交中归档，标签保持不变。
- [百度网盘游客目录](https://pan.freefeng.icu/24.Personal/2_EatRecord/0.6.4) 已按版本放置安装包、源码和文档，同步更新归档清单与项目索引。
- 蓝奏云使用 OpenList 管理目录 `/lanzou/Myapp/eat record/0.6.4`，应用只读目录为 `/eat record/0.6.4`。
- [版本说明](RELEASE_NOTES_0.6.4.md)和[交付核验](V064_DELIVERY_REPORT.md)记录界面改动、设备测试与签名信息。

## 文件摘要

| GitHub 附件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| `EatRecord-0.6.4.apk` | 127433117 | `e67f3a515289ed97caa059016ae5b90c35f5c4c8db7279413e1ebb6087192953` |
| `EatRecord-0.6.4-source.zip` | 52179056 | `93300e394ca962dd9429d8322487ecd8f9657159a4d7aee594e5be19d4a0fd4e` |
| `SHA256SUMS-0.6.4.txt` | 179 | `4e8afa5213b00f65997df1e9eac9edb7a288e984d2e6b9ded471bd85169ecca6` |
| `update.json` | 1062 | `b92aabef8fe02c62f174118c6987e66c46a39fcf5573b18271a9a8f0159581bc` |

## 验证范围

- GitHub 草稿和正式版各四个附件均已完整回下载并校验。匿名 latest 接口返回 0.6.4。模拟主站断开后，应用的 Java 检测代码读取真实 GitHub 正式发布，确认标签、版本码、APK 大小、摘要和链接。实际网盘恢复后，同一套检测代码从应用只读目录及游客目录分别读到完整的 0.6.4 正式清单。
- 两个 OpenList 目录各核对七份版本文件。暂存阶段使用管理账号，启用后分别以只读账号和游客身份完整回下载。兼容文件名 `EatRecord-0.6.4-debug.apk` 指向与正式安装包内容相同的普通包，无 QA 入口。
- 各渠道根清单在版本文件通过验证后切换，前版文件以备份名保留。蓝奏根目录的教程与清单、百度根目录的教程、项目索引、归档清单和更新清单均已回下载。各渠道使用不同路径的清单，指向同一 APK 和 GitHub 下载链接。
- 构建记录与下载校验日志位于本机 `build/publish064`，未向公开仓库提交用户照片、样本原文件名、签名文件、账号配置或下载会话。
