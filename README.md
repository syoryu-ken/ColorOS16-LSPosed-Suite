# ColorOS 16 · LSPosed API 102 美化与便捷套件

面向 **一加 Ace 5 Pro（PKR110）· ColorOS 16（Android 16 / API 36）· 官方 LSPosed 2.2.1（libxposed API 102）** 打造的开源美化与效率模块合集。

> 📥 **手机端直接下载所有已签名 APK 与急救伴侣包**：前往 [**Releases → v1.0.0**](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/releases/tag/v1.0.0)

---

## ⭐ 推荐装机方案（2 个 APK 搞定美化 + 效率）

1. **[`ColorOSNova-v1.0.0-signed.apk`](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/releases/tag/v1.0.0)（星辰美学 · 6 合 1 终极美化合集）**
   - 完整合并 **明暗双壁纸（DualWall）+ 灵动状态栏（PulseBar）+ 曲面极光（EdgeAura）+ 毛玻璃美学（GlassDock）+ 灵动小白条（LiquidNav）+ 禅意锁屏（LockZen）**。
   - 已完成全套 P0/P1 实机安全加固（`system_server` 异步日志防 Watchdog、OLED AOD 五道防发灰熔断、LTPO 120Hz 空载保护、多用户隔离、去全局 View Hook）。
   - 作用域：`system`、`com.android.systemui`、`com.android.launcher`（模块声明 `staticScope=true`，LSPosed 自动带出）。
2. **[`QuickFlow-v1.0.0-signed.apk`](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/releases/tag/v1.0.0)（灵犀效率 · 手机便捷性全能模块）**
   - 息屏音量键盲操切歌/手电筒、状态栏双击息屏/横滑调亮度/长按快捷动作、解除全应用 `FLAG_SECURE` 截屏黑屏与强制小窗分屏、剪贴板静默提示+常用短语库、冗余通知过滤、插拔充电不亮屏、180° 倒置旋转。
   - 控制中心原生快捷磁贴：**咖啡因常亮磁贴** + **高级重启磁贴**。
   - 作用域：`system`、`com.android.systemui`。
3. 可选安全伴侣：[`ColorOSNova-Rescue-Helper-v1.0.0.zip`](https://github.com/syoryu-ken/ColorOS16-LSPosed-Suite/releases/tag/v1.0.0)（KernelSU / Magisk 连续 3 次开机失败防卡米守护 + 管理器 Action 一键重启 SystemUI 并采集日志）。

> ⚠️ **互斥提示**：启用 **ColorOSNova（6 合 1）** 时，**请勿同时启用** 下方 6 个独立美化包，以免双重 Hook 导致视图叠加。

---

## 📦 全量 18 个模块清单（全部通过 352/352 单元测试与 v3 签名校验）

### 旗舰合集（2 个）
| 模块 | 包名 | 作用域 | 简介 |
|---|---|---|---|
| **ColorOSNova** | `io.github.colorosnova` | `system`, `systemui`, `launcher` | 6 合 1 美化合集（已做 P0/P1 实机深度加固，50 项测试） |
| **QuickFlow** | `io.github.quickflow` | `system`, `systemui` | 6 大日常便捷引擎 + 咖啡因/高级重启原生磁贴（42 项测试） |

### 专项便捷 / 体验增强模块（10 个，按需选装）
| 模块 | 包名 | 作用域 | 简介 |
|---|---|---|---|
| **VolumePro** | `io.github.volumepro` | `system`, `systemui` | 15/30/45/60 级细腻音量、面板快收、按 App 独立音量 |
| **AppVault** | `io.github.appvault` | `system`, `systemui` | 最近任务隐私模糊、按 App 自动常亮、120Hz 高刷解锁 |
| **HapticCraft** | `io.github.hapticcraft` | `system`, `systemui` | 一加 X 轴马达 4 套手感曲线、夜间柔振、事件振感 + 实机试振台 |
| **AutoClean** | `io.github.autoclean` | `system`, `systemui` | 关键词/正则通知降噪、250 条本地通知黑匣子（防撤回） |
| **FloatDock** | `io.github.floatdock` | `systemui` | 6.78 寸大屏左右边缘轻滑 6 扇区毛玻璃快捷轮盘 |
| **ScreenTone** | `io.github.screentone` | `system`, `systemui` | 深夜超暗暖色护眼滤镜（70% 防黑屏上限）+ 按 App 显示策略 + 原生磁贴 |
| **KeyForge** | `io.github.keyforge` | `system`, `systemui` | 电源键双击/三击自定义（扫一扫/付款码/手电筒）+ 音量±组合键 |
| **AodCraft** | `io.github.aodcraft` | `systemui` | 息屏显示日/夜亮度、充电进度环与铭文、5 分钟防烧屏微移 |
| **NetPulse** | `io.github.netpulse` | `systemui` | 状态栏上下行双行网速、零流量隐身、峰值变色、息屏零唤醒 |
| **SnapBoost** | `io.github.snapboost` | `system`, `systemui` | 截屏自动复制原图到剪贴板、静音快门、系统分享菜单净化 |

### 独立美化模块（6 个，与 `ColorOSNova` 二选一）
- **DualWall**（明暗双壁纸）· **PulseBar**（灵动状态栏）· **EdgeAura**（曲面极光）· **GlassDock**（毛玻璃美学）· **LiquidNav**（灵动小白条）· **LockZen**（禅意锁屏）

---

## 📚 工程文档与工具链
- [`SuiteDocs/`](SuiteDocs/)：10 份深度工程审计与玩机手册（含 [多模块共存冲突矩阵](SuiteDocs/05_Coexistence_Matrix.md)、[ColorOS 16 玩机与急救总手册](SuiteDocs/06_ColorOS16_Master_Guide.md)、[Hook 速查表](SuiteDocs/07_ColorOS16_Hook_Reference.md)、[续航与 OLED 报告](SuiteDocs/08_Battery_OLED_Report.md)、[API 102 热重载蓝图](SuiteDocs/09_API102_HotReload_Blueprint.md)、[R8 瘦身指南](SuiteDocs/10_APK_Shrink_R8_Guide.md)）。
- [`SuiteTools/`](SuiteTools/)：全自动 APK 验收脚本 `audit_all_apks.py`、电脑端 ADB 批量安装脚本 `install_all_adb.sh`、手机端 Root 安装脚本 `install_on_device_root.sh`、一键日志诊断收集脚本 `collect_coloros16_logs.sh` 与急救模块源码 `rescue-module/`。
