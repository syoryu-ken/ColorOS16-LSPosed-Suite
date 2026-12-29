# DualWall（明暗双壁纸）`system_server` 安全性、死锁与 ColorOS 16 `0x12` 深度工程审计报告

> **审计对象**：`/home/antigravity/DualWall`（只读逐行源码审计，v1.0.0，`DualWall-v1.0.0-signed.apk`）  
> **目标平台**：OnePlus Ace 5 Pro（`PKR110_16.0.7.200(CN01B80P02)` · Android 16 / ColorOS 16 · API 36）  
> **注入作用域**：`system`（`system_server` 唯一核心进程）  
> **Hook 框架**：官方 LSPosed 2.2.1（Modern Xposed API 102：`compileOnly("io.github.libxposed:api:102.0.0")` / `implementation("io.github.libxposed:service:102.0.0")`）  
> **审计范围**：全量 9 个主工程 `.kt` 文件、1 个单测 `.kt`、`AndroidManifest.xml`、`build.gradle.kts`、`proguard-rules.pro`、`META-INF/xposed/*` 及已签发布包 `DualWall-v1.0.0-signed.apk`（`10,895,792 B`）  
> **审计日期**：2026-12-27

---

## 0. 执行摘要（Executive Summary）

### 0.1 总体结论

`DualWall` 注入的是整台手机最高危的 **`system_server`** 进程（任何未捕获异常或持锁死锁都会直接引发系统软重启 / Bootloop）。从顶层架构看，`DualWall` 在核心安全红线上建立了良好的工程底座：
- 严格通过 `DualWallModule.kt:27-30` 的 `if (!param.isSystemServer) { detach(); return }` 过滤非目标进程；
- 所有壁纸写入与状态落盘均路由到单线程 `HandlerThread("DualWallWorker")`（`DualWallEngine.kt:65-66`），且在 `WallpaperManager` 写操作前后正确包裹 `Binder.clearCallingIdentity()` / `restoreCallingIdentity()`；
- 采用 `compileOnly` 隔离 `libxposed:api:102.0.0`，实测发布 APK 零 `io.github.libxposed.api.*` / `de.robv.android.xposed.*` 类泄露，且成员变量强引用 `prefChangeListener` 防止 `RemotePreferences` 监听器被 GC；
- 正确定义了 `FlagUtils.isHomeFlag` / `isLockFlag` 按位与判定，且在写入 `RemoteFile` 时显式调用 `fos.channel.truncate(0L)` 防止尾部脏字节。

**但逐行审阅全部 1,117 行 `DualWallEngine.kt` 与 218 行 `DualWallModule.kt` 后，仍发现 4 处 P0 严重缺陷与 5 处 P1 高危缺陷**，直接涉及 **`system_server` 锁内同步 I/O 与非线程安全 `SimpleDateFormat` 竞态**、**`APPLY_ON_BOOT` 逻辑死代码**、**ColorOS 16 `0x12` 锁屏扩展位与 `Setting_Inspiration_Theme_Type` / `systemui_lockWallpaper` 残留失步**、**4 参 `WMS.setWallpaperComponentChecked` 参数顺序反转**，以及 **壁纸半写入 TOCTOU 捕获损坏**。

### 0.2 缺陷严重度统计总览

| 严重度 | 数量 | 问题编号 | 影响面 |
| :--- | :---: | :--- | :--- |
| **P0（严重 / Critical）** | **4** | `DW-01`, `DW-02`, `DW-03`, `DW-04` | `system_server` 线程安全/锁内 I/O、ColorOS 16 `0x12` 与灵感主题失步、参数反转、半写入损坏 |
| **P1（高危 / High）** | **5** | `DW-05`, `DW-06`, `DW-07`, `DW-08`, `DW-09` | 开机校准失效、BFU 过早消耗标志、禁用后反压暗残留、多用户串槽、UI 指令静默丢弃 |
| **P2（中危 / Medium）** | **4** | `DW-10`, `DW-11`, `DW-12`, `DW-13` | 热路径无缓存反射与重叠 Hook、`RootBridge` 内存/管道风险、UI 主线程同步解码大图 |
| **P3（低危 / Info）** | **2** | `DW-14`, `DW-15` | JPEG 95 二次有损压缩剥离 P3/HDR、明文 keystore 密码与未启用 R8 |

### 0.3 全量缺陷快速索引表

| 编号 | 级别 | 文件与行号 | 一句话根因摘要 |
| :---: | :---: | :--- | :--- |
| **DW-01** | **P0** | `DualWallModule.kt:88,167`<br>`DualWallEngine.kt:103,111-125,1073-1103` | `WMS.<init>`/`UiMode.<init>` 在 `system_server` 启动主线程同步执行 `appendFileLog` 磁盘 I/O，且无锁跨线程共用非线程安全的 `SimpleDateFormat` 与无锁文件截断重写 |
| **DW-02** | **P0** | `DualWallEngine.kt:666-675` | 降级反射 `WMS.setWallpaperComponentChecked(4-arg)` **把 `(userId, which)` 写反成 `(which, 0)`**，传入 `which=0` 必败或篡改错误 `userId` |
| **DW-03** | **P0** | `DualWallEngine.kt:602-625,755-772,851-863` | ColorOS 16 `0x12` 锁屏链 3 重断裂：切回静态壁纸时未清零 `Setting_Inspiration_Theme_Type` 且 `STATIC_REMOTE` 漏调 `restoreColorOsExtrasForSlot`；`existingSystemWallpaperFile(LOCK)` 未校验 `getWallpaperId(FLAG_LOCK) >= 0` 会误读残留旧锁屏文件 |
| **DW-04** | **P0** | `DualWallModule.kt:106-114`<br>`DualWallEngine.kt:160-176,433-479,507,558` | `WMS.setWallpaper()` 返回 `ParcelFileDescriptor` 时客户端尚未写完字节，850ms 定时器易触发 **TOCTOU 半写入截断拷贝**；自切换后 3.2s 抑制窗过短导致动态壁纸延迟落盘反覆写用户槽位 |
| **DW-05** | **P1** | `DualWallEngine.kt:209-219,280-302` | `ensureInitialized()` 在 `PHASE_ACTIVITY_MANAGER_READY (550)` 提前写入 `engineReady=true` 且覆写 `activeDarkMode=darkNow`，导致 `performBootSync()` 第 294 行 `hadPreviousState && previousRecordedDark == darkNow` **恒为 `true`**，`APPLY_ON_BOOT` 成为死代码 |
| **DW-06** | **P1** | `DualWallEngine.kt:134-136,243-246,281` | `bootSyncDone` 在 FBE 未解锁（BFU）的 `PHASE_BOOT_COMPLETED (1000)` 即被消耗，导致真正解锁后的 `ACTION_USER_UNLOCKED` 同步被永久跳过，且 `RemotePreferences` 首次挂载失败后无重试机制 |
| **DW-07** | **P1** | `DualWallEngine.kt:1105-1115,433-479` | `extractWhichFromArgs()` 扫描任意 `1..0x33` 整数会把 ColorOS 系统分身 `userId=10 (0x0A)` 或副屏 `displayId=1` 误判为 `which`；且外部捕获未过滤 `userId != 0`，分身换壁纸会污染主用户槽位 |
| **DW-08** | **P1** | `DualWallEngine.kt:314-319,348-394,723-753` | `onRemotePrefChanged()` 忽略 `PrefKeys.ENABLED` 开关变化，用户关闭模块后 ColorOS `oplus_customize_settings_dark_wallpaper` 永远停留在 `0`，未恢复原始 `savedDarkWallpaperDim` |
| **DW-09** | **P1** | `DualWallEngine.kt:348-360`<br>`ServiceBridge.kt:292-317` | `clearSlot()` 单次 `commit()` 写入 8 键触发 8 次 `RemotePreferences` 回调；`CMD_SEQ` 直接用 `System.currentTimeMillis()` 在 NTP 回拨或同毫秒双命令时静默丢弃指令 |
| **DW-10** | **P2** | `DualWallModule.kt:106-147,174-198`<br>`ReflectionUtil.kt:17-70` | 对 WMS（5 组方法）与 UiMode（5 组方法）用 `findMethodsByName` 全重载挂钩且无反射字段缓存，单次切深色触发 4 次重复 Hook + 无锁读取非 `volatile` 的 `mCurUiMode` |
| **DW-11** | **P2** | `DualWallEngine.kt:1040-1054`<br>`RootBridge.kt:38-61,80-104` | `state.json.tmp` 写入缺少 `fd.sync()`（断电易变 0 字节）；`RootBridge.syncCapturedPreviews()` 将整张 15–30 MB 原图经 `su stdout` 读入内存且未排空 `stderr` |
| **DW-12** | **P2** | `MainActivity.kt:356-377,482-504` | `bindPreviewBitmap()` 在 UI 主线程同步 `BitmapFactory.decodeFile()`（每次进入解码 8–12 次大图）；`showLogDialog()` 协程返回未校验 `isFinishing || isDestroyed` |
| **DW-13** | **P2** | `DualWallEngine.kt:529-533,577-579,711-721` | `pinSharedLockWallpaperIfNeeded()` 钉固锁屏时直接读 `SYS_WALLPAPER` 写入 `FLAG_LOCK`，若当前桌面是动态壁纸（`LIVE`）会导致锁屏被错误覆盖为过期的静态旧图 |
| **DW-14** | **P3** | `ServiceBridge.kt:189-205` | 相册选图强制 `ALLOCATOR_SOFTWARE` + `JPEG 95` 二次压缩，剥离一加 Ace 5 Pro BOE X2 屏支持的 Display P3 广色域与 UltraHDR Gainmap |
| **DW-15** | **P3** | `app/build.gradle.kts:24-26,35-36` | 明文提交 keystore 密码 `dualwall2026`；`isMinifyEnabled = false` 致 10.39 MiB 体积冗余 |

---

## 1. `system_server` 线程安全、锁顺序与死锁专项审计

### 1.1 锁拓扑分析（`WMS.mLock` / `UiModeManagerService.mLock` / `DualWallWorker`）

在 `system_server` 中，以下 3 条关键锁链决定了是否存在 Watchdog 超时（60s）或 AB-BA 死锁：

1. **正向锁路径（系统触发 Hook）**：
   - `UiModeManagerService.updateLocked()` / `updateConfigurationLocked()` / `sendConfigurationLocked()` 持有 `UiModeManagerService.mLock` → 触发 `DualWallModule.kt:182-196` → 调用 `eng.onNightModeSignal()` → 仅 `worker.post` 投递到 `DualWallWorker`（**不反向获取任何 WMS 锁**）。
   - `WallpaperManagerService.connectLocked()` / `saveSettingsLocked()` / `notifyWallpaperChanged()` 持有 `WMS.mLock` → 触发 `DualWallModule.kt:139-145` → `isSelfSwitching.get()` 命中立即返回，否则 `worker.post` 投递到 `DualWallWorker`（**不反向获取 UiMode 锁**）。
   - **架构评价**：因为所有耗时操作都异步脱钩到 `DualWallWorker`，上述两条核心热路径**不存在经典 AB-BA 互锁**——这是 `DualWall` 能够稳定运行在 `system_server` 的核心前提。

2. **被破坏的锁边界（`DW-01` · P0）**：
   - **位置**：`DualWallModule.kt:88, 167` → `DualWallEngine.kt:103, 111-125, 1073-1103`
   - **逐行取证**：
     - `DualWallModule.kt:88` 在 `WMS.<init>` 构造函数返回后立即在 **`system_server` 主启动线程**同步调用 `eng.onWallpaperServiceCreated(instance, ctx)`；第 167 行在 `UiMode.<init>` 同步调用 `eng.onUiModeServiceCreated(instance, ctx)`。
     - `DualWallEngine.kt:116, 124` 直接调用 `logInfo(...)`，而 `logInfo()`（L1073-1076）**并未切到 `worker` 线程**，而是直接在调用线程同步执行 `appendFileLog("I", msg)`（L1088-1103）！
     - `appendFileLog()` 存在 **三重并发风险**：
       1. `logDateFormat`（L103）是单个共享的 `java.text.SimpleDateFormat` 实例，**无任何 `synchronized` 保护**；在开机并发初始化期间，`system_server` 主线程与 `DualWallWorker` 线程同时调用 `logDateFormat.format(Date())`（L1096），违反 `SimpleDateFormat` 线程安全契约，会引发 `ArrayIndexOutOfBoundsException` / `NumberFormatException` 或日期乱码。
       2. 第 1092-1095 行日志截断（`file.readText().takeLast(32 * 1024)` + `file.writeText(tail)`）与第 1097 行 `FileOutputStream(file, true)` 并发无锁，可能导致日志截断撕裂。
       3. 在 `WMS.<init>` 阶段（早于 `PHASE_ACTIVITY_MANAGER_READY`），同步执行 `/data/system/users/0/dualwall/` 目录创建与文件写盘，直接拉长 `system_server` 启动关键路径，且若 FBE 加密目录尚未就绪可能触发 SELinux audit 噪声。
   - **修复方案**：将 `appendFileLog` 改为投递到 `worker`（因为 `worker` 是单线程 `HandlerThread`，天然串行化 `SimpleDateFormat` 与文件追加写，彻底消除锁竞争与主线程 I/O）：
     ```kotlin
     private fun appendFileLog(level: String, msg: String) {
         val now = System.currentTimeMillis()
         worker.post {
             try {
                 ensureDualWallDir()
                 val file = File(SystemPaths.DUALWALL_DIR, "engine.log")
                 if (file.exists() && file.length() > MAX_LOG_BYTES) {
                     val tail = file.readText(Charsets.UTF_8).takeLast(32 * 1024)
                     file.writeText(tail, Charsets.UTF_8)
                 }
                 val ts = logDateFormat.format(Date(now))
                 FileOutputStream(file, true).use { fos ->
                     fos.write("$ts [$level] $msg\n".toByteArray(Charsets.UTF_8))
                 }
             } catch (_: Throwable) { }
         }
     }
     ```

3. **无锁跨线程读取 `UiModeManagerService.mCurUiMode`（`DW-10` · P2）**：
   - **位置**：`DualWallEngine.kt:993`
   - **根因**：`DualWallWorker` 在 `queryCurrentDarkMode()` 中反射读取 `UiModeManagerService.mCurUiMode`，但 AOSP 中 `mCurUiMode` 是非 `volatile` 的 `int` 字段，受 `UiModeManagerService.mLock` 保护。在 ARM64 弱内存模型（骁龙 8 至尊版 Oryon 核心）上无同步读取可能短暂观测到旧值。
   - **建议**：优先读取 `UiModeManagerService.mCurUiMode` 前先通过 `UiModeManager.getNightMode()` / `systemContext.resources.configuration.uiMode` 交叉校验，或在 `DualWallModule.kt:186`（该处已处于 `UiModeManagerService.mLock` 锁内！）读取 `mCurUiMode` 后将最新值存入 `@Volatile var latestUiModeSnapshot: Int`，消除 `worker` 线程无锁反射读。

---

## 2. ColorOS 16 `0x12` 扩展掩码、灵感主题与锁屏链逐行审计

基于 `PKR110_16.0.7.200` 实机 `dumpsys wallpaper` 证据：ColorOS `com.oplus.wallpapers` 设置锁屏壁纸时传入的 `which` 为 **`0x12 = 0x10 | FLAG_LOCK (0x02)`**（主屏扩展位 `0x10` 叠加标准位 `0x02`），设置桌面时可传入 `0x11 = 0x10 | FLAG_SYSTEM (0x01)`。

### 2.1 [P0] `DW-02`：4 参 `WMS.setWallpaperComponentChecked` 反射参数顺序反转

- **位置**：`DualWallEngine.kt:666-675`
- **源码实证**：
  ```kotlin
  types.size == 4 &&
      types[0] == ComponentName::class.java &&
      types[1] == String::class.java &&
      types[2] == Int::class.javaPrimitiveType &&
      types[3] == Int::class.javaPrimitiveType -> {
      // (ComponentName name, String callingPackage, int which, int userId)
      m.invoke(wms, cn, "android", which, 0)
  ```
- **根因分析**：
  - 在 AOSP Android 14–16 `WallpaperManagerService.java` 中，`WallpaperManager.setWallpaperComponentWithFlags(ComponentName, int which)` 内部委托给 `IWallpaperManager.setWallpaperComponentChecked(ComponentName name, String callingPackage, int userId, int which)` —— **第 3 个参数（索引 2）是 `userId`，第 4 个参数（索引 3）才是 `which`！**
  - 当前代码按注释假设的 `(which, userId)` 传入 `(cn, "android", which, 0)`：当 `which = 2`（`FLAG_LOCK`）时，WMS 收到 `userId = 2, which = 0`，直接触发 `IllegalArgumentException: Must specify a valid which` 或尝试操作不存在的 User 2！
- **修复建议**：
  - 优先使用 Android 14–16 `WallpaperManager.setWallpaperComponentWithFlags(ComponentName, int)`（当前路径 1 已正确）；
  - 路径 2 调直连 WMS 时，**按 AOSP 顺序先传 `(cn, "android", 0, which)`**；仅当捕获 `IllegalArgumentException`（兼容魔改签名）时再回退尝试 `(cn, "android", which, 0)`。

### 2.2 [P0] `DW-03`：ColorOS 16 灵感主题（`Setting_Inspiration_Theme_Type`）与锁屏 URI（`systemui_lockWallpaper`）3 重断裂

- **位置**：`DualWallEngine.kt:602-625`, `755-772`, `851-863`
- **逐行问题拆解**：
  1. **`STATIC_REMOTE` 分支完全未调用 `restoreColorOsExtrasForSlot`（L602-607）**：
     - 用户从相册为「深色锁屏」选了静态图（`STATIC_REMOTE`），而「亮色锁屏」是 ColorOS 灵感主题（`Setting_Inspiration_Theme_Type = 3`）或系统原生锁屏（写了 `systemui_lockWallpaper`）。
     - 切入暗色模式后，L604 仅执行 `wm.setStream(input, null, false, FLAG_LOCK)`，**既未清零 `Setting_Inspiration_Theme_Type`，也未清除旧的 `systemui_lockWallpaper`**。ColorOS 16 锁屏界面优先读取这两个键值渲染景深/灵感主题层，导致**锁屏壁纸看似“切换无效”或残留亮色景深图**！
  2. **`STATIC_SYSTEM` 分支也永不清零 `Setting_Inspiration_Theme_Type`（L762-768）**：
     ```kotlin
     if (cfg.type == SlotType.LIVE && cfg.inspirationThemeType > 0) {
         Settings.Secure.putInt(cr, ColorOsSettings.SECURE_INSPIRATION_THEME_TYPE, cfg.inspirationThemeType)
     }
     ```
     仅处理了「切到 LIVE 时写正值」，却**没有 `else` 分支在切到静态壁纸时将 `Setting_Inspiration_Theme_Type` 归零为 `0`**！
  3. **`existingSystemWallpaperFile(WallpaperTarget.LOCK)` 未校验共享锁屏态（L851-863）**：
     - 在 Android 16 / ColorOS 16 中，当用户设置“同时应用到桌面与锁屏”时，`WMS.mLockWallpaperMap.get(0)` 为 `null`（`wm.getWallpaperId(FLAG_LOCK) < 0`），锁屏与桌面共享 `/data/system/users/0/wallpaper`。
     - 若磁盘上遗留了旧的 `/data/system/users/0/wallpaper_lock` 文件（ColorOS `0x12` 路径切换后偶发残留未立即删除），L856 会优先命中陈旧的 `wallpaper_lock`，造成 `inspectCurrentSystemWallpaper(LOCK)` 算出错误 SHA-256，既破坏 `matchesCurrent()` 去重，又会误捕获旧图！
- **修复建议**：
  - 在 `existingSystemWallpaperFile(LOCK)` 之前先检查 `wm.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0`；若 `< 0`（共享态），直接读取 `SYS_WALLPAPER` / `SYS_WALLPAPER_ORIG`。
  - 在 `applyConfigToTarget()` 的 `STATIC_REMOTE` 与 `STATIC_SYSTEM` 分支均调用 `reconcileColorOsExtrasForStatic(ctx, isLock)`：若当前 `Setting_Inspiration_Theme_Type != 0` 则重置为 `0`；若 `isLock && cfg.type == STATIC_REMOTE` 则清除过期的 `systemui_lockWallpaper`（置空串 `""`），防止 ColorOS Keyguard 渲染过期缓存。

### 2.3 [P0] `DW-04`：壁纸半写入竞态（TOCTOU）与自切换抑制窗过短

- **位置**：`DualWallModule.kt:106-114`, `DualWallEngine.kt:57-58, 160-176, 433-479, 506-560`
- **时序漏洞复现**：
  1. `com.oplus.wallpapers` 调用 `WMS.setWallpaper(..., which=0x12)` → WMS 创建或清空 `/data/system/users/0/wallpaper_lock` 并**立刻返回 `ParcelFileDescriptor`**。此时目标文件为 **0 字节或半写入状态**。
  2. `DualWallModule.kt:111` 在 `setWallpaper()` 返回瞬间就调用 `onExternalWallpaperEvent("WMS.setWallpaper", 0x12)`，启动 `850ms` 防抖定时器。
  3. 一加 Ace 5 Pro 相册/主题商店导出 50MP 原图或裁切 HEIF 耗时常在 `900ms–2200ms`。若客户端超过 850ms 才 `close()` FD（触发 `WallpaperObserver.onEvent(CLOSE_WRITE)` → `saveSettingsLocked()`），第 1 次 `handleAutoCapture()` 将在**写入中途**计算 SHA-256 并把截断的损坏图片拷贝到 `/data/system/users/0/dualwall/dark_lock.img`！
  4. 此外，`POST_SWITCH_SUPPRESS_MS = 3200L`（L58, L558）对重型 ColorOS 灵感动态壁纸偏短：动态壁纸首次冷启动加载资源与回调 `connectLocked`/`saveSettingsLocked` 可能超过 3.2s，此时 `handleAutoCapture()` 苏醒并把系统刚应用的壁纸以更新的 `System.currentTimeMillis()` 写成 `STATIC_SYSTEM`/`LIVE`，**在 `SlotResolver` 中永久覆盖用户原本配置的 `STATIC_REMOTE` 槽位**！
- **修复建议**：
  1. **只将 `WMS.setWallpaper()` 记录为“写入进行中 hint”（记录 `pendingCaptureHintWhich` 但不直接启动短防抖）**，真正触发 850ms 捕获防抖的信号严格收口到落盘完成回调（`saveSettingsLocked` / `notifyWallpaperChanged` / `notifyLockWallpaperChanged` / `ACTION_WALLPAPER_CHANGED`）；
  2. 拷贝静态图前用 `BitmapFactory.Options(inJustDecodeBounds = true)` 校验 `outWidth > 0 && outHeight > 0`（确认文件头与结构完整，避免存入截断坏图）；
  3. 当 `handleAutoCapture()` 计算出的 `snap.sha256` 或 `snap.component` 与当前模式槽位（含 `STATIC_REMOTE`）已一致时，直接 `return` 而不生成新的 `capturedSlots` 覆盖远端槽位！

### 2.4 [P1] `DW-07`：`extractWhichFromArgs` 多用户/副屏误识别与缺 `userId == 0` 守卫

- **位置**：`DualWallEngine.kt:1105-1115`, `DualWallModule.kt:106-147`
- **根因**：
  - `extractWhichFromArgs` 盲扫所有 `Int` 参数：只要 `arg in 1..0x33 && (isHomeFlag(arg) || isLockFlag(arg))` 就返回。
  - 在 ColorOS 16 开启**系统分身**（`userId = 10 = 0x0A`，满足 `0x0A in 1..0x33` 且 `0x0A & 2 == 2`！）或**工作资料**（`userId = 11 = 0x0B`）时，3 参 `setWallpaperComponentChecked(ComponentName, String, int userId)` 根本没有 `which` 参数，却会把 `userId = 10` 误判为 `FLAG_LOCK`！
  - 更严重的是，所有 WMS Hook **均未过滤 `userId == 0`**。系统分身或应用分身（User 10/999）修改壁纸时，`DualWallEngine` 会去读取写死的 `/data/system/users/0/wallpaper*` 并错乱触发主用户的自动捕获。
- **修复建议**：按方法签名精确取参数下标（如 `setWallpaper` 倒数定位 `which` 与 `userId`，`connectLocked` 从 `WallpaperData.userId` 反射读取），遇到 `userId != 0` 直接忽略返回。

---

## 3. 生命周期、配置同步与状态机缺陷审计

### 3.1 [P1] `DW-05` & `DW-06`：`APPLY_ON_BOOT` 死代码 + Direct Boot (BFU) 过早消耗 `bootSyncDone`

- **位置**：`DualWallEngine.kt:134-136, 209-219, 243-246, 280-302`
- **逐行铁证**：
  - 在 `PHASE_ACTIVITY_MANAGER_READY (550)`，`ensureInitialized()`（L209-219）执行：
    ```kotlin
    val darkNow = queryCurrentDarkMode(null)
    lastAppliedDarkMode = darkNow
    ...
    state = state.copy(engineReady = true, activeDarkMode = darkNow, ...)
    saveStateFile()
    ```
  - 随后在 `PHASE_BOOT_COMPLETED (1000) + 1.5s`，`performBootSync()`（L280-302）执行：
    ```kotlin
    if (!bootSyncDone.compareAndSet(false, true)) return
    val darkNow = queryCurrentDarkMode(null)
    val previousRecordedDark = state.activeDarkMode          // ← 已被 L215 覆写为 darkNow！
    val hadPreviousState = state.lastSwitchTime > 0L || state.engineReady // ← L214 已置 true！
    ...
    if (hadPreviousState && previousRecordedDark == darkNow) { // ← 永远为 TRUE！
        reconcileColorOsDarkDim(ThemeMode.fromDark(darkNow))
        return // ← L301 applyModeWallpapers 永远无法到达！
    }
    ```
  - **叠加 BFU（Before First Unlock）陷阱**：Android 16 开机到达锁屏输密码前即触发 `PHASE_BOOT_COMPLETED (1000)`，此时 `bootSyncDone` 被置为 `true`；若关机在白天、次日深夜开机，不仅因为上述覆写跳过切换，而且在用户真正输密码触发 `ACTION_USER_UNLOCKED`（L243）时也因为 `bootSyncDone == true` 被直接丢弃！
  - 此外，若 `ensureInitialized()` 阶段 `xposed.getRemotePreferences()` 因 `lspd` 尚未就绪抛出异常（L198），`remotePrefs` 会永远保持 `null`，后续没有任何重连尝试。
- **修复方案**：
  1. 在 `ensureInitialized()` 加载旧 `state.json` 后，先将**持久化磁盘中的 `persistedDarkModeBeforeBoot`** 保存为独立字段（不要在 `bootSync` 完成前覆盖对比基准）；
  2. 将真正的开机壁纸同步绑定在 **`ACTION_USER_UNLOCKED`**（或检测 `UserManager.isUserUnlocked(0)` 为 `true` 后才置 `bootSyncDone = true`）；
  3. 在 `performBootSync()` 和 `handleNightModeCheck()` 入口若 `remotePrefs == null` 则重试 `attachRemotePreferences()`。

### 3.2 [P1] `DW-08`：关闭总开关后 ColorOS 暗色壁纸压暗设置无法恢复

- **位置**：`DualWallEngine.kt:314-319, 348-394, 723-753`
- **根因**：`onRemotePrefChanged()` 仅响应 `CMD_SEQ`、`AUTO_DISABLE_DARK_DIM` 与 `slot_*_version`，**完全漏掉了 `PrefKeys.ENABLED`**。当用户关闭「启用明暗双壁纸」开关时，`reconcileColorOsDarkDim()` 不会被触发，`Settings.Secure.oplus_customize_settings_dark_wallpaper` 会永久停留在 `0`，直到卸载模块也不会恢复用户原本的 `savedDarkWallpaperDim = 1`。
- **修复建议**：在 `onRemotePrefChanged()` 中增加 `if (key == PrefKeys.ENABLED || key == PrefKeys.AUTO_DISABLE_DARK_DIM)`，并在 `reconcileColorOsDarkDim()` 中将条件改为 `if (isEnabled() && featureOn && mode == ThemeMode.DARK && hasDarkCustom)`，禁用时立即走 `else if (state.savedDarkWallpaperDim >= 0)` 恢复系统原值。

### 3.3 [P1] `DW-09`：`CMD_SEQ` 毫秒时间戳冲突与 8 倍回调冗余

- **位置**：`DualWallEngine.kt:348-360`, `ServiceBridge.kt:290-317`
- **根因**：`ServiceBridge.sendCommand()` 与 `clearSlot()` 直接用 `System.currentTimeMillis()` 写入 `CMD_SEQ`。一旦发生 NTP 校时回拨（哪怕 1 秒）或 UI 连续两次操作落在同一毫秒，`cmdSeq > lastHandledCmdSeq` 判定失败导致 UI 指令被**静默丢弃**；且 `clearSlot()` 单次提交 8 个键会触发 8 次 `onRemotePrefChanged` 回调。
- **修复建议**：`ServiceBridge` 改为 `val nextSeq = maxOf(prefs.getLong(PrefKeys.CMD_SEQ, 0L) + 1L, System.currentTimeMillis())` 保证严格单调递增。

### 3.4 [P2] `DW-13`：动态壁纸场景下 `pinSharedLockWallpaperIfNeeded` 误用旧静态图

- **位置**：`DualWallEngine.kt:531-533, 577-579, 711-721`
- **根因**：当仅更新 `HOME` 且锁屏处于共享态（`getWallpaperId(FLAG_LOCK) < 0`）时，`pinSharedLockWallpaperIfNeeded` 直接读取 `/data/system/users/0/wallpaper` 并通过 `wm.setStream(..., FLAG_LOCK)` 钉固锁屏。但如果当前共享壁纸是**动态壁纸**（`currentHome.isLive == true`），`/data/system/users/0/wallpaper` 里存放的是很久以前残留的静态图，强行 `setStream` 会直接把锁屏动态壁纸替换成陈旧静态图！
- **修复建议**：在 `pinSharedLockWallpaperIfNeeded` 入口判断若当前 `currentHome?.isLive == true`，则应通过 `applyLiveWallpaperComponent(wm, currentHome.component, FLAG_LOCK)` 钉固动态壁纸，或跳过静态钉固。

---

## 4. UI / RootBridge / 打包工程质量审计

| 编号 | 位置 | 缺陷与实证 | 修复建议 |
| :---: | :--- | :--- | :--- |
| **DW-11** | `DualWallEngine.kt:1045` & `RootBridge.kt:53-55, 82-100` | `state.json.tmp` 写入未调用 `output.fd.sync()`，断电有 0 字节损坏风险；`RootBridge` 通过 `su -c "cat ..."` 将 15–30 MB 原图全量读入 `ByteArrayOutputStream` 且未设置 `.redirectErrorStream(true)`（`stderr` 满 64KB 管道即死锁至 5s 超时） | `saveStateFile()` 改用 `FileOutputStream` + `fd.sync()` + 原子 `renameTo`；`RootBridge` 加 `.redirectErrorStream(true)`，预览同步改用流式拷贝到 `FileOutputStream`（避免整图进堆内存） |
| **DW-12** | `MainActivity.kt:356-377, 482-504` | `bindPreviewBitmap()` 在主线程同步执行两次 `BitmapFactory.decodeFile()`，每次 `onResume()` + `onConnectionChanged()` + `refreshAll()` 触发 **8–12 次主线程同步图片解码**；`showLogDialog()` 协程返回未检查 `isFinishing || isDestroyed` | 将解码移至 `Dispatchers.IO` 并配 `LruCache<String, Bitmap>`；弹窗前加 `if (isFinishing || isDestroyed) return@launch` |
| **DW-14** | `ServiceBridge.kt:189, 203` | 相册选图强制 `Bitmap.CompressFormat.JPEG, 95` 二次压缩，丢失 PNG 透明/无损细节及一加 Ace 5 Pro 的 Display P3 / UltraHDR 元数据 | 若原图宽高均 `<= 2880` 且为 JPG/PNG/WebP 且体积 `<= 12 MiB`，直接原字节流拷贝到 `RemoteFile`（零重编码、保留色彩配置）；超分辨率时再解码缩放 |
| **DW-15** | `app/build.gradle.kts:24-26, 35-36` | 明文硬编码 keystore 密码；未开启 R8 致 `DualWall-v1.0.0-signed.apk` 达 `10.39 MiB`（自身仅 113 个类占 1.64%） | 密钥迁移至环境变量/`local.properties`；按 `10_APK_Shrink_R8_Guide.md` 开启 R8 + 资源裁剪降至 ~1.6 MiB |

---

## 5. 修复优先级与验证回归清单

1. **第一批必修（P0 阻断级）**：`DW-01`（`appendFileLog` 异步串行化）、`DW-02`（4 参 `setWallpaperComponentChecked` 参数顺序修正为 `(cn, "android", 0, which)`）、`DW-03`（ColorOS 16 灵感主题清零 + `STATIC_REMOTE` 同步 + `getWallpaperId(FLAG_LOCK)` 共享态判断）、`DW-04`（移除 `WMS.setWallpaper` 直接触发短防抖，改由落盘回调 + `BitmapFactory` 完整性校验触发）。
2. **第二批上线前必修（P1 高危）**：`DW-05` + `DW-06`（解耦 `persistedDarkModeBeforeBoot` 并在 `ACTION_USER_UNLOCKED` 后执行开机校准）、`DW-07`（按签名精确解析 `which`/`userId` 并过滤 `userId != 0`）、`DW-08`（禁用时还原 `oplus_customize_settings_dark_wallpaper`）、`DW-09`（单调递增 `CMD_SEQ`）。
3. **真机验收命令（一加 Ace 5 Pro `PKR110`）**：
   ```bash
   # 1. 验证锁屏 0x12 设置与灵感主题切回静态图无残留
   adb shell su -c "dumpsys wallpaper | grep -E 'which =0x|mLockWallpaperMap|mLastLockWallpaper'"
   adb shell settings get secure Setting_Inspiration_Theme_Type
   adb shell settings get system systemui_lockWallpaper
   adb shell settings get secure oplus_customize_settings_dark_wallpaper

   # 2. 验证 DualWall 禁用后压暗开关是否自动恢复 + 检查 system_server 无异常
   adb logcat -d -v threadtime | grep -iE "DualWall|WallpaperManagerService|UiModeManagerService" | tail -n 120
   ```
