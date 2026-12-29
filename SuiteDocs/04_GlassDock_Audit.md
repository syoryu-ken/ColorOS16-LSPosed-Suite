# GlassDock ColorOS 16 兼容性与工程安全深度审计报告

> **审计对象**：`/home/antigravity/GlassDock`（只读逐行源码审查，v1.0.0）
> **目标平台**：OnePlus Ace 5 Pro（`PKR110_16.0.7.200`，Android 16 / ColorOS 16，120Hz LTPO OLED）
> **注入作用域**：`com.android.launcher`（ColorOS `OplusLauncher`）+ `com.android.systemui`（ColorOS SystemUI）
> **Hook 框架**：LSPosed 2.2.1（Modern Xposed API 102，`io.github.libxposed:api:102.0.0` / `service:102.0.0`）
> **审计范围**：全量 16 个主工程 Kotlin 文件、2 个单元测试文件、`AndroidManifest.xml`、`META-INF/xposed/*`、`app/build.gradle.kts`、`proguard-rules.pro`、核心布局与资源文件

---

## 0. 执行摘要（Executive Summary）

### 0.1 总体评估结论

`GlassDock` 在架构分层上具备良好起点：纯 Kotlin 样式计算层（`GlassStyleCalculator`）与启发式匹配层（`ColorOsClassMatcher`）实现了 Hook 与实时预览共享；LSPosed API 102 的 `META-INF/xposed/*`、`XposedProvider` 自动合并及 `RemoteConfigStore` 强引用防 GC 写法均符合现代 API 规范。

**但当前版本（v1.0.0）存在 4 处 P0 阻断级缺陷与 8 处 P1 高危缺陷，严禁直接作为日常稳定版刷入 OnePlus Ace 5 Pro 真机。** 最致命的风险包括：
1. **桌面整屏隐身故障（P0）**：开启“隐藏桌面分页小圆点”后，`hookIndicatorClassOnce` 通过 `ReflectionUtil.findMethodsByName` 沿继承链攀升至 **`android.view.View.setVisibility` / `View.setAlpha`** 并全局 Hook，且 `isDesktopPageIndicator()` 未校验视图本身是否为指示器，导致桌面几乎所有视图被强行置为 `INVISIBLE` 与 `alpha = 0f`。
2. **OLED 息屏显示（AOD）泛灰漏光风险（P0）**：`ColorOsClassMatcher.isDimAdjustableScrimState(null)` 采用 **Fail-Open（默认返回 `true`）**，且 `shouldScaleScrim` 主分支遗漏 `origAlpha < 0.96f` 拦截、黑名单遗漏 Android 15/16 及 ColorOS 息屏相关状态。一旦一加屏下指纹 AOD（`mScrimBehind = 1.0f` 纯黑幕、`mScrimInFront = 0f`）或 `mState` 字段变更命中，OLED 屏幕将直接泛灰并透出锁屏壁纸。
3. **通知卡片 `mBackgroundDimmed` 破坏与分组/悬浮通知失真（P0）**：无条件将本应 `alpha = 0f` 的 `mBackgroundDimmed` 及分组子通知背景强行设为 `0.88f`（关闭模块时更被强设为 `1.0f`），且未豁免悬浮横幅（Heads-Up）与媒体通知卡片。
4. **SystemUI 120Hz 严重掉帧与高频异常风暴（P1）**：`NotificationBackgroundView.onDraw` 每帧反射不存在的字段 `mRadius`（AOSP 实际为 `mCornerRadii`），叠加 `ReflectionUtil` 无缓存机制，在 120Hz 通知栏滚动时每秒抛出 **3,600+ 次 `NoSuchFieldException`**；配置保存还会引发 **17 倍 `RemotePreferences` 回调风暴**。

### 0.2 缺陷严重度统计总览

| 严重度 | 数量 | 核心问题编号 | 是否阻断真机上线 |
| :--- | :---: | :--- | :---: |
| **P0（阻断 / Blocker）** | **4** | `L-01`, `S-01`, `S-02`, `N-01` | **是（必须先修复）** |
| **P1（高危 / High）** | **8** | `L-02`, `L-03`, `L-04`, `D-01`, `D-02`, `D-03`, `S-03`, `N-02`, `N-03`, `X-01`（合并归类见下表） | **强烈建议上线前修复** |
| **P2（中危 / Medium）** | **7** | `L-05`, `L-06`, `D-04`, `X-02`, `X-03`, `X-04`, `U-01` | 建议随首版迭代修复 |
| **P3（低危 / Info）** | **3** | `U-02`, `U-03`, `B-01` | 工程质量加固 |

### 0.3 全量问题快速索引表

| 编号 | 级别 | 模块 / 文件与行号 | 一句话摘要 |
| :---: | :---: | :--- | :--- |
| **L-01** | **P0** | `LauncherHookEngine.kt:300-330, 544-557`<br>`ReflectionUtil.kt:50-72` | `findMethodsByName` 向上攀升 Hook 全局 `View.setVisibility/setAlpha`，配合无角色校验的 `isDesktopPageIndicator`，开启隐藏圆点直接令整个桌面隐身 |
| **S-01** | **P0** | `ColorOsClassMatcher.kt:274-277`<br>`SystemUiHookEngine.kt:243-263` | `isDimAdjustableScrimState(null)` Fail-Open 放行，且主分支缺失 `origAlpha < 0.96f` 保护，OLED AOD 黑幕存在直接泛灰风险 |
| **S-02** | **P0** | `ColorOsClassMatcher.kt:109-115`<br>`SystemUiHookEngine.kt:246-250` | Scrim 保护采用不完整黑名单，漏掉 `GLANCEABLE_HUB` / `BOUNCER_SCRIMMED` / `AUTH_SCRIMMED` 及 `mScreenOn` / `mBlankScreen` 状态，锁屏/息屏过渡态易泛灰 |
| **N-01** | **P0** | `SystemUiHookEngine.kt:265-294` | 无条件覆写 `mBackgroundDimmed.alpha`（原为 `0f`）与分组子行背景，引发双层叠色重影；未豁免 Heads-Up 悬浮横幅导致前景透字 |
| **L-02** | **P1** | `ColorOsClassMatcher.kt:73-107`<br>`LauncherHookEngine.kt:339-341, 458-490` | `CellLayout`/`ShortcutAndWidgetContainer` 命中打开的文件夹与大文件夹；`"oplusfolder"` 反杀 `OplusFolderIcon` 致桌面文件夹标题无法隐藏，且引发 AOSP `FolderIcon` 双重缩放 |
| **L-03** | **P1** | `ColorOsClassMatcher.kt:9-50, 126-164`<br>`LauncherHookEngine.kt:350-412` | `isHotseatOrDockClass` 漏排编辑态/抽屉/多任务/自由浮窗 Dock，且无父子去重会叠加双层玻璃胶囊；缓存命中分支漏掉 `view is ViewGroup` |
| **L-04** | **P1** | `LauncherHookEngine.kt:251-288, 444-501` | 冷启动隐藏标签时 `originalTextColors` 捕获到 `TRANSPARENT` 致恢复永久无字；关闭隐藏时误对 Hotseat 调 `setTextVisibility(true)` 导致 Dock 长出文字；进场动画捕获错误 `scale` |
| **D-01** | **P1** | `LauncherHookEngine.kt:569-583, 591` | `resolveDarkMode` 优先返回全局 `lastKnownDarkMode` 而忽略 `view.context` 实时配置，在 Activity 重建、多窗口或切换竞态下日夜态失步 |
| **D-02** | **P1** | `LauncherHookEngine.kt:53-58, 152-207` | `LAUNCHER_CLASS_CANDIDATES` 漏掉 `QuickstepLauncher`/`com.android.launcher.OplusLauncher` 且用 `findDeclaredMethodsByName` 漏钩继承方法；全局 Hook `View.dispatchConfigurationChanged` 造成性能拖累 |
| **D-03** | **P1** | `SystemUiHookEngine.kt:208-241` | `NotificationShadeWindowView` 若未覆写 `onAttachedToWindow`/`onConfigurationChanged`，`findMethodsByName` 攀升劫持全 SystemUI `View.*`，强暗/强亮局部子视图污染全局 `lastKnownDarkMode` |
| **S-03** | **P1** | `SystemUiHookEngine.kt:172-205, 247-255, 349-351` | 改写 `updateScrimColor` 入参导致 `mBehindAlpha` 与 `ScrimView.getViewAlpha()` 永久失步并重复触发动画；每帧 4 次无缓存反射卡顿；未适配 ColorOS 16 `OplusScrimControllerEx` 实时模糊 |
| **N-02** | **P1** | `SystemUiHookEngine.kt:296-332`<br>`ReflectionUtil.kt:21-33` | 反射字段 `mRadius` 命名错误（实为 `mCornerRadii`），120Hz 下每秒抛 3,600+ 异常；等圆角破坏分组卡片切角；`mActualHeight <= 8` 回退全高画幽灵边框；忽略 `mBackground==null` 与 `mDrawableAlpha` |
| **N-03** | **P1** | `SystemUiHookEngine.kt:265-294` | `MediaStyle` 通知 / ColorOS 流体云卡片未豁免透玻致控件对比度下降；对硬件实时高斯模糊背景直接设 `View.alpha` 触发离屏图层可能破坏 ColorOS 16 `BackgroundBlur` |
| **X-01** | **P1** | `GlassConfigPrefs.kt:34-56`<br>`RemoteConfigStore.kt:31-42` | 每次保存全量写入 17 个键且在 UI 线程同步 `commit()`，触发 LSPosed `RemotePreferences` **17 倍回调风暴**（Launcher + SystemUI 各连刷 17 次全量刷新与日志） |
| **L-05** | **P2** | `GlassDockDrawable.kt:47-52, 158-290` | 实心阴影填充透过半透明玻璃本体致亮色白雾发灰；`setAlpha` 未同步阴影/高光；`updateSpecularShader` 忽略 `top` 变化；`0.85f` 子容器钻取阈值遇手势条 padding 失效且易误吞桌面搜索栏；`margin=0` 阴影硬裁剪 |
| **L-06** | **P2** | `LauncherHookEngine.kt:140-150, 356-360` | 全局 Hook `View.onAttachedToWindow` 后对所有带 `id` 的普通视图反复调用 `getResourceEntryName()`，拖慢抽屉/搜索/小组件列表滑动帧率 |
| **D-04** | **P2** | `LauncherHookEngine.kt:414-442`<br>`MainActivity.kt:501` | ColorOS 主题引擎异步重置 `Hotseat.background` 缺少 `setBackgroundDrawable` 防护；UI 标注“日间/深色壁纸”与底层 `UI_MODE_NIGHT_MASK` 语义不一致 |
| **X-02** | **P2** | `GlassDockModule.kt:30-62` | 未按 `processName` 过滤子进程（如 `:search`/`:screenshot`/`:aod`），也未对非目标进程调用 API 102 `detach()` |
| **X-03** | **P2** | `LauncherHookEngine.kt:107-109, 274, 392, 447, 505`<br>`SystemUiHookEngine.kt:64-65` | `synchronizedMap` 上非原子 check-then-act / `getOrPut`；未过滤 detached 视图；`setTextColor` Hook 重入未用 API 102 `Invoker.Type.ORIGIN` |
| **X-04** | **P2** | `RootBridge.kt:18-21, 44-82` | `pkill -f com.android.systemui` 存在自杀子 Shell（返回 143 误报失败）及误杀子进程风险；`execSuExitCode`/`execSuOutput` 未合并排空 `stderr` |
| **U-01** | **P2** | `MainActivity.kt:126-131, 510-523, 556-588`<br>`ServiceBridge.kt:155-185` | `onConnectionChanged` 无条件覆盖防抖中的滑块状态；离线修改在重连后被远端旧值静默覆盖；`openLogcatDialog` 异步返回未校验 `isFinishing/isDestroyed` |
| **U-02** | **P3** | `GlassDockPreviewView.kt:326-347` | `drawAppTile` 在 `onDraw` 中每次重绘创建 8 个 `LinearGradient` 对象（拖动滑块时 60fps 持续产生短命对象） |
| **U-03** | **P3** | `MainActivity.kt:220-230` | `btnRequestScope` 回调中重复调用 `ServiceBridge.refreshConnectionState()` |
| **B-01** | **P3** | `app/build.gradle.kts:8-9, 21-30` | `release.keystore` 密码明文硬编码进构建脚本；`compileSdk = 37` 搭配 `buildToolsVersion = "35.0.0"` 与 `suppressUnsupportedCompileSdk` 存在工具链版本跨度风险 |

---

## 一、专项审计 1：ColorOS 16 `OplusLauncher` 类匹配启发式与误伤风险

### 1.1 [P0 - Blocker] `L-01`：`PageIndicatorDots` Hook 沿继承链劫持全局 `View.setVisibility` / `View.setAlpha` 导致整个桌面隐身

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:300-330`（`hookIndicatorClassOnce`）
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:544-557`（`isDesktopPageIndicator`）
  - `app/src/main/java/io/github/glassdock/xposed/ReflectionUtil.kt:50-72`（`findMethodsByName`）

- **根因逐行分析**：
  1. `hookIndicatorClassOnce(cls)` 在第 303 行和第 317 行调用 `ReflectionUtil.findMethodsByName(cls, "setVisibility")` 与 `ReflectionUtil.findMethodsByName(cls, "setAlpha")`。
  2. `ReflectionUtil.findMethodsByName`（第 54–70 行）会**向上遍历所有父类直到 `Any::class.java`**。
  3. 在 AOSP Launcher3 与 ColorOS `OplusLauncher` 中，`PageIndicatorDots`（或 `OplusPageIndicator`）直接继承自 `android.view.View`，**并未重写 `setVisibility(int)` 和 `setAlpha(float)`**。
  4. 因此 `findMethodsByName` 实际返回的 `Method` 对象是 **`android.view.View.setVisibility(int)`** 和 **`android.view.View.setAlpha(float)`**，`safeHook` 随即将这两个核心基类方法在 **`com.android.launcher` 全进程全局 Hook**！
  5. 再看 Hook 拦截回调（第 308、322 行）：
     ```kotlin
     if (view != null && cfg.masterEnabled && cfg.hidePageIndicator && isDesktopPageIndicator(view)) {
         chain.proceed(arrayOf<Any?>(View.INVISIBLE)) // setAlpha 则改为 0f
     }
     ```
  6. 而 `isDesktopPageIndicator(view)`（第 544–557 行）的完整逻辑是：
     ```kotlin
     private fun isDesktopPageIndicator(view: View): Boolean {
         var current = view.parent
         var depth = 0
         while (current is View && depth < 8) {
             if (ColorOsClassMatcher.isExcludedIconContainerAncestor(...)) return false
             current = current.parent
             depth++
         }
         return true
     }
     ```
     **它根本没有判断 `view` 本身是否是分页指示器！** 只要父链 8 层内不含抽屉/搜索/小组件排除词，它对**桌面上的任意 `View`**（`Workspace`、`Hotseat`、`CellLayout`、`BubbleTextView`、`FolderIcon`、时钟/天气小组件、`DragLayer`）一律返回 `true`！

- **实际后果（极高复现率）**：
  - 用户一旦开启「隐藏桌面分页小圆点」（`hidePageIndicator = true`），桌面上任何执行 `setVisibility(VISIBLE)` 或 `setAlpha(...)` 动画（切屏、从应用返回桌面、亮屏解锁、点击图标、打开编辑模式）的控件全部被强制改写为 `View.INVISIBLE` / `alpha = 0f`，导致**整个 ColorOS 桌面图标、Dock、小组件大面积消失或整屏透明黑屏**。
  - 即使关闭该开关，全局拦截 `View.setVisibility` 和 `View.setAlpha` 仍会在每次动画帧产生巨大额外开销。

- **修复建议**：
  1. **严禁**对 `setVisibility`/`setAlpha` 使用向上攀升的 `findMethodsByName`。改为只 Hook **指示器类自身声明的方法**（如 `onDraw(Canvas)` / `draw(Canvas)`，若类本身重写了 `setVisibility`/`setAlpha` 才用 `findDeclaredMethodsByName`），在 `onDraw` 中于 `cfg.masterEnabled && cfg.hidePageIndicator && trackedIndicators.containsKey(view)` 时直接跳过绘制返回 `null`，彻底零侵入且无需动 `View` 基类！
  2. 若确需保留 `setVisibility`/`setAlpha` 兜底，必须在回调入口**第一时间**执行 `if (!trackedIndicators.containsKey(view)) return@safeHook chain.proceed()`（`O(1)` 身份校验），且 `isDesktopPageIndicator(view)` 必须同时验证：
     - `view` 自身满足 `ColorOsClassMatcher.isPageIndicatorClass(view.javaClass.name, idName)`；
     - 父链中存在 `DragLayer` / `LauncherRootView` / `Workspace` 相关根容器，且**排除任何 `Folder` / `AppWidgetHostView` / `Card` 容器**（避免隐藏桌面卡片或三方小组件内部的 `COUIPageIndicator`）。
  3. 同步修正 `LauncherHookEngine.kt:507`：应忠实保存 `view.visibility` 原值（包括 `View.INVISIBLE`，例如单页桌面时 ColorOS 自动隐藏圆点），避免关闭开关后将单页桌面的圆点强行显示出来。

---

### 1.2 [P1 - High] `L-02`：图标容器祖先启发式在文件夹弹窗、ColorOS 大文件夹、长按菜单与小组件中的多重误判

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/model/ColorOsClassMatcher.kt:73-107, 169-223`
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:339-341, 444-490, 525-542`

- **逐项漏洞拆解**：
  1. **打开的文件夹弹窗与 ColorOS 16 大文件夹（Large Folder）误伤**：
     - `WORKSPACE_OR_HOTSEAT_CONTAINERS`（第 100–107 行）包含了通用布局基类 `"celllayout"`（第 104 行）和 `"shortcutandwidgetcontainer"`（第 105 行）。
     - 在 Launcher3 与 ColorOS `OplusLauncher` 中，**打开的文件夹内部依然使用 `CellLayout` + `ShortcutAndWidgetContainer` 承载 `BubbleTextView`！**
     - 而 `EXCLUDED_ICON_CONTAINERS`（第 80–82 行）仅列举了 `"foldercontent"`、`"folderpagedview"`、`"oplusfolder"`，遗漏了标准 AOSP 父类 `com.android.launcher3.folder.Folder`、以及 ColorOS 16 标志性的 **大文件夹（`LargeFolder` / `BigFolder` / `FolderGridView` / `FolderRecyclerView` / `FolderLayout` / `FolderContainer`）**。
     - 当文件夹容器未命中上述 3 个精确子串时，`isDesktopWorkspaceOrHotseatView` 会因命中 `ShortcutAndWidgetContainer` / `CellLayout` 而返回 **`true`**，导致**文件夹内部应用图标文字被隐藏且被错误缩放**。
  2. **`"oplusfolder"` 反杀桌面 `OplusFolderIcon`，导致桌面文件夹名称无法隐藏**：
     - `FolderIcon` 继承自 `FrameLayout` 而非 `TextView`，其标题由内部子 View `mFolderName: BubbleTextView` 绘制。
     - 在 `LauncherHookEngine.kt:458`，对 `FolderIcon` 本身执行 `if (view is TextView)` 为 `false`，故无法直接隐藏文件夹标题。
     - 当子 View `mFolderName` 走 `isDesktopWorkspaceOrHotseatView(mFolderName)` 时，其直接父节点为 `OplusFolderIcon`；而 `"oplusfoldericon".contains("oplusfolder")` 命中了 `EXCLUDED_ICON_CONTAINERS` 第 82 行，直接返回 **`false`**！
     - 结果：在 ColorOS 上开启「隐藏桌面图标文字」后，**所有普通 App 图标隐藏了名字，但所有桌面文件夹依然显示文字标签**，视觉割裂。
  3. **AOSP / 非 `OplusFolder` 命名的 `FolderIcon` 发生二次叠加缩放（`scale²`）**：
     - 若文件夹图标类名为 `FolderIcon`（不含 `"oplusfolder"`），`FolderIcon` 自身走 `ViewRole.FOLDER_ICON` 被缩放到 `1.15f`（第 339–341、486–487 行）；同时其内部 `mFolderName`（`BubbleTextView`）走 `ViewRole.BUBBLE_ICON` 且祖先未排除，又被缩放 `1.15f`，最终叠加为 `1.15 × 1.15 = 1.3225x` 溢出裁剪。
  4. **小组件面板、长按菜单、应用抽屉与负一屏遗漏关键词**：
     - `EXCLUDED_ICON_CONTAINERS`（第 85–90 行）只排除了复数 `"widgets"` 和 5 个特定复合词，未排除单数 `"widget"`（如 `OplusWidgetContainer`、`WidgetPreviewLayout`、`CardPicker`、`AppCard`）。
     - ColorOS 16 图标长按快捷菜单常用 `OplusIconMenu` / `ShortcutMenu` / `OptionMenu`，`EXCLUDED_ICON_CONTAINERS` 缺少 `"menu"`、`"shortcutmenu"`、`"actionbar"`。
     - ColorOS 抽屉与全局搜索/小布建议可能使用 `AppList` / `AppCenter` / `Shelf` / `MinusOne` / `GlobalSearch` / `SmartAssistant` / `Breeno`，建议补全排除词。

- **修复建议**：
  1. **严格区分「桌面上的 `FolderIcon` 自身标题」与「文件夹展开内容/大文件夹内部图标」**：
     - 仅在 `view` 是 `FolderIcon` 的直接标题子节点（如 `view.id` 为 `folder_icon_name` 或反射读取父 `FolderIcon.mFolderName === view`）时，允许隐藏其文字但**禁止再次修改其 `scaleX/Y`**（缩放统一由 `FolderIcon` 容器承担）。
     - 其余任何祖先包含 `folder`（含 `Folder`、`FolderPagedView`、`LargeFolder`、`BigFolder`、`FolderGrid`、`FolderContent`、`OplusFolder`）的图标一律排除！
  2. **收敛正向判定**：不要仅凭 `CellLayout` / `ShortcutAndWidgetContainer` 就返回 `true`，应要求祖先链中明确出现 **`Workspace`** 或 **`Hotseat`**（且在到达 `Workspace`/`Hotseat` 之前未遇到任何排除容器）。
  3. 在 `EXCLUDED_ICON_CONTAINERS` 补充：`"folder"`（按上述规则排除 `mFolderName` 特例）、`"largefolder"`、`"bigfolder"`、`"menu"`、`"widget"`（注意避免误伤 `ShortcutAndWidgetContainer`！应精确判定 `simple != "shortcutandwidgetcontainer" && simple.contains("widget")`）、`"applist"`、`"appcenter"`、`"shelf"`、`"minusone"`、`"breeno"`、`"cardpicker"`、`"editmode"`。

---

### 1.3 [P1 - High] `L-03`：`Hotseat` / Dock 启发式误匹配与嵌套双胶囊叠加风险

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/model/ColorOsClassMatcher.kt:9-50, 126-164`
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:350-412`

- **问题分析**：
  1. **排除词覆盖不足导致误伤非主屏 Dock**：
     - `isHotseatOrDockClass` 第 140–146 行匹配任意含 `"hotseat"` 或结尾为 `"dock"` 的类。
     - `HOTSEAT_EXCLUSION_TOKENS`（第 9–50 行）缺少：`"edit"`（桌面编辑态 Dock 预览）、`"drawer"` / `"allapps"`（抽屉底部栏）、`"recents"` / `"overview"` / `"quickstep"`（多任务底部 Dock）、`"floating"` / `"freeform"` / `"split"` / `"side"` / `"mini"` / `"smart"`（ColorOS 自由浮窗 / 侧边栏浮窗 Dock）、`"blur"` / `"mask"` / `"shadow"` / `"bg"` / `"background"` / `"overlay"` / `"guide"` / `"tip"` / `"card"`。
  2. **父子嵌套重复挂胶囊（双层毛玻璃重叠）**：
     - 若 ColorOS 16 布局中存在外层容器 `id/hotseat_container` 包裹内层 `OplusHotseat`（`id/hotseat`），两者同时通过 `isHotseatOrDockClass` 且均为 `ViewGroup`，`trackedDocks` 会**同时追踪父与子并绘制两层 `GlassDockDrawable`**，导致透明度叠乘、双阴影与双边框重影。
     - `trackAndStyleDock` 未校验祖先或子节点是否已在 `trackedDocks` 中，也未校验 `view` 的祖先是否在排除容器内（如抽屉/多任务/编辑页）。
  3. **`classifyView` 缓存命中分支遗漏 `view is ViewGroup` 校验**：
     - `LauncherHookEngine.kt:356-360`：首次命中非 `ViewGroup` 控件（如某个 `View` 恰好带 `id/hotseat`）时，第 367 行因 `view is ViewGroup` 为 `false` 返回 `ViewRole.NONE` 并写入 `classRoleCache`；第二次同类型视图进入第 358 行缓存分支时，未检查 `view is ViewGroup` 即直接返回 `ViewRole.HOTSEAT`（尽管 `trackAndStyleDock:387` 做了防御，但分类结果自相矛盾且提前触发了 `ensureAppConfigObserver`）。

- **修复建议**：
  1. 扩充 `HOTSEAT_EXCLUSION_TOKENS`，加入上述编辑态、多任务、抽屉、自由浮窗、模糊遮罩等排除词。
  2. 在 `trackAndStyleDock` 中增加**拓扑去重与宿主合法性校验**：
     - 校验 `view` 祖先不在 `EXCLUDED_ICON_CONTAINERS` 内；
     - 优先锁定最内层包含图标子项的真实 `Hotseat`（若 `trackedDocks` 中已有该 `view` 的祖先，则移除外层恢复其原背景，仅保留内层；若已有子节点则跳过外层）；
     - 校验几何合理性（位于屏幕下半区、宽大于高、至少为非空布局容器）。
  3. 在 `classifyView:358` 补齐 `view is ViewGroup && ColorOsClassMatcher.isHotseatOrDockClass(cls.name, idName)`。

---

### 1.4 [P1 - High] `L-04`：`BubbleTextView` 原始文字色毒化、Hotseat 误显文字与图标缩放动画冲突

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:251-288, 444-501`

- **问题分析**：
  1. **冷启动开启“隐藏文字”后，关闭开关文字永久消失**：
     - 当 `hideDesktopIconLabels = true` 重启桌面时，Launcher 绑定图标先调用 `setTextVisibility(true)` -> Hook（第 253–265 行）将其改写为 `setTextVisibility(false)` -> Launcher 内部将 `TextView` 文字颜色置为透明（`Color.TRANSPARENT` 或 `alpha=0`）。
     - 随后视图 `onAttachedToWindow` 触发 `trackAndStyleIcon`（第 448 行），此时记录的 `origColors = view.textColors` **已经是透明色**！
     - 当用户之后关闭「隐藏桌面图标文字」或关闭「模块总开关」时，第 470 行恢复的 `originalTextColors` 仍是透明色，桌面文字**永远无法恢复**，只能强停桌面。
  2. **壁纸/日夜切换后恢复陈旧文字色**：
     - 用户隐藏文字期间更换明/暗壁纸，Launcher 会调用 `setTextColor(新对比色)`，但 `LauncherHookEngine` 从未更新 `tracked.originalTextColors`，关闭隐藏后文字会恢复成旧壁纸的错误反差色。
  3. **关闭“隐藏桌面图标文字”反致 Hotseat Dock 图标长出标签**：
     - ColorOS 16 / Launcher3 默认在 Hotseat 底部 Dock 隐藏图标名称（即系统原本调用了 `setTextVisibility(false)`）。
     - 用户先开启再关闭 `hideDesktopIconLabels` 时，第 472 行对所有 `trackedIcons`（含 Hotseat 图标）无差别调用 `invokeTextVisibilityIfPresent(view, true)`，**把 Hotseat 原本隐藏的图标文字强行显示出来**，撑爆 Dock 胶囊高度！
  4. **图标缩放基准值受进场/按压动画污染**：
     - 第 449–450 行 `if (view.scaleX in 0.5f..1.5f) view.scaleX else 1.0f`：若图标在应用返回缩放、拖拽落位或弹窗弹簧动画中途（如 `scaleX = 0.72f`）被首次追踪，`origSX` 将永久定格为 `0.72f`，即使设置缩放 `100%` 图标也会异常缩水。且 `115%` 放大未处理父 `CellLayout` 的 `clipChildren` 裁切角标问题。

- **修复建议**：
  1. 维护每个图标独立的「系统期望可见性（`systemWantedTextVisible`）」与「系统最新非透明文字色（`latestSystemTextColors`）」：
     - 在 `setTextVisibility(boolean)` Hook 中始终记录系统传入的原始 `visible` 值；关闭隐藏时按 `systemWantedTextVisible` 恢复，绝不对原本隐藏的 Hotseat 图标传入 `true`。
     - 在 `setTextColor` Hook 中，若非本模块触发（使用 `ThreadLocal<Boolean>` 标识或 `Invoker.Type.ORIGIN`）且颜色 alpha > 0，持续更新 `latestSystemTextColors`。
  2. 图标缩放基准值应恒定以 `1.0f` 为基准（或在配置 `desktopIconScalePercent == 100` 时仅在曾修改过缩放的视图上恢复 `1.0f`，绝不覆写正在进行的系统缩放动画）。

---

### 1.5 [P2 - Medium] `L-05`：`GlassDockDrawable` 渲染瑕疵与 ColorOS 16 几何适配风险

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/graphics/GlassDockDrawable.kt:47-52, 112-290`

- **逐项缺陷**：
  1. **实心阴影穿透半透明毛玻璃致胶囊“发灰显脏”（第 47–52, 158–173, 271–274 行）**：
     - `shadowPaintOuter` 和 `shadowPaintInner` 使用 `Paint.Style.FILL` 铺满整个 `pillRect` 下方区域，而在半透明玻璃本体（尤其亮色 `iOS 灵动白雾` 或低浓度 `极简细框 18%`）后方叠加两层实心黑色矩形，会让黑灰阴影直接透过玻璃本体显现，整体偏灰浑浊。
     - **修复**：在绘制两层阴影前执行 `canvas.save()` + `canvas.clipOutPath(pillPath)`（API 26+，本项目 `minSdk = 28` 完全支持），确保阴影**仅渲染在胶囊外轮廓边缘**。
  2. **`setAlpha(int)` 遗漏阴影与顶部高光（第 287–290 行）**：
     - 仅设置 `bodyDrawable.alpha = alpha`，未按比例缩放 `shadowPaintOuter`/`shadowPaintInner`/`specularPaint`。当 ColorOS 在进入抽屉、多任务或锁屏渐隐动画时调节 `Hotseat.background.alpha -> 0`，玻璃本体消失但黑色阴影和白色高光带仍悬空残留！
  3. **`updateSpecularShader()` 缓存键缺失 `top` 坐标（第 251–265 行）**：
     - 仅比较 `specularShaderBoundsHeight == h`；当用户调节「底部留白间距」或导航栏高度变化导致胶囊上下平移但高度不变时，`LinearGradient` 的起止 `y` 坐标停留在旧位置，高光带错位或消失。应同时缓存 `specularRect.top` 与 `specularRect.bottom`（及 `lastSpecularColor`）。
  4. **`findContentVerticalRange` 在手势栏 Padding 与内置搜索栏下的几何误判（第 221–249 行）**：
     - 第 230 行 `child.height >= (rootHeight * 0.85f)`：在 OnePlus Ace 5 Pro 全屏手势模式下，`Hotseat` 底部通常包含 `24–44dp` 的导航手势 `paddingBottom`，`ShortcutAndWidgetContainer` 高度常仅占 `Hotseat` 总高的 `65%–78%`（低于 `0.85f`），导致不会下钻到图标层；此外若 ColorOS `Hotseat` 内包含桌面搜索胶囊（`search_bar` / `qsb`），第 225–242 行会将其一并算入垂直包络，导致 Dock 胶囊异常拉高罩住搜索框。
     - **修复**：对 `ShortcutAndWidgetContainer` 按类名显式下钻而非依赖 `0.85f` 比例阈值，并显式跳过类名/ID 含 `search`/`qsb`/`indicator`/`dot` 的子视图。
  5. **`margin = 0` 时阴影被宿主 View 边界硬切（第 121–122, 158–165 行）**：
     - `GlassStyleCalculator` 允许 `horizontalMarginDp = 0`、`bottomMarginDp = 0`，此时 `shadowRectOuter` 超出 `bounds` 被 `Hotseat` 裁剪出生硬直角边。应在启用阴影时保证最小内缩留白或对 `shadowRectOuter` 做 `bounds` 内夹紧。

---

### 1.6 [P2 - Medium] `L-06`：全局 Hook `View.onAttachedToWindow` 导致抽屉/搜索/小组件列表滑动掉帧

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:140-150, 350-362`

- **问题分析**：
  - Hook `android.view.View.onAttachedToWindow` 会拦截 Launcher 进程内**所有视图**（应用抽屉 `RecyclerView`、全局搜索联想项、小组件商店、所有桌面小组件 `RemoteViews`）。
  - 对于占 99% 的普通视图（`TextView`、`ImageView`、`LinearLayout`、`FrameLayout`），即使 `classRoleCache[cls] == ViewRole.NONE`，只要 `view.id != View.NO_ID`，第 357 行**每次 attach 都会执行 `view.resources.getResourceEntryName(view.id)`**（跨 JNI 查资源表 + 字符串小写化 + 多次匹配）。在 120Hz 快速滑动应用抽屉时，单帧即可触发数十次冗余资源表查找。

- **修复建议**：
  - 将资源 ID 按 `Int`（`view.id`）建立 `ConcurrentHashMap<Int, ViewRole>` 缓存（同一资源 ID 名称永不变化），命中缓存只需一次整数哈希查找，零 JNI 调用、零字符串分配；
  - 对明显不可能是 Dock/指示器的 `View` 子类（如 `TextView`、`ImageView`、`Button`、`ProgressBar`）在缓存命中 `NONE` 时直接跳过 `HOTSEAT` ID 检查。

---

## 二、专项审计 2：不重启桌面下的日夜模式（`UI_MODE_NIGHT_MASK`）实时切换

### 2.1 [P1 - High] `D-01`：`resolveDarkMode` 优先级倒置导致日夜态陈旧毒化

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:113-114, 186, 569-583, 591`

- **问题分析**：
  ```kotlin
  private fun resolveDarkMode(context: Context?): Boolean {
      val ctxDark = ReflectionUtil.isDarkMode(context)
      return lastKnownDarkMode ?: ctxDark
  }
  ```
  - 该实现将进程级静态缓存 `lastKnownDarkMode` 的优先级置于 `view.context.resources.configuration`（`ctxDark`）之上！
  - **故障场景 1（Activity 重建竞态）**：若 ColorOS 16 在深色模式切换或主题切换时重建 `Launcher` Activity（新 `Hotseat` 的 `view.context` 已是新 `uiMode`），而 `Application.ComponentCallbacks.onConfigurationChanged` 晚于 `Hotseat.onAttachedToWindow` 到达或未命中更新，`resolveDarkMode` 会无视新的 `ctxDark`，强行使用旧的 `lastKnownDarkMode` 渲染错误主题的胶囊！
  - **故障场景 2（Application 与 Activity 配置偏差）**：在 ColorOS 多窗口、虚拟屏、副屏或应用独立暗色模式覆盖场景下，`Application.ComponentCallbacks` 上报的 `uiMode` 可能与 `Hotseat` 宿主 `Activity` 的 `uiMode` 不一致，却覆盖了全局 `lastKnownDarkMode`，反向污染正确主题。
  - **故障场景 3（冗余全量刷新）**：若 `Launcher.onCreate` 未命中（见 `D-02`），`lastKnownDarkMode` 长期为 `null`，首次发生无关配置变化（如屏幕旋转、字体、键盘、分屏）时 `prev == null` 会误判为日夜切换，触发所有已追踪视图全量重建。

- **修复建议**：
  1. `resolveDarkMode(context)` 应**以 `view.context` 的实时 `Configuration.UI_MODE_NIGHT_MASK` 为第一真源**：
     ```kotlin
     private fun resolveDarkMode(context: Context?, overrideDark: Boolean? = null): Boolean {
         if (overrideDark != null) return overrideDark
         if (context != null) return ReflectionUtil.isDarkMode(context)
         return lastKnownDarkMode ?: false
     }
     ```
  2. 每个 `TrackedDock` 独立记录自身的 `lastAppliedDarkMode: Boolean`，在 `handleConfigurationChanged` 中将事件自带的 `darkNow` 显式透传给 `applyDockStyle`，同时监听 `Hotseat.onConfigurationChanged` 仅在 `tracked.lastAppliedDarkMode != darkNow` 时触发重绘，实现**精准增量切换**。

---

### 2.2 [P1 - High] `D-02`：Launcher 类候选遗漏 + `findDeclaredMethodsByName` 漏钩继承回调 + 全局 `View.dispatchConfigurationChanged` 开销

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:53-58, 152-207`

- **问题分析**：
  1. `LAUNCHER_CLASS_CANDIDATES`（第 53–58 行）仅包含 4 个类名，缺少 Android 14–16 / ColorOS 16 中实际承载 Launcher Activity 的 **`com.android.launcher3.uioverrides.QuickstepLauncher`**、**`com.android.launcher.OplusLauncher`** 与基类 **`com.android.launcher3.StatefulActivity`** / **`com.android.launcher3.BaseActivity`**。
  2. 第 179、194 行使用 `findDeclaredMethodsByName`，若 `OplusLauncher` 未亲自重写 `onConfigurationChanged`（由父类 `StatefulActivity`/`Launcher` 处理），将完全漏钩！
  3. 作为补偿，第 152–171 行直接 Hook 了 **`android.view.View.dispatchConfigurationChanged(Configuration)`**。每次系统配置微调（如软键盘弹起、窗口尺寸微变、外接设备、通知栏展开），Launcher 整棵 View 树成百上千个节点都会依次进入该 Hook 并执行同步 Map 查找。

- **修复建议**：
  1. 取消全局 Hook `View.dispatchConfigurationChanged`；改为依托 **`Application.registerComponentCallbacks`**（对进程级 `uiMode` 变更已具备官方标准回调保障）+ **Hook 精确命中的 `Hotseat` 子类 / `Activity.onConfigurationChanged`**（仅在 `thisObject` 属于 Launcher Activity 时处理）。
  2. `LAUNCHER_CLASS_CANDIDATES` 补充 `com.android.launcher3.uioverrides.QuickstepLauncher`、`com.android.launcher.OplusLauncher`；并在首次追踪到 `Hotseat` 时，通过 `view.context` 提取真实 `Activity` 类动态确认（无需盲猜类名）。

---

### 2.3 [P1 - High] `D-03`：SystemUI `installShadeWindowHooks` 沿父类攀升劫持全局 `View` 污染日夜态

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/SystemUiHookEngine.kt:208-241`
  - `app/src/main/java/io/github/glassdock/xposed/ReflectionUtil.kt:50-72`

- **问题分析**：
  - 第 213 行与第 224 行对 `NotificationShadeWindowView` 调用了 `ReflectionUtil.findMethodsByName(cls, "onAttachedToWindow")` 和 `ReflectionUtil.findMethodsByName(cls, "onConfigurationChanged")`。
  - 在 AOSP Android 15/16 中，`NotificationShadeWindowView`（继承自 `FrameLayout` -> `ViewGroup` -> `View`）**通常不重写 `onConfigurationChanged(Configuration)`**（部分版本也不重写 `onAttachedToWindow()`）。
  - 与 `L-01` 同源，`findMethodsByName` 会攀升至 **`android.view.View.onConfigurationChanged` / `View.onAttachedToWindow`**，导致全 SystemUI 所有视图都触发该 Hook！
  - **严重副作用**：ColorOS 16 SystemUI 中存在大量**局部强暗色或强亮色 `ContextThemeWrapper` 视图**（如锁屏时钟、控制中心深色面板、音量条、AOD、状态栏反色图标）。这些视图每次 attach 或配置变动都会改写全局 `lastKnownDarkMode`，导致**亮色模式下通知卡片玻璃微边框错误变成暗色边框（或反之）**，且引发不必要的 `applyConfigLive` 全量重绘。

- **修复建议**：
  1. 在 `SystemUiHookEngine` 中通过 `ConfigurationController`（`com.android.systemui.statusbar.policy.ConfigurationControllerImpl`）或 `Application.registerComponentCallbacks` 监听系统级日夜模式变化；
  2. 若保留 `NotificationShadeWindowView` Hook，必须改用 `findDeclaredMethodsByName`，或在回调入口严格校验 `if (!cls.isInstance(chain.thisObject)) return@safeHook chain.proceed()`；
  3. 绘制通知边框（第 312 行）时直接优先读取 `ReflectionUtil.isDarkMode(bgView.context)`，避免被全局污染的 `lastKnownDarkMode` 覆盖。

---

### 2.4 [P2 - Medium] `D-04`：ColorOS 16 异步换肤覆盖背景与「壁纸明暗 vs 系统日夜」语义偏差

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:414-442, 569-578`
  - `app/src/main/java/io/github/glassdock/ui/MainActivity.kt:501`

- **问题分析**：
  1. ColorOS 16 切换深色模式或主题壁纸时，桌面主题引擎常通过异步任务刷新 `Hotseat` 背景（不必然伴随 `onLayout`）；当前仅在 `onLayout`（第 234 行）做 `ensureDockDrawableAttached`，若系统异步调用 `setBackground(null)`，毛玻璃胶囊会突然消失直到下次布局变更。
  2. `MainActivity.kt:501` 与预览区使用“日间壁纸 / 深色壁纸”表述，而 `LauncherHookEngine` 仅依据 `Configuration.UI_MODE_NIGHT_MASK`（系统深浅模式）。当用户“日间系统模式 + 深色壁纸”时，Dock 仍显示亮白雾效果。

- **修复建议**：
  1. 针对已匹配的 `Hotseat` 实例，在配置变更后延迟补检一次（或对 `Hotseat` 自身监听 `setBackgroundDrawable` 拦截非本模块覆盖，同时确保关闭模块时能干净放行恢复 `originalBackground`）。
  2. 明确在 UI 提示文案中统一为“亮色模式 / 深色模式（跟随系统日夜）”，或在后续版本中可选接入 ColorOS / Android `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)` 的 `HINT_SUPPORTS_DARK_TEXT` 实现真正的壁纸明暗自适应。

---

## 三、专项审计 3：SystemUI `ScrimController` 的 AOD / OFF / PULSING / DREAMING 黑屏保护

> **OLED 安全红线**：OnePlus Ace 5 Pro 采用 LTPO AMOLED 屏幕，在 `AOD`（息屏显示）、`OFF`（灭屏）、`PULSING`（息屏通知唤醒）、`DREAMING`（屏保）以及屏下指纹/屏幕遮黑过渡态中，背景黑幕必须严格保持 **`alpha == 1.0f`（纯黑 `#FF000000`）**，像素完全熄灭。任何将 `1.0f` 缩放为 `0.78f` 或 `0.30f` 的漏洞都会直接导致整屏发光泛灰、锁屏壁纸透底、功耗飙升与烧屏隐患。

### 3.1 [P0 - Blocker] `S-01`：`isDimAdjustableScrimState(null)` Fail-Open 放行 + 主分支漏掉 `origAlpha < 0.96f` 熔断

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/model/ColorOsClassMatcher.kt:274-277`
  - `app/src/main/java/io/github/glassdock/xposed/SystemUiHookEngine.kt:243-263`

- **故障链逐行还原**：
  1. 看 `ColorOsClassMatcher.kt:274-277`：
     ```kotlin
     fun isDimAdjustableScrimState(stateName: String?): Boolean {
         if (stateName.isNullOrBlank()) return true   // <-- 致命 Fail-Open！
         return stateName.uppercase() !in NON_DIMMABLE_SCRIM_STATES
     }
     ```
     当反射读取 `ScrimController.mState` 失败返回 `null`（例如 ColorOS 16 重构字段名、Kotlin 委托属性改名或 `OplusScrimController` 扩展分离）时，安全检查**直接放行返回 `true`**！
  2. 再看 `SystemUiHookEngine.kt:252-263`：
     ```kotlin
     if (scrimBehind != null || notifScrim != null) {
         if (scrimView === scrimInFront) return false
         return scrimView === scrimBehind || scrimView === notifScrim  // <-- 无 origAlpha 上限检查！
     }
     // Conservative fallback if OEM renamed fields: never scale full-opaque 1.0f screen-off curtains
     return origAlpha < 0.96f
     ```
     作者虽然在注释中意识到“绝不能缩放 `1.0f` 全黑灭屏遮罩”，却**只把 `origAlpha < 0.96f` 写在了 `mScrimBehind == null` 的兜底分支里**！只要 `mScrimBehind` 字段存在（AOSP 与 ColorOS 16 中大概率存在），代码在第 258 行就直接 `return true`，**完全绕过了 `origAlpha < 0.96f` 熔断保护**！
  3. **结合 OnePlus Ace 5 Pro 屏下指纹 AOD 机制的致命后果**：
     - 在 ColorOS 16 息屏显示（AOD）下，为了露出 AOD 时钟与屏下指纹图标，系统常常将 `mScrimInFront` 设为 `0f`，而依赖 **`mScrimBehind` 保持 `alpha = 1.0f` 纯黑**来彻底遮盖底层壁纸与锁屏界面。
     - 一旦 `mState` 读取为 `null`（Fail-Open），或在灭屏/亮屏/AOD 切换瞬间 `mState` 尚未切换到 `AOD` 而 `mScrimBehind` 已被驱动到 `1.0f`，第 258 行就会把 `mScrimBehind` 的 `1.0f` 缩放为默认的 `0.78f`（用户拉低滑块甚至可达 `0.30f`），**直接造成 OLED 息屏全屏泛灰并露出底层壁纸**！

---

### 3.2 [P0 - Blocker] `S-02`：黑名单不完整（遗漏 Android 15/16 新态与灭屏硬件标志）

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/model/ColorOsClassMatcher.kt:109-115`
  - `app/src/main/java/io/github/glassdock/xposed/SystemUiHookEngine.kt:243-251`

- **问题分析**：
  1. `NON_DIMMABLE_SCRIM_STATES` 仅包含 `OFF`, `AOD`, `PULSING`, `DREAMING`, `UNINITIALIZED` 5 项。
  2. 对照 **AOSP Android 15/16 `ScrimState.java`** 与 ColorOS 16，以下不应减淡的遮罩状态全部被黑名单漏放：
     - **`GLANCEABLE_HUB`** / **`GLANCEABLE_HUB_OVER_DREAM`**（Android 15/16 息屏/屏保 Hub 模式）
     - **`BOUNCER`** / **`BOUNCER_SCRIMMED`** / **`AUTH_SCRIMMED`** / **`AUTH_SCRIMMED_SHADE`**（密码/生物识别验证暗幕：减淡至 30% 会使亮色壁纸严重干扰数字密码盘可读性）
     - **`BRIGHTNESS_MIRROR`**（亮度调节透明镜像态）
     - **`KEYGUARD`**（未下拉通知栏时的普通锁屏态、以及锁屏向 AOD/OFF 过渡时的渐黑阶段！）
     - ColorOS 可能自定义的 `DOZE` / `DOZING` / `SCREEN_OFF` / `OPLUS_AOD` 等枚举项。
  3. 未检查 `ScrimController` 内部关键硬件与遮黑状态字段：
     - `mScreenOn`（灭屏瞬间 `mScreenOn == false`）
     - `mBlankScreen`（屏幕遮黑保护，例如通话距离传感器熄屏、AOD 切换防闪屏黑幕）
     - `mWakeLockScreenSensorActive`
     - `mRawPanelExpansionFraction` / `mPanelExpansionFraction`（仅当用户**真正下拉通知栏/控制中心** `expansion > 0.01f` 时，才属于“下拉面板背景暗化”的合法作用域！）
  4. **单测反向固化了错误设计**：`ColorOsClassMatcherTest.kt:89-90` 明确断言 `KEYGUARD` 和 `BOUNCER` 返回 `true`，建议随白名单改造一并更新。

---

### 3.3 [P1 - High] `S-03`：`updateScrimColor` 仅改入参引发 120Hz 动画循环抖动、无缓存反射与 ColorOS 16 实时模糊盲区

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/SystemUiHookEngine.kt:172-205, 247-255, 346-352`

- **问题分析**：
  1. **状态失步与重复动画风险**：
     - `ScrimController.setScrimAlpha()` 会比较目标 `alpha`（例如 `mBehindAlpha = 0.80f`）与 `scrim.getViewAlpha()`（被 Hook 改写为 `0.624f`）。
     - 二者持续不相等会导致 `ScrimController` 在每次 `updateScrims()` 时反复认为遮罩未达目标，进而重复触发 `startScrimAnimation` / `updateScrimColor`，造成下拉过程掉帧或松手后闪烁回弹。
  2. **120Hz 下拉手势期间每秒 1,000+ 次无缓存反射**：
     - 每次 `updateScrimColor` 调用都执行 4 次 `ReflectionUtil.getFieldValue`（`mState`, `mScrimBehind`, `mNotificationsScrim`, `mScrimInFront`），每次都无缓存反射查表。
  3. **ColorOS 16 控制中心适配盲区**：
     - ColorOS 16 通知与控制中心（分体/合并）大量通过 `OplusScrimControllerEx`（扩展组合对象，而非继承子类）及 `SurfaceControl` / `BackgroundBlur` 控制面板暗化与模糊；且 `applyConfigLive`（第 349–350 行）调用 `scheduleUpdate()` 在目标 `mBehindAlpha` 未变时可能被 `ScrimController` 内部短路，无法立即生效。

- **修复建议（OLED 零泛灰 Fail-Closed 方案）**：
  1. **将黑名单彻底改为严格白名单（Allowlist）+ Fail-Closed**：
     ```kotlin
     private val DIM_ADJUSTABLE_SCRIM_STATES = setOf("UNLOCKED", "SHADE_LOCKED")

     fun isDimAdjustableScrimState(stateName: String?): Boolean {
         if (stateName.isNullOrBlank()) return false // 严格 Fail-Closed！
         return stateName.uppercase() in DIM_ADJUSTABLE_SCRIM_STATES
     }
     ```
  2. **在 `shouldScaleScrim` 中施加 5 重硬熔断（缺一不可）**：
     - ① `origAlpha <= 0.01f || origAlpha >= 0.95f` 一律返回 `false`（**绝对禁止缩放任何接近 `1.0f` 的全黑遮罩**，无论 `mScrimBehind` 是否找到！）；
     - ② `mState` 必须严格命中白名单（`UNLOCKED` 或 `SHADE_LOCKED`），为空/异常一律 `false`；
     - ③ 反射校验 `mBlankScreen != true` 且 `mScreenOn != false`（同时可用 `PowerManager.isInteractive` 兜底，非交互态一律 `false`）；
     - ④ 当 `mState == UNLOCKED` 时，校验通知栏/控制中心展开度 `mRawPanelExpansionFraction > 0.02f`（或 `mPanelExpansionFraction > 0.02f`），确保仅在下拉面板时生效，不影响桌面/应用内其它黑幕；
     - ⑤ 严禁动 `mScrimInFront`（仅限 `mScrimBehind` 与 `mNotificationsScrim`），且如 `tint == Color.BLACK && origAlpha >= 0.92f` 强制放行原值。
  3. 缓存 `ScrimController` 的 `Field` 引用；若需从根源避免动画失步，优先在 `ScrimController.updateScrims()` / `setScrimAlpha()` 计算目标 alpha 处缩放（或记录目标值），而非仅篡改帧中插值。

---

## 四、专项审计 4：`NotificationBackgroundView` 透玻与边框安全性（展开/分组通知 & 媒体卡片）

### 4.1 [P0 - Blocker] `N-01`：无条件覆写 `mBackgroundDimmed` 与分组子行背景 alpha，且未豁免悬浮横幅（Heads-Up）

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/SystemUiHookEngine.kt:265-294`

- **问题分析**：
  1. **`mBackgroundDimmed` 原本应为 `alpha = 0f`，被强行拉亮至 `0.88f` / `1.0f`**：
     - 在 AOSP / ColorOS `ActivatableNotificationView` 中，`mBackgroundNormal` 是正常卡片底图，而 `mBackgroundDimmed` 是锁屏暗化/双击激活专用叠层，**常态下其 `alpha == 0f`（全透明）或 `INVISIBLE`**。
     - `applyRowBackgroundAlpha`（第 273–276 行）将 `bgDimmed` 加入追踪并直接执行 `bgDimmed.alpha = alpha`（默认 `0.88f`；甚至用户关闭模块总开关时 `resolveNotificationCardAlpha` 返回 `1.0f`，将其强设为 `1.0f`！）。
     - 结果：两层背景同时半透叠加，暗化底色泄漏到正常通知卡片上，产生发灰双层重影；关闭开关后仍残留异常暗化层。
  2. **分组/折叠通知（Grouped Notifications）双层重影叠色**：
     - 当多条通知聚合为一个通知组（`ExpandableNotificationRow.isSummaryWithChildren()` + 内部 `NotificationChildrenContainer` 中的子 `ExpandableNotificationRow`）时，子行在折叠态或部分展开态下，系统会将子行 `mBackgroundNormal` 设为 `alpha = 0f` 或隐藏，由父卡片统一绘制外框。
     - `applyNotificationBgStyle`（第 288–294 行）完全无视 `bgView.alpha == 0f`、`bgView.visibility != View.VISIBLE` 及父行 `isChildInGroup()` 状态，强行将所有子行 `mBackgroundNormal.alpha` 置为 `0.88f`，导致分组通知内部叠加出多层深色色块，完全破坏半透明通透感。
  3. **悬浮横幅通知（Heads-Up）透底不可读**：
     - 处于 Heads-Up 弹出状态的 `ExpandableNotificationRow`（`isPinned() == true` 或 `isHeadsUp() == true`）直接浮于微信、浏览器、游戏等高对比度前景画面之上。若将其背景降到 `60%–75%` 透明，底层文字与按钮直接穿透通知栏，严重破坏可读性。

- **修复建议**：
  1. **彻底停止修改 `mBackgroundDimmed.alpha`**（仅作用于 `mBackgroundNormal`，且不要通过 `View.alpha` 暴力覆写，见 `N-03`）。
  2. 在 `applyNotificationBgStyle` 与 `drawNotificationGlassRimIfEnabled` 中，向上回溯所属 `ExpandableNotificationRow`（通常即 `bgView.parent`），增加状态过滤：
     - 跳过 `isChildInGroup() == true` 且背景被系统隐藏/全透明的子行（或当 `isChildInGroup()` 且组处于折叠态时直接跳过）；
     - 跳过 `isPinned() == true` / `isHeadsUp() == true` 的悬浮横幅通知（或在设置页提供独立开关，默认豁免）；
     - 跳过 `bgView.visibility != View.VISIBLE` 或系统原始 `alpha < 0.05f` 的视图。

---

### 4.2 [P1 - High] `N-02`：`drawNotificationGlassRimIfEnabled` 字段名错误引发 120Hz 异常风暴 + 4 项边框渲染故障

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/SystemUiHookEngine.kt:296-332`
  - `app/src/main/java/io/github/glassdock/xposed/ReflectionUtil.kt:21-33`

- **逐行缺陷剖析**：
  1. **字段名错误（`mRadius` vs `mCornerRadii`）+ 120Hz 严重性能灾难（第 320–325 行）**：
     - AOSP Android 14–16 `NotificationBackgroundView.java` 中定义的是 `private final float[] mCornerRadii = new float[8];`，**并不存在 `mRadius` 字段**！
     - 因为 `ReflectionUtil.findField`（第 21–33 行）没有任何缓存（尤其是负缓存），每张通知卡片每次 `onDraw` 都会沿 `OplusNotificationBackgroundView -> NotificationBackgroundView -> View` 连续抛出并捕获 **3 次 `NoSuchFieldException`**！
     - 按 OnePlus Ace 5 Pro 120Hz 屏幕同时显示 10 张通知计算，仅滚动通知栏就会在 SystemUI 主线程**每秒抛出 3,600+ 个异常对象**（构造栈帧开销极大），直接引发明显掉帧与 GC 卡顿！
  2. **分组/可展开通知切角穿帮（第 321–331 行）**：
     - 展开的分组通知中，首项为「上大圆角 + 下小圆角」、中间项为「四角极小圆角或直角（`0dp`）」、尾项为「上小圆角 + 下大圆角」。
     - 当前代码既因 `mRadius` 查不到而恒定使用 `20dp` 等圆角，又在第 321 行写了 `radiusArr[0] > 0f`（即使字段名改对了，也会把 `0f` 直角强行替换成 `20dp`！），再统一调用 `canvas.drawRoundRect(rimRect, clampedRadius, clampedRadius, rimPaint)`，导致分组通知卡片四角边框严重越界切角。
  3. **折叠/隐藏卡片画出全高幽灵边框（第 303–305 行）**：
     ```kotlin
     val actualHeight = (ReflectionUtil.getFieldValue(bgView, "mActualHeight") as? Int)
         ?.takeIf { it > 8 }
         ?: bgView.height
     ```
     当通知处于折叠态、进入底部 Shelf 折叠栏或收起动画末尾时，`mActualHeight` 合法地收缩至 `0..8px`；`.takeIf { it > 8 }` 误将其判为无效并**回退到完整未裁剪的 `bgView.height`**，在空区域上画出巨大的全高幽灵矩形边框！
  4. **忽略 `mBackground == null`、`mDrawableAlpha`、`mBackgroundTop` 与 `mBackgroundDimmed` 双重描边**：
     - `NotificationBackgroundView.onDraw` 仅在 `mBackground != null` 时才绘制卡片；若某行 `mBackground == null`（如无背景分区/占位行），Hook 依然照画一个空边框。
     - 系统淡出/滑动移除通知时常通过 `mDrawableAlpha`（`0..255`）而非 `View.alpha` 渐隐卡片，而 `rimPaint` 未乘以 `mDrawableAlpha / 255f`，导致卡片消失后残留 1dp 亮边。
     - 同样未叠加 `mBackgroundTop` 偏移，且同时在 `mBackgroundNormal` 和 `mBackgroundDimmed` 的 `onDraw` 上重复画两遍边框。

- **修复建议**：
  1. 在 `ReflectionUtil` 中为 `Field` 增加带负缓存（Sentinel）的 `ConcurrentHashMap`；
  2. 依次探测 `mCornerRadii`（优先）和 `mRadius`（兼容旧 OEM），使用可复用的 `Path` + `path.addRoundRect(rimRect, cornerRadii8, Path.Direction.CW)` 完整保留上/下独立圆角（包含 `0f` 直角）；
  3. 仅对 `mBackgroundNormal`（排除 `mBackgroundDimmed`）绘制边框；
  4. 当 `mBackground == null`、或读取到 `mActualHeight != null && mActualHeight <= 8`、或 `mDrawableAlpha <= 4` 时直接 `return` 不绘制；并将 `rimPaint.alpha` 按 `mDrawableAlpha / 255f` 等比缩放；
  5. 将 `top` 计算修正为 `max(clipTop, backgroundTop)`，防止分组/堆叠通知顶部错位。

---

### 4.3 [P1 - High] `N-03`：媒体播放卡片、流体云（Live Alerts）与 ColorOS 16 硬件实时模糊兼容性风险

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/SystemUiHookEngine.kt:91-165, 265-294`

- **问题分析**：
  1. **媒体卡片与流体云卡片分类评估**：
     - **QS 独立媒体播放卡片（`MediaCarouselController` / `OplusMediaPanel`）**：独立于 `ExpandableNotificationRow` 体系，不使用 `NotificationBackgroundView`，因此**不会被当前 Hook 误伤**。
     - **通知栏内嵌 `MediaStyle` 通知 / 第三方自定义播放条 / ColorOS 流体云（Live Alerts）实时卡片**：这类卡片依然以 `ExpandableNotificationRow` + `NotificationBackgroundView` 呈现，通常自带专辑封面渐变底图或高饱和状态色。直接降低其背景不透明度至 `60%–88%` 会让壁纸透过封面与播放按钮，显著拉低控件可读性；若该卡片落入第 279–285 行 fallback 分支（直接 `rowView.background.mutate().alpha`），更可能连带污染自定义容器背景。
  2. **ColorOS 16 硬件实时高斯模糊（`BackgroundBlur` / `OplusBlur`）被 `View.setAlpha` 破坏**：
     - OnePlus Ace 5 Pro（骁龙 8 Elite + ColorOS 16）默认开启通知卡片硬件实时模糊。
     - 在 Android 硬件渲染管线（HWUI / RenderThread）中，对承载 `BackgroundBlurDrawable` 或 `OplusBlur` 的 `NotificationBackgroundView` 直接调用 `bgView.alpha = 0.88f`（`0 < alpha < 1`）可能触发离屏硬件缓冲层（Offscreen Layer / `saveLayerAlpha`），从而**截断或禁用 Backdrop Blur 实时采样**，表现为通知卡片原有高级毛玻璃退化为廉价平涂半透明色块，或在滑动时周期性闪烁！

- **修复建议**：
  1. 优先通过 **`NotificationBackgroundView.setDrawableAlpha(int)`** 或调整 **`mBackground` Drawable 自身填充透明度**（而非 `View.setAlpha()`）实现透玻微调，避免触发离屏硬件层破坏 ColorOS 16 原生 Backdrop Blur；同时注意将自定义边框 `rimPaint` 透明度与卡片背景分离控制。
  2. 在 `ExpandableNotificationRow` 上检测媒体/自定义/实时活动通知特征（例如检查 `NotificationEntry` 的 `Notification.EXTRA_TEMPLATE` 是否包含 `MediaStyle` / `DecoratedMediaCustomViewStyle`，或检测 `isColorized()` / `isPromotedOngoing()` / ColorOS 流体云标识），对高对比度彩色/媒体通知默认**跳过透玻或保持 ≥ 92% 不透明度**。

---

## 五、专项审计 5：LSPosed 2.2.1 (API 102) 规范、配置同步与宿主 App 工程审查

### 5.1 LSPosed 2.2.1 (API 102) 契约逐项合规清单

| 检查项 | 文件路径与行号 | 当前配置 / 实现 | 审计结论 |
| :--- | :--- | :--- | :---: |
| `module.prop` 字段规范 | `app/src/main/resources/META-INF/xposed/module.prop:1-6` | `minApiVersion=101`, `targetApiVersion=102`, `staticScope=true`, `exceptionMode=protective`, `autoHotReload=false` | **合规**（严格匹配 `libxposed:api:102.0.0` `package-info.java` 规范） |
| `java_init.list` 入口注册 | `app/src/main/resources/META-INF/xposed/java_init.list:1` | `io.github.glassdock.xposed.GlassDockModule`（APK 已打包） | **合规** |
| `scope.list` 双作用域声明 | `app/src/main/resources/META-INF/xposed/scope.list:1-2` | `com.android.launcher`、`com.android.systemui` | **合规** |
| `api` 与 `service` 依赖模式 | `app/build.gradle.kts:73-74` | `compileOnly("io.github.libxposed:api:102.0.0")` + `implementation("io.github.libxposed:service:102.0.0")` | **合规**（未将 `api` 打入 DEX） |
| `XposedProvider` 清单合并 | `app/build/intermediates/merged_manifest/.../AndroidManifest.xml:88-91` | 自动合并 `io.github.libxposed.service.XposedProvider` (`exported="true"`) | **合规** |
| `RemotePreferences` 监听器强引用 | `RemoteConfigStore.kt:30-42`, `GlassDockModule.kt:21-28` | 模块强持有 `RemoteConfigStore`，后者强持有 `remotePrefs` 与 `prefChangeListener` | **合规**（规避 `WeakHashMap` GC 丢失回调） |
| 进程名过滤与 `detach()` | `GlassDockModule.kt:30-62` | 未过滤 `processName` 子进程，未对非目标进程调用 `detach()` | **缺陷（见 `X-02`）** |
| 异常防护模式 | `LauncherHookEngine.kt:632`, `SystemUiHookEngine.kt:371` | 显式设置 `ExceptionMode.PROTECTIVE` + `runCatching` | **合规** |
| ProGuard 规则 | `app/proguard-rules.pro:1-4` | 保留 `GlassDockModule`、`xposed.**`、`model.**`（若未来开启混淆需补充 `graphics.**`） | **基本合规**（当前 `isMinifyEnabled = false`） |

---

### 5.2 [P1 - High] `X-01`：`RemotePreferences` 17 倍回调风暴与主线程同步 `commit()`

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/model/GlassConfigPrefs.kt:34-56`
  - `app/src/main/java/io/github/glassdock/xposed/RemoteConfigStore.kt:31-42`
  - `app/src/main/java/io/github/glassdock/ui/MainActivity.kt:428-444`
  - 参照框架源码：`io.github.libxposed.service.RemotePreferences.java:204-206`

- **问题分析**：
  1. `GlassConfigPrefs.writeTo` 每次调用都无差别对 **全部 17 个配置键** 执行 `put*()` 并同步调用 `.commit()`；
  2. `MainActivity` 在主线程执行 `ServiceBridge.saveConfig(config)`（既同步写本地磁盘又同步走 Binder IPC 到 LSPosed 服务）；
  3. 参照 `libxposed:service:102.0.0` 的 `RemotePreferences.Editor.doUpdate()` 源码（第 204–206 行），每提交一次包含 17 个 key 的 `Bundle`，LSPosed 会在远端依次对 `mPut.keySet()` 逐键触发 `onSharedPreferenceChanged(prefs, key)` —— **即每改 1 个滑块，Launcher 与 SystemUI 各自连续触发 17 次 `prefChangeListener`！**
  4. 每次回调都会重新反序列化全量配置、向 Logcat 与 LSPosed 日志各写 17 行重复日志，并向主线程投递 **17 次 `applyConfigToAllTrackedViews` / `applyConfigLive`**（包括调用 17 次 `ScrimController.scheduleUpdate()`）。

- **修复建议**：
  1. **`GlassConfigPrefs.writeTo` 改为增量 diff 写入**：对比 `prefs` 中当前值，仅对实际发生变化的 key 执行 `put*()`；并在 `ServiceBridge.saveConfig` 中切至单线程 IO 协程/执行器异步提交（或使用 `apply()`）。
  2. **`RemoteConfigStore` 增加主线程合并防抖与相等短路**：
     ```kotlin
     private val dispatchRunnable = Runnable {
         val prefs = remotePrefs ?: return@Runnable
         val updated = GlassConfigPrefs.readFrom(prefs)
         if (updated == current) return@Runnable
         current = updated
         GlassLog.i("[$processLabel] RemotePref live update (preset=${updated.preset.key}, ...)")
         for (cb in callbacks) runCatching { cb(updated) }
     }
     // 在 prefChangeListener 中：
     mainHandler.removeCallbacks(dispatchRunnable)
     mainHandler.post(dispatchRunnable)
     ```
     此举可将 17 次连续回调精准合并为 **1 次刷新、1 条日志**！

---

### 5.3 [P2 - Medium] `X-02`：子进程过滤缺失与未调用 API 102 `detach()`

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/GlassDockModule.kt:30-62`

- **问题分析**：
  - ColorOS 16 的 `com.android.launcher` 与 `com.android.systemui` 可能存在辅助子进程（如 `:search`、`:remote`、`:screenshot`、`:aod`、`:keyguard`）。
  - 当前在 `onModuleLoaded` 仅打印 `param.processName` 而未保存校验；`onPackageReady` 仅检查 `param.isFirstPackage` 和 `param.packageName`，导致辅助子进程中依然初始化 `RemoteConfigStore` 并安装全局 `View` Hook，浪费内存与 CPU。

- **修复建议**：
  - 在 `onModuleLoaded` 中检查 `param.processName` 是否严格等于 `PrefKeys.SCOPE_LAUNCHER` 或 `PrefKeys.SCOPE_SYSTEMUI`；若为无关子进程，直接调用 API 102 的 **`detach()`**（`XposedInterfaceWrapper.detach()`）优雅退订后续生命周期回调。

---

### 5.4 [P2 - Medium] `X-03`：并发安全、Detached 视图滞留与 Hook 重入

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/xposed/LauncherHookEngine.kt:107-109, 274-286, 392-406, 447, 505, 585-615`
  - `app/src/main/java/io/github/glassdock/xposed/SystemUiHookEngine.kt:64-65, 336-344`

- **问题分析**：
  1. `Collections.synchronizedMap(WeakHashMap())` 不保证复合操作原子性：`LauncherHookEngine.kt:392-406` 的 `if (existing == null) put(...)` 以及 `447`、`505` 行的 Kotlin 扩展 `getOrPut` 在非主线程视图异步预加载（`AsyncLayoutInflater`）场景下存在竞态（可能重复注册 `OnLayoutChangeListener` 或触发 `WeakHashMap` 内部结构异常）。
  2. `applyConfigToAllTrackedViews` / `applyConfigLive` 会遍历所有尚未 GC 的 detached 视图，对已废弃的指示器与通知卡片做无用重绘。
  3. `LauncherHookEngine.kt:464` 在 `setTextColor` Hook 的下游又调用 `view.setTextColor(Color.TRANSPARENT)`，触发无意义重入（再走一遍 12 层父链反射扫描）。

- **修复建议**：
  1. 对 `trackedDocks` / `trackedIcons` / `trackedIndicators` 的复合读写统一用 `synchronized(map)` 包裹，且尽量确保视图追踪仅在主线程执行；
  2. 批量刷新前增加 `if (!view.isAttachedToWindow) continue` 跳过已卸载视图；
  3. 在 `LauncherHookEngine` 中利用 LSPosed API 102 提供的 **`xposed.getInvoker(method).setType(XposedInterface.Invoker.Type.ORIGIN)`** 直接调用原方法，或增加 `ThreadLocal<Boolean>` 重入锁彻底消除递归拦截。

---

### 5.5 [P2 - Medium] `X-04`：`RootBridge` 重启 SystemUI 指令存在自杀风险与流处理隐患

- **涉及文件与行号**：
  - `app/src/main/java/io/github/glassdock/ui/RootBridge.kt:18-21, 44-82`

- **问题分析**：
  1. 第 19 行 `execSuExitCode("pkill -f com.android.systemui || killall com.android.systemui")`：`-f` 会按完整命令行匹配，在部分 Toybox / BusyBox / KernelSU 环境下会**匹配到 `su -c "pkill -f com.android.systemui..."` 自身进程并向父 Shell 发送 `SIGTERM`**，导致返回退出码 `143`（UI 误提示“重启失败：请授予 Root 权限”）或误杀 `com.android.systemui:screenshot` 等子进程。
  2. `execSuExitCode` 未排空 `inputStream`/`errorStream`，`execSuOutput` 未启用 `redirectErrorStream(true)`，在 `su` 输出错误诊断信息时容易丢信息或缓冲区阻塞。

- **修复建议**：
  - 将重启 SystemUI 命令改为精确进程名匹配：
    `pid=$(pidof com.android.systemui); [ -n "$pid" ] && kill -9 $pid || killall com.android.systemui`（或 `pkill -x com.android.systemui`）；
  - 在 `ProcessBuilder` 上设置 `.redirectErrorStream(true)` 并消费输出流。

---

### 5.6 [P2 / P3] 宿主 App UI 与构建工程缺陷（`U-01` / `U-02` / `U-03` / `B-01`）

- **`U-01` [P2] 配置状态竞争与对话框生命周期漏洞（`MainActivity.kt:126-131, 510-523, 556-588`、`ServiceBridge.kt:155-185`）**：
  1. `MainActivity.onResume()` 调用 `refreshConnectionState()` -> 异步触发 `onConnectionChanged()` -> 第 522 行无条件用 `ServiceBridge.readConfig()` 覆盖内存 `config` 并重置所有滑块，若用户正处于 140ms 防抖窗口内会丢失当前拖动值；
  2. 若用户在 LSPosed 未连接期间修改了参数（仅写入 `LOCAL_FALLBACK_PREFS`），一旦服务绑定而远端配置非空，`syncLocalFallbackIfRemoteEmpty`（第 176 行）不合并本地更新，导致离线修改被远端旧配置静默吞掉；
  3. `openLogcatDialog()` 在 `Dispatchers.IO` 耗时最多 5 秒后直接 `MaterialAlertDialogBuilder(this@MainActivity).show()`，缺少 `if (isFinishing || isDestroyed) return@launch`，若用户中途退出页面将触发 `WindowManager.BadTokenException` 崩溃。
- **`U-02` [P3] `GlassDockPreviewView` `onDraw` 内存抖动（`GlassDockPreviewView.kt:326-347`）**：
  - `drawAppTile` 在每次 `onDraw` 为 8 个预览图标重新 `new LinearGradient(...)`，滑块拖动期间每秒分配 ~480 个 Shader 对象。建议缓存每图标对应的 Shader（仅在尺寸或位置变更时重建）。
- **`U-03` [P3] 冗余状态刷新（`MainActivity.kt:220-230`）**：
  - `ServiceBridge.requestMissingScopes` 的 `onScopeRequestApproved` 内部（`ServiceBridge.kt:126`）已调用 `refreshConnectionState()`，`MainActivity.kt:224` 再次调用属冗余。
- **`B-01` [P3] 构建安全与 SDK 工具链配置（`app/build.gradle.kts:8-9, 21-30`、`gradle.properties:5`）**：
  - 正式签名密码 `"glassdock2026"` 与密钥别名明文硬编码在 `app/build.gradle.kts` 中，建议迁移至环境变量或 `local.properties`；
  - `compileSdk = 37` 搭配较低的 `buildToolsVersion = "35.0.0"` 与 `android.suppressUnsupportedCompileSdk=37,37.0`，建议对齐至稳定 `compileSdk = 36`（Android 16 正式 SDK）及对应 `buildToolsVersion = "36.0.0"`，避免预览版 SDK 隐性兼容差异。

---

## 六、分阶段修复路线图与真机验收清单（PKR110_16.0.7.200）

### 6.1 优先级修复顺序

1. **Phase 1 — P0 阻断项（上机前必改）**：
   - **`L-01`**：移除 `hookIndicatorClassOnce` 中对 `View.setVisibility/setAlpha` 的攀升 Hook，改用指示器类自身 `onDraw` 拦截 + 严格角色/容器校验。
   - **`S-01` + `S-02`**：将 `ScrimController` 改为 **Fail-Closed 白名单（仅 `UNLOCKED` / `SHADE_LOCKED`）+ `origAlpha < 0.95f` 强制熔断 + `mScreenOn` / `mBlankScreen` / `expansion > 0.02f` 多重校验**。
   - **`N-01`**：停止修改 `mBackgroundDimmed.alpha`；为分组子行、系统隐藏/全透明背景行及 Heads-Up 悬浮横幅增加豁免。
2. **Phase 2 — P1 体验与 120Hz 性能项**：
   - **`N-02` + `N-03`**：在 `ReflectionUtil` 引入带负缓存的 `Field`/`Method` 缓存；修复 `mCornerRadii` 8 元组 `Path.addRoundRect` 非对称圆角、折叠高度 `<=8` 误回退与 `mDrawableAlpha` 同步；改用 `Drawable` 层透明度避免破坏 ColorOS 16 硬件实时模糊，并豁免 `MediaStyle`/流体云卡片。
   - **`L-02` + `L-03` + `L-04`**：完善文件夹/大文件夹/菜单/小组件/多任务排除词，修复 `OplusFolderIcon` 标题隐藏与二次缩放；增加 Dock 父子去重；修复冷启动文字色毒化与 Hotseat 误显文字。
   - **`D-01` + `D-02` + `D-03`**：修正 `resolveDarkMode` 优先级与 SystemUI `NotificationShadeWindowView` 攀升污染，取消全局 `View.dispatchConfigurationChanged` Hook。
   - **`X-01`**：实现 `GlassConfigPrefs` 增量 diff 异步写入与 `RemoteConfigStore` 单次防抖合并，消除 17 倍回调风暴。
3. **Phase 3 — P2/P3 打磨加固**：
   - 修复 `GlassDockDrawable` 阴影挖空（`clipOutPath`）、`setAlpha` 联动与高光 Shader 缓存；添加 `view.id` 整数角色缓存；按 `processName` 过滤子进程并调用 `detach()`；修复 `RootBridge` `pkill` 自杀、`MainActivity` 对话框生命周期与构建配置安全。

### 6.2 OnePlus Ace 5 Pro（`PKR110_16.0.7.200`）实测验收用例

| 用例编号 | 验证场景 | 预期通过标准 |
| :---: | :--- | :--- |
| **TC-01** | **桌面分页圆点隐藏开关** | 开启/关闭「隐藏桌面分页小圆点」并滑动翻页、切换应用返回桌面，仅主屏小圆点消失/恢复；**桌面图标、Dock、时钟小组件、文件夹内圆点与卡片内圆点全部正常显示无隐身**。 |
| **TC-02** | **抽屉 / 全局搜索 / 文件夹 / 大文件夹 / 小组件隔离** | 开启「隐藏桌面图标文字」+ 图标缩放 `112%`：主屏与 Hotseat 图标文字隐藏且 Dock 不异常出字；桌面 `OplusFolderIcon` 标题同步隐藏且无二次放大；点开普通文件夹、大文件夹、应用抽屉、下拉全局搜索、桌面长按菜单、小组件选择页，**所有文字清晰可见且缩放为原生 `100%`**；关闭隐藏开关后主屏文字恢复为当前壁纸适配色，Dock 仍保持无字。 |
| **TC-03** | **日夜模式实时热切换（不重启桌面）** | 在桌面直接下拉控制中心连续切换「浅色模式 ↔ 深色模式」3 次，同时执行锁屏解锁与 App 内切暗色后返回桌面：Dock 胶囊配色、浓度、边框高光与通知卡片玻璃微边框均在 1 秒内实时同步，无残留旧色、无双层胶囊。 |
| **TC-04** | **OLED 息屏显示（AOD）黑屏防泛灰极限测试** | 将「下拉面板背景暗化浓度」拉至最低 **`30%`**，在暗室环境下依次测试：① 锁屏进入 AOD 息屏显示；② 息屏来新消息触发 `PULSING`；③ 按电源键灭屏（`OFF`）；④ 屏下指纹解锁过渡；⑤ 锁屏 PIN 密码界面（`BOUNCER`）。**OLED 屏幕背景必须保持完全纯黑熄灭，零发灰、零壁纸透底**；仅在真正下拉通知栏/控制中心时背景暗化按 30% 生效。 |
| **TC-05** | **分组/展开通知、Heads-Up 与媒体/流体云卡片** | 收到同一 App 5 条聚合通知（折叠态 + 展开态）、1 条悬浮横幅通知、QQ 音乐/网易云 `MediaStyle` 通知及外卖/打车流体云实时卡片：卡片原生毛玻璃模糊不失效，无双层暗影重影，分组卡片上下大小圆角边框完全贴合，折叠收起无幽灵边框，悬浮横幅与媒体卡片文字清晰无透字干扰。 |
| **TC-06** | **120Hz 性能与无异常刷屏验收** | 打开 `adb shell logcat -s GlassDock` 与系统性能监视器，快速拖动滑块并连续 120Hz 滑动通知栏/应用抽屉 10 秒：每次滑块防抖仅输出 **1 条**（非 17 条）配置刷新日志；系统无 `NoSuchFieldException` 洪峰，通知栏与抽屉保持稳定 120fps。 |
| **TC-07** | **模块总开关即时回滚与一键重启** | 关闭「模块总开关」，桌面与 SystemUI 无需重启立即 100% 恢复原生外观（含 Hotseat 原背景、图标文字/尺寸、圆点、通知卡片原生透明度与边框、下拉遮罩原浓度）；点击「重启 SystemUI」提示成功且无 `143` 误报。 |
| **TC-08** | **子进程与日志验证** | 检查 `logcat -s GlassDock`，确认仅在主进程 `com.android.launcher` 与 `com.android.systemui` 完成注入，辅助子进程已安全 `detach()` 跳过。 |
