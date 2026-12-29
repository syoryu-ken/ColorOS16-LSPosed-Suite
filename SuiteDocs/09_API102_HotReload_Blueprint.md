# LSPosed API 102 零重启热重载（Zero-Reboot Hot-Reload）架构迁移蓝图

> **文档编号**：`SuiteDocs/09`  
> **适用范围**：`ColorOSNova`（星辰美学，三进程六子系统）、`QuickFlow`（灵犀效率，双进程五支柱），以及套件内其他独立参考模块（`DualWall`、`PulseBar` 等）  
> **规范依据**：`io.github.libxposed:api:102.0.0` 与 `io.github.libxposed:service:102.0.0` 权威源码（`XposedModuleInterface.java`、`XposedInterface.java`、`XposedService.java`、`HotReloadResult.java`、`HookedTarget.java`、`package-info.java`）  
> **目标**：在不重启手机（保持 `system_server` PID 不变）且不执行 `killall com.android.systemui` / 重启桌面的前提下，实现模块 APK 更新后的**原子级、零间隙、零旧 ClassLoader 泄露**代码热更新。

---

## 目录

1. [API 102 热重载精确契约与运行机制](#1-api-102-热重载精确契约与运行机制)
2. [`system_server` vs `com.android.systemui`（及 `com.android.launcher`）泄露面深度审计与清理规约](#2-system_server-vs-comandroidsystemui及-comandroidlauncher泄露面深度审计与清理规约)
3. [即插即用（Ready-to-Drop-In）Kotlin 生产级实现模板](#3-即插即用ready-to-drop-inkotlin-生产级实现模板)
4. [全链路验证清单与失败回滚策略（`HotReloadResult.Status`）](#4-全链路验证清单与失败回滚策略hotreloadresultstatus)

---

## 1. API 102 热重载精确契约与运行机制

> **核心定位红线（摘自 `XposedService.java` Javadoc）**：  
> 热重载仅用于**模块 APK 更新后在运行中进程加载新一代 DEX 代码**，**严禁**用于传递配置变更。日常开关、颜色、滑块等配置热同步必须继续走 `getRemotePreferences(group)` + `SharedPreferences.OnSharedPreferenceChangeListener`。

### 1.1 `META-INF/xposed/` 静态配置硬约束

要启用 API 102 零重启热重载，必须同时满足以下 4 项硬性条件：

| 配置项 / 文件 | 迁移前现状（`DualWall` / `PulseBar` / `ColorOSNova` / `QuickFlow`） | API 102 热重载目标配置 | 权威契约说明 |
| :--- | :--- | :--- | :--- |
| `module.prop` → `minApiVersion` | `101` | `101`（保留兼容）或 `102` | 若保持 `101`，调用 API 102 能力前需检查 `getApiVersion() >= XposedInterface.API_102` / `service.apiVersion >= XposedService.API_102` |
| `module.prop` → `targetApiVersion` | `102` | `102` | 目标 API >= 102 时，框架禁止调用任何旧版 `de.robv.android.xposed.*` API |
| `module.prop` → `autoHotReload` | `false` | `true`（灰度完成压测后开启） | 设为 `true` 时，APK 覆盖安装将自动触发热重载；**但前提仍是旧代 `onHotReloading(...)` 返回 `true`**（默认实现返回 `false`） |
| `java_init.list` | 单行单入口类 | **严格单入口类（必须恰好 1 个）** | 声明 0 个或 >= 2 个 Java 入口类的模块不可热重载，框架将直接返回 `HotReloadResult.Status.UNSUPPORTED`。`NovaModule` 与 `QuickFlowModule` 均已满足此要求 |

```properties
# src/main/resources/META-INF/xposed/module.prop
minApiVersion=101
targetApiVersion=102
staticScope=true
exceptionMode=protective
autoHotReload=true
```

> **关于 `detach()` 的行为契约（`XposedInterfaceWrapper.java`）**：  
> 模块在 `onModuleLoaded` 中对非目标进程（如 `com.android.systemui:xxx` 子进程）调用 `detach()` 后，框架会移除该入口实例引用，不再向其派发包括 `onHotReloading` 在内的任何后续生命周期回调。这与现有进程白名单过滤完全兼容。

---

### 1.2 热重载全生命周期时序与冻结/快照保证

热重载有两条触发路径：
- **自动触发**：`autoHotReload=true` 时由 APK 更新自动触发（此时 `param.extras == null`）。
- **主动触发**：宿主 App 通过 `XposedService.getRunningTargets()` 获取运行中目标快照，调用 `XposedService.hotReloadModule(target, data, callback)` 异步提交。

```mermaid
sequenceDiagram
    autonumber
    participant UI as 宿主 App (MainActivity / ServiceBridge)
    participant Svc as LSPosed Daemon (XposedService)
    participant Old as 目标进程 · 旧代 ClassLoader (Old Gen)
    participant New as 目标进程 · 新代 ClassLoader (New Gen)

    alt 手动触发（开发者/用户点击热重载）
        UI->>Svc: getRunningTargets() -> List<HookedTarget>
        UI->>Svc: hotReloadModule(target, neutralBundle, callback)
    else APK 覆盖安装自动触发 (autoHotReload=true)
        Svc->>Svc: 检测到模块 APK 变更，按目标进程串行排队
    end

    Note over Svc,Old: ① 按目标进程串行化（并发请求直接返回 IN_PROGRESS）
    Svc->>Old: 冻结旧代 hook() 注册接口（旧代后续新 hook 将失败）
    Svc->>Old: onHotReloading(HotReloadingParam)
    Note over Old: 正在执行中的 Hook 调用继续沿用进入时的快照链，不受影响

    alt Pre-flight 拒绝（返回 false）
        Old-->>Svc: return false（不破坏现有运行态）
        Svc-->>UI: HotReloadCallback(FAILED, message=null) [Binder 线程]
    else 清理完成并放行（返回 true）
        Old->>Old: 1. 停止 HandlerThread / Executor<br/>2. 注销 Receiver / Observer / Listener / TorchCallback<br/>3. 同步主线程摘除自定义 View / WM 浮层 / Drawable<br/>4. param.setSavedInstanceState(classLoaderNeutralMap)
        Old-->>Svc: return true
        Svc->>Svc: 捕获旧代全部活跃 HookHandle 列表
        Svc->>New: 使用全新 ClassLoader 加载新 APK 并实例化单入口 XposedModule
        Note over New: ⚠️ 不会重放 onModuleLoaded / onPackageReady / onSystemServerStarting!
        Svc->>New: onHotReloaded(HotReloadedParam)
        New->>New: 读取 savedInstanceState + targetClassLoader<br/>对保留 Hook 调用 oldHandle.replaceHook(newHooker)<br/>对新增 Hook 调用 hook(exec).setId(id).intercept(...)<br/>对废弃旧 Hook 调用 oldHandle.unhook()<br/>重绑 RemotePreferences 并立即重附宿主 View
        New-->>Svc: onHotReloaded 返回
        Svc->>Svc: 释放框架持有的旧代强引用（仅未替换且未 unhook 的旧 Hook 仍钉住旧代）
        Svc-->>UI: HotReloadCallback(SUCCEEDED, message=null) [Binder 线程]
    end
```

必须牢记的 **5 条框架铁律**（均出自 `XposedModuleInterface.java` 源码）：

1. **绝不重放冷启动回调**：新代**不会**收到 `onModuleLoaded`、`onPackageLoaded`、`onPackageReady`、`onSystemServerStarting`。一切冷启动拿到的 `ClassLoader`、系统服务实例、宿主 `View`、`Context`，必须通过 `savedInstanceState` 交接，或从 `oldHookHandles` / 实时 Hook 回调中恢复。
2. **快照式 Hook 链（Snapshot-Based Hook Chain）**：调用 `HookHandle.replaceHook`、`HookBuilder.setId` 覆盖或 `unhook()` 时，正在执行的调用继续跑完旧快照链，新进入的调用立刻切入新链，**零窗口期、无 `unhook -> hook` 漏拦截竞态**。
3. **默认 `onHotReloaded` 会卸载全部 Hook**：若只重写 `onHotReloading` 返回 `true` 而忘记重写 `onHotReloaded`，默认实现 `param.getOldHookHandles().forEach(HookHandle::unhook)` 会卸载所有 Hook，导致模块直接失效直到重启。
4. **“零遗留句柄”铁律**：框架会强持有旧代实例直到 `onHotReloaded` 结束；此后，**只要有任何 1 个 `oldHookHandles` 中的句柄既未 `replaceHook` 也未 `unhook()`，该旧 Hook 就会永久钉住整个旧 `ClassLoader` 及其静态变量/类元数据**，且旧新两代 Hook 会同时触发造成双重副作用。
5. **无 Native 自动卸载**：框架不会在热重载时调用 `UnregisterNatives`、`JNI_OnUnload` 或 `dlclose`。虽然当前 `ColorOSNova` 与 `QuickFlow` 为纯 Kotlin/Java 模块，但若未来引入 JNI/DexKit 原生层，必须在 `onHotReloading` 返回 `true` 前释放所有 JNI GlobalRef 并停止 Native 线程。

---

### 1.3 原子 Hook 替换双轨契约：`HookBuilder.setId(...)` 与 `HookHandle.replaceHook(...)`

API 102 提供两种等价但侧重点不同的原子替换原语：

| 原语 | 精确签名（`XposedInterface.java`） | 作用域与保留属性 | 适用场景 | 异常与失效规则 |
| :--- | :--- | :--- | :--- | :--- |
| **`HookBuilder.setId`** | `HookBuilder setId(@Nullable String id)` | 在 **`(当前模块, 目标 Executable, id)`** 维度唯一；跨模块隔离。对同一 `Executable` 使用相同 `id` 重新 `intercept(newHooker)` 将原子替换旧 Hook | 冷启动安装时为每个 Hook 赋予稳定逻辑 ID；热重载时安装**新版本新增的 Hook 点**，或按反射重新定位后替换 | 旧 `HookHandle` 自动失效；新 Hook 使用新 Builder 指定的 priority/exceptionMode |
| **`HookHandle.replaceHook`** | `@NonNull HookHandle replaceHook(@NonNull Hooker hooker)` | 基于句柄原地替换，**自动继承**原句柄的 `Executable`、`priority`、`ExceptionMode` 和 `id`；甚至可替换无 `id` 的旧 Hook | `onHotReloaded` 中消费 `param.oldHookHandles` 直接原地替换，**无需再次反射查方法，性能最高、零间隙** | 替换成功后旧句柄立即失效（再次操作抛 `IllegalStateException`）；非法 hooker 抛 `IllegalArgumentException`；框架内部故障抛 `HookFailedError` |

#### 推荐生产模式：**Hybrid `Replace-or-Install + Sweep`（规范化 Hook ID 编排模型）**

结合 `setId` 与 `replaceHook` 的优势，为套件定义全局确定性 Hook ID 规范：

```text
<subsystem>:<TargetSimpleClass>.<methodOrCtor>(<paramTypeSignature>)
例如：
  dualwall:WallpaperManagerService.setWallpaper(String,String,Rect,boolean,Bundle,int,IWallpaperManagerCallback,int)
  pulsebar:OplusPhoneStatusBarView.onAttachedToWindow()
  quickflow:PhoneWindowManager.interceptKeyBeforeQueueing(KeyEvent,int)
```

在 `onHotReloaded(param)` 中，通过统一 `HookReplacementSession` 执行三步闭环：
1. **索引旧句柄**：将 `param.oldHookHandles` 按 `Pair(executable, id)` 与 `id` 建表。
2. **Install-or-Replace**：各子系统执行同一套 `install(cl, session)` 代码——若旧句柄存在且 `priority / exceptionMode` 未变，直接调用 `oldHandle.replaceHook(newHooker)` 并标记该旧句柄已认领；若为新版本新增的 Hook 点（无旧句柄），则调用 `hook(exec).setId(id)...intercept(newHooker)`。
3. **Sweep（强清扫）**：所有子系统安装完成后（置于 `finally` 块），对 `oldHookHandles` 中**未被新代认领的残余旧句柄**（例如新版本重构/移除的方法 Hook）全部调用 `handle.unhook()`，确保 **100% 零旧句柄残留**。

---

### 1.4 ClassLoader 中立状态传递规则（`getExtras` vs `setSavedInstanceState`）

这是热重载架构中最容易踩坑的区域，必须严格区分两条通道并防备 **Kotlin 标准库类加载器陷阱**：

| 维度 | 通道 A：`HotReloadingParam.getExtras()` / `HotReloadedParam.getExtras()` | 通道 B：`HotReloadingParam.setSavedInstanceState(Object)` → `HotReloadedParam.getSavedInstanceState()` |
| :--- | :--- | :--- |
| **流向** | 宿主 App（`XposedService.hotReloadModule`）→ Binder IPC → 旧代 & 新代 | 目标进程内部：旧代 `onHotReloading` → 框架暂存 → 新代 `onHotReloaded` |
| **是否跨进程** | 是（Binder Parcel 序列化/反序列化，无模块 ClassLoader） | 否（同进程内存对象传递，但跨越旧/新两代模块 ClassLoader） |
| **可为 null 场景** | `autoHotReload=true` 自动更新时恒为 `null`；或 App 传入 `null` | 旧代未调用或传入 `null` |
| **允许放入的类型** | 仅框架可无模块类加载器反序列化的类型：基本类型、`String`、基本/String 数组、`ArrayList<String/Integer>`、系统 `Bundle` | **Boot ClassLoader**（`java.*`, `android.*`）及**目标宿主进程 ClassLoader**（如 SystemUI/Launcher 的 View、system_server 的 Service）对象，强烈建议系统对象一律用 `java.lang.ref.WeakReference` 包装 |
| **严格禁止的类型** | 模块自定义 `Parcelable` / `Serializable` / `enum` / `data class` | **任何由旧模块 `ClassLoader` 加载的对象！**（框架检测到会抛 `IllegalArgumentException`；未深度检测到的嵌套对象则会**静默导致整个旧 ClassLoader 永久内存泄露**！） |

#### ⚠️ Kotlin 开发者极易忽视的隐形地雷

在 Android Xposed 模块中，**`kotlin-stdlib` 是打包在模块 APK DEX 内的，由模块 `ClassLoader` 加载，不属于 Android Boot ClassLoader！** 因此以下常见 Kotlin 写法**严禁**直接放进 `setSavedInstanceState(...)`：

| 危险 Kotlin 写法（❌ 禁止） | 实际运行时类（属于旧模块 ClassLoader！） | 安全替代写法（✅ 必须使用） |
| :--- | :--- | :--- |
| `mapOf("a" to 1)` / `emptyMap()` | `kotlin.collections.EmptyMap` / `kotlin.Pair` | `java.util.HashMap<String, Any?>().apply { put("a", 1) }` |
| `listOf(...)` / `emptyList()` | `kotlin.collections.EmptyList` | `java.util.ArrayList<Any?>()` |
| `setOf(...)` / `emptySet()` | `kotlin.collections.EmptySet` | `java.util.HashSet<Any?>()` |
| `Pair(a, b)` / `Triple(a, b, c)` | `kotlin.Pair` / `kotlin.Triple` | `arrayOf<Any?>(a, b)`（`[Ljava.lang.Object;` 属 Boot）或嵌套 `java.util.HashMap` |
| 模块 `data class`（如 `OriginalClockStyle`、`EngineState`） | `io.github.pulsebar.xposed...OriginalClockStyle` | 拆解为基本字段写入 `HashMap`（`Float`, `String?`, `Typeface?`）或 `android.os.Bundle` |
| 模块自定义 View / Drawable（`BatteryBarView`, `GlassDockDrawable`） | `io.github.colorosnova.render...` | **绝对禁止传递！** 旧代摘除销毁，仅传递其**宿主系统 `ViewGroup` 的 `WeakReference`** 供新代重新创建并挂载 |
| Kotlin Lambda / 函数引用 | `...$$ExternalSyntheticLambda...` | 绝对禁止传递任何回调或闭包 |

---

### 1.5 宿主 App 服务侧 API（`XposedService` API 102）

依据 `XposedService.java`、`HookedTarget.java`、`HotReloadResult.java` 字节码验证：

1. **版本门控**：调用前必须检查 `service.apiVersion >= XposedService.API_102`，否则抛出 `UnsupportedOperationException`。
2. **`service.getRunningTargets(): List<HookedTarget>`**：
   - 返回不可变列表，每项代表一个当前已被本模块注入的运行中进程快照。
   - `HookedTarget` **无稳定 `equals`**，且 `pid` 仅为诊断展示值，不可作为身份主键；调用 `hotReloadModule` 时**必须原样传入刚查询得到的 `HookedTarget` 实例**。
   - `HookedTarget` 属性（标准 JavaBean Getter，Kotlin 可用属性语法）：
     - `target.uid: Int`、`target.pid: Int`、`target.processName: String`、`target.loadedVersionCode: Long`
     - `target.state: HookedTarget.State`：
       - `UP_TO_DATE`：运行的是当前已安装的最新模块代码
       - `STALE`：仍在运行旧代模块代码，可发起热重载（注：框架内部可能使用 APK 校验摘要而非仅比对 `versionCode`，开发期覆盖安装不改 `versionCode` 也会准确标为 `STALE`）
       - `RELOADING`：正在执行热重载
       - `FAILED`：上次热重载失败（旧代拒绝或抛出异常）
3. **`service.hotReloadModule(target, data, callback)`**：
   - 同步校验并异步提交；可能同步抛出 `UnsupportedOperationException`、`XposedService.ServiceException`、`SecurityException`（目标已失效或不属于本模块）。
   - `HotReloadCallback.onHotReloadResult(target, result)` **可能运行于 Binder 线程池**，触碰 UI 前**必须 `mainHandler.post { ... }` 切换主线程**。
   - **Java 17 `record` 互操作注意**：`HotReloadResult` 编译字节码为 `public final class HotReloadResult extends java.lang.Record`，其访问方法名为 **`result.status()`** 与 **`result.message()`**（无 `getStatus()`/`getMessage()`）。在 Kotlin 中统一调用 `result.status()` 和 `result.message()` 可保证跨编译器配置 100% 编译通过。

---

## 2. `system_server` vs `com.android.systemui`（及 `com.android.launcher`）泄露面深度审计与清理规约

### 2.1 旧 `ClassLoader` 为何无法被 GC？（GC Root 泄露拓扑）

只要目标进程内存在任意一条指向旧代类/实例的强引用路径，旧代 `PathClassLoader` 及整份旧 DEX 内存映射都会被永久钉死；更严重的是，旧代遗留的线程、广播接收器、动画和 View 会继续与新代**并发竞争修改同一系统状态**，引发闪烁、双倍注入甚至 `system_server` Watchdog 崩溃。

```mermaid
flowchart LR
    subgraph Roots["目标进程常驻 GC Roots（永不随模块卸载）"]
        R1["JVM Thread List<br/>(HandlerThread / Executor)"]
        R2["AMS ReceiverList<br/>(Context.registerReceiver)"]
        R3["ContentService ObserverNode<br/>(registerContentObserver)"]
        R4["LSPosed RemotePreferences<br/>(OnSharedPreferenceChangeListener)"]
        R5["ViewRootImpl / WindowManagerGlobal<br/>(子 View 树 / WM 浮层 / Drawable)"]
        R6["View.ListenerInfo & MainLooper<br/>(Attach/Layout Listener / MessageQueue)"]
        R7["CameraManagerGlobal / Application<br/>(TorchCallback / ComponentCallbacks)"]
        R8["LSPosed Hook Chain<br/>(未 replaceHook 且未 unhook 的旧句柄)"]
    end

    OldObj["旧代对象<br/>(Engine / View / Receiver / Anonymous Lambda)"]
    OldCL["旧代 Module ClassLoader<br/>(整份旧 APK DEX + 静态单例)"]

    R1 & R2 & R3 & R4 & R5 & R6 & R7 & R8 --> OldObj --> OldCL
```

### 2.2 三类目标进程核心差异与风险矩阵

| 维度 | `system_server`（`system`） | `com.android.systemui` | `com.android.launcher`（ColorOS 桌面） |
| :--- | :--- | :--- | :--- |
| **涉及模块 / 子系统** | `DualWall`（独立 & Nova）、`QuickFlow`（支柱 1/3/4/5） | `PulseBar`（独立 & Nova）、`EdgeAura`、`GlassDock.SystemUI`、`LiquidNav`、`LockZen`、`QuickFlow`（支柱 2） | `ColorOSNova` → `GlassDock.Launcher` |
| **崩溃爆炸半径** | **致命**：触发整机软重启（Zygote 重拉），甚至卡 Bootloop | **高危**：黑屏闪断 2 秒，锁屏/状态栏重建 | **中高**：桌面重载、小组件闪回 |
| **冷启动回调不重放的痛点** | `WMS.<init>`、`UiMode.<init>`、`WMS.Lifecycle.onBootPhase`、`PhoneWindowManager.init` **永不会再触发！** 必须通过 `savedInstanceState` 交接 `systemContext`、`wmsInstance`、`uiModeInstance` 等系统对象 `WeakReference` | `PhoneStatusBarView.onAttachedToWindow`、`NotificationShadeWindowView.onAttachedToWindow`、`KeyguardStatusView.onFinishInflate` 已执行完毕！旧代必须交接宿主容器 `WeakReference`，新代才能**零重启立即重挂 UI** | `Launcher.onCreate`、`Hotseat.onAttachedToWindow` 已执行完毕！需交接已追踪 `Hotseat` / `BubbleTextView` / `PageIndicator` 及原始 `Drawable` / `ColorStateList` |
| **最大泄露元凶** | 后台 `HandlerThread`、未保存引用的匿名 `BroadcastReceiver` / `ContentObserver`、`CameraManager.TorchCallback`、全局 `Settings` 写入竞态 | 注入进系统树的自定义 `View`（**跨代 `is CustomView` 为 `false`！**）、`WindowManager.addView` 浮层、`ValueAnimator`、挂在系统 `TextView`/`View` 上的 `OnAttachStateChangeListener`/`OnLayoutChangeListener`、`MainLooper` 秒显/帧定时器 | 赋给 `Hotseat.background` 的自定义 `GlassDockDrawable`、`Hotseat.addOnLayoutChangeListener`、`Application.registerComponentCallbacks` |
| **线程清理约束** | `onHotReloading` 可直接停 `HandlerThread`，但必须等待正在执行的原子 I/O（如 `DualWall` 写壁纸流）或直接返 `false` 推迟重载 | **所有 View 摘除、WM 移除、动画取消、View Listener 解绑必须在 `MainLooper` 同步完成**（使用带 2s 超时的 `runOnMainSync`） | 同样必须在 `MainLooper` 同步恢复 `Hotseat.background = originalBackground` 并解绑 `OnLayoutChangeListener` |

---

### 2.3 现有代码库实证泄露点逐项审计表（基于真实源码核查）

以下为对 `DualWall`、`PulseBar`、`ColorOSNova`、`QuickFlow` 源码静态审计发现的**全部必须清理项**：

| 所属项目 / 源码文件 | 现有泄露点（精确代码位置） | 若不清理的后果 | 热重载清理与交接方案 |
| :--- | :--- | :--- | :--- |
| **`DualWall`** (`DualWallEngine.kt`)<br>**`ColorOSNova`** (`DualWallEngine.kt`) | 1. `HandlerThread("DualWallWorker")` / `NovaDualWallWorker`<br>2. L235 匿名 `BroadcastReceiver`（未存引用！）<br>3. L257/L268 匿名 `ContentObserver(worker)`（未存引用！）<br>4. `remotePrefs.registerOnSharedPreferenceChangeListener`<br>5. `isSelfSwitching` 正在写壁纸流 | 匿名 Receiver/Observer 永久无法注销，旧代 `DualWallWorker` 与新代同时响应暗色切换，导致壁纸循环互相覆盖！ | 1. 将 `systemReceiver` 与 `nightModeObserver` 提升为可空成员变量<br>2. Pre-flight：若 `isSelfSwitching.get()` 为 `true`，最多等待 1500ms 否则返回 `false`<br>3. 顺序注销：PrefListener → Receiver → ContentObserver → `worker.removeCallbacksAndMessages(null)` → `workerThread.quitSafely()` + `join(1500)`<br>4. 状态交接：`WeakReference(systemContext/wmsInstance/uiModeInstance)` + `lastAppliedDarkMode` + `lastHandledCmdSeq` + `savedDarkWallpaperDim` |
| **`PulseBar`** (`PulseBarEngine.kt`, `BatteryBarView.kt`)<br>**`ColorOSNova`** (`PulseBarEngine.kt`) | 1. `Executors.newSingleThreadExecutor("PulseBarLogger")`（独立版）<br>2. `screenReceiver` + `prefChangeListener`<br>3. 注入进 `PhoneStatusBarView` 的 `BatteryBarView`（内部另含 `shimmerAnimator`、`levelAnimator`、`systemReceiver`）<br>4. `clockAttachListener` 挂在系统 `Clock` `TextView` 上<br>5. `mainHandler` 上的 `secondTickRunnable` | **最典型跨代冲突**：旧 `BatteryBarView` 留在状态栏中，新代 `child is BatteryBarView` 为 `false`（不同 ClassLoader），导致两条电量条重叠、两个充电动画同时跑、旧 `clockAttachListener` 钉死旧 `ClassLoader`！ | 1. 注销 `remotePrefs` & `screenReceiver`<br>2. `runOnMainSync`：`mainHandler.removeCallbacksAndMessages(null)`；对全部 `attachedClockListeners` 调用 `tv.removeOnAttachStateChangeListener(clockAttachListener)`；记录每个 `BatteryBarView` 的 `parent` 容器 `WeakReference`，再执行 `parent.removeView(bar)`（自动触发 `onDetachedFromWindow` 停动画并注销 `BatteryBarView.systemReceiver`）<br>3. 关闭 `logExecutor.shutdownNow()`<br>4. 状态交接：宿主状态栏 `ViewGroup` 列表、时钟 `TextView` + 原始 `(textSizePx, typeface, fontFeatureSettings)` 拆解字段、`iconControllers`、`slotOriginalVisibility`（纯 `HashMap<String, Boolean>`） |
| **`ColorOSNova`** (`EdgeAuraEngine.kt`, `EdgeAuraOverlayController.kt`, `EdgeAuraHookInstaller.kt`) | 1. `EdgeAuraHookInstaller.kt` L109 匿名 `rootView.addOnAttachStateChangeListener`（未存引用！）<br>2. `powerConnectedReceiver` & `prefChangeListener`<br>3. `rootAuraView` 注入进 `NotificationShadeWindowView` + `wmAuraView` 挂在 `WindowManager`<br>4. `EdgeAuraView` 内部无限循环 `ValueAnimator` | 旧代全屏 `WindowManager` 极光层残留，充电时触发双层叠加极光；匿名 AttachListener 永久钉死旧代 | 1. 追踪所有注册在 `rootView` 上的 `OnAttachStateChangeListener`（存 `WeakHashMap<View, Listener>`）并在 teardown 移除<br>2. 主线程调用 `overlay.detachAll()`：`stopAndHide()` + `rootAuraView` 从父容器移除 + `wm.removeViewImmediate(wmAuraView)`<br>3. 交接 `WeakReference(systemUiContext)`、`WeakReference(rootContainer)`、`lastHandledTestSeq` |
| **`ColorOSNova`** (`GlassDockLauncherEngine.kt`, `GlassDockSystemUiEngine.kt`, `GlassDockRemoteStore.kt`) | 1. `GlassDockRemoteStore` 的 `prefChangeListener` & `callbacks`<br>2. Launcher：`view.background = tracked.glassDrawable`（旧代 `Drawable` 挂在系统 `Hotseat` 上！）<br>3. Launcher：`view.addOnLayoutChangeListener(layoutListener)`<br>4. Launcher：`app.registerComponentCallbacks(appComponentCallbacks)`<br>5. SystemUI：`mainHandler` 排队任务 | `Hotseat.background` 直接持有旧代 `GlassDockDrawable`，整个 Launcher 进程旧 `ClassLoader` 永不释放！ | 1. 注销 `GlassDockRemoteStore` 监听并清空 `callbacks`<br>2. 主线程遍历 `trackedDocks`：移除 `layoutListener`，若 `view.background === tracked.glassDrawable` 则还原 `tracked.originalBackground`（注意：`originalBackground` 若属于系统/Launcher 类加载器则可安全交接！）<br>3. `appContext.unregisterComponentCallbacks(appComponentCallbacks)`<br>4. 交接已追踪 Dock/Icon/Indicator/NotifBg/ScrimController 的 `WeakReference`，新代立即重新套用 `GlassDockDrawable` |
| **`ColorOSNova`** (`LiquidNavEngine.kt`, `LiquidNavHandleController.kt`) | 1. `screenPowerReceiver` & `prefChangeListener`<br>2. 每个 `LiquidNavHandleController` 上的 `attachStateListener` + 3 个 MainLooper 周期任务（`frameRunnable`、`audioPollRunnable`、`oledTickRunnable`） | 旧代 60fps 帧循环与 1.5s 音频轮询永不停止，持续重绘导致耗电与闪烁 | 1. 注销 `prefChangeListener` & `screenPowerReceiver`<br>2. 主线程遍历 `controllers`：停止全部 3 个调度器 + `view.removeOnAttachStateChangeListener(attachStateListener)`<br>3. 交接 `WeakReference<View>`（NavigationHandle）与 `originalFixedWidthPx`，新代立即接管重绘 |
| **`ColorOSNova`** (`LockZenEngine.kt`, `ClockStyleHelper.kt`) | 1. `screenOnReceiver` & `prefChangeListener`<br>2. 注入进 `KeyguardStatusView` 的 `ZenQuoteBannerView`<br>3. **`ClockStyleHelper.kt` L104/L112**：匿名 `OnLayoutChangeListener` 存在 `textView.setTag(LAYOUT_TAG_KEY, listener)` 且挂在锁屏时钟 `TextView` 上！ | 旧代 `ZenQuoteBannerView` 导致锁屏出现双份诗笺卡片；`ClockStyleHelper` 的 `LAYOUT_TAG_KEY` 永久持有旧代 `LockZenConfig` Lambda 闭包，钉死旧 `ClassLoader`！ | 1. 注销 `prefChangeListener` & `screenOnReceiver`<br>2. 主线程移除全部 `ZenQuoteBannerView`（记录宿主 `ViewGroup` 交接新代）；对全部 `trackedClockViews` 取出 `getTag(LAYOUT_TAG_KEY)` 执行 `removeOnLayoutChangeListener` 并 `setTag(LAYOUT_TAG_KEY, null)`<br>3. 交接宿主锁屏容器与 `trackedClockViews` / `trackedCarrierViews` / `trackedShortcutViews` 的 `WeakReference` |
| **`ColorOSNova`** (`NovaLog.kt`) | `object NovaLog` 静态字段 `xposedInterface` | 热重载瞬间若旧代未清空引用且仍有延迟日志 | teardown 末尾调用 `NovaLog.detach()` 置空 |
| **`QuickFlow`** (`QuickFlowModule.kt`, `QuickFlowConfigHolder.kt`, `VolumeKeyConvenienceHook.kt`, `StatusBarGestureHook.kt`, `ZenConvenienceHook.kt`) | 1. `HandlerThread("QuickFlowWorker")`<br>2. `QuickFlowConfigHolder` 的 `prefChangeListener` + 重试延时任务<br>3. **`VolumeKeyConvenienceHook.kt` L327 & `StatusBarGestureHook.kt` L538**：`CameraManager.registerTorchCallback(torchCallback, worker)`！<br>4. `StatusBarGestureHook.kt` L651：`WindowManager.addView(hudContainer)` + `hudHideRunnable` + `pendingLongPressTask` + `container.animate().withEndAction { ... }`<br>5. `ZenConvenienceHook.kt` L33：`originalAllowAllRotations` 状态丢失 | `CameraManager` 持有旧代 `TorchCallback` 并向已退出 `QuickFlowWorker` 投递回调抛出 `IllegalStateException("sending message to a Handler on a dead thread")`；`QuickFlowHudPill` 残留窗口泄露 | 1. 注销 `QuickFlowConfigHolder` 监听并设 `shuttingDown = true`<br>2. `CameraManager.unregisterTorchCallback(torchCallback)`（`system_server` 与 `SystemUI` 两侧均需！）<br>3. 主线程取消 `pendingLongPressTask` / `hudHideRunnable` / `hudContainer.animate().cancel()`，执行 `wm.removeViewImmediate(hudContainer)`<br>4. 停 `QuickFlowWorker`（`removeCallbacksAndMessages(null)` → `quitSafely()` → `join(1500)`）<br>5. 交接 `systemContext` / `appContext`、`statusBarWidthPx`/`statusBarHeightPx`、`originalAllowAllRotations`（以 `WeakReference<Any>` + `Int` 存纯 JDK 列表） |

---

### 2.4 `onHotReloading` 清理黄金五阶段协议

为防止半清理状态破坏系统，所有模块必须严格遵循 **五阶段事务式清理顺序**：

```text
Phase 0 [Pre-flight 门控 · 零副作用]
  └─ 检查是否处于不可中断临界区（如 DualWall 正在向 WallpaperManager 写图片流）
     若忙：有限等待（≤1500ms）；仍忙则直接 return false（旧代完好无损继续运行）

Phase 1 [切断外部事件源 · 停止输入]
  ├─ 置 shuttingDown = true（拦截所有新进入的事件回调与异步投递）
  ├─ 注销全部 RemotePreferences.OnSharedPreferenceChangeListener
  ├─ 注销全部 BroadcastReceiver / ContentObserver / CameraManager.TorchCallback / ComponentCallbacks
  └─ 取消所有定时重试任务（如 QuickFlowConfigHolder 的 2500ms retry）

Phase 2 [主线程 UI 摘除与状态还原 · 仅 UI 进程]
  └─ runOnMainSync(timeoutMs = 2000L):
       ├─ mainHandler.removeCallbacksAndMessages(null)
       ├─ 停止所有 ValueAnimator / ViewPropertyAnimator
       ├─ 解绑所有 View.OnAttachStateChangeListener / OnLayoutChangeListener（含 View.setTag 清理）
       ├─ 从父容器移除所有自定义 View，从 WindowManager removeViewImmediate 所有浮层
       └─ 还原所有自定义 Drawable（如 Hotseat.background = originalBackground）

Phase 3 [安全停机模块后台线程]
  ├─ worker.removeCallbacksAndMessages(null)
  ├─ workerThread.quitSafely(); workerThread.join(1500L)（超时兜底 quit() + interrupt()）
  └─ executor.shutdownNow(); executor.awaitTermination(1500L, MILLISECONDS)

Phase 4 [组装 ClassLoader 中立状态包 & 校验]
  ├─ 打包纯 java.util.HashMap + java.util.ArrayList + WeakReference<TargetObj> + 基本类型/String
  ├─ 执行 ClassLoaderNeutralState.validate(state, this.javaClass.classLoader)
  └─ param.setSavedInstanceState(state)

Phase 5 [清空本代单例/静态引用并返回 true]
  ├─ 清空 NovaLog / ThreadLocal / 引擎字段引用
  └─ return true
```

---

## 3. 即插即用（Ready-to-Drop-In）Kotlin 生产级实现模板

以下所有代码均已对齐 `io.github.libxposed:api:102.0.0` 与 `io.github.libxposed:service:102.0.0` 编译期字节码签名，可直接放入 `ColorOSNova` 与 `QuickFlow` 工程编译。

### 3.1 通用核心基础设施：`HotReloadInfrastructure.kt`

可放置于 `io.github.colorosnova.core.HotReloadInfrastructure.kt`（`QuickFlow` 同理放于 `io.github.quickflow.xposed.HotReloadInfrastructure.kt`，仅需修改 `package` 声明）。

```kotlin
package io.github.colorosnova.core

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import java.lang.ref.Reference
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * 确定性 Hook ID 生成器：
 * 保证冷启动与热重载新代对同一目标方法生成完全一致的 hookId，支持精准原子替换。
 */
internal object HookIdFactory {
    fun of(subsystem: String, executable: Executable, qualifier: String? = null): String {
        val owner = executable.declaringClass.simpleName.ifEmpty { executable.declaringClass.name }
        val name = when (executable) {
            is Constructor<*> -> "<init>"
            is Method -> executable.name
            else -> executable.name
        }
        val sig = executable.parameterTypes.joinToString(",") { it.simpleName }
        val suffix = if (qualifier.isNullOrBlank()) "" else "#$qualifier"
        return "$subsystem:$owner.$name($sig)$suffix"
    }
}

/**
 * 原子 Hook 安装/替换与废弃句柄清扫会话（Hybrid Replace-or-Install + Sweep）。
 *
 * - 冷启动阶段：传入 oldHandles = emptyList()，执行 hook(exec).setId(id).intercept(hooker)。
 * - 热重载阶段：传入 param.oldHookHandles，优先使用 oldHandle.replaceHook(hooker) 实现零间隙原子切换；
 *   新增 Hook 点自动调用 hook(exec).setId(id) 安装；
 *   所有子系统安装结束后必须在 finally 中调用 sweepUnusedOldHandles()，100% 消除旧代句柄残留！
 */
internal class HookReplacementSession(
    private val xposed: XposedInterface,
    oldHandles: List<XposedInterface.HookHandle> = emptyList(),
    private val logInfo: (String) -> Unit = {},
    private val logWarn: (String, Throwable?) -> Unit = { _, _ -> }
) {
    private val api102Supported: Boolean =
        runCatching { xposed.apiVersion >= XposedInterface.API_102 }.getOrDefault(false)

    // 按 (Executable, hookId) 精确匹配旧句柄；同方法同 ID 在 API 102 下全局唯一
    private data class HandleKey(val executable: Executable, val id: String?)

    private val remainingOldByKey = ConcurrentHashMap<HandleKey, XposedInterface.HookHandle>()
    private val remainingOldAll = Collections.synchronizedSet(
        Collections.newSetFromMap(IdentityHashMap<XposedInterface.HookHandle, Boolean>())
    )

    // 记录本次会话已安装/替换的 (Executable, hookId)，防止同代重复 Hook
    private val installedKeys = ConcurrentHashMap.newKeySet<HandleKey>()

    @Volatile
    var replacedCount: Int = 0
        private set

    @Volatile
    var freshInstalledCount: Int = 0
        private set

    @Volatile
    var sweptCount: Int = 0
        private set

    init {
        for (handle in oldHandles) {
            remainingOldAll.add(handle)
            val id = if (api102Supported) runCatching { handle.id }.getOrNull() else null
            val key = HandleKey(handle.executable, id)
            val prev = remainingOldByKey.putIfAbsent(key, handle)
            if (prev != null) {
                // 理论上同 (executable, id) 不会重复；若存在历史无 ID 重复句柄，先安全卸载多余项
                runCatching { handle.unhook() }
                remainingOldAll.remove(handle)
            }
        }
    }

    /**
     * 安装或原子替换单个 Hook。
     * 注意：若修改了 priority 或 exceptionMode，replaceHook 会保留旧配置；
     * 因此当需要变更 priority/exceptionMode 时应将 preserveOldMetadata 设为 false，走 setId 覆盖路径。
     */
    fun installOrReplace(
        executable: Executable,
        hookId: String,
        priority: Int = XposedInterface.PRIORITY_DEFAULT,
        exceptionMode: XposedInterface.ExceptionMode = XposedInterface.ExceptionMode.PROTECTIVE,
        preserveOldMetadata: Boolean = true,
        hooker: XposedInterface.Hooker
    ): XposedInterface.HookHandle? {
        val key = HandleKey(executable, hookId)
        if (!installedKeys.add(key)) {
            return null
        }

        // 1) 优先匹配带相同 hookId 的旧句柄，其次回退匹配同 Executable 无 ID 旧句柄（兼容首次从无 ID 版本升级）
        val matchedOld = remainingOldByKey.remove(key)
            ?: remainingOldByKey.remove(HandleKey(executable, null))

        if (matchedOld != null && api102Supported && preserveOldMetadata) {
            remainingOldAll.remove(matchedOld)
            return try {
                val newHandle = matchedOld.replaceHook(hooker)
                replacedCount++
                newHandle
            } catch (t: Throwable) {
                // 若句柄已意外失效，卸载兜底并走重新注册
                runCatching { matchedOld.unhook() }
                logWarn("replaceHook failed for $hookId, falling back to fresh hook", t)
                installFresh(executable, hookId, priority, exceptionMode, hooker)
            }
        }

        // 2) 若不保留旧 metadata，先记旧句柄已认领；setId 同名会原子替换（无旧 ID 则主动 unhook）
        if (matchedOld != null) {
            remainingOldAll.remove(matchedOld)
            val oldId = if (api102Supported) runCatching { matchedOld.id }.getOrNull() else null
            if (oldId != hookId) {
                runCatching { matchedOld.unhook() }
            }
        }

        return installFresh(executable, hookId, priority, exceptionMode, hooker)
    }

    private fun installFresh(
        executable: Executable,
        hookId: String,
        priority: Int,
        exceptionMode: XposedInterface.ExceptionMode,
        hooker: XposedInterface.Hooker
    ): XposedInterface.HookHandle? {
        return try {
            val builder = xposed.hook(executable)
                .setPriority(priority)
                .setExceptionMode(exceptionMode)
            if (api102Supported) {
                builder.setId(hookId)
            }
            val handle = builder.intercept(hooker)
            freshInstalledCount++
            handle
        } catch (t: Throwable) {
            logWarn("Hook skipped for $hookId: ${t.message}", t)
            null
        }
    }

    /**
     * 必须在 onHotReloaded 的 finally 块中调用！
     * 卸载所有未被新代认领的废弃旧句柄，杜绝旧 ClassLoader 被遗留钩子钉死。
     */
    fun sweepUnusedOldHandles(): Int {
        val leftovers = synchronized(remainingOldAll) {
            val copy = ArrayList(remainingOldAll)
            remainingOldAll.clear()
            copy
        }
        remainingOldByKey.clear()
        var count = 0
        for (stale in leftovers) {
            runCatching {
                stale.unhook()
                count++
            }.onFailure { err ->
                logWarn("Failed sweeping stale hook ${stale.executable}", err)
            }
        }
        sweptCount = count
        if (count > 0) {
            logInfo("Swept $count obsolete old-generation hook handle(s)")
        }
        return count
    }

    /**
     * 从旧句柄反推目标进程 ClassLoader（作为 savedInstanceState 丢失时的二次兜底）。
     */
    fun inferTargetClassLoaderFromOldHandles(packagePrefixHints: List<String>): ClassLoader? {
        val snapshot = synchronized(remainingOldAll) { ArrayList(remainingOldAll) }
        for (handle in snapshot) {
            val cls = handle.executable.declaringClass
            val name = cls.name
            if (packagePrefixHints.any { name.startsWith(it) }) {
                return cls.classLoader
            }
        }
        return snapshot.firstOrNull { h ->
            val name = h.executable.declaringClass.name
            !name.startsWith("java.") && !name.startsWith("android.view.") && !name.startsWith("android.widget.")
        }?.executable?.declaringClass?.classLoader
    }
}

/**
 * ClassLoader 中立状态打包与递归校验工具。
 * 强制使用纯 JDK 容器（java.util.HashMap / java.util.ArrayList），绝不使用 kotlin.collections.Empty* 或 kotlin.Pair。
 */
internal object ClassLoaderNeutralState {

    const val KEY_SCHEMA_VERSION = "__schema_ver"
    const val KEY_TARGET_CLASSLOADER = "__target_cl"
    const val KEY_LOADED_PROCESS = "__loaded_proc"
    const val CURRENT_SCHEMA_VERSION = 1

    fun newMap(): HashMap<String, Any?> = HashMap()
    fun newList(): ArrayList<Any?> = ArrayList()

    /**
     * 递归检查对象图是否混入旧模块 ClassLoader 加载的对象（含 Kotlin Pair / EmptyList / 自定义数据类 / 自定义 View）。
     * 发现违规时自动抛出 IllegalArgumentException，避免带病提交导致隐蔽 ClassLoader 泄露。
     */
    fun assertNeutral(root: Any?, moduleClassLoader: ClassLoader, path: String = "root") {
        val visited = IdentityHashMap<Any, Boolean>()
        inspect(root, moduleClassLoader, path, visited)
    }

    private fun inspect(
        obj: Any?,
        moduleCl: ClassLoader,
        path: String,
        visited: IdentityHashMap<Any, Boolean>
    ) {
        if (obj == null) return
        val cls = obj.javaClass
        if (cls.isPrimitive) return
        if (visited.put(obj, java.lang.Boolean.TRUE) != null) return

        val objCl = cls.classLoader
        if (objCl === moduleCl) {
            throw IllegalArgumentException(
                "Non-neutral object detected at '$path': ${cls.name} is loaded by old module ClassLoader!"
            )
        }

        when (obj) {
            is Reference<*> -> inspect(obj.get(), moduleCl, "$path.ref", visited)
            is Map<*, *> -> {
                for ((k, v) in obj.entries) {
                    inspect(k, moduleCl, "$path.key($k)", visited)
                    inspect(v, moduleCl, "$path[$k]", visited)
                }
            }
            is Collection<*> -> {
                var idx = 0
                for (item in obj) {
                    inspect(item, moduleCl, "$path[$idx]", visited)
                    idx++
                }
            }
            is Array<*> -> {
                for (i in obj.indices) {
                    inspect(obj[i], moduleCl, "$path[$i]", visited)
                }
            }
        }
    }

    /** 仅当对象非旧模块类加载器创建时才允许传递（例如还原前的宿主 View.background Drawable）。 */
    fun isSafeExternalObject(obj: Any?, moduleCl: ClassLoader): Boolean {
        if (obj == null) return true
        return obj.javaClass.classLoader !== moduleCl
    }
}

/**
 * 热重载安全同步与线程停机工具。
 */
internal object HotReloadTeardownUtil {

    /**
     * 将 UI 摘除逻辑同步切回 MainLooper 执行，支持超时防死锁。
     * 若当前已在主线程则直接执行，绝不阻塞死锁。
     */
    fun runOnMainSync(timeoutMs: Long = 2000L, block: () -> Unit): Boolean {
        val mainLooper = Looper.getMainLooper() ?: return false
        if (Looper.myLooper() === mainLooper) {
            runCatching(block)
            return true
        }
        val latch = CountDownLatch(1)
        val posted = Handler(mainLooper).post {
            try {
                runCatching(block)
            } finally {
                latch.countDown()
            }
        }
        if (!posted) return false
        return runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
    }

    /** 安全停止 HandlerThread：清空队列 -> quitSafely -> 有界 join -> 超时强制 quit + interrupt。 */
    fun stopHandlerThread(thread: HandlerThread?, handler: Handler?, joinTimeoutMs: Long = 1500L) {
        handler?.removeCallbacksAndMessages(null)
        if (thread == null) return
        if (Thread.currentThread() === thread) {
            thread.quit()
            return
        }
        runCatching { thread.quitSafely() }
        runCatching { thread.join(joinTimeoutMs) }
        if (thread.isAlive) {
            runCatching { thread.quit() }
            runCatching { thread.interrupt() }
            runCatching { thread.join(300L) }
        }
    }

    /** 安全关闭 ExecutorService。 */
    fun stopExecutor(executor: ExecutorService?, timeoutMs: Long = 1500L) {
        if (executor == null) return
        runCatching {
            executor.shutdownNow()
            executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)
        }
    }
}

/**
 * 所有热重载子系统实现的统一生命周期接口。
 */
internal interface HotReloadableSubsystem {
    val subsystemName: String

    /** Phase 0：零副作用预检；返回 false 将取消本次热重载且保持旧代完整运行。 */
    fun canHotReloadNow(): Boolean = true

    /** Phase 1~4：释放全部线程/监听/注入 View，并将需交接的 ClassLoader 中立状态写入 [outState]。 */
    fun prepareHotReloadTeardown(outState: HashMap<String, Any?>)

    /** 新代 onHotReloaded：原子替换/安装 Hook，并根据 [savedState] 立即恢复运行态与 UI 挂载。 */
    fun installOrRebind(
        classLoader: ClassLoader,
        session: HookReplacementSession,
        savedState: HashMap<String, Any?>?
    )
}
```

---

### 3.2 `ColorOSNova` 完整热重载改造模板

#### (A) `NovaModule.kt`（三进程统一热重载编排器）

```kotlin
package io.github.colorosnova.xposed

import android.app.Application
import io.github.colorosnova.core.ClassLoaderNeutralState
import io.github.colorosnova.core.FeatureGuard
import io.github.colorosnova.core.HookReplacementSession
import io.github.colorosnova.core.HotReloadableSubsystem
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaScopes
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.ref.WeakReference
import java.util.HashMap
import java.util.concurrent.atomic.AtomicBoolean

class NovaModule : XposedModule() {

    private val systemServerHooked = AtomicBoolean(false)
    private val systemUiHooked = AtomicBoolean(false)
    private val launcherHooked = AtomicBoolean(false)

    @Volatile private var loadedProcessName: String = ""
    @Volatile private var isSystemServerProcess: Boolean = false
    @Volatile private var targetClassLoaderRef: WeakReference<ClassLoader>? = null

    // 统一持有当前进程活跃的所有可热重载子系统
    private val activeSubsystems = mutableListOf<HotReloadableSubsystem>()

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        NovaLog.attach(this)
        loadedProcessName = param.processName
        isSystemServerProcess = param.isSystemServer

        if (!NovaScopes.isTargetProcess(param.isSystemServer, param.processName)) {
            detach()
            return
        }
        NovaLog.i(
            "Core",
            "ColorOSNova loaded in ${if (param.isSystemServer) "system_server" else param.processName}: " +
                "${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        if (!systemServerHooked.compareAndSet(false, true)) return
        NovaLog.attach(this)
        isSystemServerProcess = true
        targetClassLoaderRef = WeakReference(param.classLoader)

        val session = HookReplacementSession(this, logInfo = { NovaLog.i("HotReload", it) })
        installSystemServerSubsystems(param.classLoader, session, savedState = null)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!param.isFirstPackage) return
        NovaLog.attach(this)

        val proc = loadedProcessName.ifEmpty {
            runCatching { Application.getProcessName() }.getOrDefault("")
        }
        val session = HookReplacementSession(this, logInfo = { NovaLog.i("HotReload", it) })

        when (param.packageName) {
            NovaScopes.SCOPE_SYSTEMUI -> {
                if (proc.isNotEmpty() && (proc != NovaScopes.SCOPE_SYSTEMUI || proc.contains(':'))) return
                if (!systemUiHooked.compareAndSet(false, true)) return
                targetClassLoaderRef = WeakReference(param.classLoader)
                installSystemUiSubsystems(param.classLoader, session, savedState = null)
            }
            NovaScopes.SCOPE_LAUNCHER -> {
                if (proc.isNotEmpty() && (proc != NovaScopes.SCOPE_LAUNCHER || proc.contains(':'))) return
                if (!launcherHooked.compareAndSet(false, true)) return
                targetClassLoaderRef = WeakReference(param.classLoader)
                installLauncherSubsystems(param.classLoader, session, savedState = null)
            }
        }
    }

    /**
     * 运行于【旧代】代码：
     * 1) Pre-flight 门控检查；
     * 2) 严格逆序释放全部线程、监听、注入 View / Drawable / WM 浮层；
     * 3) 打包并通过递归校验提交 ClassLoader 中立状态。
     */
    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        val reason = param.extras?.getString("trigger_source") ?: "auto_apk_update"
        NovaLog.i("HotReload", "onHotReloading() started in $loadedProcessName (source=$reason)")

        val snapshot = synchronized(activeSubsystems) { activeSubsystems.toList() }

        // Phase 0: 零副作用预检（例如 DualWall 正在原子写壁纸流时推迟重载）
        for (sub in snapshot) {
            val ready = runCatching { sub.canHotReloadNow() }.getOrDefault(false)
            if (!ready) {
                NovaLog.w("HotReload", "Aborted hot reload: subsystem '${sub.subsystemName}' is busy")
                return false
            }
        }

        // Phase 1~3: 执行销毁清理并收集各子系统中立交接状态
        val rootState = ClassLoaderNeutralState.newMap()
        rootState[ClassLoaderNeutralState.KEY_SCHEMA_VERSION] = ClassLoaderNeutralState.CURRENT_SCHEMA_VERSION
        rootState[ClassLoaderNeutralState.KEY_LOADED_PROCESS] = loadedProcessName
        targetClassLoaderRef?.get()?.let { cl ->
            rootState[ClassLoaderNeutralState.KEY_TARGET_CLASSLOADER] = WeakReference(cl)
        }

        for (sub in snapshot.asReversed()) {
            val subState = ClassLoaderNeutralState.newMap()
            runCatching {
                sub.prepareHotReloadTeardown(subState)
            }.onFailure { err ->
                NovaLog.e("HotReload", "Teardown error in ${sub.subsystemName}", err)
            }
            if (subState.isNotEmpty()) {
                rootState[sub.subsystemName] = subState
            }
        }

        // Phase 4: 递归校验绝对不含旧模块 ClassLoader 实例，再交给框架
        val oldModuleCl = this.javaClass.classLoader!!
        try {
            ClassLoaderNeutralState.assertNeutral(rootState, oldModuleCl)
            param.setSavedInstanceState(rootState)
        } catch (t: Throwable) {
            NovaLog.e("HotReload", "SavedInstanceState neutrality check failed; falling back to minimal state", t)
            val minimal = ClassLoaderNeutralState.newMap()
            minimal[ClassLoaderNeutralState.KEY_LOADED_PROCESS] = loadedProcessName
            targetClassLoaderRef?.get()?.let { minimal[ClassLoaderNeutralState.KEY_TARGET_CLASSLOADER] = WeakReference(it) }
            param.setSavedInstanceState(minimal)
        }

        // Phase 5: 清空旧代容器与静态日志桥接
        synchronized(activeSubsystems) { activeSubsystems.clear() }
        NovaLog.i("HotReload", "Old generation teardown complete; handing off to new generation")
        NovaLog.detach()
        return true
    }

    /**
     * 运行于【新代】代码：
     * 注意 onModuleLoaded / onPackageReady / onSystemServerStarting 不会被重放！
     */
    @Suppress("UNCHECKED_CAST")
    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        NovaLog.attach(this)
        isSystemServerProcess = param.isSystemServer
        loadedProcessName = param.processName

        val session = HookReplacementSession(
            xposed = this,
            oldHandles = param.oldHookHandles,
            logInfo = { NovaLog.i("HotReload", it) },
            logWarn = { msg, err -> NovaLog.e("HotReload", msg, err) }
        )

        val rootState = param.savedInstanceState as? HashMap<String, Any?>
        val hints = when {
            param.isSystemServer -> listOf("com.android.server.")
            param.processName == NovaScopes.SCOPE_SYSTEMUI -> listOf("com.android.systemui.", "com.oplus.systemui.", "com.android.keyguard.")
            else -> listOf("com.android.launcher", "com.oplus.launcher")
        }
        val targetCl = (rootState?.get(ClassLoaderNeutralState.KEY_TARGET_CLASSLOADER) as? WeakReference<*>)
            ?.get() as? ClassLoader
            ?: session.inferTargetClassLoaderFromOldHandles(hints)

        if (targetCl == null) {
            NovaLog.e("HotReload", "Unable to recover target ClassLoader in ${param.processName}; unhooking all old handles for safety")
            session.sweepUnusedOldHandles()
            return
        }
        targetClassLoaderRef = WeakReference(targetCl)

        try {
            when {
                param.isSystemServer -> {
                    systemServerHooked.set(true)
                    installSystemServerSubsystems(targetCl, session, rootState)
                }
                param.processName == NovaScopes.SCOPE_SYSTEMUI -> {
                    systemUiHooked.set(true)
                    installSystemUiSubsystems(targetCl, session, rootState)
                }
                param.processName == NovaScopes.SCOPE_LAUNCHER -> {
                    launcherHooked.set(true)
                    installLauncherSubsystems(targetCl, session, rootState)
                }
            }
        } finally {
            // 铁律：无论中途是否发生单子系统异常，必须清扫一切未认领旧句柄！
            val swept = session.sweepUnusedOldHandles()
            NovaLog.i(
                "HotReload",
                "Hot reload finished in ${param.processName}: replaced=${session.replacedCount}, " +
                    "fresh=${session.freshInstalledCount}, swept=$swept"
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun subState(root: HashMap<String, Any?>?, key: String): HashMap<String, Any?>? =
        root?.get(key) as? HashMap<String, Any?>

    private fun registerAndInstall(
        sub: HotReloadableSubsystem,
        cl: ClassLoader,
        session: HookReplacementSession,
        rootState: HashMap<String, Any?>?
    ): Boolean = FeatureGuard.runIsolated(sub.subsystemName) {
        synchronized(activeSubsystems) { activeSubsystems.add(sub) }
        sub.installOrRebind(cl, session, subState(rootState, sub.subsystemName))
    }

    private fun installSystemServerSubsystems(
        cl: ClassLoader,
        session: HookReplacementSession,
        savedState: HashMap<String, Any?>?
    ) {
        registerAndInstall(DualWallSubsystem(this), cl, session, savedState)
    }

    private fun installSystemUiSubsystems(
        cl: ClassLoader,
        session: HookReplacementSession,
        savedState: HashMap<String, Any?>?
    ) {
        registerAndInstall(PulseBarSubsystem(this), cl, session, savedState)
        registerAndInstall(EdgeAuraSubsystem(this), cl, session, savedState)
        registerAndInstall(GlassDockSystemUiSubsystem(this), cl, session, savedState)
        registerAndInstall(LiquidNavSubsystem(this), cl, session, savedState)
        registerAndInstall(LockZenSubsystem(this), cl, session, savedState)
    }

    private fun installLauncherSubsystems(
        cl: ClassLoader,
        session: HookReplacementSession,
        savedState: HashMap<String, Any?>?
    ) {
        registerAndInstall(GlassDockLauncherSubsystem(this), cl, session, savedState)
    }
}
```

#### (B) `system_server` 子系统改造范本：`DualWallEngine` 热重载收口与状态继承

关键改动点（直接覆盖 `DualWall/DualWallEngine.kt` 及 `ColorOSNova/DualWallEngine.kt` 的对应方法）：

```kotlin
// 在 DualWallEngine 内部新增字段：显式持有 Receiver / Observer 引用以便注销
private val shuttingDown = AtomicBoolean(false)
@Volatile private var systemReceiver: BroadcastReceiver? = null
@Volatile private var nightModeObserver: ContentObserver? = null

// 1) Pre-flight：如果正在执行壁纸切换 I/O 临界区，短暂等待或拒绝重载
fun canHotReloadNow(): Boolean {
    if (!isSelfSwitching.get()) return true
    val deadline = SystemClock.elapsedRealtime() + 1500L
    while (isSelfSwitching.get() && SystemClock.elapsedRealtime() < deadline) {
        runCatching { Thread.sleep(50L) }
    }
    return !isSelfSwitching.get()
}

// 2) Phase 1~4：有序释放全部系统资源并导出 ClassLoader 中立状态
fun teardownForHotReload(outState: HashMap<String, Any?>) {
    shuttingDown.set(true)

    // 先断 RemotePreferences 监听
    remotePrefs?.let { prefs ->
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener) }
    }
    remotePrefs = null

    // 再注销 BroadcastReceiver 与 ContentObserver（必须早于 workerThread 停机！）
    val ctx = systemContext
    systemReceiver?.let { r ->
        runCatching { ctx?.unregisterReceiver(r) }
        systemReceiver = null
    }
    nightModeObserver?.let { obs ->
        runCatching { ctx?.contentResolver?.unregisterContentObserver(obs) }
        nightModeObserver = null
    }

    // 停机 DualWallWorker 线程（带 1500ms 超时保护）
    HotReloadTeardownUtil.stopHandlerThread(workerThread, worker, joinTimeoutMs = 1500L)

    // 导出严格 ClassLoader 中立的运行态（禁止放 EngineState / SlotConfig 等模块类！）
    ctx?.let { outState["sys_ctx"] = WeakReference(it) }
    wmsInstance?.let { outState["wms"] = WeakReference(it) }
    uiModeInstance?.let { outState["uimode"] = WeakReference(it) }
    lastAppliedDarkMode?.let { outState["last_dark"] = it }
    outState["last_cmd_seq"] = lastHandledCmdSeq
    outState["boot_sync_done"] = bootSyncDone.get()
    outState["saved_dark_dim"] = state.savedDarkWallpaperDim
}

// 3) 新代 onHotReloaded：直接复用已存在的 systemContext/wms/uiMode，无需等待系统重启回调！
fun restoreFromHotReload(savedState: HashMap<String, Any?>?) {
    if (savedState == null) return
    val ctx = (savedState["sys_ctx"] as? WeakReference<*>)?.get() as? Context
    val wms = (savedState["wms"] as? WeakReference<*>)?.get()
    val uimode = (savedState["uimode"] as? WeakReference<*>)?.get()

    if (ctx != null) systemContext = ctx
    if (wms != null) wmsInstance = wms
    if (uimode != null) uiModeInstance = uimode
    (savedState["last_dark"] as? Boolean)?.let { lastAppliedDarkMode = it }
    (savedState["last_cmd_seq"] as? Long)?.let { lastHandledCmdSeq = it }
    if (savedState["boot_sync_done"] == true) bootSyncDone.set(true)

    // 立即触发 ensureInitialized()，重新挂接新代的 RemotePrefs / Receiver / ContentObserver
    if (systemContext != null) {
        ensureInitialized()
    }
}
```

#### (C) `com.android.systemui` 子系统改造范本：`PulseBarEngine` 零闪烁摘除与即时重挂

```kotlin
// 在 PulseBarEngine 中新增热重载清理与重建逻辑：
private val shuttingDown = AtomicBoolean(false)

fun teardownForHotReload(outState: HashMap<String, Any?>) {
    shuttingDown.set(true)

    // Phase 1: 注销 RemotePreferences 与灭屏广播
    remotePrefs?.let { prefs ->
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener) }
    }
    remotePrefs = null
    if (screenReceiverRegistered.compareAndSet(true, false)) {
        runCatching { appContext?.unregisterReceiver(screenReceiver) }
    }

    // 收集宿主容器、时钟 TextView 与 IconController（纯 JDK ArrayList + WeakReference）
    val hostBarRefs = ClassLoaderNeutralState.newList()
    val clockEntries = ClassLoaderNeutralState.newList()
    val iconCtrlRefs = ClassLoaderNeutralState.newList()

    // Phase 2: 必须在主线程同步摘除自定义 View 与 View Listener！
    HotReloadTeardownUtil.runOnMainSync(timeoutMs = 2000L) {
        mainHandler.removeCallbacksAndMessages(null)

        // 2a) 摘除所有旧代 BatteryBarView（其 onDetachedFromWindow 会自动停 ValueAnimator 并注销电量广播）
        val bars = synchronized(batteryBars) { batteryBars.toList().also { batteryBars.clear() } }
        for (bar in bars) {
            val parent = bar.parent as? ViewGroup
            if (parent != null) {
                hostBarRefs.add(WeakReference(parent))
                runCatching { parent.removeView(bar) }
            }
        }

        // 2b) 移除挂在系统 Clock TextView 上的 OnAttachStateChangeListener，并拆解保存原始样式
        val clocksWithListeners = synchronized(attachedClockListeners) {
            attachedClockListeners.toList().also { attachedClockListeners.clear() }
        }
        for (tv in clocksWithListeners) {
            runCatching { tv.removeOnAttachStateChangeListener(clockAttachListener) }
        }
        synchronized(clockStyles) {
            for ((tv, orig) in clockStyles.entries) {
                // ⚠️ 严禁传 OriginalClockStyle 对象！拆解为纯 Boot ClassLoader Map
                val entry = ClassLoaderNeutralState.newMap()
                entry["view"] = WeakReference(tv)
                entry["px"] = orig.textSizePx
                if (ClassLoaderNeutralState.isSafeExternalObject(orig.typeface, this.javaClass.classLoader!!)) {
                    entry["tf"] = orig.typeface
                }
                entry["feat"] = orig.fontFeatureSettings
                clockEntries.add(entry)
            }
            clockStyles.clear()
        }

        synchronized(iconControllers) {
            for (ctrl in iconControllers) {
                iconCtrlRefs.add(WeakReference(ctrl))
            }
            iconControllers.clear()
        }
    }

    // 导出纯 JDK 拷贝的 slotOriginalVisibility
    val slotVisCopy = HashMap<String, Boolean>(slotOriginalVisibility)
    slotOriginalVisibility.clear()

    appContext?.let { outState["app_ctx"] = WeakReference(it) }
    outState["is_fullscreen"] = isFullscreen
    outState["host_bars"] = hostBarRefs
    outState["clocks"] = clockEntries
    outState["icon_ctrls"] = iconCtrlRefs
    outState["slot_vis"] = slotVisCopy

    // 若独立版 PulseBar 持有 logExecutor，在此停止
    // HotReloadTeardownUtil.stopExecutor(logExecutor)
}

@Suppress("UNCHECKED_CAST")
fun restoreFromHotReload(savedState: HashMap<String, Any?>?) {
    if (savedState == null) return
    val ctx = (savedState["app_ctx"] as? WeakReference<*>)?.get() as? Context
    if (ctx != null) ensureContext(ctx)
    isFullscreen = (savedState["is_fullscreen"] as? Boolean) ?: false

    (savedState["slot_vis"] as? Map<*, *>)?.forEach { (k, v) ->
        if (k is String && v is Boolean) slotOriginalVisibility[k] = v
    }
    (savedState["icon_ctrls"] as? List<*>)?.forEach { ref ->
        val ctrl = (ref as? WeakReference<*>)?.get()
        if (ctrl != null) iconControllers.add(ctrl)
    }

    // 恢复主线程 UI：无需重启 SystemUI，立即重挂新代 BatteryBarView 与时钟样式！
    mainHandler.post {
        (savedState["host_bars"] as? List<*>)?.forEach { ref ->
            val container = (ref as? WeakReference<*>)?.get() as? ViewGroup ?: return@forEach
            if (container.isAttachedToWindow) {
                // 防御性清扫任何按 VIEW_TAG 匹配但非本代 ClassLoader 的残余旧 View
                for (i in container.childCount - 1 downTo 0) {
                    val child = container.getChildAt(i)
                    if (child?.tag == BatteryBarView.VIEW_TAG && child !is BatteryBarView) {
                        container.removeViewAt(i)
                    }
                }
                onStatusBarViewReady(container)
            }
        }
        (savedState["clocks"] as? List<*>)?.forEach { raw ->
            val entry = raw as? Map<*, *> ?: return@forEach
            val tv = (entry["view"] as? WeakReference<*>)?.get() as? TextView ?: return@forEach
            val px = (entry["px"] as? Float) ?: tv.textSize
            val tf = entry["tf"] as? Typeface
            val feat = entry["feat"] as? String
            synchronized(clockStyles) {
                clockStyles[tv] = OriginalClockStyle(px, tf, feat)
            }
            trackClock(tv)
        }
        applyLiveConfigToAllViews(config)
    }
}
```

#### (D) `ColorOSNova` 其余 4 大子系统清理与交接速查模板

| 子系统 | `prepareHotReloadTeardown` 必做项（均须主线程同步 UI 操作） | `savedInstanceState` 交接键（纯 JDK + `WeakReference`） |
| :--- | :--- | :--- |
| **`EdgeAura`** | 1. 移除 `EdgeAuraHookInstaller` 记录的 `rootView` `OnAttachStateChangeListener`<br>2. 注销 `remotePrefs` & `powerConnectedReceiver`<br>3. 主线程 `overlay.detachAll()`（停动画 + `rootAuraView` 移出父容器 + `wm.removeViewImmediate(wmAuraView)`） | `WeakReference(systemUiContext)`、`WeakReference(rootContainer)`、`lastHandledTestSeq` |
| **`GlassDock.Launcher`** | 1. `configStore.detach()`（注销 `prefChangeListener` + 清空 `callbacks`）<br>2. `appContext.unregisterComponentCallbacks(appComponentCallbacks)`<br>3. 主线程遍历 `trackedDocks`：移除 `layoutListener`，还原 `view.background = originalBackground` | `ArrayList<HashMap>`：每个 Dock 的 `WeakReference(view)` + 经 `isSafeExternalObject` 校验的 `originalBackground`；以及 `trackedIcons`/`trackedIndicators` 的 `WeakReference` |
| **`GlassDock.SystemUI`** | 1. `configStore.detach()`<br>2. 主线程 `mainHandler.removeCallbacksAndMessages(null)` | `WeakReference(scrimController)`、`WeakReference` 列表（`trackedNotifBgViews`、`trackedNotifRows`） |
| **`LiquidNav`** | 1. 注销 `remotePrefs` & `screenPowerReceiver`<br>2. 主线程遍历 `controllers`：调用 `stopAllSchedulers()`（取消 3 个 Runnable）并移除 `attachStateListener` | `ArrayList<HashMap>`：`WeakReference(handleView)` + `originalFixedWidthPx: Int` |
| **`LockZen`** | 1. 注销 `remotePrefs` & `screenOnReceiver`<br>2. 主线程移除全部 `ZenQuoteBannerView`<br>3. 遍历 `trackedClockViews`：取出 `getTag(LAYOUT_TAG_KEY)` 移除 `OnLayoutChangeListener` 并 `setTag(LAYOUT_TAG_KEY, null)` | `ArrayList<WeakReference<ViewGroup>>`（宿主锁屏容器）+ `trackedClockViews` / `trackedCarrierViews` / `trackedShortcutViews` 的 `WeakReference` |

---

### 3.3 `QuickFlow` 完整热重载改造模板

`QuickFlow` 仅跨越 `system_server`（支柱 1/3/4/5）与 `com.android.systemui`（支柱 2）双进程，自定义 View 仅 1 个 `WindowManager` 浮层 HUD，是最适合**首波全量验证零重启热重载**的工程模块。

#### (A) `QuickFlowConfigHolder.kt` 新增 `detach()`

```kotlin
fun detach() {
    attached.set(false)
    remotePrefs?.let { prefs ->
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener) }
    }
    remotePrefs = null
}
```

#### (B) `VolumeKeyConvenienceHook.kt` & `StatusBarGestureHook.kt` 新增 `teardown(...)`

```kotlin
// --- VolumeKeyConvenienceHook.kt ---
fun teardownForHotReload(outState: HashMap<String, Any?>) {
    cancelPendingTimer()
    val ctx = systemContext
    if (torchCallbackRegistered.compareAndSet(true, false) && ctx != null) {
        val ident = Binder.clearCallingIdentity()
        try {
            ctx.getSystemService(CameraManager::class.java)?.unregisterTorchCallback(torchCallback)
        } catch (_: Throwable) {
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }
    ctx?.let { outState["vol_sys_ctx"] = WeakReference(it) }
    backCameraId?.let { outState["vol_cam_id"] = it }
    outState["vol_torch_on"] = torchEnabledState
}

// --- StatusBarGestureHook.kt ---
fun teardownForHotReload(outState: HashMap<String, Any?>) {
    val ctx = appContext
    if (torchCallbackRegistered.compareAndSet(true, false) && ctx != null) {
        runCatching {
            ctx.getSystemService(CameraManager::class.java)?.unregisterTorchCallback(torchCallback)
        }
    }
    HotReloadTeardownUtil.runOnMainSync(timeoutMs = 1500L) {
        cancelLongPressTimer()
        mainHandler.removeCallbacksAndMessages(null)
        hudContainer?.let { container ->
            container.animate().cancel()
            if (hudAttached && ctx != null) {
                runCatching {
                    ctx.getSystemService(WindowManager::class.java)?.removeViewImmediate(container)
                }
            }
        }
        hudAttached = false
        hudContainer = null
        hudLabelView = null
        hudProgressTrack = null
        hudProgressFill = null
    }
    ctx?.let { outState["sb_app_ctx"] = WeakReference(it) }
    outState["sb_width"] = statusBarWidthPx
    outState["sb_height"] = statusBarHeightPx
    backCameraId?.let { outState["sb_cam_id"] = it }
    outState["sb_torch_on"] = torchEnabledState
}
```

#### (C) `QuickFlowModule.kt` 完整支持 `onHotReloading` / `onHotReloaded`

```kotlin
package io.github.quickflow.xposed

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.util.HashMap
import java.util.concurrent.atomic.AtomicBoolean

class QuickFlowModule : XposedModule() {

    companion object {
        private const val TAG = "QuickFlow"
        private const val PKG_SYSTEMUI = "com.android.systemui"
    }

    private val systemHooksInstalled = AtomicBoolean(false)
    private val systemUiHooksInstalled = AtomicBoolean(false)

    @Volatile private var targetClassLoaderRef: WeakReference<ClassLoader>? = null
    @Volatile private var currentSession: HookReplacementSession? = null

    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var configHolder: QuickFlowConfigHolder? = null
    private var logger: QuickFlowLogger? = null

    private var volumeHook: VolumeKeyConvenienceHook? = null
    private var windowHook: WindowFreedomHook? = null
    private var clipboardHook: ClipboardFreedomHook? = null
    private var zenHook: ZenConvenienceHook? = null
    private var statusBarHook: StatusBarGestureHook? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (!param.isSystemServer && param.processName != PKG_SYSTEMUI) {
            detach()
            return
        }
        log(Log.INFO, TAG, "QuickFlow loaded in ${param.processName} (API ${getApiVersion()})")
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        if (!systemHooksInstalled.compareAndSet(false, true)) return
        targetClassLoaderRef = WeakReference(param.classLoader)
        val session = HookReplacementSession(this)
        bootstrapSystemServer(param.classLoader, session, savedState = null)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PKG_SYSTEMUI) return
        if (!systemUiHooksInstalled.compareAndSet(false, true)) return
        targetClassLoaderRef = WeakReference(param.classLoader)
        val session = HookReplacementSession(this)
        bootstrapSystemUi(param.classLoader, session, savedState = null)
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        logger?.info("onHotReloading() triggered (source=${param.extras?.getString("trigger_source") ?: "auto"})")

        // Phase 1: 切断配置监听与外部系统回调
        configHolder?.detach()

        val state = ClassLoaderNeutralState.newMap()
        targetClassLoaderRef?.get()?.let { state[ClassLoaderNeutralState.KEY_TARGET_CLASSLOADER] = WeakReference(it) }

        // Phase 2: 清理各支柱资源（含 TorchCallback 与 SystemUI HUD 浮层）
        runCatching { volumeHook?.teardownForHotReload(state) }
        runCatching { zenHook?.exportOriginalRotationsForHotReload(state) }
        runCatching { statusBarHook?.teardownForHotReload(state) }

        // Phase 3: 停机 QuickFlowWorker（必须晚于 TorchCallback 注销）
        HotReloadTeardownUtil.stopHandlerThread(workerThread, workerHandler, joinTimeoutMs = 1500L)
        workerThread = null
        workerHandler = null

        // Phase 4: 校验并提交中立状态
        runCatching {
            ClassLoaderNeutralState.assertNeutral(state, this.javaClass.classLoader!!)
            param.setSavedInstanceState(state)
        }.onFailure { err ->
            log(Log.ERROR, TAG, "QuickFlow savedState neutrality check failed", err)
            val fallback = ClassLoaderNeutralState.newMap()
            targetClassLoaderRef?.get()?.let { fallback[ClassLoaderNeutralState.KEY_TARGET_CLASSLOADER] = WeakReference(it) }
            param.setSavedInstanceState(fallback)
        }

        // Phase 5: 清空旧代引用
        volumeHook = null
        windowHook = null
        clipboardHook = null
        zenHook = null
        statusBarHook = null
        configHolder = null
        logger = null
        return true
    }

    @Suppress("UNCHECKED_CAST")
    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        val session = HookReplacementSession(
            xposed = this,
            oldHandles = param.oldHookHandles,
            logInfo = { log(Log.INFO, TAG, "[HotReload] $it") },
            logWarn = { msg, err -> log(Log.WARN, TAG, "[HotReload] $msg", err) }
        )
        val savedState = param.savedInstanceState as? HashMap<String, Any?>
        val hints = if (param.isSystemServer) listOf("com.android.server.") else listOf("com.android.systemui.", "com.oplus.systemui.")
        val cl = (savedState?.get(ClassLoaderNeutralState.KEY_TARGET_CLASSLOADER) as? WeakReference<*>)
            ?.get() as? ClassLoader
            ?: session.inferTargetClassLoaderFromOldHandles(hints)

        if (cl == null) {
            log(Log.ERROR, TAG, "HotReload aborted: failed to recover target ClassLoader in ${param.processName}")
            session.sweepUnusedOldHandles()
            return
        }
        targetClassLoaderRef = WeakReference(cl)

        try {
            if (param.isSystemServer) {
                systemHooksInstalled.set(true)
                bootstrapSystemServer(cl, session, savedState)
            } else if (param.processName == PKG_SYSTEMUI) {
                systemUiHooksInstalled.set(true)
                bootstrapSystemUi(cl, session, savedState)
            }
        } finally {
            val swept = session.sweepUnusedOldHandles()
            currentSession = null
            log(
                Log.INFO,
                TAG,
                "QuickFlow hot-reloaded in ${param.processName}: replaced=${session.replacedCount}, " +
                    "fresh=${session.freshInstalledCount}, swept=$swept"
            )
        }
    }

    private fun bootstrapSystemServer(
        cl: ClassLoader,
        session: HookReplacementSession,
        savedState: HashMap<String, Any?>?
    ) {
        val thread = HandlerThread("QuickFlowWorker").apply { start() }
        workerThread = thread
        val worker = Handler(thread.looper)
        workerHandler = worker

        val logSink = QuickFlowLogger(this, worker, "system_server", canWriteSystemDir = true)
        logger = logSink
        val cfg = QuickFlowConfigHolder(this, worker, logSink).also { it.initAsync() }
        configHolder = cfg

        currentSession = session
        volumeHook = VolumeKeyConvenienceHook(this, cfg, logSink, worker).also {
            it.restoreFromHotReload(savedState)
            it.install(cl)
        }
        windowHook = WindowFreedomHook(this, cfg, logSink).also { it.install(cl) }
        clipboardHook = ClipboardFreedomHook(this, cfg, logSink).also { it.install(cl) }
        zenHook = ZenConvenienceHook(this, cfg, logSink, worker).also {
            it.restoreFromHotReload(savedState)
            it.install(cl)
        }
        currentSession = null
    }

    private fun bootstrapSystemUi(
        cl: ClassLoader,
        session: HookReplacementSession,
        savedState: HashMap<String, Any?>?
    ) {
        val thread = HandlerThread("QuickFlowWorker").apply { start() }
        workerThread = thread
        val worker = Handler(thread.looper)
        workerHandler = worker

        val logSink = QuickFlowLogger(this, worker, "systemui", canWriteSystemDir = false)
        logger = logSink
        val cfg = QuickFlowConfigHolder(this, worker, logSink).also { it.initAsync() }
        configHolder = cfg

        currentSession = session
        statusBarHook = StatusBarGestureHook(this, cfg, logSink, worker).also {
            it.restoreFromHotReload(savedState)
            it.install(cl)
        }
        currentSession = null
    }

    /**
     * 向后兼容各 Pillar 的 safeHook 调用入口，底层自动升级为 API 102 HookId + 原子 replaceHook！
     */
    internal fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ): Boolean {
        val hookId = HookIdFactory.of("quickflow", executable, qualifier = label)
        val session = currentSession
        val handle = if (session != null) {
            session.installOrReplace(executable = executable, hookId = hookId, hooker = hooker)
        } else {
            runCatching {
                hook(executable)
                    .setPriority(XposedInterface.PRIORITY_DEFAULT)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .apply { if (apiVersion >= XposedInterface.API_102) setId(hookId) }
                    .intercept(hooker)
            }.getOrNull()
        }
        return if (handle != null) {
            logger?.info("Hooked: $label [$hookId]")
            true
        } else {
            false
        }
    }
}
```

---

### 3.4 宿主 App UI 侧：「热重载运行中目标」完整实现模板

#### (A) 服务桥接扩展：`HotReloadServiceHelper.kt`（可直接混入 `NovaServiceBridge` / `QuickFlow.ServiceBridge`）

```kotlin
package io.github.colorosnova.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * 封装 LSPosed API 102 XposedService.getRunningTargets() 与 hotReloadModule(...)。
 * 保证：
 *  1) 严格运行时 API >= 102 版本门控；
 *  2) Extras Bundle 仅放入纯基本类型与 String；
 *  3) 所有 HotReloadCallback 回调均统一派发回 MainLooper。
 */
object HotReloadServiceHelper {

    data class TargetReloadOutcome(
        val processName: String,
        val pid: Int,
        val status: HotReloadResult.Status,
        val message: String?
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    fun isHotReloadApiSupported(service: XposedService?): Boolean {
        if (service == null) return false
        return runCatching { service.apiVersion >= XposedService.API_102 }.getOrDefault(false)
    }

    /** 查询当前被本模块注入的所有运行中目标进程（同步 IPC，建议在 IO 线程调用）。 */
    fun queryRunningTargets(service: XposedService?): Result<List<HookedTarget>> {
        if (service == null) {
            return Result.failure(IllegalStateException("LSPosed 服务未连接"))
        }
        if (!isHotReloadApiSupported(service)) {
            return Result.failure(
                UnsupportedOperationException("当前框架 API ${service.apiVersion} 不支持零重启热重载（需 API 102+）")
            )
        }
        return runCatching { service.runningTargets }
    }

    /** 对单个目标发起异步零重启热重载。 */
    fun hotReloadTarget(
        service: XposedService,
        target: HookedTarget,
        triggerSource: String = "manual_ui",
        onComplete: (TargetReloadOutcome) -> Unit
    ) {
        // 严格 ClassLoader 中立 Bundle（仅 String / Long）
        val extras = Bundle().apply {
            putString("trigger_source", triggerSource)
            putLong("trigger_timestamp_ms", System.currentTimeMillis())
        }

        try {
            service.hotReloadModule(
                target,
                extras,
                XposedService.HotReloadCallback { cbTarget, result ->
                    // ⚠️ HotReloadCallback 可能运行在 Binder 线程，必须切回主线程！
                    // ⚠️ HotReloadResult 为 Java 17 record，统一使用 status() / message() 方法！
                    val outcome = TargetReloadOutcome(
                        processName = cbTarget.processName,
                        pid = cbTarget.pid,
                        status = result.status(),
                        message = result.message()
                    )
                    mainHandler.post { onComplete(outcome) }
                }
            )
        } catch (t: Throwable) {
            val status = when (t) {
                is UnsupportedOperationException -> HotReloadResult.Status.UNSUPPORTED
                else -> HotReloadResult.Status.FAILED
            }
            mainHandler.post {
                onComplete(
                    TargetReloadOutcome(
                        processName = target.processName,
                        pid = target.pid,
                        status = status,
                        message = "${t.javaClass.simpleName}: ${t.message}"
                    )
                )
            }
        }
    }

    /** 批量热重载多个目标并在全部完成后聚合回调主线程。 */
    fun hotReloadBatch(
        service: XposedService,
        targets: List<HookedTarget>,
        triggerSource: String = "manual_ui_batch",
        onAllFinished: (List<TargetReloadOutcome>) -> Unit
    ) {
        if (targets.isEmpty()) {
            mainHandler.post { onAllFinished(emptyList()) }
            return
        }
        val remaining = AtomicInteger(targets.size)
        val outcomes = CopyOnWriteArrayList<TargetReloadOutcome>()

        for (target in targets) {
            hotReloadTarget(service, target, triggerSource) { outcome ->
                outcomes.add(outcome)
                if (remaining.decrementAndGet() == 0) {
                    onAllFinished(outcomes.toList())
                }
            }
        }
    }

    fun formatProcessDisplayName(processName: String): String = when (processName) {
        "android", "system", "system_server" -> "系统框架 (system_server)"
        "com.android.systemui" -> "系统界面 (SystemUI)"
        "com.android.launcher" -> "ColorOS 桌面 (Launcher)"
        else -> processName
    }

    fun formatTargetStateBadge(state: HookedTarget.State): String = when (state) {
        HookedTarget.State.UP_TO_DATE -> "最新"
        HookedTarget.State.STALE -> "待热重载"
        HookedTarget.State.RELOADING -> "重载中…"
        HookedTarget.State.FAILED -> "上次失败"
    }

    fun formatOutcomeDetail(outcome: TargetReloadOutcome): String {
        val label = formatProcessDisplayName(outcome.processName)
        return when (outcome.status) {
            HotReloadResult.Status.SUCCEEDED ->
                "✅ $label (PID ${outcome.pid})：热重载成功，零重启生效"
            HotReloadResult.Status.FAILED ->
                if (outcome.message.isNullOrBlank()) {
                    "⚠️ $label：旧代模块主动拒绝热重载（可能正处于关键 I/O，请稍后重试）"
                } else {
                    "❌ $label：热重载异常 — ${outcome.message}"
                }
            HotReloadResult.Status.UNSUPPORTED ->
                "🚫 $label：框架或模块声明不支持热重载（检查 API 102 与单入口配置）"
            HotReloadResult.Status.IN_PROGRESS ->
                "⏳ $label：该进程正在热重载中，请勿重复提交"
            HotReloadResult.Status.PROCESS_DIED ->
                "💀 $label：目标进程在重载前已退出（重启后将自动加载新代）"
        }
    }
}
```

> **在 `NovaServiceBridge` 与 `QuickFlow.ServiceBridge` 中仅需暴露 1 行只读 getter**：
> ```kotlin
> internal fun currentService(): XposedService? = xposedService
> ```

#### (B) `MainActivity` / `OverviewFragment`：「热重载运行中目标」按钮与多目标交互对话框模板

可直接放入 `ColorOSNova` 的 `MainActivity` / `OverviewFragment` 或 `QuickFlow` 的 `OverviewFragment`：

```kotlin
/**
 * 绑定「热重载运行中目标」按钮（例如 R.id.btnHotReloadTargets）。
 * 点击后实时拉取 XposedService.getRunningTargets()，展示各目标的 PID / VersionCode / State，
 * 默认预选所有 STALE 与 FAILED 目标，也允许开发者手动勾选 UP_TO_DATE 目标进行热重载联调。
 */
private fun bindHotReloadButton(btnHotReloadTargets: MaterialButton) {
    btnHotReloadTargets.setOnClickListener {
        val service = NovaServiceBridge.currentService()
        if (service == null) {
            Toast.makeText(requireContext(), "LSPosed 服务未连接，请先启用模块", Toast.LENGTH_LONG).show()
            return@setOnClickListener
        }
        if (!HotReloadServiceHelper.isHotReloadApiSupported(service)) {
            Toast.makeText(
                requireContext(),
                "当前框架为 API ${service.apiVersion}，零重启热重载需要 LSPosed API 102+",
                Toast.LENGTH_LONG
            ).show()
            return@setOnClickListener
        }

        btnHotReloadTargets.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val queryResult = withContext(Dispatchers.IO) {
                HotReloadServiceHelper.queryRunningTargets(service)
            }
            if (!isAdded) return@launch
            btnHotReloadTargets.isEnabled = true

            queryResult.onFailure { err ->
                Toast.makeText(requireContext(), "查询运行中目标失败：${err.message}", Toast.LENGTH_LONG).show()
            }.onSuccess { targets ->
                showHotReloadTargetsDialog(service, targets)
            }
        }
    }
}

private fun showHotReloadTargetsDialog(service: XposedService, targets: List<HookedTarget>) {
    val ctx = requireContext()
    if (targets.isEmpty()) {
        MaterialAlertDialogBuilder(ctx)
            .setTitle("热重载运行中目标")
            .setMessage("当前没有正在运行且已注入本模块的目标进程。\n请先确认已在 LSPosed 管理器中勾选作用域并激活模块。")
            .setPositiveButton("知道了", null)
            .show()
        return
    }

    val labels = targets.map { t ->
        val name = HotReloadServiceHelper.formatProcessDisplayName(t.processName)
        val badge = HotReloadServiceHelper.formatTargetStateBadge(t.state)
        "$name\nPID ${t.pid} · 已载入 v${t.loadedVersionCode} · [$badge]"
    }.toTypedArray()

    // 默认勾选所有 STALE / FAILED 目标；若全部已是 UP_TO_DATE，默认全选方便开发者调试验证
    val hasStaleOrFailed = targets.any {
        it.state == HookedTarget.State.STALE || it.state == HookedTarget.State.FAILED
    }
    val checked = BooleanArray(targets.size) { idx ->
        val st = targets[idx].state
        if (hasStaleOrFailed) {
            st == HookedTarget.State.STALE || st == HookedTarget.State.FAILED
        } else {
            st != HookedTarget.State.RELOADING
        }
    }

    MaterialAlertDialogBuilder(ctx)
        .setTitle("热重载运行中目标 (${targets.size})")
        .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
            checked[which] = isChecked
        }
        .setNegativeButton("取消", null)
        .setPositiveButton("立即零重启热重载") { _, _ ->
            // ⚠️ 必须传递来自本次 getRunningTargets() 的原始 HookedTarget 实例！
            val selected = targets.filterIndexed { i, _ -> checked[i] }
            if (selected.isEmpty()) {
                Toast.makeText(ctx, "请至少勾选一个运行中目标进程", Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }
            executeHotReloadBatch(service, selected)
        }
        .show()
}

private fun executeHotReloadBatch(service: XposedService, selected: List<HookedTarget>) {
    val ctx = requireContext()
    Toast.makeText(ctx, "正在向 ${selected.size} 个目标进程提交热重载请求…", Toast.LENGTH_SHORT).show()

    HotReloadServiceHelper.hotReloadBatch(service, selected, triggerSource = "main_ui_button") { outcomes ->
        if (!isAdded) return@hotReloadBatch
        val report = outcomes.joinToString("\n\n") { HotReloadServiceHelper.formatOutcomeDetail(it) }
        val anySystemUiFailed = outcomes.any {
            it.processName == "com.android.systemui" && it.status != HotReloadResult.Status.SUCCEEDED
        }

        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle("热重载执行结果")
            .setMessage(report)
            .setPositiveButton("完成", null)

        // 若 SystemUI 热重载失败，直接提供一键兜底降级操作
        if (anySystemUiFailed) {
            builder.setNeutralButton("兜底重启 SystemUI") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    NovaRootBridge.restartSystemUi() // QuickFlow 使用 RootBridge.executePowerAction(RESTART_SYSTEMUI)
                }
            }
        }
        builder.show()
    }
}
```

---

## 4. 全链路验证清单与失败回滚策略（`HotReloadResult.Status`）

### 4.1 `HotReloadResult.Status` 全状态处置与回滚矩阵

| 返回状态 / 同步异常 | 精确触发原因（依据 `HotReloadResult.java` & `XposedService.java`） | 进程当前状态 | 生产级处置与回滚策略 |
| :--- | :--- | :--- | :--- |
| **`Status.SUCCEEDED`** | 旧代 `onHotReloading` 返回 `true`，新代 `onHotReloaded` 正常返回，全部旧 Hook 经 `replaceHook` / `unhook` 完成交接 | **新代代码在线生效**；目标进程 PID 不变；旧代 ClassLoader 等待 ART GC 回收 | 刷新 UI 中 `getRunningTargets()` 状态徽章（应变为 `UP_TO_DATE`）并提示用户零重启生效 |
| **`Status.FAILED`<br>（`message == null`）** | 旧代 `onHotReloading` 主动返回 `false`（例如未重写默认返回 `false`，或 Pre-flight 门控检测到 `DualWall` 正在写壁纸流） | **安全回滚态**：框架中止重载，旧代 Hook 链与状态 100% 完好继续运行 | 不视为崩溃！UI 提示「模块正忙，暂缓热重载」，支持 3 秒后自动或手动重试 1 次 |
| **`Status.FAILED`<br>（`message != null`）** | 1. 旧代 `onHotReloading` 抛出未捕获异常（如 `setSavedInstanceState` 混入旧模块类抛 `IllegalArgumentException`）<br>2. 新代 `onHotReloaded` 抛出未捕获异常或 `HookFailedError` | **半退化风险区**：若异常发生在 Phase 1~3 之后，旧代资源可能已部分释放；若发生在新代 `onHotReloaded`，`finally` 中 `sweepUnusedOldHandles()` 会卸载残余旧钩子防止双代冲突 | 1. 立即采集 `message` 与模块日志<br>2. 对 `com.android.systemui` / `com.android.launcher` 弹窗提供「一键兜底重启进程」按钮<br>3. 对 `system_server` 提示「热重载异常，建议常规重启手机以恢复完整引擎」，**严禁尝试 `killall system_server`！** |
| **`Status.UNSUPPORTED`** | 1. `java_init.list` 声明了 0 个或多个 Java 入口类<br>2. 框架无法为目标提供有效新代模块包（如模块已被卸载/禁用、签名不一致、或特定受限进程） | 旧代原状不变 | UI 引导检查 LSPosed 管理器中模块启用状态与版本号，降级为传统重启生效 |
| **`Status.IN_PROGRESS`** | 该目标进程已有一个进行中的热重载任务（框架对单目标严格串行化） | 正在切换中 | 忽略重复点击，禁用热重载按钮 2 秒后调用 `getRunningTargets()` 轮询最新状态 |
| **`Status.PROCESS_DIED`** | 热重载完成前目标进程已死亡（例如 SystemUI 刚重启或 Launcher 被后台回收） | 目标进程已重建或未启动 | 无需回滚！新拉起的进程将通过冷启动路径直接加载最新代 APK；刷新目标列表即可 |
| **同步抛出 `UnsupportedOperationException`** | 运行时 LSPosed 框架低于 API 102 | 无变化 | 隐藏或灰显热重载按钮，平滑回退至 API 101 重启引导 |
| **同步抛出 `SecurityException`** | 缓存的 `HookedTarget` 句柄过期或目标进程不再属于本模块作用域 | 无变化 | 重新调用 `getRunningTargets()` 获取最新快照再试 |
| **同步抛出 `XposedService.ServiceException`** | LSPosed Binder 服务断开或返回非法数据 | 无变化 | 触发 `refreshConnectionState()` 并提示用户检查 LSPosed 激活状态 |

### 4.2 模块内双阶段容错与回滚保护机制

1. **旧代 Pre-flight 原子护栏**：所有可能拒载的判断（如 `DualWall.isSelfSwitching`）必须放在 `onHotReloading` 最顶部的 **Phase 0**，在未释放任何 Listener/Thread/View 前返回 `false`，确保拒载后旧代零损伤。
2. **新代子系统故障隔离（`FeatureGuard`）**：在 `ColorOSNova` 中，6 大子系统各自包裹在 `FeatureGuard.runIsolated` 中执行 `installOrRebind`。即使某个子系统因新版本反射签名问题在 `onHotReloaded` 抛异常，其余 5 个子系统仍能原子替换成功，且 `finally` 中的 `session.sweepUnusedOldHandles()` 会卸载失败子系统的旧钩子，**绝不出现“半新半旧混跑”或“旧 ClassLoader 被钉死”**。
3. **ClassLoader 恢复失败安全熔断**：若因极端情况 `savedInstanceState` 缺失且 `oldHookHandles` 为空导致无法反推目标 `ClassLoader`，新代立即调用 `session.sweepUnusedOldHandles()` 退出至纯净安全态，绝不向系统注入半成品 Hook 引发崩溃。

---

### 4.3 生产级验证清单（Verification Checklist & 实机 `adb` 验收脚本）

#### A. 编译与打包静态核查
- [ ] `META-INF/xposed/module.prop` 包含 `targetApiVersion=102`、`exceptionMode=protective`、灰度通过后 `autoHotReload=true`
- [ ] `META-INF/xposed/java_init.list` **严格只有 1 行**有效入口类（`NovaModule` / `QuickFlowModule`）
- [ ] 工程全量检索零 `de.robv.android.xposed` 引用
- [ ] 宿主 App 使用 `result.status()` / `result.message()` 访问 Java 17 `HotReloadResult` record，且 `HotReloadCallback` 已切回 `MainLooper`
- [ ] 所有 `setSavedInstanceState` 写入代码均经 `ClassLoaderNeutralState.assertNeutral(...)` 校验，零 `kotlin.Pair` / `emptyList()` / 模块自定义对象

#### B. 零重启功能验收（`adb` 实机验证）
1. **记录热重载前目标进程 PID（验证确实零重启）**：
   ```bash
   adb shell pidof system_server com.android.systemui com.android.launcher
   ```
2. **修改版本标记日志并覆盖安装新 APK**：
   ```bash
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
3. **触发热重载**（`autoHotReload=true` 自动触发，或打开 App 点击「热重载运行中目标」）：
   - 核查 `logcat` 出现完整链路日志：
     ```bash
     adb logcat -d -s ColorOSNova QuickFlow | grep -E "onHotReloading|HotReload|Swept|replaced="
     ```
   - 预期输出必须包含 `replaced=<N>, fresh=<M>, swept=<K>`，且 `system_server` / `com.android.systemui` / `com.android.launcher` 的 **PID 与步骤 1 完全一致**！
4. **验证视觉与交互无闪烁/无双倍叠加**：
   - `DualWall`：下拉控制中心切换深色/浅色模式，壁纸正常切换且仅执行 1 次（日志无重复触发）。
   - `PulseBar`：状态栏电量条仅显示 1 条（无重叠），插拔充电器流光动画流畅，秒显时钟无加速抖动。
   - `EdgeAura`：发送测试通知，全屏极光仅播放 1 层，播放后无残影。
   - `GlassDock`：桌面 Dock 毛玻璃无黑底/重影，调整圆角实时生效。
   - `LockZen`：亮屏锁屏仅显示 1 张诗笺卡片，无双份重叠。
   - `QuickFlow`：息屏长按音量键切歌/手电筒仅触发 1 次，状态栏滑亮度仅弹出 1 枚 HUD 胶囊。

#### C. 连续 10 轮热重载泄露压测（防旧 `ClassLoader` 与系统句柄泄露）
连续执行 10 次 `adb install -r` + 热重载后，逐项运行以下压测指令：

| 检查项 | 实机 `adb` 检查命令 | 合格判据 |
| :--- | :--- | :--- |
| **1. 后台线程零泄露** | `adb shell "ps -T -p $(pidof system_server) \| grep -E 'DualWallWorker\|QuickFlowWorker'"` | 每个 Worker 线程数**恒为 1**，绝不随重载次数递增 |
| **2. BroadcastReceiver 零堆积** | `adb shell "dumpsys activity broadcasts \| grep -E 'dualwall\|pulsebar\|colorosnova\|quickflow' \| wc -l"` | 注册计数稳定，**不随重载次数线性增长** |
| **3. WindowManager 浮层零残留** | `adb shell "dumpsys window windows \| grep -E 'NovaEdgeAuraOverlay\|QuickFlowHudPill'"` | 每种浮层最多 **1 个 Window** |
| **4. 注入 View 树无双重节点** | `adb shell "dumpsys activity service com.android.systemui \| grep -E 'BatteryBarView\|EdgeAuraView\|ZenQuoteBannerView'"` | 每个宿主容器下仅挂载 **1 个新代 View** |
| **5. 旧代 `ClassLoader` 可被 GC 回收** | `adb shell am send-trim-memory $(pidof com.android.systemui) COMPLETE` 后抓取 `am dumpheap` 并在 Android Studio Profiler / MAT 中按类名检索 `NovaModule` / `QuickFlowModule` | 强制 GC 后**仅存 1 个最新代 `ClassLoader` 实例**，旧代实例数为 **0**（若 >0，通过 "Merge Shortest Paths to GC Roots" 即可秒定位漏清理引用！） |

#### D. 故障注入专项测试
- [ ] **临界区拒载测试**：在 `DualWall` 切换壁纸瞬间触发热重载 -> 验证返回 `Status.FAILED (message=null)` 且旧代壁纸切换正常完成，随后再次点击热重载返回 `Status.SUCCEEDED`。
- [ ] **中立态拦截测试**：在 Debug 包故意向 `outState` 塞入一个 `kotlin.Pair("k", "v")` -> 验证 `ClassLoaderNeutralState.assertNeutral` 精准抛错并回退至最小中立态，不污染新代。
- [ ] **并发提交测试**：快速连续两次调用 `hotReloadModule` -> 验证第二次收到 `Status.IN_PROGRESS`，无竞态死锁。
- [ ] **API 101 降级测试**：模拟 `apiVersion = 101` -> 验证不崩溃、不抛未捕获 `UnsupportedOperationException`，UI 优雅提示需 API 102+。

---

### 4.4 渐进式上线路线图

1. **阶段一（灰度试点：`QuickFlow`）**：先为 `QuickFlow` 引入 `HotReloadInfrastructure.kt` 与 `MainActivity`/`OverviewFragment` 手动热重载按钮（`module.prop` 暂保持 `autoHotReload=false`），完成 `system_server` + `SystemUI` 连续 10 轮热重载与 `am dumpheap` 零旧 ClassLoader 验收。
2. **阶段二（旗舰推广：`ColorOSNova`）**：将 6 大子系统逐一接入 `HotReloadableSubsystem`（重点验收 `GlassDockDrawable` 还原与 `ClockStyleHelper` Tag 清理），完成三进程 10 轮压测。
3. **阶段三（全自动开启）**：确认零泄露、零崩溃后，在 `module.prop` 中将 `autoHotReload` 切换为 `true`，并在独立参考模块（`DualWall`、`PulseBar` 等）同步复用同一套模板。
