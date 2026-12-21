# 刮刮乐 · CloudScrape

为 Android 和折叠屏设计的影视库整理工具。连接阿里云盘或选择本地目录，用 TMDB 识别电影、剧集与动漫，在动手改名之前核对每个文件的目标名称和路径。

**[下载 v1.7.0 正式版 APK](https://github.com/HurleyWong/CloudScrape/releases/download/v1.7.0/CloudScrape-1.7.0-release.apk)** · [版本记录和校验文件](https://github.com/HurleyWong/CloudScrape/releases) · [从源码构建](#从源码构建)

Android 8.0 及以上 · 推荐 ARM64 设备 · Kotlin / Jetpack Compose / Material 3 · 中文 / English

> **从调试版迁移**　正式版与原调试版包名相同、签名不同，无法直接覆盖安装。先在「历史」导出 JSON 并把文件保存到应用外，核对备份和未完成批次，另行保存配置。卸载旧版会清除私有数据。安装正式版后重新授权同一网盘空间，再恢复历史。历史 JSON 不包含登录令牌或 API 密钥。后续升级请使用相同签名的正式版。

## 整理流程

| 搜索网盘 | 选择改名项 | 查看结果 | 切换外观 |
| :---: | :---: | :---: | :---: |
| ![搜索与多选](docs/images/search.png) | ![原名与目标名称](docs/images/preview.png) | ![批次结果及撤销](docs/images/result.png) | ![外观模式预览](docs/images/appearance.png) |

截图来自 Android 模拟器，使用独立测试目录和示例媒体数据。

1. **连接存储**　在「网盘」选择阿里云盘或本机文件夹。默认云盘接入通过内置的第三方 OpenList 完成授权与续期。请核对授权对象、范围以及资源库或备份盘。授权涉及网盘文件读写，仅在接受该授权范围时继续。
2. **配置 TMDB**　打开「设置 → TMDB 配置 → 如何配置？」。在 [TMDB 账号 API 设置](https://www.themoviedb.org/settings/api) 获取 API Key 或 Read Access Token，填写后测试连接并保存。
3. **选择媒体**　按名称、创建时间、修改时间、大小或类型排序。支持自然排序、列表与网格、文件夹置顶和返回定位。搜索可选当前目录的直接子项或整个已连接空间。未建立索引的挂载需要逐目录查找，大型网盘建议缩小范围。
4. **核对预览**　识别后检查海报、年份、季集、原名和新名。点铅笔可按名称或 TMDB ID 纠偏。文件与文件夹可独立勾选，支持全选和反选。提交前请核对跨筛选项的总数及关联字幕。
5. **确认与撤销**　后台任务通过通知展示进度。取消时会保留已完成的操作。历史按批次保存原名、目标名称和位置。撤销前请保留原始目录，核对目标位置是否有同名文件。

## 常用设置

<img src="docs/images/settings.png" alt="设置页分组目录" width="210" align="right">

- **网盘与数据**　管理授权、备份与恢复。历史支持 JSON 导入导出，云端备份目录为 `/CloudScrapeBackup/`。
- **刮削与命名**　配置 TMDB、可选 AI 识别、VidHub 命名模板及整理规则。启用 AI 会将待解析文件名发送给指定服务，请确认服务可信。
- **通用设置**　日间、暗色或跟随系统，选择即时生效。折叠屏展开后，设置目录可显示为双栏。

### 默认文件命名

| 类型 | 示例 |
| --- | --- |
| 电影 | `远岸.2025.2160p.HEVC.mkv` |
| 剧集 | `远岸.S01E02.1080p.WEB-DL.mkv` |
| 字幕 | `远岸.S01E02.1080p.WEB-DL.zh.srt` |

<br clear="all">

**操作边界**　建议先用媒体副本测试。重命名、移动和云端写入可能部分成功。上级文件夹更名会改变所有子项路径。撤销会核对文件标识，不能保证恢复外部已改动的文件。新建目录、额外生成的 NFO 或海报仍会保留。历史备份不包含媒体内容。系统强制停止或后台时间配额可能中断任务。

## 从源码构建

使用 JDK 21、Android SDK Platform 37 和 Android Build Tools 36.0.0。工程提供 Gradle 9.3.1 Wrapper，可在 macOS、Linux 或兼容的 shell 环境中执行以下命令。

```sh
git clone https://github.com/HurleyWong/CloudScrape.git
cd CloudScrape
./scripts/prepare-openlist.sh
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintRelease
```

准备脚本从 [OpenList v4.2.10](https://github.com/OpenListTeam/OpenList/releases/tag/v4.2.10) 下载 Android ARM64 组件并核对压缩包和可执行文件的 SHA-256。也可传入已下载的压缩包绝对路径。编译前需要完成这一步。其他架构不提供该内置网盘组件。依赖下载受限时可在 Gradle 命令中加入 `-I mirror.init.gradle` 使用备选 Maven 镜像。

构建产生 `app/build/outputs/apk/release/app-release-unsigned.apk`。自行分发时使用自己的发布证书签名。在已将 SDK Build Tools 加入 PATH 的终端执行以下命令，按提示输入密钥库密码。

```sh
apksigner sign --ks /path/to/release.p12 --out CloudScrape-release.apk \
  app/build/outputs/apk/release/app-release-unsigned.apk
apksigner verify --verbose --print-certs CloudScrape-release.apk
```

自行签名的 APK 不能覆盖安装本仓库的签名版本。请妥善保管签名密钥。不要将密钥库、密码、Token、用户历史或本机配置提交到仓库。

## 代码与依赖

- [界面与导航](app/src/main/java/com/cloudscrape/app/ui) · [领域模型和命名规则](app/src/main/java/com/cloudscrape/app/domain)
- [云盘、数据库及 TMDB 服务](app/src/main/java/com/cloudscrape/app/data) · [后台任务与通知](app/src/main/java/com/cloudscrape/app/work)
- [单元测试](app/src/test) · [隔离模拟器测试](app/src/androidTest) · [依赖版本](gradle/libs.versions.toml)

CloudScrape 是独立客户端。OpenList 组件及对应源码、许可证和版本校验信息见 [第三方声明](third_party/NOTICE.txt)。本项目与阿里云盘、OpenList 及所提到的播放器没有官方隶属关系。

This product uses the TMDB API but is not endorsed or certified by TMDB.
