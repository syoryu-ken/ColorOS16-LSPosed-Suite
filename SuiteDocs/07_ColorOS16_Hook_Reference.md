# ColorOS 16 (Android 16, API 36) LSPosed API 102 Hook 与反射权威参考手册

> **文档编号**：`07_ColorOS16_Hook_Reference`  
> **基准设备与 ROM**：OnePlus Ace 5 Pro (`PKR110`) · ColorOS 16 (`PKR110_16.0.7.200`) · Android 16 (API 36)  
> **框架基准**：`io.github.libxposed:api:102.0.0` + `io.github.libxposed:service:102.0.0`  
> **实证来源**：实机 `dumpsys` / `settings` 转储（`wall_info.txt`）、`android-36/android.jar`（`javap` 核验）、以及经实机与编译验证的模块源码（`DualWall`、`PulseBar`、`EdgeAura`、`GlassDock`、`LiquidNav`、`LockZen`、`QuickFlow`、`ColorOSNova`）。

---

## 目录

- [0. 通用基础设施与工程规范速查](#0-通用基础设施与工程规范速查)
- [1. `system_server`（`system` 作用域）核心服务 Hook 与反射](#1-system_serversystem-作用域核心服务-hook-与反射)
  - [1.1 `WallpaperManagerService`（含 ColorOS `which=0x12`、`mLockWallpaperMap`、`connectLocked`）](#11-wallpapermanagerservice含-coloros-which0x12mlockwallpapermapconnectlocked)
  - [1.2 `UiModeManagerService`（`mCurUiMode`、`mComputedNightMode`、`customStart`/`customEnd`）](#12-uimodemanagerservicemcuruimodemcomputednightmodecustomstartcustomend)
  - [1.3 `PhoneWindowManager` / `OplusPhoneWindowManager`](#13-phonewindowmanager--oplusphonewindowmanager)
  - [1.4 `WindowState.isSecureLocked()` 与防截屏/录屏体系](#14-windowstateissecurelocked-与防截屏录屏体系)
  - [1.5 `Task.isResizeable()` 与多窗口/自由浮窗解锁](#15-taskisresizeable-与多窗口自由浮窗解锁)
  - [1.6 `ClipboardService`](#16-clipboardservice)
  - [1.7 `NotificationManagerService`（及 `PowerManagerService` 配套）](#17-notificationmanagerservice及-powermanagerservice-配套)
  - [1.8 `AudioService`（及 Oplus 音频扩展委托）](#18-audioservice及-oplus-音频扩展委托)
  - [1.9 `VibratorManagerService`（及 X 轴线性马达适配）](#19-vibratormanagerservice及-x-轴线性马达适配)
  - [1.10 `DisplayRotation`（180° 倒置旋转解锁）](#110-displayrotation180-倒置旋转解锁)
- [2. `com.android.systemui` 核心组件 Hook 与反射](#2-comandroidsystemui-核心组件-hook-与反射)
  - [2.1 `PhoneStatusBarView` / `OplusPhoneStatusBarView`](#21-phonestatusbarview--oplusphonestatusbarview)
  - [2.2 `Clock` / `OplusClock` / `StatClock`](#22-clock--oplusclock--statclock)
  - [2.3 `StatusBarIconControllerImpl` 与 `IconManager`](#23-statusbariconcontrollerimpl-与-iconmanager)
  - [2.4 `NotificationShadeWindowView`（与通知流水线、全屏特权悬浮层）](#24-notificationshadewindowview与通知流水线全屏特权悬浮层)
  - [2.5 `NavigationHandle` / `OplusNavigationHandle`](#25-navigationhandle--oplusnavigationhandle)
  - [2.6 `KeyguardStatusView` / `KeyguardClockSwitch`（锁屏容器、时钟与精简）](#26-keyguardstatusview--keyguardclockswitch锁屏容器时钟与精简)
  - [2.7 `ScrimController`（🚨 AOD 息屏黑屏陷阱详解）](#27-scrimcontroller-aod-息屏黑屏陷阱详解)
  - [2.8 `VolumeDialogImpl` / `OplusVolumeDialogImpl`](#28-volumedialogimpl--oplusvolumedialogimpl)
- [3. `com.android.launcher`（OplusLauncher）Hook 与反射](#3-comandroidlauncheroppluslauncherhook-与反射)
  - [3.1 `Hotseat` / `OplusHotseat`](#31-hotseat--oplushotseat)
  - [3.2 `BubbleTextView` / `OplusBubbleTextView`](#32-bubbletextview--oplusbubbletextview)
  - [3.3 `PageIndicatorDots` / `OplusPageIndicator`](#33-pageindicatordots--opluspageindicator)
- [4. ColorOS 16 `Settings.System` & `Settings.Secure` 实机键名手册（`PKR110_16.0.7.200`）](#4-coloros-16-settingssystem--settingssecure-实机键名手册pkr110_1607200)
  - [4.1 `Settings.Secure` 实机验证键名](#41-settingssecure-实机验证键名)
  - [4.2 `Settings.System` 实机验证键名](#42-settingssystem-实机验证键名)
  - [4.3 ColorOS 16 壁纸与锁屏相关系统包清单](#43-coloros-16-壁纸与锁屏相关系统包清单)
- [5. LSPosed API 102 十大深坑检查清单（Top 10 Pitfalls Checklist）](#5-lsposed-api-102-十大深坑检查清单top-10-pitfalls-checklist)
- [6. 附录：ColorOS 16 常用实机诊断命令速查](#6-附录coloros-16-常用实机诊断命令速查)

---

## 0. 通用基础设施与工程规范速查

### 0.1 标注约定

为保证工程可用性与零误导，本手册对所有类名、方法签名、字段与系统键值明确区分验证等级：

| 标记 | 含义 |
| --- | --- |
| **`[实机实证]`** | 直接取自 `PKR110_16.0.7.200` 实机 `dumpsys` / `settings` / `/data/system/users/0` 转储（`wall_info.txt`）或 `android-36/android.jar` `javap` 反汇编 |
| **`[模块实测]`** | 已在 `DualWall` / `PulseBar` / `EdgeAura` / `GlassDock` / `LiquidNav` / `LockZen` / `QuickFlow` / `ColorOSNova` 模块中落地并验证的 Hook/反射实现 |
| **`[AOSP 16 + OEM 适配]`** | 基于 AOSP Android 16 (API 36) 规范结构，并给出 ColorOS 16 `Oplus*` / `*ExtImpl` 变体的防御式反射探测方案 |

### 0.2 LSPosed API 102 标准元配置（`app/src/main/resources/META-INF/xposed/`）

```properties
# META-INF/xposed/module.prop
minApiVersion=101
targetApiVersion=102
staticScope=true
exceptionMode=protective
autoHotReload=false
```

```text
# META-INF/xposed/java_init.list
io.github.yourmodule.xposed.YourEntryModule
```

```text
# META-INF/xposed/scope.list（按需声明，切勿声明不需要的作用域）
system
com.android.systemui
com.android.launcher
```

> **ColorOS 作用域实证**：
> - 系统框架作用域为 `system`（`XposedService.getScope()` 返回列表中可能表现为 `"system"` 或 `"android"`，UI 校验时应同时兼容 `scopes.contains("system") || scopes.contains("android")`）。
> - 系统桌面作用域为 **`com.android.launcher`**（注意：ColorOS 16 包名不是 `com.android.launcher3`，但内部 Java 类混合使用 `com.android.launcher3.*` 与 `com.oplus.launcher.*`）。
> - 系统界面作用域为 `com.android.systemui`（务必仅在主进程生效，排除 `:screenshot` 等子进程）。

### 0.3 防御式反射与安全 Hook 模板

所有 ColorOS 16 Hook 模块均应遵循以下核心防御原则（取自 `NovaReflectionUtil` / `DualWall` / `QuickFlow`）：

```kotlin
// 1. 类加载必须 initialize = false，避免探测不存在或尚未就绪的 OEM 类时误触发 <clinit>
fun loadClassOrNull(cl: ClassLoader?, name: String): Class<*>? =
    if (cl == null) null else runCatching { Class.forName(name, false, cl) }.getOrNull()

// 2. 方法查找必须过滤 abstract / synthetic / bridge，防止 Hook 失败或触发双重拦截
fun findDeclaredMethodsByName(clazz: Class<*>, name: String): List<Method> =
    runCatching {
        clazz.declaredMethods.filter { m ->
            m.name == name &&
                !Modifier.isAbstract(m.modifiers) &&
                !m.isSynthetic &&
                !m.isBridge
        }.onEach { it.isAccessible = true }
    }.getOrDefault(emptyList())

// 3. 统一去重 + PROTECTIVE 保护模式封装
private val hookedExecutables = Collections.synchronizedSet(HashSet<Executable>())

fun safeHook(exec: Executable, label: String, hooker: XposedInterface.Hooker): Boolean {
    if (!hookedExecutables.add(exec)) return false
    return try {
        hook(exec)
            .setPriority(XposedInterface.PRIORITY_DEFAULT)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept(hooker)
        true
    } catch (t: Throwable) {
        log(Log.WARN, TAG, "Hook skipped [$label]: ${t.message}")
        false
    }
}
```

---

## 1. `system_server`（`system` 作用域）核心服务 Hook 与反射

> **入口规范**：在 `system_server` 进程中，`onModuleLoaded` 应检查 `if (!param.isSystemServer) { detach(); return }`（单作用域模块），并在 **`onSystemServerStarting(param: SystemServerStartingParam)`** 中使用 `param.classLoader` 安装 Hook。**注意**：`system_server` 中不会将 `isFirstPackage == true` 发送给 `onPackageReady`。

---

### 1.1 `WallpaperManagerService`（含 ColorOS `which=0x12`、`mLockWallpaperMap`、`connectLocked`）

`[实机实证]` `[模块实测：DualWall / ColorOSNova]`

#### 1.1.1 实机运行时档案（`PKR110_16.0.7.200`）

- **Binder 服务**：`wallpaper: [android.app.IWallpaperManager]`
- **核心类**：
  - `com.android.server.wallpaper.WallpaperManagerService`
  - `com.android.server.wallpaper.WallpaperManagerService$Lifecycle`
  - `com.android.server.wallpaper.WallpaperManagerService$WallpaperConnection`
  - `com.android.server.wallpaper.WallpaperData`
- **默认静态壁纸组件**：`ComponentInfo{com.android.systemui/com.android.systemui.wallpapers.ImageWallpaper}`
- **磁盘存储路径（`/data/system/users/0/`，属主 `system:system`）**：

| 文件路径 | 权限 | 说明 |
| --- | --- | --- |
| `/data/system/users/0/wallpaper` | `0600` | 桌面裁切后壁纸图像 |
| `/data/system/users/0/wallpaper_orig` | `0700` | 桌面原始壁纸图像 |
| `/data/system/users/0/wallpaper_lock` | `0600` | 锁屏独立裁切后壁纸（未独立设置时可能不存在） |
| `/data/system/users/0/wallpaper_lock_orig` | `0700` | 锁屏独立原始壁纸 |
| `/data/system/users/0/wallpaper_info.xml` | `0600` | **ABX 二进制 XML 格式**（文件头 `ABX\0`），包含 `<wp>`（桌面）与 `<kwp>`（锁屏）节点、`cropHint`、`bindSource=SET_STATIC`、提取色调数组及 `component` |
| `/data/system/users/0/wallpaper_screenshot.png` | `0600` | ColorOS 壁纸预览截图缓存（关联 `Settings.System.WallpaperScreenshotID`） |

#### 1.1.2 核心实机发现：ColorOS `which=0x12` 扩展位掩码

标准 Android 16（`android-36/android.jar` `javap` 核验）仅定义两位：
- `WallpaperManager.FLAG_SYSTEM = 1`（`0x01`，桌面）
- `WallpaperManager.FLAG_LOCK = 2`（`0x02`，锁屏）
- 同时设置：`FLAG_SYSTEM | FLAG_LOCK = 3`（`0x03`）

但在 `PKR110_16.0.7.200` 实机 `dumpsys wallpaper` 历史日志中，ColorOS 主题/壁纸应用（`com.oplus.wallpapers`）调用 `setWallpaper` 时会叠加高位 Oplus 扩展标志（如 `0x10` 主屏 / `0x20` 外屏或副屏扩展位）：

```text
Entry #0 2026-12-25 12:01:01.089 connectLockedwhich =0x1, userId = 0 name=ComponentInfo{com.android.systemui/com.android.systemui.wallpapers.ImageWallpaper}
Entry #1 2026-12-25 12:01:01.095 connectLockedwhich =0x2, userId = 0 name=ComponentInfo{com.android.systemui/com.android.systemui.wallpapers.ImageWallpaper}
Entry #2 2026-12-26 23:25:32.201 setWallpaper:which =0x12, userId = 0 name=null, callingPackage = com.oplus.wallpapers
Entry #3 2026-12-26 23:25:32.208 disconnectLockedwhich =0x2, userId = 0 name=ComponentInfo{com.android.systemui/com.android.systemui.wallpapers.ImageWallpaper}
Entry #4 2026-12-26 23:25:32.211 connectLockedwhich =0x2, userId = 0 name=ComponentInfo{com.android.systemui/com.android.systemui.wallpapers.ImageWallpaper}
Entry #5 2026-12-26 23:25:32.321 disconnectLockedwhich =0x1, userId = 0 name=ComponentInfo{com.android.systemui/com.android.systemui.wallpapers.ImageWallpaper}
Entry #6 2026-12-26 23:25:32.324 connectLockedwhich =0x1, userId = 0 name=ComponentInfo{com.android.systemui/com.android.systemui.wallpapers.ImageWallpaper}
```

> **开发铁律**：
> 1. `0x12 = 0x10 | FLAG_LOCK (0x2)`；同理 ColorOS 可能传入 `0x11`（桌面）、`0x13`（双屏）、`0x21`/`0x22`。
> 2. **绝对禁止写 `which == WallpaperManager.FLAG_LOCK`**！必须使用按位与判定：
>    ```kotlin
>    fun isHomeFlag(which: Int): Boolean = (which and WallpaperManager.FLAG_SYSTEM) != 0
>    fun isLockFlag(which: Int): Boolean = (which and WallpaperManager.FLAG_LOCK) != 0
>    ```
> 3. 上述日志同时证明：一次 `com.oplus.wallpapers` 换壁纸操作会在约 120ms 内先后触发 `disconnectLocked(0x2)` → `connectLocked(0x2)` → `disconnectLocked(0x1)` → `connectLocked(0x1)`，因此自动捕获逻辑必须加 **850ms 防抖窗口**。

#### 1.1.3 关键内部字段与数据结构

| 类 / 成员 | 类型 | 作用与实机特征 |
| --- | --- | --- |
| `WMS.mContext` | `Context` | `system_server` 系统上下文，可在 `<init>` 或 `systemReady()` 获取 |
| `WMS.mLock` | `Object` | WMS 内部全局锁；所有 `*Locked` 方法均在持有 `mLock` 期间执行，**禁止持锁做 IO/Binder** |
| `WMS.mWallpaperMap` | `SparseArray<WallpaperData>` | 桌面系统壁纸按 `userId` 映射（实机：`User 0: id=260, mWhich=1, mSystemWasBoth=false, mBindSource=SET_STATIC`） |
| `WMS.mLockWallpaperMap` | `SparseArray<WallpaperData>` | 锁屏独立壁纸按 `userId` 映射（实机：`User 0: id=259, mWhich=2, mSystemWasBoth=false`）。**注意**：若用户未独立设锁屏，`mLockWallpaperMap.get(0)` 为 `null`（等价于 `WallpaperManager.getWallpaperId(FLAG_LOCK) < 0`），此时锁屏共享桌面壁纸 |
| `WMS.mLastWallpaper` / `mLastLockWallpaper` | `WallpaperData` | 当前已激活的桌面/锁屏 `WallpaperData` 引用（ColorOS `dumpsys` 甚至带有中文全角冒号 `mLastWallpaper：`） |
| `WallpaperData` 字段 | `id`, `mWhich`, `userId`, `wallpaperComponent`, `mBindSource`, `mCropHint`, `primaryColors`, `connection` | 实机主屏分辨率 `mCropHint=Rect(0, 0 - 1264, 2780)` |
| `WallpaperConnection` 字段 | `mDisplayId`, `mToken`, `mEngine`, `mService`, `mWallpaper` | 与 `ImageWallpaper` 或动态壁纸服务的 Binder 连接 |

#### 1.1.4 推荐 Hook 点与反射写入策略

| 目标方法 | 时机与用途 | 注意事项 |
| --- | --- | --- |
| `WMS$Lifecycle.onBootPhase(int phase)` | 系统启动阶段监听：`550` (`PHASE_ACTIVITY_MANAGER_READY`) 初始化引擎，`1000` (`PHASE_BOOT_COMPLETED`) 延迟 1.5s 执行开机校准 | 通过反射 `getContext()` 获取 `Context` |
| `WMS.<init>(...)` / `WMS.systemReady()` | 捕获 `wmsInstance` 与 `mContext` | 切勿在 `<init>` 内直接执行远程存储读写 |
| `WMS.setWallpaper(...)` | 捕获外部静态壁纸变更 | 按名称遍历重载；在参数中识别 `1..0x33` 范围内的 `which` |
| `WMS.setWallpaperComponentChecked(...)` / `setWallpaperComponent(...)` | 捕获动态壁纸 / ColorOS 灵感主题切换 | 同样提取 `which` 位掩码 |
| `WMS.connectLocked(...)` / `notifyWallpaperChanged(...)` / `notifyLockWallpaperChanged(...)` / `saveSettingsLocked(...)` | 壁纸真正落盘并完成绑定后的最终完成信号（完整覆盖 `FLAG_SYSTEM` 与 ColorOS `0x12`） | **必须仅 `worker.post` 投递防抖任务后立刻返回，绝对不可同步 IO** |

**系统内安全应用动态壁纸的三级降级反射链**（在专用 `HandlerThread` + `Binder.clearCallingIdentity()` 中调用）：

1. **首选（Android 14–16 SystemApi）**：`WallpaperManager.setWallpaperComponentWithFlags(ComponentName, int which)`
2. **次选（直调 WMS 内部方法）**：`WMS.setWallpaperComponentChecked(ComponentName, String callingPackage="android", int which, int userId=0)`（4 参），兼容 3 参 `(ComponentName, String, int userId)`
3. **兜底（经典公开反射）**：`WallpaperManager.setWallpaperComponent(ComponentName)`

**防止“改桌面覆盖锁屏”陷阱**：当仅需更新 `FLAG_SYSTEM` 且 `wm.getWallpaperId(WallpaperManager.FLAG_LOCK) < 0`（锁屏正共享桌面壁纸）时，须先读取 `/data/system/users/0/wallpaper` 并调用 `wm.setStream(input, null, false, WallpaperManager.FLAG_LOCK)` 将原图钉固为独立锁屏壁纸，再更新桌面壁纸。

---

### 1.2 `UiModeManagerService`（`mCurUiMode`、`mComputedNightMode`、`customStart`/`customEnd`）

`[实机实证]` `[模块实测：DualWall / ColorOSNova]`

#### 1.2.1 实机状态转储（`PKR110_16.0.7.200` `dumpsys uimode`）

```text
Current UI Mode Service state:
  mDockState=0 mLastBroadcastState=0
  mStartDreamImmediatelyOnDock=true  mNightMode=2 (yes)  mOverrideOn/Off=false/false  mAttentionModeThemeOverlay=1000 mNightModeLocked=true
  mCarModeEnabled=false (carModeApps=
  mWaitForDeviceInactive=false mComputedNightMode=true customStart=22:00 customEnd06:00 mCarModeEnableFlags=0 mEnableCarDockLaunch=false
  mCurUiMode=0x21 mUiModeLocked=false mSetUiMode=0x21
  mHoldingConfiguration=false mSystemReady=true
  mTwilightService.getLastTwilightState()=null
```

#### 1.2.2 关键字段解析

| 字段名 | 类型 | 实机值示例与语义 |
| --- | --- | --- |
| `mCurUiMode` | `int` | **最权威的当前生效 UI 模式位图**。实机深色为 `0x21`（`= UI_MODE_NIGHT_YES (0x20 / 32) \| UI_MODE_TYPE_NORMAL (0x01 / 1)`），浅色为 `0x11`（`0x10 \| 0x01`）。必须用 `(mCurUiMode and Configuration.UI_MODE_NIGHT_MASK)`（掩码 `0x30 / 48`）提取 |
| `mSetUiMode` | `int` | 目标已下发 UI 模式（通常与 `mCurUiMode` 一致） |
| `mNightMode` | `int` | 用户策略：`MODE_NIGHT_AUTO=0`、`MODE_NIGHT_NO=1`、`MODE_NIGHT_YES=2`、`MODE_NIGHT_CUSTOM=3`（`android-36/android.jar` 核验）。**注意**：处于 `AUTO(0)` 或 `CUSTOM(3)` 时仅看 `mNightMode` 无法知道当前是亮还是暗！ |
| `mComputedNightMode` | `boolean` | 经过定时（`customStart`/`customEnd`）、省电模式、日出日落（`TwilightService`）与手动覆写综合计算后的**真实深色布尔值** |
| `mCustomAutoNightModeStartMilliseconds` / `mCustomAutoNightModeEndMilliseconds`（或 `LocalTime` 包装） | 内部定时字段 | 对应 `dumpsys` 中的 `customStart=22:00`、`customEnd=06:00`，持久化在 `Settings.Secure` 的 `dark_theme_custom_start_time` / `dark_theme_custom_end_time`（**单位为微秒**：`22:00 = 79200000000L`、`06:00 = 21600000000L`） |
| `mNightModeLocked` / `mUiModeLocked` | `boolean` | 是否锁定模式切换（实机 `mNightModeLocked=true` 常见于锁屏/特定状态） |

#### 1.2.3 推荐 Hook 点与可靠判定链路

- **类名**：`com.android.server.UiModeManagerService`
- **Hook 方法**：
  - `<init>(...)`：捕获 `uiModeInstance` 及 `getContext()`
  - `updateLocked(...)`、`updateConfigurationLocked()`、`sendConfigurationLocked()`、`setNightModeActivated(...)`、`setNightMode(...)`
- **多源兜底触发机制**（避免定时/省电切换遗漏）：
  1. Hook 上述方法后，直接反射读取 `mCurUiMode` 生成 `hintDark`，投递 `worker` 并做 **160ms 防抖**；
  2. 注册系统广播 `Intent.ACTION_CONFIGURATION_CHANGED`；
  3. 注册 `Settings.Secure.getUriFor("ui_night_mode")` 的 `ContentObserver`。
- **当前深色状态读取优先级**：
  1. `uiModeInstance.mCurUiMode & UI_MODE_NIGHT_MASK`（最直接、无延迟）
  2. `systemContext.resources.configuration.uiMode & UI_MODE_NIGHT_MASK`
  3. `UiModeManager.getNightMode() == MODE_NIGHT_YES`（兜底）

---

### 1.3 `PhoneWindowManager` / `OplusPhoneWindowManager`

`[模块实测：QuickFlow]` `[AOSP 16 + OEM 适配]`

#### 1.3.1 类名探测列表

```kotlin
private val PWM_CLASSES = listOf(
    "com.android.server.policy.PhoneWindowManager",
    "com.android.server.policy.OplusPhoneWindowManager",
    "com.android.server.policy.OppoPhoneWindowManager"
)
```

#### 1.3.2 核心 Hook 点与签名

| 方法 | 签名与返回类型 | 作用 |
| --- | --- | --- |
| `init` | `init(Context, ...)` | 被动捕获 `mContext`（同时可兜底反射字段 `mContext`） |
| `interceptKeyBeforeQueueing` | `(KeyEvent event, int policyFlags) -> int` | 输入事件进入队列前拦截（息屏音量键盲控切歌、长按手电筒、电源键手势等核心入口） |
| `interceptKeyBeforeDispatching` | `(IBinder focusedToken, KeyEvent event, int policyFlags) -> long` | 亮屏事件派发给前台窗口前拦截（返回 `-1L` 消费，`0L` 放行，正数为重试延迟毫秒） |

#### 1.3.3 ColorOS 16 关键细节与避坑

1. **父子类双 Hook 重入防护**：`OplusPhoneWindowManager` 往往覆写 `interceptKeyBeforeQueueing` 并在内部调用 `super.interceptKeyBeforeQueueing(...)`。若同时对父类与子类按 `declaredOnly = true` 安装 Hook，**必须使用 `ThreadLocal<Boolean>` 守卫**，防止单次按键事件被状态机处理两次！
2. **拦截消费返回值**：`interceptKeyBeforeQueueing` 返回 `int` 位掩码（如 `ACTION_PASS_TO_USER = 0x1`）；彻底吞掉按键事件（不唤醒屏幕、不调音量）时返回 `0`（`Int`）。
3. **息屏状态判定**：优先 `PowerManager.isInteractive == false`，以 `(policyFlags and 0x20000000) == 0`（`WindowManagerPolicy.FLAG_INTERACTIVE = 0x20000000`）兜底。
4. **严禁阻塞 `InputReader` 线程**：`interceptKeyBeforeQueueing` 运行在高优先级输入线程，切歌（`AudioManager.dispatchMediaKeyEvent`）、手电筒（`CameraManager.setTorchMode` + 强引用 `CameraManager.TorchCallback` 追踪开关态）、短按补偿音量（`AudioManager.adjustSuggestedStreamVolume`）及震动反馈**必须全部 `worker.post` 到独立 `HandlerThread`**，并包裹 `Binder.clearCallingIdentity()` / `restoreCallingIdentity()`。

---

### 1.4 `WindowState.isSecureLocked()` 与防截屏/录屏体系

`[模块实测：QuickFlow]` `[AOSP 16 + OEM 适配]`

#### 1.4.1 核心 Hook 点

| 类名 | 方法与返回类型 | 拦截行为 |
| --- | --- | --- |
| `com.android.server.wm.WindowState` | `isSecureLocked() : boolean` | 校验包名命中放行规则（全局/白名单/黑名单）时返回 `java.lang.Boolean.FALSE`，否则 `chain.proceed()` |
| `com.android.server.wm.WindowManagerService` | `isScreenCaptureDisabled(int userId) : boolean` | 全局绕过模式下返回 `java.lang.Boolean.FALSE` |

#### 1.4.2 可靠获取窗口包名的反射路径

```kotlin
fun extractWindowPackage(windowState: Any?): String? {
    if (windowState == null) return null
    val direct = invokeMethodOrNull(windowState, "getOwningPackage") as? String
    if (!direct.isNullOrBlank()) return direct
    val attrs = getFieldValue(windowState, "mAttrs") as? WindowManager.LayoutParams
    return attrs?.packageName
}
```

> **Android 16 / ColorOS 补充说明**：
> - Android 15/16 引入了基于隐私通知/敏感内容的录屏保护（如 `WindowManager.LayoutParams.FLAG_SECURE = 0x2000` 之外的 `DisplayContent` 敏感内容标记与 `ActivityRecord` / `MediaProjection` 校验）。
> - `WindowState.isSecureLocked()` 是高频热方法（每次布局与 Surface 合成都会调用），Hook 逻辑内**只允许读取 `@Volatile` 内存规则快照**，严禁在此访问 `SharedPreferences` 或打印大量日志。

---

### 1.5 `Task.isResizeable()` 与多窗口/自由浮窗解锁

`[模块实测：QuickFlow]` `[AOSP 16 + OEM 适配]`

#### 1.5.1 四层联动 Hook 矩阵

| 类名 | 方法 | 返回值与注意事项 |
| --- | --- | --- |
| `com.android.server.wm.Task` | `isResizeable(...)`（兼容 0 参 / 1 参 `boolean` 重载） | 非系统保留类型时返回 `java.lang.Boolean.TRUE` |
| `com.android.server.wm.ActivityRecord` | `isResizeable(...)`（兼容所有 `boolean` 返回重载） | 非系统保留类型时返回 `java.lang.Boolean.TRUE` |
| `com.android.server.wm.ActivityTaskManagerService` | `supportsMultiWindow(...)`、`supportsSplitScreenMultiWindow(...)` | 返回 `java.lang.Boolean.TRUE` |
| `android.content.pm.ActivityInfo` | `static isResizeableMode(int mode)` | `system_server` 内 Hook，返回 `java.lang.Boolean.TRUE` |

#### 1.5.2 🚨 必须排除系统保留 ActivityType（防桌面与手势崩溃）

对 `Task` 与 `ActivityRecord` 放行前，**必须排除 Home / Recents / Dream 任务**，否则 ColorOS 桌面、多任务手势与自由浮窗状态机会发生异常：

```kotlin
private fun isSystemNonResizableActivityType(target: Any?): Boolean {
    if (target == null) return false
    if (invokeMethodOrNull(target, "isActivityTypeHome") as? Boolean == true) return true
    if (invokeMethodOrNull(target, "isActivityTypeRecents") as? Boolean == true) return true
    if (invokeMethodOrNull(target, "isActivityTypeDream") as? Boolean == true) return true
    return false
}
```

> **ColorOS 自由浮窗补充**：ColorOS 另有一层 `OplusZoomWindowManagerService`（位于 `system_server`）维护应用级小窗/分屏支持白名单，底层同样会校验 `Task`/`ActivityRecord.isResizeable()`。

---

### 1.6 `ClipboardService`

`[模块实测：QuickFlow]` `[AOSP 16 + OEM 适配]`

- **类名**：`com.android.server.clipboard.ClipboardService`
- **静默剪贴板访问弹窗（消除“XX 粘贴了您的剪贴板”Toast 刷屏）**：
  - `showAccessNotificationLocked(...) : void` —— 校验 `m.returnType == Void.TYPE`，拦截后**直接返回 `null`**。
  - `notifyTextClassifierLocked(...) : void` —— 同上，拦截后直接返回 `null`。
- **其他常用参考点**：
  - `clipboardAccessAllowed(int op, String callingPackage, String attributionTag, int uid, int userId, int intendDeviceId, boolean shouldNoteOp) : boolean`：控制后台读取剪贴板权限检查（不同 Android 版本参数略有差异，须按名称过滤 `returnType == Boolean.TYPE` 并严格限定白名单包名，切勿全局放开造成隐私泄漏）。
- **锁警告**：`*Locked` 方法持有 `ClipboardService.mLock`，Hook 体内严禁做任何 IO 或跨进程 Binder 调用。

---

### 1.7 `NotificationManagerService`（及 `PowerManagerService` 配套）

`[模块实测：QuickFlow]` `[AOSP 16 + OEM 适配]`

#### 1.7.1 `NotificationManagerService.enqueueNotificationInternal`

- **类名**：`com.android.server.notification.NotificationManagerService`
- **方法查找原则**：Android 14 / 15 / 16 的 `enqueueNotificationInternal` 参数个数（10~13 个参数）随版本变动，**严禁硬编码参数类型数组**！应采用特征匹配：
  ```kotlin
  val methods = findMethodsByName(nmsCls, "enqueueNotificationInternal", declaredOnly = true)
      .filter { m -> m.returnType == Void.TYPE && m.parameterTypes.any { it == Notification::class.java } }
  ```
- **动态参数索引提取（`QuickFlow` 实测）**：
  - 在 `enqueueNotificationInternal(pkg, opPkg, uid, pid, tag, id, notification, ...)` 中：
  - `notifIndex = args.indexOfFirst { it is Notification }`
  - `pkg = args[0] as? String`
  - `id = args[notifIndex - 1] as? Int`
  - `tag = args[notifIndex - 2] as? String`
  - 文本元数据取自 `notification.extras`：`EXTRA_TITLE` / `EXTRA_TITLE_BIG`、`EXTRA_TEXT` / `EXTRA_BIG_TEXT`、`EXTRA_SUB_TEXT`，以及 `notification.channelId`、`notification.category`。
- **拦截返回**：命中过滤规则时直接返回 `null`（`void` 方法）。
- **ColorOS 系统提醒包名与安全白名单**：
  - ColorOS 系统提醒来源包：`android`、`com.android.systemui`、`com.oplus.notificationmanager`、`com.coloros.notificationmanager`。
  - 常见可过滤系统常驻提醒：`channelId` 为 `developer` / `developer_important`（USB/无线调试）、`virtual_keyboard`（输入法切换）、`foreground_service` / `tag` 含 `alert_window`（后台/悬浮窗提醒）。
  - **强制放行白名单**：`notification.category` 为 `"call"` 或 `"alarm"` 时**绝不拦截**！

#### 1.7.2 配套：`PowerManagerService`（充电插拔不亮屏）

- **类名**：`com.android.server.power.PowerManagerService`
- **方法**：`shouldWakeUpWhenPluggedOrUnpluggedLocked(...) : boolean`
- **用法**：开启夜间防亮屏时直接返回 `java.lang.Boolean.FALSE`。

---

### 1.8 `AudioService`（及 Oplus 音频扩展委托）

`[AOSP 16 + OEM 适配]` `android-36/android.jar` 常量核验

#### 1.8.1 核心类与 Oplus 扩展模式

- **AOSP 主类**：`com.android.server.audio.AudioService`
- **内部音量流状态类**：`com.android.server.audio.AudioService$VolumeStreamState`
- **ColorOS OEM 扩展委托**：ColorOS 14–16 在 `system_server` 中广泛采用 **`ExtImpl` 组合委托模式**（例如 `AudioService` 持有 `mAudioServiceExt` / `OplusAudioServiceExtImpl` 字段，而非仅仅继承子类），因此若在 `AudioService` 主类中未命中某些 ColorOS 定制策略（如精细音量步进、应用独立音量、杜比/OReality 音效路由），应检查反射字段 `mAudioServiceExt` 或 `mSocExt` 的实际运行时类！

#### 1.8.2 常用 Hook 点与字段（API 36 常量基准）

| 目标（类 / 成员） | 签名 / 类型 | 用途与避坑 |
| --- | --- | --- |
| `AudioService.MAX_STREAM_VOLUME` | `static int[]` | 各音频流最大步进表（索引见 `AudioManager.STREAM_*`：`VOICE_CALL=0`, `SYSTEM=1`, `RING=2`, `MUSIC=3`, `ALARM=4`, `NOTIFICATION=5`, `DTMF=8`, `ACCESSIBILITY=10`）。ColorOS 媒体音量默认可能扩展为精细步进，修改时需在 `<clinit>` 后或 `VolumeStreamState.<init>` 同步 `mIndexMax`（注意内部索引为 **10 倍缩放** `max * 10`！） |
| `AudioService.adjustSuggestedStreamVolume` | `(int direction, int suggestedStreamType, int flags, String callingPackage, ...)` | 拦截音量键微调逻辑、屏蔽默认响铃/媒体切换提示音；`direction` 为 `ADJUST_RAISE=1`, `ADJUST_LOWER=-1`, `ADJUST_SAME=0`, `ADJUST_MUTE=-100`, `ADJUST_UNMUTE=100`, `ADJUST_TOGGLE_MUTE=101` |
| `AudioService.adjustStreamVolume` / `setStreamVolume` | `(int streamType, int ..., int flags, ...)` | 精确控制特定流音量；注意 `flags` 含 `FLAG_SHOW_UI=1`, `FLAG_PLAY_SOUND=4`, `FLAG_VIBRATE=16` |
| `AudioService.checkSafeMediaVolume` | `(int streamType, int index, int device) : boolean` | 绕过耳机高音量安全警告（返回 `Boolean.TRUE` 表示允许通过，或将 `mSafeMediaVolumeState` 置为 `SAFE_MEDIA_VOLUME_INACTIVE=2`） |
| `VolumeStreamState.setIndex` | `(int index, int device, String caller, ...)` | 底层实际落盘音量；持有 `VolumeStreamState.class` 同步锁，**严禁在 Hook 内反向调用 `AudioManager` 导致重入死锁** |

> **切歌与音量快捷调用提示**（`QuickFlow` 实测）：在 `system_server` 内主动发切歌事件无需反射 `AudioService` 内部方法，直接在后台线程 `Binder.clearCallingIdentity()` 后调用公开 `AudioManager.dispatchMediaKeyEvent(KeyEvent)`（成对发送 `ACTION_DOWN` + `ACTION_UP`）与 `AudioManager.isMusicActive` 即可稳定生效。

---

### 1.9 `VibratorManagerService`（及 X 轴线性马达适配）

`[AOSP 16 + OEM 适配]` `android-36/android.jar` 常量核验

#### 1.9.1 Android 16 振动架构要点

自 Android 12 起，系统振动中枢已由旧 `VibratorService` 全面迁移至 **`com.android.server.vibrator.VibratorManagerService`**（客户端 `android.os.VibratorManager` → `getDefaultVibrator()` / `vibrate(CombinedVibration, VibrationAttributes)`）。

| 目标（类 / 方法） | 动态匹配策略 | 用途 |
| --- | --- | --- |
| `com.android.server.vibrator.VibratorManagerService.vibrate` | 查找名为 `vibrate` 且参数包含 `android.os.CombinedVibration` 的方法（Android 14–16 参数可能含 `uid, displayId, opPkg, CombinedVibration, VibrationAttributes, reason, IBinder`） | 按调用包名 `opPkg` 或 `VibrationAttributes.usage` 过滤/缩放/屏蔽振动（拦截返回 `null`，因 `vibrate` 返回 `HalVibration` 或 `void`，**务必先检查 `m.returnType`**！） |
| `VibratorManagerService.cancelVibrate` | `(int usageFilter, IBinder token)` | 监听振动取消 |
| `VibrationAttributes` 常用常量（API 36 核验） | `USAGE_ALARM=17`, `USAGE_TOUCH=18`, `USAGE_MEDIA=19`, `USAGE_RINGTONE=33`, `USAGE_PHYSICAL_EMULATION=34`, `USAGE_NOTIFICATION=49`, `USAGE_HARDWARE_FEEDBACK=50`, `USAGE_COMMUNICATION_REQUEST=65`, `USAGE_ACCESSIBILITY=66` | 精准区分输入法打字触感（`USAGE_TOUCH`）、通知（`USAGE_NOTIFICATION`）与硬件反馈 |

#### 1.9.2 ColorOS 16 / 一加 X 轴马达特别注意事项

1. **Oplus 富触感独立通道**：一加/OPPO 设备的系统 UI 触感（O-Haptics / RichTap）除标准 `VibratorManagerService` 外，大量走 Oplus 专属线性马达服务（`com.oplus.os.LinearmotorVibrator` / `linearmotor` Binder 服务与 `OplusVibratorManagerServiceExtImpl`）。如果做“全局按应用禁振”模块，需同时观测 `VibratorManagerService.vibrate` 与 Oplus 线性马达服务接口。
2. **模块自身触发细腻震动（零反射推荐写法，`QuickFlow` 实测）**：
   ```kotlin
   val vib = ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
   val effect = VibrationEffect.createOneShot(28L, 190) // 或 createPredefined(EFFECT_CLICK / EFFECT_TICK)
   val attrs = VibrationAttributes.Builder()
       .setUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK)
       .build()
   vib.vibrate(effect, attrs) // Android 13+ (API 33+)，免受部分勿扰/静音策略阻断
   ```

---

### 1.10 `DisplayRotation`（180° 倒置旋转解锁）

`[模块实测：QuickFlow]` `android-36/android.jar` 常量核验

- **类名**：`com.android.server.wm.DisplayRotation`
- **关键字段**：
  - `mAllowAllRotations : int`（`-1` 未定义 / `0` 禁用 180° / **`1` 启用四向含 180° 旋转**）
  - `mUserRotation : int`（对应 `Surface.ROTATION_0=0`, `ROTATION_90=1`, `ROTATION_180=2`, `ROTATION_270=3`）
  - `mUserRotationMode : int`（`0` 自由旋转 / `1` 锁定当前方向）
- **实测 Hook 组合（`QuickFlow` `ZenConvenienceHook`）**：
  1. Hook `DisplayRotation.rotationForOrientation(...)`（`declaredOnly = true`）：每次进入方法前，通过 `WeakHashMap<Any, Int>` 备份首次读取到的原始 `mAllowAllRotations` 值；开启时反射写入 `mAllowAllRotations = 1`，关闭时立刻还原原始值，实现真正热切换！
  2. Hook `DisplayRotation.isRotationChoicePossible(...) : boolean`（`declaredOnly = true`）：开启时直接返回 `java.lang.Boolean.TRUE`，允许在倒置握持时弹出旋转建议按钮。

---

## 2. `com.android.systemui` 核心组件 Hook 与反射

> **进程过滤铁律**：`com.android.systemui` 存在主进程与若干子进程（含 `:...` 后缀）。所有 SystemUI 模块必须在 `onModuleLoaded` 校验 `param.isSystemServer == false && param.processName == "com.android.systemui"`（非主进程立刻 `detach()`），并在 `onPackageReady` 校验 `param.packageName == "com.android.systemui" && param.isFirstPackage`。

---

### 2.1 `PhoneStatusBarView` / `OplusPhoneStatusBarView`

`[模块实测：PulseBar / QuickFlow / ColorOSNova]`

#### 2.1.1 候选类清单

```kotlin
private val STATUS_BAR_VIEW_CLASSES = listOf(
    "com.android.systemui.statusbar.phone.PhoneStatusBarView",
    "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarView",
    "com.oplusos.systemui.statusbar.phone.OplusPhoneStatusBarView",
    "com.android.systemui.statusbar.phone.OplusPhoneStatusBarView"
)
private val STATUS_BAR_CONTROLLER_CLASSES = listOf(
    "com.android.systemui.statusbar.phone.PhoneStatusBarViewController",
    "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarViewController"
)
```

#### 2.1.2 核心 Hook 点与实战技巧

| 场景 | Hook 目标 | 关键实战细节 |
| --- | --- | --- |
| **顶部视图注入**（如电量条） | `onFinishInflate()`、`onAttachedToWindow()`、`onConfigurationChanged(Configuration)`、`setVisibility(int)`（`declaredOnly`） | 1. 确认容器为 `FrameLayout` 或 `RelativeLayout`（最多向上 3 跳 `resolveOverlayContainer`）；<br>2. 用 View 类型或唯一 `VIEW_TAG` 去重，避免重复 `addView`；<br>3. 设置 `translationZ = 999f` 并调用 `bringToFront()` 防止被系统状态栏图标层遮挡 |
| **状态栏手势**（双击息屏/滑动调亮度/长按快捷键） | `PhoneStatusBarView.onTouchEvent(MotionEvent)` + `PhoneStatusBarViewController.onTouch(MotionEvent)`（通过字段 `mView` 反查 View） | 1. **防重复消费**：父子类和 Controller 可能收到同一 `MotionEvent`，须用 `(event.eventTime shl 8) xor (event.actionMasked.toLong() and 0xFFL) xor (event.rawX.toBits().toLong() shl 20)` 去重；<br>2. **消费返回 `java.lang.Boolean.TRUE`**，未命中手势必须 `chain.proceed()`，保证原生下拉控制中心/通知栏丝滑无损 |
| **全屏沉浸联动隐藏** | `CentralSurfacesImpl` / `StatusBar` / `CollapsedStatusBarFragment` 的 `setWindowState(int displayId, int window, int state)` | `window == 1`（`WINDOW_STATUS_BAR`）且 `state != 0`（`WINDOW_STATE_SHOWING`）时自动隐藏注入条 |

#### 2.1.3 SystemUI 内常用高权限反射操作（`QuickFlow` 实测）

- **平滑亮度调节（Android 12–16 浮点 API 优先）**：
  - 读取：`DisplayManager.getBrightness(Display.DEFAULT_DISPLAY)`（返回 `Float` `0f..1f`）
  - 拖动预览：`DisplayManager.setTemporaryBrightness(int displayId, float)`（兜底单参 `setTemporaryBrightness(float)`）
  - 抬手提交：`DisplayManager.setBrightness(int displayId, float)`（在 `worker` + `Binder.clearCallingIdentity()` 中调用）
  - **ColorOS OLED 亮度上限陷阱**：若降级读写 `Settings.System.SCREEN_BRIGHTNESS`，切勿硬编码最大值为 `255`！应先通过 `resources.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")` 读取真实面板上限（一加/ColorOS OLED 面板常为 `4095` 或 `8191`）。
- **无障碍级顺滑息屏**：`PowerManager.goToSleep(long time)` 或 3 参 `goToSleep(long time, int reason = 4 /* POWER_BUTTON */, int flags = 0)`，配合 `Binder.clearCallingIdentity()`。

---

### 2.2 `Clock` / `OplusClock` / `StatClock`

`[模块实测：PulseBar / ColorOSNova]`

#### 2.2.1 候选类清单（ColorOS 16 重点：`StatClock`！）

```kotlin
private val CLOCK_CLASSES = listOf(
    "com.android.systemui.statusbar.policy.Clock",
    "com.oplus.systemui.statusbar.widget.StatClock",     // ColorOS 状态栏真实高频类！
    "com.oplusos.systemui.statusbar.widget.StatClock",
    "com.oplus.systemui.statusbar.policy.OplusClock",
    "com.oplusos.systemui.statusbar.policy.OplusClock",
    "com.oplus.systemui.statusbar.clock.OplusClock"
)
```

#### 2.2.2 Hook 点与 ColorOS 专属陷阱

1. **双方法联动防绕过**：
   - Hook `getSmallTime() : CharSequence`（检查 `parameterTypes.isEmpty() && CharSequence::class.java.isAssignableFrom(m.returnType)`）。
   - **ColorOS 陷阱**：`StatClock` 子类经常在 `updateClock(...)` 中绕过 `getSmallTime()` 直接拼接设置 `TextView.setText()`！因此**必须同时 Hook `updateClock` 的全部重载**（0 参 / 1 参 `boolean`），在 `chain.proceed()` 之后强制覆写格式化文本，并用 `ThreadLocal<Boolean> isReapplyingClock` 防止触发递归死循环。
2. **防止字号累乘爆炸**：首次见到某 `TextView` 时，在 `WeakHashMap<TextView, OriginalClockStyle>` 中保存原始 `textSizePx`、`typeface`、`fontFeatureSettings`；后续一切缩放只基于 `orig.textSizePx` 计算，开关关闭时可无痕还原。
3. **显秒防横向抖动与息屏省电**：
   - 开启显秒时附加 `fontFeatureSettings = "tnum"`（等宽数字 Tabular Numerals），避免数字 `1` 与 `8` 切换导致整排图标左右晃动。
   - 监听 `ACTION_SCREEN_ON` / `ACTION_SCREEN_OFF` 与 `OnAttachStateChangeListener`，息屏或 View Detach 时立即停止秒表；亮屏时用 `1000L - (System.currentTimeMillis() % 1000L)` 零漂移对齐整秒。

---

### 2.3 `StatusBarIconControllerImpl` 与 `IconManager`

`[模块实测：PulseBar / ColorOSNova]`

#### 2.3.1 候选类清单（注意 Android 15/16 `.ui.` 子包迁移）

```kotlin
private val ICON_CONTROLLER_CLASSES = listOf(
    "com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl", // Android 15/16 新包路径
    "com.android.systemui.statusbar.phone.StatusBarIconControllerImpl",    // 旧路径兼容
    "com.oplus.systemui.statusbar.phone.OplusStatusBarIconControllerImpl",
    "com.oplusos.systemui.statusbar.phone.OplusStatusBarIconControllerImpl"
)
private val ICON_MANAGER_CLASSES = listOf(
    "com.android.systemui.statusbar.phone.ui.IconManager",
    "com.android.systemui.statusbar.phone.StatusBarIconController\$IconManager",
    "com.oplus.systemui.statusbar.phone.OplusIconManager"
)
```

#### 2.3.2 三处 Hook 联动与即时热还原

| 目标方法 | 签名 | 拦截逻辑 |
| --- | --- | --- |
| `StatusBarIconControllerImpl.setIconVisibility` | `(String slot, boolean visible)` | 记录系统原始意图至 `slotOriginalVisibility[slot] = visible`（`isReapplyingIcons != true` 时）；若命中隐藏名单则改写参数 `chain.proceed(arrayOf(slot, false))` |
| `StatusBarIconControllerImpl.setIcon` / `setExternalIcon` | `(String slot, ...)` | 许多第三方/OEM 图标新增时不走 `setIconVisibility`；在 `proceed()` 后立刻反射调用 `setIconVisibility(slot, false)` 补刀隐藏 |
| `IconManager.onIconAdded` | `(int index, String slot, boolean blocked, StatusBarIconHolder holder)` | 命中隐藏名单时将 `args[2]`（`blocked`）改写为 `true` |

> **零重启热还原**：用户关闭某类图标隐藏开关时，在 `isReapplyingIcons = true` 保护下遍历 `slotOriginalVisibility`，对已追踪的 `iconControllers`（`WeakHashMap`）反射调用 `setIconVisibility(slot, originalVisible)` 即可毫秒级恢复原状。

#### 2.3.3 ColorOS 16 状态栏 Icon Slot 名称速查表

| 分类 | 常见 Slot 名称（去 `status_bar_` 前缀，小写归一化） |
| --- | --- |
| **核心禁动（严禁误隐藏）** | `wifi`, `mobile`, `battery`, `clock`, `ethernet` |
| **闹钟** | `alarm_clock`, `alarm`, `clock_alarm`, `oplus_alarm`, `stat_sys_alarm` |
| **VPN** | `vpn`, `vpn_key`, `vpn_connected`, `oplus_vpn`, `stat_sys_vpn` |
| **NFC** | `nfc`, `nfc_on`, `oplus_nfc`, `stat_sys_nfc` |
| **蓝牙** | `bluetooth`, `bt`, `bluetooth_handsfree_battery`, `bluetooth_connected`, `oplus_bluetooth`, `stat_sys_bluetooth` |
| **VoLTE / HD / VoNR** | `volte`, `hd`, `hd1`, `hd2`, `hd_voice`, `hd_call`, `ims`, `ims_volte`, `vowifi`, `vonr`, `volte_call`, `volte_no_service`, `oplus_volte`, `oplus_hd`, `stat_sys_volte`, `stat_sys_hd` |
| **个人热点** | `hotspot`, `wifi_ap`, `tether`, `personal_hotspot`, `wifi_tether`, `oplus_hotspot`, `stat_sys_hotspot` |
| **勿扰 / 静音 / 震动** | `zen`, `volume`, `mute`, `quiet`, `dnd`, `do_not_disturb`, `ringer_mode`, `silent`, `vibrate`, `oplus_zen`, `oplus_volume` |

---

### 2.4 `NotificationShadeWindowView`（与通知流水线、全屏特权悬浮层）

`[模块实测：EdgeAura / GlassDock / ColorOSNova]`

#### 2.4.1 候选类清单（注意 Android 14–16 `.shade.` 包迁移）

```kotlin
private val ROOT_WINDOW_CLASSES = listOf(
    "com.android.systemui.shade.NotificationShadeWindowView",            // Android 14–16 现行路径
    "com.android.systemui.statusbar.phone.NotificationShadeWindowView",  // 旧路径兼容
    "com.android.systemui.statusbar.phone.StatusBarWindowView",
    "com.oplus.systemui.statusbar.phone.OplusNotificationShadeWindowView"
)
```

#### 2.4.2 关键陷阱与实战方案

1. **严禁误 Hook `android.view.View.onAttachedToWindow`**：
   - 查找 `onAttachedToWindow` 时必须检查 `!m.declaringClass.name.startsWith("android.view.") && !m.declaringClass.name.startsWith("android.widget.")`。
   - 如果 OEM 子类未覆写 `onAttachedToWindow`，则改 Hook 其 `declaredConstructors`，在构造完成后注册 `rootView.addOnAttachStateChangeListener(...)`。
2. **🚨 窗口折叠高度陷阱（EdgeAura 实测核心坑点）**：
   - 在解锁后的桌面或第三方应用内，`NotificationShadeWindowView` 虽然仍在窗口树中，但其实际高度常常被**折叠为仅状态栏高度**（约 100px）！若直接在其内部播放全屏曲面跑马灯或悬浮 HUD，画面会被裁切在屏幕最顶部一条细缝内。
   - **双层降级方案**：
     - 播放前校验 `rootView.isAttachedToWindow && rootView.isShown && rootView.width >= 0.85 * dm.widthPixels && rootView.height >= 0.85 * dm.heightPixels`（锁屏或下拉通知栏时走根视图内嵌，层级最自然）；
     - 否则自动切换至 SystemUI 特权 `WindowManager` 全屏悬浮层，按优先级依次尝试窗口类型：
       1. `TYPE_SECURE_SYSTEM_OVERLAY = 2015`（可覆盖锁屏与安全界面）
       2. `TYPE_NAVIGATION_BAR_PANEL = 2024`
       3. `TYPE_SYSTEM_OVERLAY = 2006`
       4. `TYPE_APPLICATION_OVERLAY = 2038`（轻量胶囊 HUD 亦可首选 `TYPE_STATUS_BAR_SUB_PANEL = 2017`）
     - 必配标志：`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_HARDWARE_ACCELERATED`，且 API 30+ 设置 `layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` 与 `fitInsetsTypes = 0`（穿透挖孔屏与状态栏/导航栏内边距）。

#### 2.4.3 配套：SystemUI 通知到达与通知卡片背景 Hook

- **通知到达多路径探测**（`EdgeAura` 实测，需 600ms 突发去重 + 3500ms SystemUI 启动宽限期屏蔽开机历史重放）：
  - `com.android.systemui.statusbar.NotificationListener#onNotificationPosted`
  - `com.android.systemui.statusbar.notification.collection.NotifCollection#{onNotificationPosted, coercedNotificationPosted, tryAddEntry}`
  - `com.android.systemui.statusbar.notification.headsup.HeadsUpManagerImpl#showNotification` / `HeadsUpManagerPhone#showNotification`
  - `com.oplus.systemui.statusbar.notification.collection.OplusNotifCollection#onNotificationPosted` / `OplusNotificationEntryManager#{addNotification, onNotificationPosted}`
  - 从参数提取 `StatusBarNotification`：直判 `arg is StatusBarNotification`，否则反射 `NotificationEntry.getSbn()` → 字段 `mSbn` / `sbn`。
- **通知卡片半透明与圆角描边**（`GlassDock` 实测）：
  - `NotificationBackgroundView` / `OplusNotificationBackgroundView`：`onFinishInflate`, `setCustomBackground`, `setTint`, `onDraw(Canvas)`。
  - **关键内部反射字段**（绘制精准贴合折叠动画的玻璃高光边框）：
    - `mActualHeight : Int`（动画中的实时裁切高度，优先于 `bgView.height`）
    - `mClipTopAmount : Int`、`mClipBottomAmount : Int`（堆叠裁切量）
    - `mRadius : FloatArray`（四角真实圆角半径，`mRadius[0]` 为主圆角）
  - `ActivatableNotificationView` / `ExpandableNotificationRow` / `OplusExpandableNotificationRow`：`onFinishInflate`, `updateBackgroundColors`，反射字段 `mBackgroundNormal` 与 `mBackgroundDimmed` 同步透明度。

---

### 2.5 `NavigationHandle` / `OplusNavigationHandle`

`[模块实测：LiquidNav / ColorOSNova]`

#### 2.5.1 候选类与视图树动态发现策略

```kotlin
private val HANDLE_CLASS_CANDIDATES = listOf(
    "com.android.systemui.navigationbar.gestural.NavigationHandle",
    "com.oplus.systemui.navigationbar.gestural.OplusNavigationHandle",
    "com.android.systemui.navigationbar.gestural.OplusNavigationHandle",
    "com.oplus.systemui.navigationbar.OplusNavigationHandle",
    "com.oplus.systemui.navigationbar.gesture.OplusNavigationHandle"
)
// 动态发现容器（兼容 Android 14–16 `.views.` 迁移与 ColorOS 变体）
private val NAVBAR_VIEW_CANDIDATES = listOf(
    "com.android.systemui.navigationbar.views.NavigationBarView",
    "com.android.systemui.navigationbar.NavigationBarView",
    "com.oplus.systemui.navigationbar.OplusNavigationBarView",
    "com.oplus.systemui.navigationbar.views.OplusNavigationBarView"
)
private val NAVBAR_FRAME_CANDIDATES = listOf(
    "com.android.systemui.navigationbar.views.NavigationBarFrame",
    "com.android.systemui.navigationbar.NavigationBarFrame"
)
private val NAVBAR_INFLATER_CANDIDATES = listOf(
    "com.android.systemui.navigationbar.views.NavigationBarInflaterView",
    "com.android.systemui.navigationbar.NavigationBarInflaterView"
)
```

> **动态发现技巧**：在 `NavigationBarView.{onAttachedToWindow, onFinishInflate, updateStates}` 与 `NavigationBarInflaterView.inflateLayout` 中递归扫描视图树，遇到类名包含 `NavigationHandle` 或 `HomeHandle` 的 View 时，沿其继承链向上直到 `View` 之前逐级动态补装 Hook——彻底免疫 ColorOS OTA 改包名/类名！

#### 2.5.2 核心 Hook 点与 ColorOS 专属坑点

| 方法 / 字段 | 作用与注意事项 |
| --- | --- |
| `onDraw(Canvas) : void` | 接管绘制自定义胶囊。**必须返回 `null`**；并用 `ThreadLocal<Boolean> drawingInProgress` 防止子类覆写 `onDraw` 调用 `super.onDraw` 导致重绘；捕获任何异常后回退 `chain.proceed()` |
| `setDarkIntensity(float)` | 监听浅/深背景自适应反色强度（`0f` 亮色胶囊 / `1f` 深色胶囊）；初始化反射读取 `mDarkIntensity` / `darkIntensity` / `mCurrentDarkIntensity` / `mLastDarkIntensity` |
| `animateLongPress(...)` / `onTouchEvent` / `NavigationBarFrame.dispatchTouchEvent` | 捕捉长按（Circle-to-Search / 语音助手）与点击触摸点亮；**ColorOS 坑点**：全面屏上划手势常被 Launcher 的 `InputMonitor` 在窗口外部直接截走，因此还需在 `onDraw` 中监测 `view.translationX` / `translationY` 位移脉冲（阈值 ≥ 6px）作为触摸流光兜底！ |
| **🚨 ColorOS 固定窄宽度裁切坑点** | 部分 ColorOS 版本给 `NavigationHandle` 分配了固定 `lp.width > 0`（而非 `MATCH_PARENT`），导致用户调宽胶囊（如 180–220dp）或绘制两侧光晕时被硬生生切边！应在 `onAttachedToWindow` 时备份 `originalFixedWidthPx`，按 `min(max(orig, desiredWithGlowPx), parentWidth)` 安全拓宽 `lp.width`，关闭模块时还原 |
| **横屏隐藏 & 息屏省电** | 横屏自动隐藏时仅跳过 `onDraw`（不要 `GONE`，以免破坏底部手势区域）；`ACTION_SCREEN_OFF` 与 `onViewDetachedFromWindow` 立即取消 `postOnAnimation`、音频律动轮询及 3 分钟 OLED 防烧屏位移调度 |

---

### 2.6 `KeyguardStatusView` / `KeyguardClockSwitch`（锁屏容器、时钟与精简）

`[模块实测：LockZen / ColorOSNova]` `[实机实证：PKR110 包列表]`

#### 2.6.1 分级候选类清单

| 角色 | 优先级 | 候选类名列表 |
| --- | --- | --- |
| **锁屏状态容器** | 高 (`30`) | `com.android.keyguard.KeyguardStatusView`<br>`com.oplus.systemui.keyguard.OplusKeyguardStatusView`<br>`com.oplus.systemui.keyguard.clock.OplusKeyguardStatusView` |
| **锁屏时钟/根容器** | 中 (`20`) | `com.android.keyguard.KeyguardClockSwitch`<br>`com.oplus.systemui.keyguard.clock.OplusKeyguardClockSwitch`<br>`com.oplus.systemui.keyguard.clock.OplusKeyguardClockContainer`<br>`com.android.systemui.keyguard.ui.view.KeyguardRootView` |
| **锁屏底部兜底容器** | 低 (`10`) | `com.android.systemui.statusbar.phone.KeyguardBottomAreaView`<br>`com.oplus.systemui.keyguard.OplusKeyguardBottomAreaView` |
| **面板控制器（反向发现）** | — | `com.android.systemui.shade.NotificationPanelViewController`<br>`com.android.systemui.statusbar.phone.NotificationPanelViewController`（Hook `onViewAttached`/`onFinishInflate`/`updateResources`，反射字段 `mKeyguardStatusView`、`mKeyguardStatusViewController.mView`、`mKeyguardBottomArea`、`mView`） |
| **锁屏时钟 `TextView`** | — | `com.android.systemui.shared.clocks.AnimatableClockView`<br>`com.android.keyguard.AnimatableClockView`<br>`com.oplus.systemui.keyguard.clock.OplusKeyguardClockView`<br>`com.oplus.systemui.keyguard.clock.OplusKeyguardSingleClockView`<br>`com.oplus.systemui.keyguard.clock.OplusKeyguardDualClockView`<br>`com.oplus.systemui.keyguard.clock.OplusKeyguardDefaultClock`<br>`com.oplus.systemui.keyguard.clock.RedHorizontalDualClockView`（一加标志性红一时钟！） |
| **运营商文本** | — | `com.android.keyguard.CarrierText`、`com.oplus.systemui.keyguard.OplusCarrierText`（资源 ID：`keyguard_carrier_text`） |
| **底部提示文本** | — | `com.android.systemui.statusbar.phone.KeyguardIndicationTextView`、`com.oplus.systemui.keyguard.OplusKeyguardIndicationTextView`（资源 ID：`keyguard_indication_text`） |
| **底部快捷按钮** | — | `com.android.systemui.statusbar.KeyguardAffordanceView`、`com.oplus.systemui.keyguard.OplusKeyguardAffordanceView`（资源 ID：`start_button`/`end_button`/`left_button`/`right_button`/`camera_button`/`wallet_button`） |

#### 2.6.2 ColorOS 16 锁屏实战关键规范

1. **屏下指纹区安全避让（OnePlus Ace 5 Pro `PKR110` 实测）**：
   - `PKR110` 屏下指纹区域位于屏幕底部约 `120–165dp`。向锁屏底部容器注入自定义卡片时，**`bottomMargin` 必须 ≥ `220dp`**，严禁覆盖指纹图标与识别热区！
2. **多布局容器自适应（含 `ConstraintLayout` 反射）**：
   - `KeyguardRootView` 在 Android 15/16 中为 `ConstraintLayout`。不能依赖模块自身 APK 的 `ConstraintLayout` 类（ClassLoader 不同会抛 `ClassCastException`！），必须使用 **`host.javaClass.classLoader`** 反射加载 `androidx.constraintlayout.widget.ConstraintLayout$LayoutParams`，并反射写入 `startToStart = 0`、`endToEnd = 0`、`topToTop = 0`（`PARENT_ID = 0`）。
   - 同时对宿主设置 `clipChildren = false` 与 `clipToPadding = false`。
3. **单实例宿主动迁升级**：
   - 通过 `host.rootView.findViewWithTag(VIEW_TAG)` 保证整棵锁屏窗口树**最多只存在 1 个注入 View**；若先命中低优先级底部容器，待高优先级 `KeyguardStatusView` 就绪后，将其从旧父容器移除并平滑迁移至高优先级容器。
4. **锁屏时钟渐变 Shader 动态重绑**：
   - 仅在 `updateClock` 时设一次 `LinearGradient` 会在时间宽度变化或布局前宽高为 0 时失效。务必在目标 `TextView` 上通过唯一 Tag 绑定单个 `OnLayoutChangeListener`，在尺寸变动或系统清除 `paint.shader` 时自动重建 `LinearGradient`。
   - 兜底启发式识别：对 ColorOS 灵感主题动态加载的未知时钟类（来自 `com.oplus.keyguard.personality.clocks`），可在子树扫描中匹配 `textSize >= 34sp` 且文本符合 `^[0-9:\s\n·.-]{1,8}$`（排除类名/ID 含 `date`/`carrier`/`indication`/`battery`/`owner`/`alarm`/`weather` 的视图）。
5. **精简隐藏防递归与可逆标记**：
   - Hook `setVisibility` / `setText` 隐藏 `CarrierText` 或 `KeyguardIndicationTextView` 时，必须用 `ThreadLocal<Boolean>` 防自调用死循环，并通过 `view.setTag(HIDDEN_TAG_KEY, true)` 标记仅还原被本模块隐藏过的 View。

---

### 2.7 `ScrimController`（🚨 AOD 息屏黑屏陷阱详解）

`[模块实测：GlassDock / ColorOSNova]`

#### 2.7.1 类名与核心成员

- **候选类**：
  - `com.android.systemui.statusbar.phone.ScrimController`
  - `com.oplus.systemui.statusbar.phone.OplusScrimController`
- **关键方法**：
  - `updateScrimColor(View scrim, float alpha, int tint)`（动态校验 `params.size >= 2 && View::class.java.isAssignableFrom(params[0]) && params[1] == Float::class.javaPrimitiveType`）
  - `scheduleUpdate()`（配置变更后反射调用，立刻重算遮罩透明度）
- **关键反射字段**：
  - `mState`（`ScrimState` 枚举：`OFF`, `AOD`, `PULSING`, `DREAMING`, `UNINITIALIZED`, `KEYGUARD`, `SHADE_LOCKED`, `UNLOCKED`, `BOUNCER`, `BOUNCER_SCRIMMED` 等）
  - `mScrimBehind`（壁纸与通知栏底层暗化遮罩）
  - `mNotificationsScrim`（通知面板背景暗化遮罩）
  - `mScrimInFront`（**前景遮罩：息屏、AOD、转场黑幕均绘制于此！**）

#### 2.7.2 🚨 AOD 息屏黑屏陷阱（AOD Blackout Trap）与三道防线

**事故根因**：如果开发者为了实现“通透毛玻璃通知栏/控制中心”，在 `updateScrimColor(scrim, alpha, tint)` 中无差别地把 `alpha` 乘以缩放系数（例如 `0.5f`），则当设备息屏（`OFF`）、息屏显示（`AOD`）或通知微光唤醒（`PULSING`）时，系统下发 `mScrimInFront` 的 `alpha = 1.0f` 全黑幕布会被削弱为 `0.5f` 半透明！后果极其严重：
- 息屏状态下锁屏壁纸/桌面残影透出，无法纯黑熄灭 OLED 像素；
- 息屏待机功耗飙升、存在烧屏风险；
- 亮屏/解锁过渡出现严重闪白与黑屏卡死错觉。

**标准防御三道闸（`GlassDock` `SystemUiHookEngine.shouldScaleScrim` 实测代码）**：

```kotlin
private val NON_DIMMABLE_SCRIM_STATES = setOf("OFF", "AOD", "PULSING", "DREAMING", "UNINITIALIZED")

private fun shouldScaleScrim(controller: Any, scrimView: View?, origAlpha: Float): Boolean {
    if (origAlpha <= 0.01f) return false

    // 防线 1：检查 mState，严禁触碰息屏 / AOD / 脉冲唤醒 / 屏保 / 未初始化状态
    val stateName = getFieldValue(controller, "mState")?.toString()?.uppercase()
    if (stateName != null && stateName in NON_DIMMABLE_SCRIM_STATES) return false

    // 防线 2：严格区分遮罩层对象——绝不缩放 mScrimInFront，仅缩放 mScrimBehind 与 mNotificationsScrim
    val scrimBehind = getFieldValue(controller, "mScrimBehind")
    val notifScrim = getFieldValue(controller, "mNotificationsScrim")
    val scrimInFront = getFieldValue(controller, "mScrimInFront")
    if (scrimBehind != null || notifScrim != null) {
        if (scrimView === scrimInFront) return false
        return scrimView === scrimBehind || scrimView === notifScrim
    }

    // 防线 3：若未来 OEM 重命名字段导致反射为空，凡是接近全不透明（>= 0.96f）的黑幕一律放行
    return origAlpha < 0.96f
}
```

---

### 2.8 `VolumeDialogImpl` / `OplusVolumeDialogImpl`

`[AOSP 16 + OEM 适配]`

#### 2.8.1 候选类清单

```kotlin
private val VOLUME_DIALOG_CLASSES = listOf(
    "com.android.systemui.volume.VolumeDialogImpl",
    "com.oplus.systemui.volume.OplusVolumeDialogImpl",
    "com.oplusos.systemui.volume.OplusVolumeDialogImpl"
)
```

> **ColorOS 16 架构提示**：ColorOS 的侧边音量胶囊与展开多应用音量面板高度定制，由 `VolumeDialogComponent` / `OplusVolumeDialogControllerImpl` 托管并创建自定义弹窗。Hook 时应同时探测 `VolumeDialogImpl` 与 `OplusVolumeDialogImpl`。

#### 2.8.2 核心 Hook 点与内部字段

| 目标（方法 / 字段） | 签名 / 类型 | 用途与注意事项 |
| --- | --- | --- |
| `initDialog(int lockTaskModeState)` / `init(int windowType, Callback cb)` | `void` | 音量条窗口初始化/重建时机（每次旋转、切换深浅色或密度变化都会**重建** `mDialog`，**严禁长期缓存已销毁的 View 强引用**） |
| `showH(int reason, ...)` / `dismissH(int reason)` | `void` | 控制音量条显示/隐藏动效、位置（左侧/右侧 `mWindow.gravity`）与交互钩子 |
| `computeTimeoutH()` | `() -> int` | 控制音量条自动消失超时（毫秒）。定制停留时长时注意返回**纯 `Int`**，切勿返回 `Long` 或 `null` |
| `updateVolumeRowH(VolumeRow row)` / `updateVolumeRowSliderH(VolumeRow row, boolean inState, int vlevel)` | `void` | 修改单个音量流滑块外观、色彩或展开状态（`VolumeRow` 含 `stream`, `slider: SeekBar`, `icon: ImageButton`） |
| 核心字段 | `mDialog`, `mDialogView`, `mDialogRowsView`, `mWindow: WindowManager.LayoutParams`, `mRows: List<VolumeRow>` | 若对 `mDialogView` 定制毛玻璃/圆角，须按 Tag 去重并兼容 ColorOS 独立多应用音量展开行 |

---

## 3. `com.android.launcher`（OplusLauncher）Hook 与反射

`[模块实测：GlassDock / ColorOSNova]`

### 3.0 ColorOS 16 桌面架构特点与双重定位模式

- **真实进程与包名**：`com.android.launcher`（非 AOSP `com.android.launcher3`）。
- **混合类命名空间**：ColorOS 16 桌面保留了大量 `com.android.launcher3.*` 基类，同时派生了 `com.oplus.launcher.*` 与 `com.android.launcher3.Oplus*` 子类。
- **经过实战验证的双保险定位架构（`GlassDock` `LauncherHookEngine`）**：
  1. **显式类名直挂**：直接探测 `Launcher` / `Hotseat` / `BubbleTextView` / `PageIndicatorDots` 及其 `Oplus*` 变体；
  2. **通用 `View.onAttachedToWindow` + 角色分类缓存兜底**（仅适用于 `com.android.launcher` 单一桌面进程）：通过 `ConcurrentHashMap<Class<*>, ViewRole>` 缓存类级判定结果；**关键避坑**：若某泛型 `FrameLayout`/`LinearLayout` 仅凭 `resourceEntryName`（如 `hotseat`）命中，**严禁将该泛型 `Class` 写入类缓存**，防止误把所有普通 `FrameLayout` 识别成 Dock！
- **桌面深浅色切换监听**：在 `Launcher.onCreate` 注册 `appCtx.registerComponentCallbacks(appComponentCallbacks)`（**保持强引用**），并辅以 `Launcher.onConfigurationChanged` 与 `View.dispatchConfigurationChanged`（仅对已追踪的 Dock 视图生效）。

---

### 3.1 `Hotseat` / `OplusHotseat`

#### 3.1.1 候选类与启发式识别

```kotlin
private val HOTSEAT_CLASS_CANDIDATES = listOf(
    "com.android.launcher3.Hotseat",
    "com.android.launcher3.OplusHotseat",
    "com.oplus.launcher.Hotseat",
    "com.oplus.launcher.OplusHotseat",
    "com.android.launcher.Hotseat",
    "com.android.launcher.OplusHotseat"
)
```

- **资源 ID 兜底**：`hotseat`、`oplus_hotseat`、`hotseat_container`、`dock_bar`、`launcher_dock`。
- **误杀排除关键词（`ColorOsClassMatcher`）**：若类名含 `controller`, `manager`, `helper`, `edu`, `popup`, `drag`, `icon`, `qsb`, `search`, `widget`, `folder`, `taskbar`, `prediction`, `smartspace`, `divider` 等词，**必须排除**。

#### 3.1.2 核心 Hook 点与避坑

| 方法 | 作用 | ColorOS 16 避坑要点 |
| --- | --- | --- |
| `onFinishInflate()` / `onAttachedToWindow()` | 首次追踪 Dock，缓存 `originalBackground`，挂接自定义 `Drawable` 与 `OnLayoutChangeListener` | **陷阱 1（不绘制）**：`Hotseat` 默认 `willNotDraw() == true`，设置 `view.background = customDrawable` 后**必须调用 `view.setWillNotDraw(false)`**！ |
| `onLayout(...)` | 每次布局后守护 `background` 未被系统重置，并刷新几何圆角/边距 | **陷阱 2（主题重置）**：ColorOS 切主题或切换深浅色时常覆盖 `Hotseat.background`，在 `onLayout` 做 `if (view.background !== glassDrawable) view.background = glassDrawable` 幂等守护 |

---

### 3.2 `BubbleTextView` / `OplusBubbleTextView`

#### 3.2.1 候选类清单

```kotlin
private val BUBBLE_TEXT_CANDIDATES = listOf(
    "com.android.launcher3.BubbleTextView",
    "com.android.launcher3.views.BubbleTextView",
    "com.android.launcher3.OplusBubbleTextView",
    "com.oplus.launcher.BubbleTextView",
    "com.oplus.launcher.OplusBubbleTextView"
)
// 启发式兜底简单类名：BubbleTextView, DesktopIconView, OplusIconView, LauncherIconView
// 配套文件夹图标：FolderIcon, OplusFolderIcon
```

#### 3.2.2 核心 Hook 点

- **`setTextVisibility(boolean visible)`**：桌面隐藏图标文字时，校验位于主屏/Dock 后直接改写参数 `chain.proceed(arrayOf<Any?>(false))`；同时搭配 `view.setTextColor(Color.TRANSPARENT)` 兜底（提前备份 `originalTextColors: ColorStateList?` 以支持实时恢复）。
- **`applyFromWorkspaceItem` / `applyFromItemInfo` / `applyFromShortcutInfo` / `applyLabel` / `setTextColor`**：图标数据重绑后立即重刷文字隐藏与缩放比例。

#### 3.2.3 🚨 桌面图标作用域过滤（防误伤抽屉/搜索/文件夹内部！）

ColorOS 桌面在 **抽屉（AllApps）、全局搜索、展开后的文件夹内部、长按菜单、小组件面板和最近任务** 中全部复用 `BubbleTextView`！在隐藏文字或缩放图标前，必须沿 `view.parent` 向上遍历（最多 12 层）：

| 过滤阶段 | 匹配关键词（类名简单名或资源 ID 小写） | 决策 |
| --- | --- | --- |
| **排除黑名单（优先）** | `allapps`, `all_apps`, `appsview`, `drawer`, `search`, `qsb`, `foldercontent`, `folderpagedview`, `oplusfolder`, `popup`, `deepshortcut`, `widgets`, `widgetsheet`, `widgettray`, `widgetpicker`, `widgetcell`, `appwidget`, `recents`, `taskview`, `taskbar`, `prediction`, `suggested`, `overview`, `quickstep` | 命中任一项立即返回 `false`（**绝对不动文字和缩放**） |
| **桌面白名单** | `workspace`, `hotseat`, `dock`, `celllayout`, `shortcutandwidgetcontainer`, `desktop` | 至少命中一项才允许修改 |

> **图标缩放防干扰动画**：仅当 `view.scaleX > 0.25f && view.scaleY > 0.25f` 时应用缩放因子（基于首次记录的 `originalScaleX/Y`），避免破坏图标从 `0f` 弹出的入场动画。

---

### 3.3 `PageIndicatorDots` / `OplusPageIndicator`

#### 3.3.1 候选类清单

```kotlin
private val PAGE_INDICATOR_CANDIDATES = listOf(
    "com.android.launcher3.pageindicators.PageIndicatorDots",
    "com.android.launcher3.pageindicators.WorkspacePageIndicator",
    "com.oplus.launcher.pageindicators.OplusPageIndicator",
    "com.android.launcher3.OplusPageIndicator"
)
// 资源 ID 兜底：page_indicator, workspace_page_indicator, oplus_page_indicator
```

#### 3.3.2 关键避坑

- **排除非桌面翻页点**：跳过类名或祖先含 `folder`, `widget`, `edu`, `drawer`, `allapps`, `search` 的指示器（保留文件夹内翻页提示）。
- **隐藏用 `View.INVISIBLE` + `alpha = 0f`，切勿用 `View.GONE`！**
  - Hook `setVisibility(int)` 改写为 `View.INVISIBLE`，Hook `setAlpha(float)` 改写为 `0f`。
  - 原因：ColorOS 桌面主屏与 Hotseat 之间依赖页码指示器占位高度；使用 `GONE` 会导致图标网格或 Dock 垂直塌陷错位。

---

## 4. ColorOS 16 `Settings.System` & `Settings.Secure` 实机键名手册（`PKR110_16.0.7.200`）

> 以下全部键名及示例实测值均直接取自 OnePlus Ace 5 Pro (`PKR110`) ColorOS `PKR110_16.0.7.200` 实机转储（`wall_info.txt`），并按 `Settings.Secure` 与 `Settings.System` 严格区分。  
> **权限提示**：在 `system_server` 内修改 `Settings.Secure` / `Settings.System` 须在后台线程先执行 `Binder.clearCallingIdentity()`，并在 `finally` 中 `Binder.restoreCallingIdentity(token)`。

### 4.1 `Settings.Secure` 实机验证键名

`[实机实证 PKR110_16.0.7.200]`

| 键名 (`Settings.Secure`) | 实机观测值 | 类型 | 含义与工程用途 |
| --- | --- | --- | --- |
| **`oplus_customize_settings_dark_wallpaper`** | `1` | `int` (`0`/`1`) | **ColorOS 深色模式壁纸自动调暗开关**（`1`=暗化壁纸，`0`=关闭暗化）。**DualWall 实战关键**：当深色模式已切换为专属深色壁纸时，须将其临时置 `0` 防止“双重压暗”，切回浅色或禁用时再还原原值！ |
| **`ui_night_mode`** | `2` | `int` (`0`/`1`/`2`/`3`) | 系统深色模式策略（`0`=自动, `1`=浅色, `2`=深色, `3`=自定义定时）。可注册 `ContentObserver` 作为监听深色切换的二级触发源 |
| **`ui_night_mode_custom_type`** | `-1` | `int` | 深色模式自定义定时子类型（`-1` 默认自定义时段） |
| **`dark_theme_custom_start_time`** | `79200000000` | `long`（微秒） | 定时深色开启时间（`79200000000 µs = 22:00:00`） |
| **`dark_theme_custom_end_time`** | `21600000000` | `long`（微秒） | 定时深色结束时间（`21600000000 µs = 06:00:00`） |
| **`dark_theme_statistics_start_time`** | `1798299447325` | `long`（ms） | ColorOS 深色模式统计起始时间戳 |
| **`Setting_Inspiration_Theme_Type`** | `0` | `int` | **ColorOS 16 灵感主题 / Flux Theme 类型**（`0`=无灵感主题，非 0 表示激活了灵感/景深锁屏主题；双壁纸切换动态/灵感主题时需同步保存与恢复） |
| **`launcher_wallpaper_bright`** | `true` | `boolean` 字符串 | **桌面壁纸明暗判定标志**（`true`=亮壁纸，桌面文字/状态栏自动变深色；`false`=暗壁纸） |
| **`launcher_wallpaper_brightness_value`** | `210` | `int` (`0..255`) | 桌面壁纸量化亮度值（ColorOS 桌面据此动态计算字色与毛玻璃色调） |
| **`wallpaper_setted_by_user`** | `1` | `int` (`0`/`1`) | 用户是否已手动更换过壁纸 |
| **`keyguard_wallpaper_scale_state`** | `1` | `int` | 锁屏壁纸缩放/景深状态 |
| **`Origin_Setting_Aod_ShowWallpaper`** / **`Setting_Aod_ShowWallpaper`** | `0` / `0` | `int` (`0`/`1`) | 全屏息屏显示（AOD）是否展示壁纸（`0`=黑底 AOD，`1`=全屏壁纸 AOD） |
| **`Setting_AodIsGlobalThemeClock`** / **`Setting_AodIsCreateGlobalThemeFile`** | `0` / `0` | `int` (`0`/`1`) | AOD 是否采用全局主题时钟 / 是否生成全局主题文件 |
| **`theme_customization_overlay_packages`** | JSON 字符串 | `String` (JSON) | Material You / ColorOS 莫奈取色配置，含 `color_source` (`home_wallpaper`), `theme_style` (`VIBRANT`), `material_you_overlay_enable`, `system_palette`, `accent_color` |
| **`global_theme_enabled`** / **`launcher_theme_flag`** / **`oos_theme_customization_two_tone`** | `0` / `1` / `0` | `int` | 全局主题启用态、桌面主题标志、双色调主题开关 |
| **`persist.sys.oppo.theme_uuid`** / **`persist.sys.trial.theme`** / **`save_theme_master_id`** | `-1` / `0` / `1412624738` | `String`/`int` | 主题商店 UUID、试用主题状态（`0`=非试用）、主题主 ID |
| **`oplus_sysui_qs_tiles`** | 逗号分隔列表 | `String` | **ColorOS 控制中心快捷磁贴布局**（含 `innerFake_brightness_volume`, `innerFake_media`, `innerFake_device`, `BypassChargeTile` 等专属伪磁贴槽位） |
| **`sysui_qs_tiles`** | 逗号分隔列表 | `String` | 标准 AOSP QS 磁贴列表 |
| **`lockscreen_show_wallet`** | `1` | `int` (`0`/`1`) | 锁屏是否显示钱包快捷入口 |
| **`night_display_auto_mode`** | `0` | `int` | 护眼模式自动调度开关 |
| **`no_frozen`** | 逗号分隔包名列表 | `String` | ColorOS 墓碑机制（Hans/冷冻）免冻结系统及高频应用白名单 |
| **`settings_lock_wallpaper_online_id`** / **`settings_system_wallpaper_online_id`** | `""` | `String` | 在线壁纸资源 ID |
| **`theme_store_variengine_entrance_*`** | `0`/`1`/JSON | `int`/JSON | ColorOS 锁屏主题商店入口按钮与左滑变装入口开关及 URI 配置 |

### 4.2 `Settings.System` 实机验证键名

`[实机实证 PKR110_16.0.7.200]`

| 键名 (`Settings.System`) | 实机观测值 | 类型 | 含义与工程用途 |
| --- | --- | --- | --- |
| **`systemui_lockWallpaper`** | `content://com.oplus.wallpapers.fileProvider/theme_path/47/cropped_lockscreen_wallpaper1798298730617` | `String` (URI) | **ColorOS SystemUI 与锁屏壁纸模块同步使用的裁切锁屏壁纸 Content URI**。使用 `WallpaperManager.setStream(..., FLAG_LOCK)` 切换锁屏后，如需联动 ColorOS 锁屏景深/预览，需同步维护此键 |
| **`systemui_other_lockWallpaper`** | `null` | `String` | 副屏/另一态锁屏壁纸 URI |
| **`WallpaperScreenshotID`** | `260` | `int` | 与 `dumpsys wallpaper` 中桌面壁纸 `id=260` 对应的壁纸截图版本号 |
| **`current_wallpaper_name`** | `default_wallpaper;default_wallpaper` | `String` | 当前桌面与锁屏壁纸名称（分号分隔） |
| **`wall_paper_seed_color`** | `-1352838&1&74370851` | `String` | ColorOS 壁纸提取主色（`ARGB色值&标志&附值`） |
| **`is_system_color_follow_static_wallpaper`** | `false` | `boolean` 字符串 | 系统主题色是否跟随静态壁纸自动取色 |
| **`wallpaper_color_overlay_enable`** | `0` | `int` (`0`/`1`) | 壁纸取色叠加层开关 |
| **`customize_darkmode_opcompat`** | `1` | `int` (`0`/`1`) | ColorOS / 一加深色模式兼容开关 |
| **`color_theme_setting`** / **`current_not_trial_theme`** | `0` / `41` | `int` | 色彩主题设置 / 当前已购非试用主题计数 |
| **`keyguard_clock_theme_type`** / **`keyguard_style_clock_use_theme`** | `0` / `0` | `int` | 锁屏时钟主题类型与是否使用主题时钟 |
| **`keyguard_wallpaper_statistics_settings`** | `false;true` | `String` | 锁屏壁纸状态统计标志 |
| **`oplus_keyguardstyle_aod_wallpaper_content_height`** | `0` | `int` | 锁屏风格 AOD 壁纸内容区高度 |
| **`oplus_wallet_enable_state`** | `0` | `int` | 锁屏/双击电源键钱包启用状态 |
| **`wallpaper_holiday`** | `1` | `int` | 节日壁纸推送开关 |
| **`oplus_scroll_to_top_white_list_key`** | JSON 数组字符串 | `String` | ColorOS 点击状态栏回到顶部白名单应用列表（微信、拼多多、支付宝等） |

### 4.3 ColorOS 16 壁纸与锁屏相关系统包清单

`[实机实证 PKR110_16.0.7.200]`（来自 `wall_info.txt` `=== PACKAGES ===`）

| 包名 | 职责 |
| --- | --- |
| `com.oplus.wallpapers` | ColorOS 壁纸核心服务与 FileProvider（触发 `which=0x12` 调用方） |
| `com.oplus.themestore` | OPPO / 一加主题商店 |
| `com.oplus.keyguard.clock.base` | 锁屏基础时钟组件 |
| `com.oplus.keyguard.personality.clocks` | ColorOS 16 灵感主题个性时钟资源包 |
| `com.oplus.keyguard.style.widgets` | 锁屏风格小组件 |
| `com.heytap.pictorial` | 乐划锁屏（杂志锁屏） |
| `com.android.wallpaper.livepicker` | 系统动态壁纸选择器 |
| `com.coloros.smartlock` / `com.coloros.lockassistant` | 智能解锁 / 锁屏助手 |

---

## 5. LSPosed API 102 十大深坑检查清单（Top 10 Pitfalls Checklist）

> 基于 `libxposed:api:102.0.0`、`libxposed:service:102.0.0` 源码及 8 个 ColorOS 16 实测模块总结。**每次提交代码或发布模块前请逐条核对。**

| # | 深坑类别 | 故障现象与根因 | 正确实践（强制规范） |
| :-: | --- | --- | --- |
| **1** | **严格返回类型与 `void` 返回值** | `Hooker.intercept(Chain): Object` 会严格校验返回类型与被 Hook 方法一致：`boolean` 必须返回 `Boolean`、`int` 必须返回 `Integer`（传 `Long` 或 `null` 会直接崩）；Kotlin lambda 隐式返回 `Unit` 传给非 void 方法或未显式 `null` 极易埋雷 | 1. 原始放行永远写 `val res = chain.proceed(); ...; return res`；<br>2. 拦截 `void` / `<init>` 显式返回 **`null`**；<br>3. 拦截基本类型显式返回对应包装类型（如 `java.lang.Boolean.FALSE`、`0`）且 Hook 安装前先校验 `m.returnType` |
| **2** | **`compileOnly` (`api`) 与 `implementation` (`service`) 混用** | 将 `libxposed:api` 误写成 `implementation` 会把接口类打进 APK，导致与 LSPosed 注入的运行时接口冲突（`ClassCastException` / 模块加载失败）；反之把 `libxposed:service` 误写成 `compileOnly` 会丢失 `XposedProvider` 导致 UI 永远连不上服务。此外 **API 102 严禁调用旧 `de.robv.android.xposed.*`** | `app/build.gradle.kts` 严格固定为：<br>`compileOnly("io.github.libxposed:api:102.0.0")`<br>`implementation("io.github.libxposed:service:102.0.0")`<br>并确认合并后的 Manifest 存在 `io.github.libxposed.service.XposedProvider`（`${applicationId}.XposedService`） |
| **3** | **`RemotePreferences` 监听器被 `WeakHashMap` 回收** | `RemotePreferences.java` 第 34 行源码实证：`mListeners = Collections.synchronizedMap(new WeakHashMap<>())`。若注册匿名 lambda 监听器，首次 GC 后热更新回调便静默消失 | 在进程级单例 Engine / Store 中用 `private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { ... }` **强引用持有监听器**，且在 `XposedModule` 成员字段中强引用 `engine` 与 `remotePrefs` |
| **4** | **`openRemoteFile` 覆写尾部残留脏字节** | `XposedService.openRemoteFile(name)` 打开已有文件时**不会自动截断（no `O_TRUNC`）**！新写入数据若比旧文件短，文件末尾会残留旧字节导致 JPEG/JSON 损坏 | 写入端必须先 `fos.channel.truncate(0L)` 再 `write`、`flush`、`fd.sync()`；文件名不可含 `/`/`.`/`..`；宿主侧 `xposed.openRemoteFile` 为**只读** |
| **5** | **AAR `minCompileSdk=37` 导致 Gradle 构建失败** | 实测 `api-102.0.0.aar` 与 `service-102.0.0.aar` 的 `aar-metadata.properties` 均要求 `minCompileSdk=37`。使用 `compileSdk = 36` 会直接报错，而直接升 `37` 会触发 AGP 版本拦截 | `app/build.gradle.kts` 设置 `compileSdk = 37`、`targetSdk = 36`，并在 `gradle.properties` 添加 **`android.suppressUnsupportedCompileSdk=37`** |
| **6** | **持有系统锁期间执行 Binder / 磁盘 IO / 同步日志** | 在 `*Locked` 方法（`WMS.connectLocked`、`UiMode.updateLocked`、`ClipboardService.showAccessNotificationLocked`、`AudioService` 锁内）或 `InputReader` 线程（`interceptKeyBeforeQueueing`）中做 IO 或回环 Binder 会引发 `Watchdog` 60 秒重启或卡死开机 | Hook 回调内仅提取轻量参数，一律 `worker.post { ... }` 异步投递至独立 `HandlerThread` 执行；操作敏感系统服务时包裹 `Binder.clearCallingIdentity()` / `try-finally restoreCallingIdentity()`；高频判定路径只读 `@Volatile` 内存快照 |
| **7** | **多进程 / 子进程误注入与遗漏 `detach()`** | 宿主进程会加载多包（`sharedUserId` / `CONTEXT_INCLUDE_CODE`）或衍生 `:subprocess` 子进程；若未过滤并 `detach()`，会导致重复 Hook、内存常驻甚至子进程崩溃；同时 `system_server` 不会给 `onPackageReady` 传 `isFirstPackage = true` | 1. `onModuleLoaded` 核对 `isSystemServer` / `processName`，非目标进程立刻 **`detach()`**；<br>2. App/SystemUI 侧在 `onPackageReady` 核对 `param.isFirstPackage` + `AtomicBoolean` 幂等锁；<br>3. `system_server` 入口固定使用 `onSystemServerStarting` |
| **8** | **误 Hook 框架基类与父子类双拦截 / 递归死循环** | 无过滤沿父类查到 `View.onAttachedToWindow` 并 Hook 会拖慢全进程每个 View；同时 Hook 父类与 ColorOS `Oplus*` 子类时 `super.xxx()` 会造成双重触发；Hook `setVisibility`/`updateClock` 内修改自身属性会无限递归 | 1. 优先 `declaredOnly = true`，并排除 `android.view.*`/`android.widget.*`/`java.*` 声明的方法；<br>2. 跳过 `abstract`/`synthetic`/`bridge` 并用 `hookedExecutables` 去重；<br>3. 使用 `ThreadLocal<Boolean>` 防重入，触摸事件按 `(eventTime, actionMasked, rawX)` 去重 |
| **9** | **异常未隔离引发 Bootloop & 反射触发 `<clinit>`** | 在 `system_server` 或 `com.android.systemui` 中未捕获的异常（或 `PASSTHROUGH` 模式）会直接导致系统无限重启；使用 `Class.forName(name)` 默认 `initialize = true` 可能在探测 OEM 类时意外运行静态块崩溃 | 1. `module.prop` 设 `exceptionMode=protective`，每个 Hook 显式 `.setExceptionMode(ExceptionMode.PROTECTIVE)`，后置逻辑全包 `runCatching`；<br>2. 多子系统模块用 `FeatureGuard` 隔离；<br>3. 类探测永远用 `Class.forName(name, false, cl)` |
| **10** | **`Chain` 滥用、ART 内联、HotReload 泄漏与 Android 14+ 广播崩溃** | ① `Chain` 不可跨线程或逃逸 `intercept()`，且 `chain.args` 不可变；② ART 内联短方法会导致 Hook 静默不触发；③ 热重载将旧模块 ClassLoader 对象放入 `setSavedInstanceState` 会抛 `IllegalArgumentException` 并泄漏；④ Android 14–16 动态 `registerReceiver` 漏传 `RECEIVER_EXPORTED`/`NOT_EXPORTED` 直接抛 `SecurityException` | ① 改参必须用 `chain.proceed(newArgs)`；<br>② 疑似内联时对调用方执行 `deoptimize(caller)`；<br>③ 不实现热重载时 `module.prop` 显式设 `autoHotReload=false`（开启则需在 `onHotReloading` 停止所有线程/Observer/Receiver 且仅传基本类型/Bundle）；<br>④ API 33+ `registerReceiver` 必须显式指定 `Context.RECEIVER_EXPORTED`（系统广播）或 `RECEIVER_NOT_EXPORTED` |

---

## 6. 附录：ColorOS 16 常用实机诊断命令速查

```bash
# 1. 检查 WallpaperManagerService 实时状态与 which 历史调用链
adb shell dumpsys wallpaper

# 2. 检查 UiModeManagerService 状态（mCurUiMode / mComputedNightMode / customStart）
adb shell dumpsys uimode
adb shell su -c "cmd uimode night yes"   # 快速切换深色测试
adb shell su -c "cmd uimode night no"    # 快速切换浅色测试

# 3. 查询 ColorOS 16 关键 Settings 键值
adb shell settings get secure oplus_customize_settings_dark_wallpaper
adb shell settings get secure Setting_Inspiration_Theme_Type
adb shell settings get secure launcher_wallpaper_bright
adb shell settings get secure ui_night_mode
adb shell settings get system systemui_lockWallpaper

# 4. 检查 /data/system/users/0 壁纸文件（需 Root）
adb shell su -c "ls -laZ /data/system/users/0/wallpaper*"

# 5. 检查桌面与 SystemUI 进程名（确认无子进程误判）
adb shell ps -A | grep -E "system_server|com.android.systemui|com.android.launcher"

# 6. 实时过滤各模块与 LSPosed 日志
adb logcat -s DualWallEngine:V PulseBar:V EdgeAura:V GlassDock:V LiquidNav:V LockZen:V QuickFlow:V ColorOSNova:V LSPosed-Bridge:V
```
