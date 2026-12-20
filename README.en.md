# SysTrace · Android System Activity Audit

**简体中文** | [English](README.en.md) · [中文主文档](README.md)

SysTrace is an Android activity-audit toolchain: a read-only Magisk / KernelSU / APatch collector, an LSPosed hook that adds caller identity inside `system_server`, and a Liquid Glass audit-console app (`com.systrace.hook`). It records system events into one strict 10-column TSV timeline with search, stats, replay, AI explanation and export.

> **Related project — LiquidGlassPill**: the Liquid Glass capsule dock and refractive lens used by this app were extracted into a cross-platform component library for Windows / macOS / Android / iOS / Web: **[zbwhdzz/yetai-boli-yaowan-zujian](https://github.com/zbwhdzz/yetai-boli-yaowan-zujian)**.


## Highlights

- **Unified 10-column TSV timeline**: ISO time, epoch ms, boot id, pid, uid, process, category, action, target, detail.
- **23 categories**: all, high-risk, anomaly, activity, process, package, permission, AppOps, settings, window, system, events, framework, kernel, alarm, job, service, power, keyguard, network, notification, clipboard, exec.
- **Read-only collector module**: logcat events, framework logs, kernel/SELinux, state diffs, network five-tuples, WakeLock/VPN/lock-state probes and external `.log` mirror; no `post-fs-data.sh`, no `system.prop`, no `sepolicy.rule`, no system-partition writes.
- **LSPosed hook**: hooks system services to capture caller uid and written values for settings, permissions, AppOps, notifications, clipboard and activity/process events. Includes a boot-stability fuse (`Guard`).
- **Liquid Glass audit console**:
  - top category capsule (`LiquidGlassDock`) with 360 ms long-press refractive lens, drag preview, AGSL refraction/highlight on Android 13+ and graceful fallback;
  - 54 dp search ball expanding to search box and nested keyword panel;
  - grouped "Data / View / Analysis" capsules plus a glass refresh icon under the search ball;
  - floating glass quick dock (Collect / Replay / Source / Export);
  - glass bottom sheets, switches, sliders, timeline range bar and gear icon throughout.
- **Analysis**: full-library search, filters and exclude keywords, stats and daily diff, AI explain (API key stored locally only), privacy replay, bookmarks, ±10 s context, timeline export (CSV / JSON / raw rows).

## Repository layout

```text
hook/     Android app + LSPosed hook sources, build.sh
magisk/   Shell collector module directory (service.sh, bin/, app/SysTrace-Hook.apk, config.ini)
```

## Build

Requirements: Android SDK `build-tools;35.0.0` and `platforms;android-35`, JDK 17.

```bash
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk-17

# unsigned build
bash hook/build.sh dist/SysTrace-7.10-unsigned.apk

# signed build (keystore is not included in this repository)
KEYSTORE=/path/to/release.jks KS_PASS='******' KEY_ALIAS='your-alias' KEY_PASS='******' \
  bash hook/build.sh dist/SysTrace-7.10.apk
```

The build compiles both the UI and hook sources and packages `assets/xposed_init` (`-A assets`) with `classes.dex`.

## Install

1. Download `SysTrace-7.10.apk` from [Releases](https://github.com/zbwhdzz/SysTrace/releases/latest) and install it on Android 8.0+.
2. Download `SysTrace-Module-v3.70.zip` from the same Release, do **not** unzip it, and flash it directly in Magisk / KernelSU / APatch, then reboot; the module deploys to `/data/adb/modules/systrace` and collectors start 10 seconds after boot completes.
3. Enable `com.systrace.hook` in LSPosed with scope `system/0`, then reboot after updating the hook APK.
4. Open "SysTrace 审计台" and grant root.

Logs live under `/data/system/systrace/`, `/data/adb/systrace/` and `/sdcard/Download/SysTrace/`. All audit data stays on-device; network records store five-tuples only and clipboard records count + MIME only.

## License

[MIT](LICENSE) © 2026 [zbwhdzz](https://github.com/zbwhdzz). See [NOTICE.md](NOTICE.md) for third-party attribution. Full documentation is in [README.md](README.md) (Chinese).