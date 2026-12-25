# IslandMusicUnlock（原子岛音乐解限）

<p align="left">
  <img alt="Platform" src="https://img.shields.io/badge/Platform-OriginOS%205%20%2F%206-blue?style=flat-square" />
  <img alt="Xposed API" src="https://img.shields.io/badge/libxposed-API%20101%20%2F%20102-brightgreen?style=flat-square" />
  <img alt="UI" src="https://img.shields.io/badge/UI-Miuix%20%2B%20Material%203-blueviolet?style=flat-square" />
  <img alt="License" src="https://img.shields.io/badge/License-MIT-orange?style=flat-square" />
</p>

一款基于现代 **`libxposed` API 101 / 102** 与 **Jetpack Compose** 构建的 LSPosed / Vector 模块，用于解除 OriginOS 5 / OriginOS 6 原子随身听 / 原子岛（`com.vivo.musicwidgetmix`）对第三方音乐播放器的白名单限制，支持**配置实时热重载**与 **API 102 模块代码热重载**。

---

## ✨ 特性

- **零重启配置热重载**：通过 `libxposed` 官方 `RemotePreferences`（`OnSharedPreferenceChangeListener`）与显式广播双通道同步，勾选/取消勾选播放器、切换放行策略均**实时生效**，无需重启手机，也无需强停宿主进程。
- **API 102 原生代码热重载**：完整实现 `onHotReloading` / `onHotReloaded` 与按 `HookHandle.id` 原子替换 Hook，在支持 API 102 的框架（如 Vector 2.2+）上覆盖更新模块 APK 即可热替换代码。
- **单 APK 完整解限**：不仅 Hook 原子岛白名单（`WhitelistManager`、`AppUtils`、`MainApplication`），还一并拦截云控移除黑名单（`MusicListUtils.g()`）并借宿主特权自动同步系统白名单键值（`musicwidget_list_pkg_type_key`、`resident_music_app_white_list`、`lock_music_app_white_list`），**无需额外交配 KSU / Magisk 模块**。
- **MeiloX / 第三方 MediaSession 深度适配（v1.3.0）**：在无需额外作用域的前提下，通过 `MediaSessionFeatureBridge` 自动桥接 [MeiloX](https://github.com/MeiloX/MeiloX)（`com.neoruaa.meilox`）及标准 MediaSession 播放器的高级能力到原子随身听卡片与原子岛：
  - **实时歌词与进度同步**：解析 MeiloX `MediaMetadata` 中的 `lyricInfo` JSON（兼容原始 LRC 字段），自动将 3 位毫秒标签 `[mm:ss.SSS]` 规范化为原子随身听可识别的 `[mm:ss.SS]`，并通过 `PlaybackState` 实时插值修复通用会话进度条停滞问题。
  - **歌曲收藏（红心）**：自动识别 MeiloX 通知栏红心 `CustomAction` 与 `MediaMetadata` 心形 `Rating`，双向同步红心状态并支持在原子随身听卡片直接点击收藏 / 取消收藏。
  - **播放列表与切歌**：桥接 `MediaController.getQueue()` 到原子随身听「播放列表」面板，高亮当前播放曲目并支持直接点击切歌（`skipToQueueItem` / `playFromMediaId`）。
  - **循环模式同步**：识别 MeiloX 顺序 / 单曲 / 随机循环动作，支持在卡片内双向同步与切换循环模式。
- **两种放行模式**：
  - **自选白名单模式**：自动扫描本机已安装应用并优先筛选音频/媒体类 App（标注原厂内置支持），支持搜索与手动输入包名。
  - **全局放行模式**：一键放行所有非系统黑名单（`music_black_list`）的媒体播放器。
- **KernelSU 同款双风格 UI**：
  - 默认 **Miuix** 风格（`Miuix 0.9.3`、`Monet Spec 2025` 动态取色、`PressFeedbackType.Tilt`、触底震动与可选悬浮胶囊底栏）。
  - 设置页可随时无缝切换为 **Material Design 3**（分段圆角卡片组 + Material You 动态取色）。
  - 支持 **跟随系统 / 浅色 / 深色 / 纯黑 AMOLED**、6 组圆形主题色卡与 4 种调色板风格。

---

## 📱 兼容范围与测试环境

### 实际测试环境
- **机型**：iQOO 13 (`PD2408` / `V2408A`)
- **系统**：OriginOS 5 (`PD2408_A_15.0.25.10`) · Android 15
- **宿主应用**：原子随身听 (`com.vivo.musicwidgetmix`) `5.2.0.6`（兼容 `5.2.0.3` ~ `5.2.0.6`）与 OriginOS 6 `17.0.10.2`（双配置自动识别）
- **Xposed 框架**：LSPosed `2.2.2` (`API 102` / `7954`)

> [!IMPORTANT]
> **尚未在其他机型、系统版本或框架环境下测试过**，跨版本使用前请确认原子随身听版本与 `libxposed` API 101 / 102 兼容性。

| 项目 | 要求 / 说明 |
| :--- | :--- |
| **宿主应用** | 原子随身听 (`com.vivo.musicwidgetmix`) **`5.2.0.3` ~ `5.2.0.6`**（OriginOS 5）& **`17.0.10.2`**（OriginOS 6），均已实测可用 |
| **Xposed 框架** | 支持 **`libxposed` API 101 / 102** 的现代框架（推荐 LSPosed 2.2+ / [Vector](https://github.com/JingMatrix/Vector)） |

> [!NOTE]
> 模块用纯 Kotlin 从宿主 DEX 推导混淆符号，无额外 `.so` 依赖。缓存命中时只查询宿主版本、读取 APK 元数据和符号缓存，不解压 DEX。缓存 v2 按扫描顺序记录 base 和所有 split 的绝对路径、大小、修改时间，以及宿主的 `longVersionCode` 和 `versionName`。旧版 v1 缓存自动失效。若同时保留版本和所有文件元数据原地改写 APK，需清掉宿主缓存再验证。
>
> 版本未知、文件缺失或部分 DEX 读取失败时，仍尝试利用可用的 DEX，本次结果不落盘。找不到必要锚点时按类探测选择 V5 / V17 静态配置，下一次仍可恢复自动发现。

---

## 🚀 安装与使用

1. 安装打包好的 Release APK。
2. 在 Vector / LSPosed 管理器中启用 **「原子岛音乐解限」**，确认作用域包含 **`com.vivo.musicwidgetmix`**（或在 App 首页点击「一键申请作用域」）。
3. **仅首次启用时**：强行停止一次原子随身听，随后播放一次音乐或点开原子随身听卡片唤醒宿主进程。
4. 打开本模块，首页显示 **「运行中 · Hook 19/19」** 后，前往「应用」页勾选你常用的第三方播放器（如 MeiloX、椒盐音乐、YouTube Music、Spotify 等），播放器暂停再播放或切歌即可直接上岛（MeiloX 需开启系统通知栏 / 歌词同步相关选项）。

---

## 🛠️ 本地构建与签名

### 环境要求
- JDK 17+（已在 JDK 25 + Gradle 9.6.0 下验证）
- Android SDK Platform `37`（`Miuix 0.9.3` 要求 `compileSdk = 37`）

### 编译命令
```bash
./gradlew :app:assembleRelease
```
输出文件位于 `app/build/outputs/apk/release/app-release.apk`。

### 符号解析与热重载回归

```bash
./gradlew :app:testDebugUnitTest
```

单元测试使用本机 Android SDK Build Tools 的 D8 将 Kotlin 测试类编译成 DEX，再组装临时 APK。无需宿主安装包、设备或额外原生库。测试还用模拟的 API 102 HookHandle 检查同目标替换、目标变化、旧 Hook 移除和失败重试。

真机检查建议使用同一台设备、同一个宿主版本，记录每次模块日志中的 `symbols`、耗时、成功数和失败 ID。

1. 首次升级后冷启宿主，在锚点完整时应看到 `dex`。强停再启动应看到 `cache`。若始终走 DEX，检查版本查询和缓存写入日志。
2. 在 API 102 上保持播放，覆盖安装同签名的新模块。核对宿主 PID、版本、失败 ID 和回调次数。改变配置一次应只生效一次，切歌后检查歌词和收藏。首次从旧版升级时，旧代码已注册的回调可能仍保留到宿主重启。
3. 在 API 101 上冷启并修改配置，确认广播和 RemotePreferences 仍可同步。代码更新需重启宿主。
4. 使用带 split 的测试包单独增删或更新 split，重启进程后检查是否重新扫描。模块代码热重载不会替换宿主进程已经加载的类。

### 自定义 Release 签名（可选）
默认无配置时会回退至 Debug 签名。如需使用正式签名，请在本地未跟踪的 `local.properties`（或环境变量）中配置以下任一方式：

**方式一：PKCS#8 (`.pk8`) + X.509 (`.pem`)**
```properties
# local.properties（已加入 .gitignore，切勿提交私钥）
signing.pk8=signing/release.pk8
signing.cert=signing/release.x509.pem
```
（对应环境变量：`SIGNING_PK8`、`SIGNING_CERT`）

**方式二：标准 JKS / PKCS12 Keystore**
```properties
signing.storeFile=signing/release.jks
signing.storePassword=your_store_password
signing.keyAlias=your_key_alias
signing.keyPassword=your_key_password
```
（对应环境变量：`SIGNING_STORE_FILE`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`）

---

## 🙏 特别鸣谢

- **[Greatday2233/iQOO13-OriginOS5-Modules](https://github.com/Greatday2233/iQOO13-OriginOS5-Modules)** — 感谢该项目提供的 OriginOS 5 原子岛 / 音乐组件白名单解限思路与 `saltisland` / `iqoo_origin_tweaks` 参考实现
- **[libxposed/api](https://github.com/libxposed/api)** & **[libxposed/service](https://github.com/libxposed/service)** — 现代 Xposed 模块 API 101 / 102 与热重载框架接口
- **[compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)** — Jetpack Compose Miuix 组件库与 Monet Spec 2025 动态取色
- **[tiann/KernelSU](https://github.com/tiann/KernelSU)** & **[LSPosed/LSPosed](https://github.com/LSPosed/LSPosed)** — 主题取色体系与界面设计灵感
- 哦天哪 **[Gemini Neon](https://gemini.google.com)** 大人

---

## 📄 开源许可

本项目采用 [MIT License](./LICENSE) 开源。
