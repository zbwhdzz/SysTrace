# SysTrace · 系统活动审计

**Android 全系统活动审计工具链**：壳层只读采集（Magisk / KernelSU / APatch）+ LSPosed Hook（`system_server` 内补全调用方）+ 液态玻璃审计台 App（`com.systrace.hook`）。把系统里「谁在什么时候干了什么」整理成一条严格统一的 10 列 TSV 时间线，开机自启、持久落盘、可检索、可回放、可导出。

> **相关项目｜LiquidGlassPill**：本项目中的分类胶囊、折射镜头与液态玻璃视觉语言，已抽象为跨平台独立组件 **[zbwhdzz/yetai-boli-yaowan-zujian](https://github.com/zbwhdzz/yetai-boli-yaowan-zujian)**，支持 Windows / macOS / Android / iOS / Web，欢迎用于其它项目。


## 特性

- **统一时间线**：10 列 TSV（时间 ISO / epoch 毫秒 / boot_id / pid / uid / 进程 / 类别 / 动作 / 目标 / 详情），两层日志合并后按时间排序。
- **23 个分类**：全部、高危、异常、活动、进程、安装包、权限、AppOps、设置、窗口、系统、事件、框架、内核、闹钟、任务、服务、电源、锁屏、网络、通知、剪贴板、执行。
- **壳层只读采集**：事件 / 框架 / 内核 / 状态差分 / 网络五元组 / WakeLock / VPN / 锁屏 / 闹钟 / 外部存储镜像；不写系统分区、不碰内核镜像、无 `post-fs-data.sh`。
- **LSPosed Hook 补全调用方**：在 `system_server` 内直接记录设置写入、权限授予、AppOps、通知、剪贴板、Activity/进程/服务等事件的真实调用方 uid 与键值；带保险丝 `Guard`，连续异常会自动停挂避免反复进安全模式。
- **液态玻璃审计台**：
  - 顶部液态玻璃分类胶囊（`LiquidGlassDock`）：长按 360ms 张开圆角折射镜头，可左右拖动多选预览；Android 13+ 使用 AGSL 折射与流场高光，低版本自动降级。
  - 54dp 液态玻璃搜索球，展开为搜索框与嵌套关键字面板；分类胶囊右侧，随筛选状态点亮圆点角标。
  - 「数据 / 视图 / 分析」三个分组胶囊 + 右侧独立刷新图标按钮（全库检索、统计、合并、体检 / 折叠、忽略 / AI 分析、差异、隐私）。
  - 底部悬浮液态玻璃快捷胶囊：采集（暂停/恢复/继续，随状态变色）、回放、源（实时/全量）、导出；GPU RenderNode 轻透背景模糊，浮在日志流之上。
  - 全部弹层、卡片、开关、滑钮、时间条与齿轮图标统一为液态玻璃材质。
- **检索与分析**：全库检索、关键字/排除词、24 小时时间条、统计与差异报告、AI 分析/解读（API Key 仅保存在本机）、隐私回放、我的标记、前后 10 秒上下文、因果链、CSV / JSON / 原始行导出。
- **稳定与省心**：常驻 su shell、操作命令独立进程 + 超时、单实例锁、原子写入、自动轮转归档、文件丢失/被压缩自愈。

## 目录结构

```text
.
├── hook/                       # 审计台 + LSPosed Hook 源码
│   ├── AndroidManifest.xml      # com.systrace.hook，versionName 7.10
│   ├── assets/xposed_init       # com.systrace.log.HookEntry
│   ├── res/
│   ├── src/com/systrace/hook/ui/  # 液态玻璃 UI 与审计台
│   ├── src/com/systrace/log/      # LSPosed Hook 源码（21 个 Java 文件）
│   ├── libs/xposed-api-82.jar     # XposedBridgeApi 82（仅编译期依赖）
│   └── build.sh                 # 可移植构建脚本
├── magisk/                     # 壳层采集模块目录（service.sh、bin/、app/、config.ini）
├── LICENSE
└── NOTICE.md
```

## 环境要求

- **Android 8.0+（API 26）**，`compileSdk / targetSdk 35`，Java 8 源码。
- 审计台：普通安装即可查看本地日志；需要 root 才能读取 `/data/system/systrace` 与 `/data/adb/systrace`。
- Hook 层：LSPosed（Xposed API 82+），作用域为 `system`（Android 9+ 的 SettingsProvider / 权限服务 / AppOps 运行在 `system_server`）。
- 壳层模块：Magisk 24+ / KernelSU / APatch，按模块目录部署到 `/data/adb/modules/systrace`。
- 液态玻璃特效：`RenderEffect` 模糊需 Android 12+（API 31）；AGSL 折射与流场高光需 Android 13+（API 33）；低版本自动退化为半透明磨砂。
- 已在 Android 17 真机验证。

## 安装与使用

1. 从 [Releases](https://github.com/zbwhdzz/SysTrace/releases/latest) 下载 `SysTrace-7.10.apk` 安装到手机（覆盖安装需与旧版签名一致）。
2. 下载发布页的 `SysTrace-Module-v3.70.zip`，**不要解压**，直接在 Magisk / KernelSU / APatch 的「从本地安装」中刷入，然后重启；模块会自动部署到 `/data/adb/modules/systrace`，开机完成 10 秒后采集器自动启动。
3. 在 LSPosed 中启用 **SysTrace 审计台（com.systrace.hook）**，作用域勾选「系统」（`system/0`）；模块的 `service.sh` 在检测到 LSPosed 时也会尝试自动启用并设置作用域。更新 Hook APK 后需要重启手机生效。
4. 打开桌面的「SysTrace 审计台」，按提示授予 root 权限。

常用日志位置：

| 路径 | 内容 |
| --- | --- |
| `/data/system/systrace/live.tsv` | Hook 层实时流（10 列 TSV） |
| `/data/adb/systrace/merged/latest.tsv` | 壳层 + Hook 合并总时间线 |
| `/data/adb/systrace/merged/merged-YYYYMMDD.tsv` | 当日归档 |
| `/sdcard/Download/SysTrace/systrace-live.log` | 外部存储实时镜像（USB / 文件管理器直读） |
| `/data/adb/systrace/start.log` | 每次开机启动记录 |
| `/data/adb/systrace/hook.log` | Hook 层自愈记录 |

> 安全模式可救：模块没有 `post-fs-data.sh`、`system.prop`、`sepolicy.rule`，不在开机关键路径介入；如异常可用 Magisk 安全模式启动后删除 `/data/adb/modules/systrace`。Hook 层连续 2 次开机未稳定会写入 `/data/system/systrace/GUARD_OFF` 永久停挂，需要恢复时删除该文件与 `guard.state` 后重启。

## 从源码构建

需要：Android SDK `build-tools;35.0.0`、`platforms;android-35`，JDK 17。

```bash
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk-17

# 输出未签名 APK（仓库不包含签名私钥）
bash hook/build.sh dist/SysTrace-7.10-unsigned.apk

# 签名构建
KEYSTORE=/path/to/your-release.jks KS_PASS='******' KEY_ALIAS='your-alias' KEY_PASS='******' \
  bash hook/build.sh dist/SysTrace-7.10.apk
```

构建脚本会全量编译 `hook/src`（UI + Hook），带 `-A assets` 打包 `assets/xposed_init`，并在打包后自检入口文件与 `classes.dex`。

## 时间线格式

每一行固定 10 列，以 TAB 分隔：

```text
时间ISO  epoch毫秒  boot_id  pid  uid  进程名  类别  动作  目标  详情
```

```text
2026-12-20T12:33:15.000+0800	1797741195000	a03b64ea	1234	10145	com.example.app	SET	PUT_system	user_rotation	value=0;req=system
```

- 支持类别：`ACT PRC PKG PER OPS SET WIN SYS EVT FRM KRN ALM JOB SVC PWR KG NET NTF CLP EXE`。
- 时间线只保存在本机；网络记录仅保存连接五元组，不保存内容；剪贴板只记录条数与 MIME（可在审计台/配置中关闭）。
- `AI 分析` 仅在你主动触发时，把当前选中的日志文本发送到你在 App 内自行配置的模型接口；API Key 只存本机，不随仓库或模块分发。

## 相关项目：LiquidGlassPill

| 项目 | 说明 |
| --- | --- |
| **SysTrace**（本仓库） | Android 系统活动审计：模块 + LSPosed Hook + 审计台 App |
| **[LiquidGlassPill](https://github.com/zbwhdzz/yetai-boli-yaowan-zujian)** | 从本项目液态玻璃分类胶囊抽象出的跨平台组件：Windows (C#/WinForms) / macOS / iOS / Android / Web，同一 Canvas 渲染核心，含长按折射镜头、gooey 液态粘连、明暗主题与统一 API |

分类胶囊的原生 Android 实现位于 [`hook/src/com/systrace/hook/ui/LiquidGlassDock.java`](hook/src/com/systrace/hook/ui/LiquidGlassDock.java)；希望把同款材质用到其它平台或项目时，直接使用 LiquidGlassPill。

## 致谢与许可

- 项目代码采用 [MIT License](LICENSE) © 2026 [zbwhdzz](https://github.com/zbwhdzz)。
- 编译期依赖 `XposedBridgeApi 82`（`hook/libs/xposed-api-82.jar`）由 rovo89 提供，遵循 Apache License 2.0，仅用于编译不随 APK 二次分发。
- 更多归属说明见 [NOTICE.md](NOTICE.md)。