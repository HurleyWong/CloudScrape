# 刮刮乐 · CloudScrape

为 Android 和折叠屏设计的影视库整理工具。连接阿里云盘、HTTPS WebDAV 或选择本地目录，用 TMDB 与可选 AI 识别电影、剧集与动漫，一键套用 Infuse / VidHub / Emby / Plex / Kodi 刮削策略，在动手改名之前核对每个文件的目标名称、海报墙素材和目录路径。

**[下载 v1.9.5 正式版 APK](https://github.com/HurleyWong/CloudScrape/releases/download/v1.9.5/CloudScrape-1.9.5-release.apk)** · [正式发布记录](https://github.com/HurleyWong/CloudScrape/releases) · [从源码构建](#从源码构建)

Android 8.0 及以上 · 推荐 ARM64 设备 · Kotlin / Jetpack Compose / Material 3 · 中文 / English

> **从调试版迁移**　正式版与原调试版包名相同、签名不同，无法直接覆盖安装。先在「历史」导出 JSON 并把文件保存到应用外，核对备份和未完成批次，另行保存配置。卸载旧版会清除私有数据。安装正式版后重新授权同一网盘空间，再恢复历史。历史 JSON 不包含登录令牌或 API 密钥。后续升级请使用相同签名的正式版。

## 应用内更新

首次使用请手动安装 **1.9.5**。已安装正式版可直接覆盖，无需卸载。后续打开「设置 → 通用设置 → 检查更新」，应用会查询本仓库的 [GitHub 最新正式版](https://github.com/HurleyWong/CloudScrape/releases/latest) 并以 Markdown 样式展示版本更新日志。检查和下载均由用户发起。

1. 发现新版本后点「下载并安装」。下载进度与实时速率仅在应用内展示，离开页面后仍会继续。支持多线程 HTTP `206` 分片并发下载、暂停、切换下载方式并保留已完成分片续传。断网或系统中断时会保留已落盘的分片，按系统调度重试。服务器不支持断点续传时将自动回退单流下载。
2. 默认开启「多节点镜像并发加速」：下载前并发测速优选多个可用 HTTPS 镜像节点（`gh-proxy.org`、`gh-proxy.com`、`cdn.gh-proxy.com`、`edgeone.gh-proxy.com`、`ghproxy.net`、`gh.ddlc.top`）并以多线程分片拉取，失败或掉速时自动切换节点并回退 GitHub 直连；关闭后可改为 4 路并发 GitHub 直连。若 GitHub API 连接失败或限流，启用加速后重新检查也会通过镜像池读取版本清单。更新请求不会携带网盘凭证、文件名或 TMDB 密钥。
3. 下载完成后自动核对文件大小、SHA-256、包名、版本和与当前应用一致的签名，并**直接自动在应用内调起 Android 系统应用安装器**。首次使用若提示「允许安装未知应用」，授权返回后将自动继续调起安装器。更新成功后，下次启动将自动清理旧安装包。

## 1.9.0 新特性（OpenUI 样式、应用瘦身与一键安装）

- **OpenUI 极简设计语言**　参照 `thesysdev/openui` 重构全局配色与组件规范，采用纯净中性日/夜画布（`#F5F5F5` / `#0A0A0A`）、`1dp` 极细描边、干练圆角按钮、分段标签页与强调 Callout 栏。
- **应用内更新直达系统安装器**　点击「下载并安装」后，完成校验即自动拉起系统应用安装器，无需额外二次点击。
- **应用瘦身与性能优化**　正式版开启 R8 代码与资源压缩、`arm64-v8a` ABI 过滤及多语言资源裁剪，DEX 原始字节码由 `49.11 MiB` 压缩至 `4.22 MiB`（单 DEX），APK 总大小缩减至约 `57.4 MiB`；冷启动加密存储读取全量移出主线程，并引入 Coil RGB_565 与 48 MiB 持久化海报缓存。

## 1.8.0 新特性（参照 Filmix 体验升级）

- **多源连接与快捷切换**　新增原生 **HTTPS WebDAV** 支持（可直连 NAS、Alist、CloudDrive2、Nextcloud 等）及连接测试；顶部来源胶囊支持一键弹出存储源切换面板，在阿里云盘、WebDAV 与本机目录间秒级切换。
- **播放器专属刮削策略**　内置 **Infuse、VidHub、Emby / Jellyfin、Plex、Kodi** 一键刮削策略，自动联动命名模板、标准目录、字幕同步及海报墙素材。
- **全套元数据与海报墙生成**　NFO 完整写入原名、TMDB 评分、首播日期、类型标签、简介与 `tmdbid`；支持生成剧集总览 `tvshow.nfo`、高清背景图 `fanart.jpg` 以及专为 Infuse 优化的文件夹封面 `folder.jpg`（每作品目录仅生成一次，已存在自动跳过）。
- **分组海报墙预览与批量纠偏**　预览页默认按作品聚合展示背景横幅、高清海报、TMDB 评分、类型标签与分集列表，支持点击海报查看影视详情；新增 **批量集数偏移 / 按序重排** 与 **AI 批量纠偏未匹配项**，手动搜索结果附带海报与简介。
- **可视化模板与目录树预览**　支持 `{hdr}`（杜比视界 / HDR10+）与 `{tmdbId}` 变量、点按变量快捷插入以及整理后目录树实时预览；AI 配置新增 OpenAI / DeepSeek / SiliconFlow / Gemini 一键预设与连接测试。
- **网盘浏览器增强与样式升级**　支持网盘内直接新建文件夹、仅看视频筛选、快速全选视频以及视频行内画质/杜比视界/季集微标；全面升级日间与 OLED 深色视觉层级、底部导航激活态及历史统计总览。

## 1.7.2 授权与后台说明

- **首次授权**　请先安装并登录阿里云盘。点「添加阿里云盘」会尝试在阿里云盘客户端直接打开 OpenList 的授权页，默认挂载资源库。若要使用备份盘，先点「选择空间或其他授权方式」。请核对授权对象与读写范围后再确认。
- **回到网盘**　确认后应用会自动检查授权结果，验证并读取根目录。客户端若保留前台，请按一次返回。若只打开了阿里云盘首页，可返回后点「重新打开授权页」。不支持直达的客户端仍可通过其他方式填写已有 OpenList 授权。无需在刮刮乐中扫描或保存二维码。
- **授权边界**　内置方案继续使用 [OpenList 的一次性授权会话](https://github.com/OpenListTeam/OpenList-APIPages/blob/main/src/driver/alicloud_oa.ts)，将会话链接仅交给阿里云盘客户端，不下载授权图片。OpenList 的网页 OAuth 回调归属其服务。切回应用本身不代表授权成功，服务端明确确认后才挂载网盘。
- **安静处理**　不申请通知权限，不发送进度或完成通知。Android 13 及以上仍可能在系统「正在运行的应用」中显示数据同步服务，详见 [Android 通知权限说明](https://developer.android.com/develop/ui/views/notifications/notification-permission)。Android 8 至 12 使用普通 WorkManager 任务，单次执行受系统时限约束，建议超大目录分批整理。中断后请在历史中核对已完成项。

## 整理流程

| 搜索网盘 | 选择改名项 | 查看结果 | 切换外观 |
| :---: | :---: | :---: | :---: |
| ![搜索与多选](docs/images/search.png) | ![原名与目标名称](docs/images/preview.png) | ![批次结果及撤销](docs/images/result.png) | ![外观模式预览](docs/images/appearance.png) |

截图来自 Android 模拟器，使用独立测试目录和示例媒体数据。

1. **连接存储**　在「网盘」选择阿里云盘或本机文件夹。默认云盘接入通过内置的第三方 OpenList 完成授权与续期。请核对授权对象、范围以及资源库或备份盘。授权涉及网盘文件读写，仅在接受该授权范围时继续。
2. **配置 TMDB**　打开「设置 → TMDB 配置 → 如何配置？」。在 [TMDB 账号 API 设置](https://www.themoviedb.org/settings/api) 获取 API Key 或 Read Access Token，填写后测试连接并保存。
3. **选择媒体**　按名称、创建时间、修改时间、大小或类型排序。支持自然排序、列表与网格、文件夹置顶和返回定位。搜索可选当前目录的直接子项或整个已连接空间。未建立索引的挂载需要逐目录查找，大型网盘建议缩小范围。
4. **核对预览**　识别后检查海报、年份、季集、原名和新名。点铅笔可按名称或 TMDB ID 纠偏。文件与文件夹可独立勾选，支持全选和反选。提交前请核对跨筛选项的总数及关联字幕。
5. **确认与撤销**　进度和取消操作只在应用内显示。取消时会保留已完成的操作。历史按批次保存原名、目标名称和位置。撤销前请保留原始目录，核对目标位置是否有同名文件。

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
- [云盘、数据库及 TMDB 服务](app/src/main/java/com/cloudscrape/app/data) · [后台任务](app/src/main/java/com/cloudscrape/app/work)
- [单元测试](app/src/test) · [隔离模拟器测试](app/src/androidTest) · [依赖版本](gradle/libs.versions.toml)

CloudScrape 是独立客户端。OpenList 组件及对应源码、许可证和版本校验信息见 [第三方声明](third_party/NOTICE.txt)。本项目与阿里云盘、OpenList 及所提到的播放器没有官方隶属关系。

This product uses the TMDB API but is not endorsed or certified by TMDB.


### 发布后续补丁

已内置 GitHub Actions 自动发版工作流（`.github/workflows/release.yml`）。只需同步递增 `app/build.gradle.kts` 中的 `versionCode` 与 `versionName`，可选添加 `docs/release-notes/vX.Y.Z.md`，提交后推送对应 Tag（如 `git tag v1.8.2 && git push origin v1.8.2`），GitHub Actions 即会在云端自动完成测试、Lint、原证书签名、证书指纹比对、生成 `.sha256` 与 `CloudScrape-update.json` 并发布为最新正式版。

如需本地手动打包，可用原签名生成 `CloudScrape-X.Y.Z-release.apk`，运行 `python3 scripts/update-manifest.py CloudScrape-X.Y.Z-release.apk`，并将 APK、SHA-256 与 `CloudScrape-update.json` 上传至同一正式版 `vX.Y.Z`。应用正常检查时使用 [GitHub Releases API](https://docs.github.com/en/rest/releases/releases#get-the-latest-release) 提供的安装包摘要，JSON 清单用于启用镜像时的备用查询。
