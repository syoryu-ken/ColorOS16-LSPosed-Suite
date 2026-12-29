# ColorOS 16 · LSPosed API 102 美化与便捷套件

面向 **一加 Ace 5 Pro（PKR110）· ColorOS 16（Android 16 / API 36）· 官方 LSPosed 2.2.1（libxposed API 102）** 打造的开源美化与效率模块合集。

- 📦 **全部已签名 APK 与急救包直链总览**：[**Releases → v1.0.1（修复安全模式崩溃）**](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/releases/tag/v1.0.1) 或浏览 [`apk-releases` 分支](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/tree/apk-releases)
- 🔐 **全量校验清单**：[SHA256SUMS.txt](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/SHA256SUMS.txt)

---

## ⭐ 推荐装机方案（手机浏览器点下方链接直接下载）

1. **下载 [`ColorOSNova-v1.0.1-signed.apk`](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/ColorOSNova-v1.0.1-signed.apk)**（11.16 MiB · **星辰美学 6 合 1 终极美化合集**）
   - 完整合并 **明暗双壁纸（DualWall）+ 灵动状态栏（PulseBar）+ 曲面极光（EdgeAura）+ 毛玻璃美学（GlassDock）+ 灵动小白条（LiquidNav）+ 禅意锁屏（LockZen）**。
   - 已完成全套 P0/P1 实机安全加固（`system_server` 异步日志防 Watchdog、OLED AOD 五道防发灰熔断、LTPO 120Hz 空载保护、多用户隔离、去全局 View Hook）。
   - 作用域：`system`、`com.android.systemui`、`com.android.launcher`（模块声明 `staticScope=true`，LSPosed 自动带出）。
2. **下载 [`QuickFlow-v1.0.0-signed.apk`](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/QuickFlow-v1.0.0-signed.apk)**（10.60 MiB · **灵犀效率 · 手机便捷性全能模块**）
   - 息屏音量键盲操切歌/手电筒、状态栏双击息屏/横滑调亮度/长按快捷动作、解除全应用 `FLAG_SECURE` 截屏黑屏与强制小窗分屏、剪贴板静默提示+常用短语库、冗余通知过滤、插拔充电不亮屏、180° 倒置旋转。
   - 控制中心原生快捷磁贴：**咖啡因常亮磁贴** + **高级重启磁贴**。
   - 作用域：`system`、`com.android.systemui`。
3. **下载 [`ColorOSNova-Rescue-Helper-v1.0.0.zip`](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/ColorOSNova-Rescue-Helper-v1.0.0.zip)**（可选：KernelSU / Magisk 防卡米急救守护 + 管理器 Action 一键重启 SystemUI 并采集日志）。

> ⚠️ **互斥提示**：启用 **ColorOSNova（6 合 1）** 时，**请勿同时启用** 下方 6 个独立美化包，以免双重 Hook 导致视图叠加。

---

## 📦 全量 18 个模块一键直链（全部通过 353/353 单元测试与 v3 签名校验）

### 专项便捷 / 体验增强模块（10 个，按需选装）
| 模块 | 作用域 | 简介 | 手机直链下载 |
|---|---|---|---|
| **VolumePro** | `system`, `systemui` | 15/30/45/60 级细腻音量、面板快收、按 App 独立音量 | [VolumePro-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/VolumePro-v1.0.0-signed.apk) |
| **AppVault** | `system`, `systemui` | 最近任务隐私模糊、按 App 自动常亮、120Hz 高刷解锁 | [AppVault-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/AppVault-v1.0.0-signed.apk) |
| **HapticCraft** | `system`, `systemui` | 一加 X 轴马达 4 套手感曲线、夜间柔振、事件振感 + 实机试振台 | [HapticCraft-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/HapticCraft-v1.0.0-signed.apk) |
| **AutoClean** | `system`, `systemui` | 关键词/正则通知降噪、250 条本地通知黑匣子（防撤回） | [AutoClean-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/AutoClean-v1.0.0-signed.apk) |
| **FloatDock** | `systemui` | 6.78 寸大屏左右边缘轻滑 6 扇区毛玻璃快捷轮盘 | [FloatDock-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/FloatDock-v1.0.0-signed.apk) |
| **ScreenTone** | `system`, `systemui` | 深夜超暗暖色护眼滤镜（70% 安全上限）+ 按 App 显示策略 + 原生磁贴 | [ScreenTone-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/ScreenTone-v1.0.0-signed.apk) |
| **KeyForge** | `system`, `systemui` | 电源键双击/三击自定义（扫一扫/付款码/手电筒）+ 音量±组合键 | [KeyForge-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/KeyForge-v1.0.0-signed.apk) |
| **AodCraft** | `systemui` | 息屏显示日/夜亮度、充电进度环与铭文、5 分钟防烧屏微移 | [AodCraft-v1.0.1-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/AodCraft-v1.0.1-signed.apk) |
| **NetPulse** | `systemui` | 状态栏上下行双行网速、零流量隐身、峰值变色、息屏零唤醒 | [NetPulse-v1.0.1-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/NetPulse-v1.0.1-signed.apk) |
| **SnapBoost** | `system`, `systemui` | 截屏自动复制原图到剪贴板、静音快门、系统分享菜单净化 | [SnapBoost-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/SnapBoost-v1.0.0-signed.apk) |

### 独立美化模块（6 个，与 `ColorOSNova` 二选一）
- **DualWall（明暗双壁纸）**：[DualWall-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/DualWall-v1.0.0-signed.apk)
- **PulseBar（灵动状态栏）**：[PulseBar-v1.0.1-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/PulseBar-v1.0.1-signed.apk)
- **EdgeAura（曲面极光）**：[EdgeAura-v1.0.1-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/EdgeAura-v1.0.1-signed.apk)
- **GlassDock（毛玻璃美学）**：[GlassDock-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/GlassDock-v1.0.0-signed.apk)
- **LiquidNav（灵动小白条）**：[LiquidNav-v1.0.0-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/LiquidNav-v1.0.0-signed.apk)
- **LockZen（禅意锁屏）**：[LockZen-v1.0.1-signed.apk](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/raw/apk-releases/LockZen-v1.0.1-signed.apk)

---

## 📚 工程文档与工具链
- [`SuiteDocs/`](SuiteDocs/)：10 份深度工程审计与玩机手册（含 [多模块共存冲突矩阵](SuiteDocs/05_Coexistence_Matrix.md)、[ColorOS 16 玩机与急救总手册](SuiteDocs/06_ColorOS16_Master_Guide.md)、[Hook 速查表](SuiteDocs/07_ColorOS16_Hook_Reference.md)、[续航与 OLED 报告](SuiteDocs/08_Battery_OLED_Report.md)、[API 102 热重载蓝图](SuiteDocs/09_API102_HotReload_Blueprint.md)、[R8 瘦身指南](SuiteDocs/10_APK_Shrink_R8_Guide.md)）。
- [`SuiteTools/`](SuiteTools/)：全自动 APK 验收脚本 `audit_all_apks.py`、电脑端 ADB 批量安装脚本 `install_all_adb.sh`、手机端 Root 安装脚本 `install_on_device_root.sh`、一键日志诊断收集脚本 `collect_coloros16_logs.sh` 与急救模块源码 `rescue-module/`。
