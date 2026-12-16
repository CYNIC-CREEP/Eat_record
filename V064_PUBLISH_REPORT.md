# 一蔬一饭 0.6.4 修订版发布记录

2026-12-17 · 版本码 229

[用户确认的安装包](https://github.com/CYNIC-CREEP/Eat_record/releases/download/v0.6.4/EatRecord-0.6.4.apk)沿用原签名，支持从 227 和 228 覆盖安装。详细内容见[更新说明](RELEASE_NOTES_0.6.4.md)与[交付核验](V064_DELIVERY_REPORT.md)。

## 版本及源码

- [GitHub 正式版](https://github.com/CYNIC-CREEP/Eat_record/releases/tag/v0.6.4)沿用原入口，安装包、源码、校验清单与更新清单均已替换，校验通过后移除了四个 227 附件。
- 229 对应[源码提交 b973027](https://github.com/CYNIC-CREEP/Eat_record/commit/b973027b6ae8f59aa6b08d36e8e8b686bba945c5)，独立源码标签为 [v0.6.4-build.229](https://github.com/CYNIC-CREEP/Eat_record/tree/v0.6.4-build.229)。请使用 [EatRecord-0.6.4-source.zip](https://github.com/CYNIC-CREEP/Eat_record/releases/download/v0.6.4/EatRecord-0.6.4-source.zip)。GitHub 自动生成的 Source code 仍然对应原标签 v0.6.4 的 227 提交。
- OpenList 的蓝奏云目录 `/lanzou/Myapp/eat record/0.6.4` 和[百度游客目录](https://pan.freefeng.icu/24.Personal/2_EatRecord/0.6.4)已切换到 229。两个挂载均已清理本次替换的旧版目录、清单及归档索引备份。保留其他历史版本和共享资料。

## 文件校验

| 附件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| `EatRecord-0.6.4.apk` | 127433117 | `20da7b7cba72b0bd8c1ad0754abdfd34ea79dbbc48b6b29d249ff6d98bbea100` |
| `EatRecord-0.6.4-source.zip` | 52180234 | `7c0069c2a7ec431534c711e5a915cc5c3710d0a39d4dd4380d4f47ded2840f72` |
| `SHA256SUMS-0.6.4.txt` | 179 | `6e76c50c09b0ef3b2d8821558784c19bdd02bf6a9a6c130e304821083545a763` |
| `update.json` | 1074 | `c28f33e9fc186a159b15ed5864cd4a99a989b23bc7e43d9a9c1b13ea9a803d50` |

两处网盘各七份版本文件已在暂存和正式路径完整回下载。正式路径分别使用应用只读账号和匿名游客验证。兼容文件名 EatRecord-0.6.4-debug.apk 与普通安装包字节相同。GitHub 四份文件均在切换前及正式地址完整回下载并比对摘要。

## 更新检测

用客户端更新检测代码模拟已安装 0.6.4（227），核实两个网盘入口均可读取 229 清单。模拟主站失联时，客户端可从真实 GitHub 正式发布取得 229 的版本码、安装包大小、摘要和下载地址。归档清单与项目索引已按同名版本替换。本机校验日志位于 build/publish229。
