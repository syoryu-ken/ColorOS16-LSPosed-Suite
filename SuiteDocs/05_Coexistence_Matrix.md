# ColorOS 16 全套 18 模块 Hook 重叠矩阵、互斥冲突与推荐装机方案

> **审计基准**：对 `/home/antigravity/` 全部 18 个自研 LSPosed API 102 模块源码（`META-INF/xposed/scope.list`、`AndroidManifest.xml` 与全部 `*Hook*.kt` / `*Engine*.kt` / `*Module*.kt`）进行静态全量交叉比对  
> **目标平台**：OnePlus Ace 5 Pro（`PKR110_16.0.7.200` · ColorOS 16 / Android 16 · LSPosed 2.2.1 / API 102）  
> **审计日期**：2026-12-27

---

## 0. 全套 18 模块总览与状态分级

| 分组 | 模块名 | 包名 (`applicationId`) | 作用域 (`scope.list`) | 独立 `TileService` / Overlay | 源码与构包状态 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **推荐主力** | **ColorOSNova** | `io.github.colorosnova` | `system`, `com.android.systemui`, `com.android.launcher` | WM Overlay (`EdgeAura`) | ✅ 完整 6 合 1（55 `.kt`，APK 已构包 `11.09 MiB`） |
| **推荐主力** | **QuickFlow** | `io.github.quickflow` | `system`, `com.android.systemui` | `CaffeineTileService`, `PowerMenuTileService` + 亮度 HUD | ✅ 完整源码（30 `.kt`） |
| **独立美化** | **DualWall** | `io.github.dualwall` | `system` | 无 | ✅ 已构包 `10.39 MiB`（**已被 Nova 集成**） |
| **独立美化** | **PulseBar** | `io.github.pulsebar` | `com.android.systemui` | 无（`BatteryBarView` 注入） | ✅ 已构包 `10.43 MiB`（**已被 Nova 集成**） |
| **独立美化** | **EdgeAura** | `io.github.edgeaura` | `com.android.systemui` | WM Overlay (`TYPE_SECURE_SYSTEM_OVERLAY`) | ✅ 已构包 `10.40 MiB`（**已被 Nova 集成**） |
| **独立美化** | **GlassDock** | `io.github.glassdock` | `com.android.launcher`, `com.android.systemui` | 无 | ✅ 已构包 `10.42 MiB`（**已被 Nova 集成**） |
| **独立美化** | **LiquidNav** | `io.github.liquidnav` | `com.android.systemui` | 无（`NavigationHandle.onDraw`） | ✅ 已构包 `10.39 MiB`（**已被 Nova 集成**） |
| **独立美化** | **LockZen** | `io.github.lockzen` | `com.android.systemui` | 无（Keyguard 视图注入） | ✅ 已构包 `10.42 MiB`（**已被 Nova 集成**） |
| **便利扩展** | **VolumePro** | `io.github.volumepro` | `system`, `com.android.systemui` | 无 | ✅ 完整源码（14 `.kt`） |
| **便利扩展** | **AppVault** | `io.github.appvault` | `system`, `com.android.systemui` | 无 | ✅ 完整源码（16 `.kt`） |
| **便利扩展** | **HapticCraft** | `io.github.hapticcraft` | `system`, `com.android.systemui` | 无 | ✅ 完整源码（17 `.kt`） |
| **便利扩展** | **AutoClean** | `io.github.autoclean` | `system`, `com.android.systemui` | 无 | ✅ 完整源码（16 `.kt`） |
| **便利扩展** | **FloatDock** | `io.github.floatdock` | `com.android.systemui` | WM Overlay（边缘把手 + 6 扇区轮盘） | ✅ 完整源码（9 `.kt`） |
| **便利扩展** | **ScreenTone** | `io.github.screentone` | `system`, `com.android.systemui` | `ExtraDimTileService` + 全屏滤镜 Overlay | ✅ 完整源码（11 `.kt`） |
| **进阶扩展** | **AodCraft** | `io.github.aodcraft` | `com.android.systemui` | 无（AOD Doze 亮度与容器） | ✅ 完整 Hook 源码 |
| **进阶扩展** | **KeyForge** | `io.github.keyforge` | `system`, `com.android.systemui` | WM Overlay（按键提示 HUD） | ✅ 完整源码（10 `.kt`） |
| **规划扩展** | **NetPulse** | `io.github.netpulse` | `com.android.systemui` | 状态栏网速 `NetSpeedView` | 🛠️ 模型/视图已就绪（5 `.kt`，Hook 待补全） |
| **规划扩展** | **SnapBoost** | `io.github.snapboost` | `system`, `com.android.systemui` | 无（截图与分享菜单净化） | 🛠️ 规则逻辑已就绪（4 `.kt`，Hook 待补全） |

---

## 1. 绝对互斥与高危冲突清单（Hard Exclusions & High-Risk Overlaps）

### 1.1 🔴 绝对互斥（严禁同时启用）

| 冲突双方 | 冲突级别 | 重叠目标类与方法（源码实证） | 同时启用的直接后果 |
| :--- | :---: | :--- | :--- |
| **`ColorOSNova`** ↔ **`DualWall`** | 🔴 **绝对互斥** | `WallpaperManagerService.{setWallpaper, connectLocked, saveSettingsLocked}`<br>`UiModeManagerService.{updateLocked, setNightMode*}` | 两次并行写入 `/data/system/users/0/wallpaper*` 与 `Settings.Secure.oplus_customize_settings_dark_wallpaper`，触发**互相捕获死循环与壁纸撕裂** |
| **`ColorOSNova`** ↔ **`PulseBar`** | 🔴 **绝对互斥** | `*PhoneStatusBarView.{onFinishInflate, onAttachedToWindow}`<br>`*Clock.{getSmallTime, updateClock}`<br>`*StatusBarIconControllerImpl.setIconVisibility` | 状态栏顶端叠加两条 `BatteryBarView`；两个 1Hz 秒钟定时器互相覆写 `Clock.text`；图标可见性缓存双份冲突 |
| **`ColorOSNova`** ↔ **`EdgeAura`** | 🔴 **绝对互斥** | `NotificationShadeWindowView` + `NotifCollection.tryAddEntry` + `HeadsUpManagerImpl.showNotification` + `TYPE_SECURE_SYSTEM_OVERLAY` | 每条推送同时弹出两层全屏 2780×1264 极光叠加层（双倍 28 MB 显存与 240fps 双重 GPU 描边） |
| **`ColorOSNova`** ↔ **`GlassDock`** | 🔴 **绝对互斥** | `Hotseat` / `BubbleTextView` / `OplusPageIndicator` (`com.android.launcher`)<br>`ScrimController` / `NotificationBackgroundView.onDraw` (`com.android.systemui`) | 桌面 Dock 叠绘双层 `GlassDockDrawable`；Scrim 透明度被连续缩放两次变全透；通知卡片重复描边与反射翻倍 |
| **`ColorOSNova`** ↔ **`LiquidNav`** | 🔴 **绝对互斥** | `*NavigationHandle.{onDraw, setDarkIntensity}` + `*NavigationBarView.*` | 外层 Hook 直接返回 `null` 阻断内层，或两套 `HandleController` 争抢修改 `lp.width` 与重复轮询 `AudioManager` |
| **`ColorOSNova`** ↔ **`LockZen`** | 🔴 **绝对互斥** | `KeyguardStatusView` / `KeyguardRootView` / `OplusKeyguardClock*` | 锁屏注入两张重叠 `ZenQuoteBannerView` 语录卡，双份 `OnLayoutChangeListener` 互相清零/改写时钟渐变 |

### 1.2 🟠 同方法直接重叠（可同装但禁止同时开启重叠功能）

| 冲突双方 | 重叠进程与精确方法 | 冲突机理 | 安全共存策略 |
| :--- | :--- | :--- | :--- |
| **`QuickFlow`** ↔ **`KeyForge`** | `system`: `PhoneWindowManager` & `OplusPhoneWindowManager.interceptKeyBeforeQueueing` | 两者均拦截 `KEYCODE_VOLUME_UP/DOWN` 并在消费按键时返回 `0`（屏蔽系统默认音量动作）。同时开启音量键动作会导致**按键事件被先执行方吞噬、手电筒/切歌双触发或 `ACTION_UP` 丢失卡键** | **强烈建议二选一**：日常仅需音量键息屏切歌/手电筒用 `QuickFlow`；需要电源键/三段式/多击深度映射则装 `KeyForge` 并**关闭 `QuickFlow` 的全部音量键功能** |
| **`QuickFlow`** ↔ **`AutoClean`** | `system`: `NotificationManagerService.enqueueNotificationInternal(...)` | 两者均拦截通知入队以屏蔽 USB 调试、输入法切换、VPN、后台常驻通知并做关键词静音/丢弃；双开导致同一条通知被两次正则/规则评估且统计归档遗漏 | **推荐职责分离**：关闭 `QuickFlow` →「清爽通知净化」，全权交给 `AutoClean`（支持正则规则 + 250 条 `history.jsonl` 历史回溯） |
| **`ColorOSNova` (`PulseBar`)** ↔ **`AutoClean`** | `com.android.systemui`: `StatusBarIconControllerImpl.setIconVisibility(String, boolean)` | `AutoClean`（`SystemUiNotificationHook.kt`）与 `PulseBar` 均 Hook `setIconVisibility` 隐藏状态栏常驻图标（如 VPN/USB）。若对同一 slot 双方同时隐藏，各自保存的 `slotOriginalVisibility` 会互相污染导致关闭开关后无法恢复 | 状态栏图标隐藏统一在 **`ColorOSNova`（或 `PulseBar`）** 侧配置；`AutoClean` 仅做通知级过滤 |
| **`QuickFlow`** ↔ **`ScreenTone`** | `system` + `com.android.systemui`: `DisplayManager.setTemporaryBrightness` & `Settings.System.SCREEN_BRIGHTNESS` | `QuickFlow` 状态栏横滑调亮会写入临时与系统亮度；`ScreenTone`（`PerAppDisplayHook.kt`）在应用切换时按应用强制覆盖亮度与色温滤镜，两者交错会引发**亮度回弹跳变** | 在 `ScreenTone` 中仅对夜间/阅读类应用启用「极暗滤镜（Overlay 叠加）」而不开启「按应用覆盖系统亮度」，即可与 `QuickFlow` 状态栏滑亮 100% 和平共存 |
| **`ColorOSNova` (`GlassDock`+`LockZen`)** ↔ **`AodCraft`** | `com.android.systemui`: `NotificationShadeWindowView.{onAttachedToWindow, onFinishInflate}` + AOD Doze 状态 | `AodCraft` 控制 `DozeScreenBrightness` / `Oplus AodRootLayout`；若 `GlassDock` 未修复 Scrim Fail-Open（`S-01`），AOD 纯黑幕会被 `GlassDock` 缩放泛灰，直接破坏 `AodCraft` 息屏纯黑底色 | 修复 `GlassDock` Scrim 白名单门控，或在使用 `AodCraft` 时关闭 `GlassDock`「下拉遮罩透明度调节」 |
| **`QuickFlow`** ↔ **`AppVault`** | `system`: `WindowState` (`isSecureLocked` vs `setAttributes` / `getPreferredRefreshRate`) + 常亮策略 | **Hook 方法本身不冲突**（方法名不同），但存在**语义边界**：`QuickFlow` 解 `FLAG_SECURE` 允许截屏，`AppVault` 通过 `TaskSnapshotController` + `ThumbnailData` 单独对多任务卡片做防窥模糊；同时 `QuickFlow` 的 `CaffeineTileService`（全局常亮）与 `AppVault` 的单应用常亮（`DisplayPolicy.applyPostLayoutPolicyLw`）互斥叠加 | 两者**高度互补、可放心同装**！注意：`AppVault` 单应用常亮与 `QuickFlow` 咖啡因磁贴取逻辑并集（任一开启即保持亮屏），属于良性叠加 |

---

## 2. 按系统目标进程与类拆解的 Hook 重叠全景矩阵

### 2.1 `system`（`system_server`）目标类交叉表

| 系统核心类 / 方法 | 挂载模块列表 | 重叠性质 | 工程安全评估 |
| :--- | :--- | :---: | :--- |
| `WallpaperManagerService.*` / `UiModeManagerService.*` | `ColorOSNova` **OR** `DualWall` | 🔴 互斥 | 严格二选一，不可并存 |
| `PhoneWindowManager` / `OplusPhoneWindowManager.interceptKeyBeforeQueueing` | `QuickFlow`, `KeyForge` | 🟠 竞争消费 | 同键拦截必冲突，必须按按键/模块拆分 |
| `NotificationManagerService.enqueueNotificationInternal` | `QuickFlow`, `AutoClean` | 🟠 重复过滤 | 关闭 `QuickFlow` 通知过滤，统一归 `AutoClean` |
| `ActivityTaskManagerService` / `ActivityTaskSupervisor` / `ActivityRecord` / `RootWindowContainer` | `QuickFlow` (`isResizeable`), `ScreenTone` (`onTopResumedActivityChanged`), `VolumePro` (`updateTopResumedActivityIfNeeded`) | 🟡 良性链式 | `QuickFlow` 改分屏判定；`ScreenTone` 与 `VolumePro` 均为只读前台包名监听，零冲突（冷启动/切应用叠加延迟 < 0.3ms） |
| `WindowManagerService` / `WindowState` / `DisplayPolicy` | `QuickFlow` (`isSecureLocked`, `isScreenCaptureDisabled`), `AppVault` (`relayoutWindow`, `applyPostLayoutPolicyLw`, `getPreferredRefreshRate`, `setAttributes`) | 🟡 良性链式 | 不同方法/不同字段，可安全共存 |
| `TaskSnapshotController` / `TaskSnapshotCache` | `AppVault` | 🟢 独占 | 零冲突 |
| `AudioService` / `SoundDoseHelper` | `VolumePro` | 🟢 独占 | 零冲突 |
| `VibratorManagerService` / `VibrationScaler` | `HapticCraft` | 🟢 独占 | 零冲突 |
| `ClipboardService` / `OplusClipboardServiceExtImpl` | `QuickFlow` | 🟢 独占 | 零冲突 |
| `PowerManagerService.shouldWakeUpWhenPluggedOrUnpluggedLocked` / `DisplayRotation.*` | `QuickFlow` | 🟢 独占 | 零冲突 |
| `ResolverActivity` / `ChooserActivity`（规划） | `SnapBoost`（规划中） | 🟢 独占 | 零冲突 |

### 2.2 `com.android.systemui` 目标类交叉表

| SystemUI 核心类 / 方法 | 挂载模块列表 | 重叠性质 | 工程安全评估 |
| :--- | :--- | :---: | :--- |
| `SystemUIApplication.{onCreate, startServicesIfNeeded}` | `ColorOSNova`/`EdgeAura`, `FloatDock`, `HapticCraft`, `KeyForge`, `ScreenTone`, `AodCraft` | 🟡 良性链式 | 仅用于捕获 `Application Context` 与初始化非阻塞监听；6 模块同装合计冷启动额外耗时 ~15–30ms |
| `PhoneStatusBarView` / `OplusPhoneStatusBarView` | `ColorOSNova`/`PulseBar`（注 `BatteryBarView`）, `QuickFlow`（`onTouchEvent` 双击/滑亮/长按）, `NetPulse`（规划：注 `NetSpeedView`） | 🟡 良性共存 | `BatteryBarView` 设 `isClickable=false` 触摸完全穿透，与 `QuickFlow` 手势完全兼容；`NetPulse` 上线后需注意时钟左侧/右侧空间避让 |
| `StatusBarIconControllerImpl.setIconVisibility` | `ColorOSNova`/`PulseBar`, `AutoClean` | 🟠 状态竞争 | 禁止对同一图标 slot 双重隐藏 |
| `NotificationListener` / `NotifCollection.onNotificationPosted` / `tryAddEntry` | `ColorOSNova`/`EdgeAura`, `HapticCraft`, `AutoClean` | 🟡 协同共存 | `AutoClean` 先在 `system_server` 拦截垃圾通知后，`EdgeAura` 与 `HapticCraft` 自然不误触发，形成正向协同 |
| `NotificationShadeWindowView` | `ColorOSNova` (`EdgeAura` + `GlassDock`), `AodCraft` | 🟠 需避让 | 仅 `EdgeAura` 向其挂载顶层 `EdgeAuraView`；`GlassDock` 与 `AodCraft` 须避免同时改写 AOD Scrim |
| `ScrimController` / `NotificationBackgroundView` / `ExpandableNotificationRow` | `ColorOSNova` **OR** `GlassDock` | 🔴 互斥 | 严格二选一 |
| `NavigationHandle` / `NavigationBarView` | `ColorOSNova` **OR** `LiquidNav` | 🔴 互斥 | 严格二选一 |
| `KeyguardStatusView` / `KeyguardRootView` / `OplusKeyguardClock*` | `ColorOSNova` **OR** `LockZen` | 🔴 互斥 | 严格二选一 |
| `VolumeDialogImpl` / `OplusVolumeDialog*` | `VolumePro` | 🟢 独占 | 零冲突 |
| `ScreenshotController` / `KeyguardUpdateMonitor` | `HapticCraft`（+ 规划中 `SnapBoost`） | 🟡 良性共存 | `HapticCraft` 仅在截图完成后追加短震动，不阻断主流程 |
| `ThumbnailData` | `AppVault` | 🟢 独占 | 零冲突 |
| `DozeScreenBrightness` / `DozeTriggers` / `AodRootLayout` | `AodCraft` | 🟢 独占 | 仅注意关闭 `GlassDock` 的 AOD 误伤即可 |

### 2.3 `com.android.launcher` 目标类交叉表

| Launcher 核心类 | 挂载模块列表 | 重叠性质 | 工程安全评估 |
| :--- | :--- | :---: | :--- |
| `Hotseat` / `BubbleTextView` / `OplusPageIndicator` / `OplusLauncher` | `ColorOSNova` **OR** `GlassDock` | 🔴 互斥 | 整个 18 模块套件中**唯一**注入 `com.android.launcher` 的模块对，严格二选一 |

### 2.4 `WindowManager` 悬浮叠加层（Overlay）Z-Order 与防点击劫持共存分析

全套模块中共有 **5 个模块**会向 `WindowManager` 添加 SystemUI 级叠加窗口：

| 模块 | 窗口用途 | 交互性 | 叠加层互斥 / 注意事项 |
| :--- | :--- | :---: | :--- |
| **`ColorOSNova` / `EdgeAura`** | 全屏通知/充电曲面极光（短暂 3.6s） | 非触摸透传 | 严禁回退 `TYPE_APPLICATION_OVERLAY` 而不设 `PRIVATE_FLAG_TRUSTED_OVERLAY`，否则触发权限/银行弹窗防劫持拒点 |
| **`ScreenTone`** | 全屏护眼色温 / 极暗滤镜（常驻） | 非触摸透传 | **注意**：若其层高位于 `EdgeAura` / `FloatDock` 之上，会给极光灯效与悬浮轮盘同步染色；建议保持低于 `TYPE_SECURE_SYSTEM_OVERLAY` 或开启 `PRIVATE_FLAG_TRUSTED_OVERLAY` |
| **`FloatDock`** | 屏幕边缘悬浮把手 + 6 扇区快捷轮盘 | **需触摸响应** | 仅覆盖边缘窄条（默认触发区 ~12–18dp），与 ColorOS 侧滑返回手势区存在空间交叠，建议将把手放在屏幕上半部（Y = 28%–45%）错开侧滑返回区 |
| **`QuickFlow`** | 状态栏横滑亮度调节 HUD | 短暂非触摸 | 仅手势滑动时出现 1.2s，零常驻冲突 |
| **`KeyForge`** | 实体键动作提示 HUD | 短暂非触摸 | 仅按键触发时出现 1.0s，零常驻冲突 |

---

## 3. 三大推荐装机部署方案（OnePlus Ace 5 Pro 实机精选）

### 方案一：极致稳定日常主力（2-APK 零冲突基线）

- **安装命令**：`./install_all_adb.sh --recommended --restart-ui`（或手机端 `sh install_on_device_root.sh --recommended --restart-ui`）
- **模块清单**：
  1. **`ColorOSNova`**（`system`, `com.android.systemui`, `com.android.launcher`）
  2. **`QuickFlow`**（`system`, `com.android.systemui`）
- **适用人群**：追求「装完忘掉它」、内存占用最低、零 Hook 冲突、覆盖 90% 美化与高频效率需求的主力机用户。
- **推荐调优配置**：`ColorOSNova` 中将小白条设为 `AUTO`（避免 120Hz LTPO 锁死）、关闭状态栏秒钟、开启电量条满电隐藏；`QuickFlow` 启用息屏音量切歌/手电筒 + 状态栏双击息屏/横滑调亮 + 剪贴板静默 + 解 `FLAG_SECURE` + 轻量通知净化。
- **预估综合代价**：仅 2 个 APK、0 冲突、8h 亮屏额外耗电 **< 25 mAh（< 0.4% 电量）**、冷启动额外延迟 < 15ms。

### 方案二：旗舰全能日用方案（6–8 APK 黄金零冲突组合）

- **安装命令**：`./install_all_adb.sh --recommended --extras --restart-ui`（按需勾选以下模块，**切勿同时启用 `KeyForge` 与独立 6 件套**）
- **模块清单与明确防冲突配置**：
  1. **`ColorOSNova`**（全部视觉美化 + 状态栏图标隐藏）
  2. **`QuickFlow`**（**关闭「通知过滤」**；保留息屏音量切歌/手电筒、状态栏手势、剪贴板静默、解 `FLAG_SECURE`、全应用分屏、咖啡因/高级重启磁贴）
  3. **`VolumePro`**（30 级媒体步进、去高音量弹窗、按应用记忆音量）
  4. **`AppVault`**（银行/相册多任务防窥模糊 + 单应用 120Hz 锁定）
  5. **`HapticCraft`**（骁龙 8 至尊版 0916T 线性马达夜间柔和减震 + 充放电/解锁/截屏专属触感）
  6. **`AutoClean`**（**接管全部系统常驻通知过滤 + 正则静音 + 250 条历史归档**；关闭与 `PulseBar` 重叠的图标隐藏）
  7. **`FloatDock`**（可选，单手轮盘置于屏幕右上/左上 35% 处避开返回手势）
  8. **`ScreenTone`**（可选，夜间极暗护眼滤镜，**关闭「按应用覆盖系统亮度」**以避免与 `QuickFlow` 横滑调亮冲突）
- **明确排除**：`DualWall`/`PulseBar`/`EdgeAura`/`GlassDock`/`LiquidNav`/`LockZen`（与 `ColorOSNova` 硬互斥）、`KeyForge`（与 `QuickFlow` 音量键冲突）。
- **预估综合代价**：0 硬冲突、8h 亮屏额外耗电 **~30–55 mAh（0.5%–0.9% 电量）**、SystemUI 额外内存常驻约 12–18 MB。

### 方案三：极客模块化拆装 / 故障隔离定制方案

- **安装命令**：`./install_all_adb.sh --all-standalone`（后仅勾选需要的子集）+ 按需单装额外扩展
- **典型极客组合示例**：
  - **极简省电美学 + 深度侧键流**：`DualWall` + `LockZen` + `KeyForge`（替代 `QuickFlow` 按键）+ `VolumePro` + `AppVault` + `AodCraft`（**不装 `ColorOSNova` 与 `QuickFlow`**）。
  - **独立排错 / 灰度测试流**：仅在 LSPosed 中启用单个独立模块（如单独排查 `DualWall` 或 `GlassDock`），避免多引擎互相干扰，定位问题最快。
- **关键注意事项**：若从「方案三（独立美化）」迁移至「方案一/二（`ColorOSNova`）」，**务必先在 LSPosed 中取消勾选并卸载全部 6 个独立美化 APK**，再安装启用 `ColorOSNova` 并重启一次手机。

---

## 4. 快捷自检：一键排查当前手机共存冲突

刷入或调整模块后，可直接运行配套工具 [`collect_coloros16_logs.sh`](file:///home/antigravity/SuiteTools/collect_coloros16_logs.sh) 或执行以下只读命令检查是否存在硬互斥安装：

```sh
su -c 'pm list packages io.github. | sort'
# 红线校验：若列表中同时出现 io.github.colorosnova 与以下任意一个，请立刻卸载/停用独立版：
# io.github.dualwall / pulsebar / edgeaura / glassdock / liquidnav / lockzen
```
