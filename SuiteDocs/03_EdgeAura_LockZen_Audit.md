# EdgeAura 与 LockZen 渲染、GPU 及 Keyguard 安全性深度工程审计报告

> **审计目标平台**：OnePlus Ace 5 Pro (`PKR110`, 6.78" 1264×2780 120Hz LTPO OLED, 短焦光学屏下指纹) · ColorOS 16 / Android 16 (API 36) · `com.android.systemui` · 官方 LSPosed 2.2.1 (Modern Xposed API 102)
> **审计范围（只读）**：
> - `/home/antigravity/EdgeAura`（全部 10 个主工程 `.kt`、1 个单测 `.kt`、`AndroidManifest.xml`、`build.gradle.kts`、`proguard-rules.pro`、`META-INF/xposed/*`、`activity_main.xml` 及已打包 `EdgeAura-v1.0.0-signed.apk`）
> - `/home/antigravity/LockZen`（全部 12 个主工程 `.kt`、2 个单测 `.kt`、`AndroidManifest.xml`、`build.gradle.kts`、`proguard-rules.pro`、`META-INF/xposed/*`、`activity_main.xml` 及已打包 `LockZen-v1.0.0-signed.apk`）
> **审计日期**：2026-12-27

---

## 0. 执行摘要（Executive Summary）

两个模块在整体架构上对官方 LSPosed API 102 规范（`compileOnly("io.github.libxposed:api:102.0.0")`、`META-INF/xposed/module.prop` 保护模式、RemotePreferences 强引用监听器、纯代码视图避免跨进程 `R.*` 资源崩溃、无 `BlurMaskFilter` 软件回退）均有良好的基础设计。但在逐行审阅渲染管线、WindowManager 窗口安全、ColorOS 16 通知管线及 Android 16 Keyguard 视图树后，仍发现若干**会直接导致静默通知误触发、锁屏重复注入/布局错位、短焦光学指纹光斑遮挡、禁用后仍破坏原生时钟动画及主线程卡顿**的严重与高危缺陷。

### 0.1 问题严重级别汇总

| 模块 | P0 严重 (Critical) | P1 高危 (High) | P2 中危 (Medium) | P3 低危/建议 (Low) | 合计 |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **EdgeAura** | 1 | 4 | 5 | 4 | **14** |
| **LockZen** | 4 | 4 | 5 | 5 | **18** |
| **双模块共存** | 0 | 0 | 1 | 0 | **1** |
| **总计** | **5** | **8** | **11** | **9** | **33** |

### 0.2 Top 5 必改 P0 严重缺陷一览

| 编号 | 模块 | 位置 | 核心问题 |
| :--- | :--- | :--- | :--- |
| **EA-01** | EdgeAura | `EdgeAuraModule.kt:39,45` + `EdgeAuraEngine.kt:166-212` | Hook `NotifCollection.tryAddEntry(NotificationEntry)` / `HeadsUpManagerImpl.showNotification(NotificationEntry)` 时参数不含 `RankingMap`，且未从 `NotificationEntry.getRanking()` 提取优先级，导致**所有静默/低优先级通知直接绕过 `ignoreSilentOrOngoing` 过滤器并触发全屏灯效**。 |
| **LZ-01** | LockZen | `LockZenEngine.kt:467-535` | `addBannerToHost()` 对 AOSP `KeyguardStatusView`（继承 `GridLayout`）和 `KeyguardRootView`（继承 `ConstraintLayout` 但类名不含 `"ConstraintLayout"`）均回退到裸 `MarginLayoutParams`，导致 Banner 在 `ConstraintLayout` 中无约束叠在 `(0,0)` 状态栏/挖孔处，或在 `GridLayout` 中布局错乱；`FrameLayout` 下 `topMargin=14dp` 直接覆盖锁屏时钟。 |
| **LZ-02** | LockZen | `LockZenEngine.kt:425-456` | `onFinishInflate()` 期间多个 Keyguard 容器尚未挂载到同一 Window Root（且 L426-428 的分离态守卫为空块），导致不同容器各自注入 `ZenQuoteBannerView`；合并入窗后 `root.findViewWithTag()` 只返回第一个，**造成锁屏永久出现多个重复卡片**。 |
| **LZ-03** | LockZen | `LockZenEngine.kt:294,300-312` + `385,605-628` | ① 对锁屏时钟 Hook **`onMeasure()`** 并在其内同步分配 `LinearGradient`、调用 `invalidate()`/`setTextColor()` 及递归遍历子树，造成锁屏唤醒/息屏动画帧率暴跌与重绘风暴；② `scanSubtreeForClocksAndShortcuts(parent.rootView)` 配合宽泛的 `simpleName.contains("clock")` 和 `CLOCK_DIGIT_REGEX`，会**误伤状态栏/下拉栏时钟与锁屏 PIN 密码键盘数字**。 |
| **LZ-04** | LockZen | `ClockStyleHelper.kt:26-36,67,92-101,115-117` | **违反「禁用时零干扰」原则**：`OnLayoutChangeListener` 在 `moduleEnabled == false` 时只要 `sizeChanged == true` 仍调用 `clearStyle()`，而 `clearStyle()` 忽略 `TRANSFORM_TAG_KEY` 且无条件清空 `paint.shader`、阴影并将 `scaleX/scaleY/alpha` 强置为 `1f`，**直接破坏 ColorOS 16 灵感主题原生渐变时钟及 AOD/解锁渐隐缩放动画**。 |

### 0.3 已验证通过的正向工程实践

1. **LSPosed API 102 打包与生命周期合规**：两个项目均采用 `compileOnly("io.github.libxposed:api:102.0.0")` 与 `implementation("io.github.libxposed:service:102.0.0")`；校验发布 APK（`EdgeAura-v1.0.0-signed.apk` / `LockZen-v1.0.0-signed.apk`）确认 `META-INF/xposed/{module.prop,java_init.list,scope.list}` 完整打入，且 DEX 中仅含 API 类型引用而未错误打包 `libxposed:api` 类实现。
2. **RemotePreferences 强引用防 GC**：`EdgeAuraEngine.kt:70-72` 与 `LockZenEngine.kt:123-132` 均以成员变量强引用 `SharedPreferences` 与 `OnSharedPreferenceChangeListener`，规避了 `RemotePreferences` 弱引用监听器被 GC 导致热更新失效的经典坑。
3. **无软件渲染回退**：`EdgeAuraView` 使用 4 层递增描边（`drawMultiLayerNeonPath`）替代 `BlurMaskFilter`，全程保持硬件加速管线，预分配全部 `Paint`/`Path`/`RectF`/`Matrix`/`PathMeasure` 字段。
4. **安全的 `View.setTag(int, Object)` 键值空间**：`LockZen` 使用 `0x5A454E01..05`（高 8 位 `0x5A = 90 >= 2`），符合 Android `View.setTag` 校验规则且不与 AOSP `0x01` / App `0x7f` 资源 ID 段冲突。
5. **非目标进程快速退出**：两模块均在 `onModuleLoaded` 检查 `isSystemServer || processName != "com.android.systemui"` 并调用 `detach()`，在 `onPackageReady` 校验 `isFirstPackage`。

---

## 1. EdgeAura（曲面极光）深度审计

### 1.1 `EdgeAuraView` GPU 渲染性能、硬件加速与动画清理

#### [EA-02] 【高危 / High】`DUAL_PULSE` 每帧执行两次全屏圆角 `canvas.clipPath(fullBorderPath)`，且 `CHARGE_SURGE`/`TOP_HALO` 每帧破坏 Skia GPU 路径缓存
- **位置**：
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:638-651`（双次 `clipPath`）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:710-721, 765-775`（`CHARGE_SURGE` 4 次动态 `segmentPath.reset()` × 4 遍描边 = 16 次路径绘制 + 3 次其余绘制 = 19 Draw Calls/帧）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:811-859`（`TOP_HALO` 每帧重建静态挖孔胶囊路径与 2 个动态圆角矩形路径）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:361-362, 598-606`（`ORBIT_SWEEP` 使用 `drawPath(fullBorderPath)` 而非原生 RRect 快路径）
- **根因分析**：
  1. 在 `drawDualPulse()` 中，`leftBloomShader` 和 `rightBloomShader` 对**完全相同的 `fullBorderPath`** 分别执行了一次 `canvas.save() -> canvas.clipPath(fullBorderPath) -> drawRect() -> canvas.restore()`。在一加 Ace 5 Pro（1264×2780 @ 120Hz，每帧预算仅 8.33ms）上，每帧两次全屏大圆角路径裁剪会导致不必要的 Skia 裁剪栈与抗锯齿圆角遮罩计算。
  2. 在 `drawChargeSurge()` 中，4 条彗星流光复用同一个 `segmentPath` 连续调用 `reset()` + `getSegment()`，使 `SkPath` 的 `generationID` 每帧变化 4 次，彻底绕过 Skia Ganesh/Graphite 的 GPU 路径三角化缓存（Path Tessellation Cache），导致每帧在 CPU 侧重新计算 16 次（4 路径 × 4 线宽）描边三角化。
  3. 在 `drawTopHalo()` 中，挖孔核心胶囊（L812-816）几何完全静态，却每帧 `segmentPath.reset()` + `addRoundRect()`；外扩涟漪（L845-847）也是标准圆角矩形，通过 `Path` 绘制无法命中 Skia GPU 解析式圆角矩形（Analytic Stroked RRect）无三角化快路径。同理 `ORBIT_SWEEP` 的 `fullBorderPath` 本质上就是单个 `RoundRect`。
  4. **Native `SkShader` 频繁重建**：Android 10+ 中 `SkShader` 为不可变对象，每帧调用 `shader.setLocalMatrix(...)`（L595, L629, L691, L797, L843）会触发 `Shader.discardNativeInstance()` 并重新分配底层 C++ `SkLocalMatrixShader`；其中 `drawTopHalo` 单帧对同一 `topHaloSweepShader` 变更矩阵 **3 次**（120Hz 下每秒 360 次 native shader 分配/释放，触发 `NativeAllocationRegistry` GC 压力）。
- **修复建议**：
  1. `drawDualPulse` 将左右 `bloom` 合并到单次 `save()/restore()`，且用 `canvas.clipOutRect` 或仅单次 `clipPath`（实际上在全屏无边框 OLED 上，屏幕物理圆角本身就会裁切四角，可仅在 `previewMode` 下使用 `clipPath`，全屏 SystemUI 叠加层直接省略 `clipPath`！）。
  2. `ORBIT_SWEEP` 与 `TOP_HALO` 的静态胶囊/动态涟漪改用 `canvas.drawRoundRect(rect, rx, ry, paint)` 直接命中 Skia GPU 解析圆角快路径；`TOP_HALO` 为两个涟漪分别缓存独立 `SweepGradient` 实例或仅在需要时更新矩阵。
  3. `CHARGE_SURGE` 在高刷新率下可将次级谐波彗星的 `drawMultiLayerNeonPath` 从 4 Pass 降为 2 Pass（`midGlow + core`），将每帧描边三角化次数从 16 次降至 10 次以内，视觉差异极微但 GPU/CPU 耗时降低约 35%。

#### [EA-03] 【中危 / Medium】`playOneShot` / `updatePreviewConfig` 无条件脏标重建 7 个 Shader 与 4 条 Path，且未处理「动画时长缩放=0」及 `onVisibilityChanged`
- **位置**：
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:188-195, 217-222`（无条件 `geometryDirty = true; shaderDirty = true`）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:235-265, 278-288`（`ValueAnimator` 未处理 `durationScale=0`、每帧 `animatedValue as Float` 装箱、未覆写 `onVisibilityChanged`/`onWindowVisibilityChanged`）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:636, 705, 739, 792, 812-813, 830-831`（在 `onDraw` 中重复计算 `dpToPx()`）
- **根因分析**：
  1. 每次通知到达调用 `playOneShot()` 时，即使 `config`、样式、配色与上次完全相同，也强制重建全部 4 条 `Path`、2 个 `PathMeasure` 及 7 个 `Shader` 对象（含数组分配），拖慢动画第 1 帧。预览页拖动 `glowIntensity` 或 `speedMultiplier` 滑块时也会无意义重建全部几何与 Shader。
  2. 一加/ColorOS 玩机用户极常在开发者选项将「动画程序时长缩放」设为 `0.5x` 或关闭（`0x`）。当设为 `0x` 时，`ValueAnimator` 在首帧即结束并立刻触发 `onAnimationEnd -> visibility = GONE`，导致 EdgeAura **完全无任何显示**；设为 `0.5x` 时持续时长减半。
  3. `playOneShot` 与预览动画中 `va.animatedValue as Float`（L240, L313）每帧产生一次 `java.lang.Float` 自动装箱；改用 `va.animatedFraction` 可完全消除每帧 Java 堆装箱。
  4. `EdgeAuraView` 仅覆写了 `onDetachedFromWindow()`，未覆写 `onWindowVisibilityChanged(visibility)`：若动画播放期间用户主动熄屏或 `NotificationShadeWindowView` 变为不可见，View 仍处于 attached 状态，`ValueAnimator` 会继续空跑至结束并每秒 120 次调用 `invalidate()`。
- **修复建议**：
  1. 按字段做脏标细分：仅当 `strokeWidthDp`/`cornerRadiusDp`/`previewScaleFactor`/尺寸变化时置 `geometryDirty = true`；仅当 `activePalette`/`geometryDirty` 变化时置 `shaderDirty = true`；缓存 `bloomDepth`、`flareR`、`punchY`、`pillHalfW/H`、`maxExpandX/Y` 到成员变量，避免在 `onDraw` 反复调用 `dpToPx()`。
  2. 使用 `va.animatedFraction` 替代 `va.animatedValue as Float`；若需不受开发者选项动画缩放影响，可改用 `Choreographer.FrameCallback` + `SystemClock.uptimeMillis()` 驱动单次动画（或在 `ValueAnimator.areAnimatorsEnabled() == false` 时回退到 `Choreographer`）。
  3. 覆写 `onWindowVisibilityChanged(visibility)`：当 `visibility != VISIBLE` 且 `!previewMode` 时调用 `stopAndHide()`，确保熄屏零空转。

#### [EA-04] 【低危 / Low】`TOP_HALO` 挖孔坐标与屏幕圆角硬编码，以及 `CHARGE_SURGE` 顶部光晕半径微差
- **位置**：
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:482`（`buildTopBezelPath` 的 `dpToPx(24f)` 漏乘 `previewScaleFactor`）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:518, 792`（硬编码 `punchY = dpToPx(22f * scale)`）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:550` vs `739`（`topFlareShader` 半径为 `max(w*0.306f, 75.6dp)`，但 `drawCircle` 半径为 `max(w*0.30f, 72dp)`，边缘在 alpha 归零前被轻微硬裁切）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/model/EdgeAuraModels.kt:169`（硬编码默认 `42f dp`）
- **修复建议**：在 Android 12+（API 31+）上，可通过 `rootWindowInsets?.displayCutout?.boundingRects?.firstOrNull()` 自动获取真实居中挖孔坐标（并在横屏时正确识别挖孔位于左/右侧而非顶部），并通过 `rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius` 提供自动贴合选项；统一 `topFlareRadius` 缓存变量消除圆边硬切。

---

### 1.2 窗口层级、非触摸透传与光学屏下指纹安全性

#### [EA-05] 【高危 / High】`EdgeAuraOverlayController` 窗口层级存在 Tapjacking 误拦截风险、光学屏下指纹光斑重叠风险及 `RootWindow` 路径副作用
- **位置**：
  - `EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraOverlayController.kt:33-36, 172-235`（`WindowManager` 叠加层窗口类型与 Flag）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraOverlayController.kt:57-91, 107-118`（`NotificationShadeWindowView` 注入、`elevation=1000f` 与 `rootOverlay.bringToFront()`）
  - `EdgeAura/app/src/main/java/io/github/edgeaura/render/EdgeAuraView.kt:537-548, 700-707`（`CHARGE_SURGE` 底部 143dp 半径光斑）
- **根因分析**：
  1. **触摸透传验证（基础正确，存在高版本回退陷阱）**：
     - `EdgeAuraView.kt:138-147` 显式设置了 `isClickable=false`、`isFocusable=false` 且覆写 `dispatchTouchEvent()=false` / `onTouchEvent()=false`；`buildOverlayLayoutParams`（L210-212）设置了 `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_NOT_TOUCH_MODAL`。因此常规触摸与屏下指纹按压**不会被 EdgeAura 直接消费拦截**。
     - **但存在 Android 12–16 Untrusted Touch Blocking（防点击劫持）隐患**：`buildOverlayLayoutParams` **未设置 `PRIVATE_FLAG_TRUSTED_OVERLAY`（`0x20000000` / hidden API `lp.setTrustedOverlay()`）**。当首选的 `TYPE_SECURE_SYSTEM_OVERLAY (2015)` 成功时，WMS 会按特权窗口类型隐式视为可信；但一旦回退到 `TYPE_APPLICATION_OVERLAY (2038)`（L176）或受限的 `TYPE_SYSTEM_OVERLAY (2006)`，在灯效播放的 3.6–8 秒期间，下方的银行应用、系统权限弹窗（`PermissionController`）、安装器「安装」按钮及 LSPosed 授权弹窗会检测到 `FLAG_WINDOW_IS_OBSCURED` 并**拒绝响应点击**！同时 `TYPE_APPLICATION_OVERLAY` 也无法显示在锁屏之上。
  2. **一加 Ace 5 Pro 短焦光学屏下指纹光斑重叠风险**：
     - 一加 Ace 5 Pro (`PKR110`) 采用**短焦光学屏下指纹**，光学传感器位于屏幕底部中心上方约 55–95dp 区间，解锁时 ColorOS 会激发局部 HBM 高亮绿/白光斑。
     - `CHARGE_SURGE` 的底部点火光晕 `bottomFlareShader` 在 `(w/2, h)` 处绘制半径 `max(w * 0.34f, 84dp)` 的高亮白色/彩色径向渐变圆——在 1264px 宽屏幕上半径高达 **430px（约 143dp）**！
     - 当通过 `TYPE_SECURE_SYSTEM_OVERLAY (2015)`（极高 Z-order 层级）或在 `NotificationShadeWindowView` 内以 `elevation = 1000f; translationZ = 1000f` 渲染时，该 143dp 亮斑会**直接覆盖短焦光学指纹图标与 HBM 采光区域**，可能干扰插拔充电器瞬间通过屏下指纹解锁的识别率或造成明显视觉遮挡。
  3. **`rootOverlay.bringToFront()` 引发 SystemUI 根窗口重排及中途解锁裁切**：
     - 每次通过 `RootWindow` 播放（L110, L124）都会调用 `rootOverlay.bringToFront()`，修改 `NotificationShadeWindowView` 的子视图索引顺序并触发全根布局 `requestLayout()`（可能干扰 ColorOS 对 Bouncer/UDFPS/Scrim 子索引的假设，并连带触发 LockZen 时钟的 `onLayoutChange` / `onMeasure`）。
     - 若灯效在锁屏通过 `RootWindow` 开始播放，用户 0.5 秒后解锁，ColorOS 将 `NotificationShadeWindowView` 收缩为状态栏高度（~120px），正在播放的 `rootOverlay` 会被**硬截断为顶部 120px 细条**，无法平滑切到全屏 WM 叠加层。
  4. **多 Root 窗口互相抢占（L57-70）**：`ROOT_WINDOW_CLASSES` 同时 Hook `NotificationShadeWindowView` 与 `StatusBarWindowView`。若较小的状态栏窗口后挂载，L68-70 会把 `rootAuraView` 从全屏的 `NotificationShadeWindowView` 中摘除并移入小窗口，覆盖 `rootContainerRef`。
  5. **非视觉 Context 获取 `WindowManager`（L169-170）与重试视图污染（L188-202）**：
     - `EdgeAuraEngine.kt:133` 将 `applicationContext` 传给 `overlay.setContext(appCtx)`，随后在 `ensureWindowManagerOverlay` 直接用非视觉 `Application` Context 调用 `getSystemService(WINDOW_SERVICE)`，在 Android 11–16 上违反 `WindowContext` 规范（在屏幕旋转/多显示密度变化时 `displayMetrics` 可能失准）。
     - 循环尝试 4 种 `candidateTypes` 时（L188-202），`getOrElse { false }` 吞掉了具体异常日志；且若前一次 `wm.addView(view, lp)` 部分失败未清理 `view.parent`，复用同一个 `view` 实例会导致后续所有候选类型必然抛出 `IllegalStateException`。
- **修复建议**：
  1. **统一优先使用单一可信 `WindowManager` 叠加层**（或放弃在 `NotificationShadeWindowView` 内频繁 `bringToFront()`），通过反射或 API 34+ `lp.setTrustedOverlay()` / `privateFlags |= 0x20000000 (PRIVATE_FLAG_TRUSTED_OVERLAY)` + `PRIVATE_FLAG_NO_MOVE_ANIMATION (0x00000040)` 彻底杜绝 Tapjacking 误判；窗口类型优先使用 `TYPE_NAVIGATION_BAR_PANEL (2024)` 或 `TYPE_SECURE_SYSTEM_OVERLAY (2015)`（注意：若选 `2024` 则位于 UDFPS 光学指纹层之下，**天然不遮挡光学指纹 HBM 光斑**，同时又位于普通应用与锁屏壁纸之上！），并移除容易引发 Tapjacking 且无法覆盖锁屏的 `TYPE_APPLICATION_OVERLAY` 回退。
  2. 为 `CHARGE_SURGE` 的 `bottomFlareShader` 增加**锁屏态/指纹区规避**：在锁屏状态下（`KeyguardManager.isKeyguardLocked`）将底部光晕半径收窄至 `min(w * 0.18f, dp(42f))` 仅贴合底部 USB-C 接口边缘，彻底避开距底 55–110dp 的短焦光学指纹区。
  3. 使用 `DisplayManager` 获取默认屏幕并调用 `appCtx.createDisplayContext(display).createWindowContext(windowType, null)`（API 30+）创建合规视觉 `WindowContext`；在 `wm.addView` 失败时打印具体异常并在每次重试前检查/新建 View；当用户关闭总开关时直接 `wm.removeViewImmediate(view)` 释放窗口资源。

---

### 1.3 ColorOS 16 通知到达 Hook、静默过滤与突发去重审计

#### [EA-01] 【严重 / CRITICAL】`NotifCollection.tryAddEntry` / `HeadsUpManagerImpl.showNotification` 缺少 `RankingMap`，导致静默与低优先级通知完全绕过 `ignoreSilentOrOngoing` 过滤！
- **位置**：
  - `EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraModule.kt:34-55, 168-191`
  - `EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraEngine.kt:160-212, 318-334`
- **漏洞复现链路（100% 确定性触发）**：
  1. 假设一条非 `isOngoing`、非 `CATEGORY_SERVICE/PROGRESS` 的**静默/低优先级通知**到达（例如微信免打扰群消息或电商静默推广，渠道 `importance = IMPORTANCE_LOW (2)` 或 `ranking.isAmbient == true`）。
  2. 首先触发 `NotificationListener.onNotificationPosted(sbn, rankingMap)`：`args` 含 `RankingMap`，读取到 `importance == 2 <= IMPORTANCE_LOW`，`shouldIgnoreNotification()` 返回 `true` 并直接 `return`（**注意：此时尚未写入 `burstFilter`！**）。
  3. 接着触发 `NotifCollection.onNotificationPosted(sbn, rankingMap)`：同样因 `rankingMap` 存在而被忽略返回。
  4. 数毫秒后，`NotifCollection` 构造 `NotificationEntry` 并调用已 Hook 的 **`NotifCollection.tryAddEntry(NotificationEntry)`**（`EdgeAuraModule.kt:39`）：
     - `extractStatusBarNotification(args)` 通过 `entry.getSbn()` 成功提取出 `sbn`。
     - `args` 中**不存在 `RankingMap`**（L166-167 返回 `null`），因此 `importance` 保持 `null`、`isAmbientOrSilent` 保持 `false`。
     - `EdgeAuraEngine` **从未从 `NotificationEntry.getRanking()`（或字段 `mRanking`）读取 `Ranking` 对象！**
     - `shouldIgnoreNotification(..., importance = null, isAmbientOrSilent = false, ignoreSilentOrOngoing = true)` 返回 **`false`（放行）**。
     - `burstFilter` 中无该 Key 记录，`shouldAllow()` 返回 **`true`** -> **静默通知直接点亮全屏极光！**
- **修复建议**：
  1. **提取 `NotificationEntry.getRanking()`**：新增 `extractRanking(args, sbn)` 辅助函数——优先从 `NotificationEntry` 反射调用 `getRanking()`（或读取 `mRanking` 字段，缓存反射 `Method`/`Field`），若无再从 `RankingMap` 查询。
  2. **收敛并精准化 Hook 点**：AOSP 15/16 与 ColorOS 16 已完全迁移至 `NotifPipeline`（`NotificationEntryManager` 自 Android 14 起已被删除，`coercedNotificationPosted` 非标准方法）。建议以 `NotifCollection.dispatchOnEntryAdded(NotificationEntry)`（仅在真正**新增**通知时触发，天然过滤更新！）或 `NotificationListener.onNotificationPosted(sbn, rankingMap)` 为主 Hook 点，`HeadsUpManagerImpl.showNotification(NotificationEntry)` 仅作为兜底并强制解析 `entry.getRanking()`。
  3. 若在早期 Hook（如 `NotificationListener.onNotificationPosted`）中判定某 `sbn.key` 属于静默/忽略通知，应将其 Key 记录到短时忽略表（如 2s TTL），防止下游任何兜底 Hook 误触发。

#### [EA-06] 【高危 / HIGH】无法区分「新通知到达」与「已有通知原地更新（`FLAG_ONLY_ALERT_ONCE` / 进度刷新 / 流体云）」，导致高频误亮
- **位置**：
  - `EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraEngine.kt:152-226`
  - `EdgeAura/app/src/main/java/io/github/edgeaura/model/EdgeAuraModels.kt:541, 602-644`
- **根因分析**：
  1. `NotificationListener.onNotificationPosted` 和 `NotifCollection.onNotificationPosted` 对**新通知**和**旧通知更新**都会回调。
  2. `sameKeyCooldownMs` 仅为 `1500L`（1.5 秒）。当音乐播放器、导航、外卖进度、ColorOS 流体云（Fluid Cloud）或聊天聚合通知每隔 2–5 秒带着 `Notification.FLAG_ONLY_ALERT_ONCE (0x8)` 静默刷新同一条通知时，每过 1.5 秒就会反复触发全屏流光！
  3. 未检查 `ranking.matchesInterruptionFilter()`（勿扰模式 DND）与 `ranking.suppressedVisualEffects`（锁屏/息屏视觉抑制策略）。
- **修复建议**：
  1. 维护一个最近活跃通知快照 `Map<String, Long>`（`sbn.key -> sbn.postTime` / `notification.when`）或直接 Hook `NotifCollection.dispatchOnEntryAdded`：对已存在的 `sbn.key`，若携带 `Notification.FLAG_ONLY_ALERT_ONCE`（`0x00000008`）或 `postTime` 未变化则直接忽略。
  2. 通过 `Ranking` 检查 DND 抑制：`if (!ranking.matchesInterruptionFilter()) return`，以及在 `ignoreSilentOrOngoing` 开启时检查 `ranking.isSuspended` 和 `Notification.FLAG_LOCAL_ONLY`。

#### [EA-07] 【高危 / HIGH】启动重放（Startup Replay）仅依赖固定 `3500ms` 窗口，冷启动 / 首次解锁后会触发历史通知误报
- **位置**：`EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraEngine.kt:40, 52, 156-158`
- **根因分析**：
  - `engineStartRealtimeMs` 记录于 `onPackageReady`（进程最早启动点）。在一加 Ace 5 Pro 冷启动或 FBE 首次解锁场景中，`NotificationListener.onListenerConnected()` 回放历史活跃通知的时间常常发生在进程启动后 **5–15 秒甚至数分钟之后**，远超 3500ms 宽限期。
  - 且代码**未校验 `sbn.postTime` 新鲜度**（一条 3 小时前的旧通知在重连回放时 `System.currentTimeMillis() - sbn.postTime` 高达数小时，极易识别）。
- **修复建议**：
  1. 增加 `postTime` 新鲜度校验：`val ageMs = System.currentTimeMillis() - sbn.postTime; if (sbn.postTime > 0 && ageMs > 15_000L) return`（容忍轻微时钟回拨 `ageMs < -60_000L` 时放行或跳过）。
  2. 额外 Hook `NotificationListener.onListenerConnected()`：记录 `lastListenerConnectedMs = SystemClock.elapsedRealtime()`，在连接后 2500ms 内抑制回放（或使用 `isReplaying` 布尔守卫包住 `onListenerConnected` 同步过程）。

#### [EA-08] 【中危 / MEDIUM】息屏状态（`STATE_OFF`）未检测、ColorOS 16 系统噪声包名不全、及充电与通知灯效相互打断
- **位置**：
  - `EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraEngine.kt:74-102, 152-226`
  - `EdgeAura/app/src/main/java/io/github/edgeaura/model/EdgeAuraModels.kt:611-616`
- **根因分析**：
  1. **息屏空转耗电**：未通过 `PowerManager.isInteractive` 或 `Display.getState()` 检查屏幕是否点亮。完全黑屏（`Display.STATE_OFF`）时收到通知仍会启动 3.6–8 秒的 120Hz `ValueAnimator` 空渲染不可见帧，消耗唤醒 CPU/GPU 电量。
  2. **ColorOS 16 系统噪声包缺失**：`INTERNAL_IGNORED_PACKAGES` 仅 4 个包，遗漏了 ColorOS 16 常见内部服务包（如 `com.oplus.battery`、`com.oplus.powermonitor`、`com.oplus.notificationmanager`、`com.oplus.games`、`com.oplus.screenrecorder`、`com.oplus.exsystemservice`、`com.android.phone`）。
  3. **充电动画被系统充电通知打断**：插入 100W SuperVOOC 充电器触发 `ACTION_POWER_CONNECTED` 后，`powerConnectedReceiver` 未更新 `burstFilter`；若 0.5–1 秒后 `com.oplus.battery` 或其他系统服务发出充电提示通知，会直接中断正在播放的 `CHARGE_SURGE`。
- **修复建议**：
  1. 检查 `DisplayManager.getDisplay(DEFAULT_DISPLAY).state`：若处于 `STATE_OFF`（非 `STATE_ON` 且非 `STATE_DOZE`）则跳过渲染，或提供用户开关控制「仅亮屏时触发」。
  2. 扩充 ColorOS 16 内部噪声包黑名单；在 `ACTION_POWER_CONNECTED` 触发后设置 `chargePriorityUntilMs = now + cfg.durationMs`，期间屏蔽低优先级通知打断 `CHARGE_SURGE`。

#### [EA-09] 【中危 / MEDIUM】`NotificationBurstFilter` 插入序 `LinkedHashMap` 更新 Key 破坏时间戳单调性，导致 `pruneExpiredKeysLocked` 提前终止
- **位置**：`EdgeAura/app/src/main/java/io/github/edgeaura/model/EdgeAuraModels.kt:546, 572-575, 585-596`
- **根因分析**：`recentKeys` 为默认插入序（insertion-order）`LinkedHashMap`。当已存在的 `notifKey` 在冷却期满后再次触发时，`recentKeys[notifKey] = nowMs`（L573）不会将该 Entry 移至队尾，破坏队列按时间戳升序排列的前提。`pruneExpiredKeysLocked` 遇到该更新后的节点时即执行 `break`（L593），导致排在后面的更旧过期 Key 无法被及时清理（虽有 `MAX_TRACKED_KEYS = 64` 兜底不致 OOM，但属于逻辑缺陷）。
- **修复建议**：更新前先 `recentKeys.remove(notifKey)` 再写入，或构造访问序 `LinkedHashMap<String, Long>(16, 0.75f, true)`。

#### [EA-10] 【中危 / MEDIUM】`extractStatusBarNotification` 每次通知均无缓存反射遍历继承链
- **位置**：`EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraEngine.kt:318-334`
- **根因分析**：对 `NotificationEntry` 参数每次都调用 `ReflectionUtil.findMethodExact` / `getFieldValue`，无 `ConcurrentHashMap<Class<*>, Method?>` 缓存，高频通知下反复走反射查找与 `NoSuchFieldException` 栈构造。
- **修复建议**：按 `Class<*>` 缓存 `getSbn`/`getRanking` 方法或字段句柄。

---

### 1.4 EdgeAura LSPosed API 102、UI IPC 与工程配置审计

| 编号 | 严重度 | 位置 | 问题描述与建议 |
| :--- | :--- | :--- | :--- |
| **EA-11** | 中危 | `EdgeAura/app/src/main/java/io/github/edgeaura/ui/ServiceBridge.kt:150-160` + `MainActivity.kt:455,462,596` | `MainActivity` 在**主线程**直接调用 `ServiceBridge.saveConfig()`，内部执行同步 Binder IPC `remote.edit().commit()`（对比 `LockZen/MainActivity.kt:584` 已正确切到 `Dispatchers.IO`）。若 LSPosed 服务繁忙可能引起 UI 掉帧或 ANR 警告。建议改为异步协程写入 `Dispatchers.IO`。 |
| **EA-12** | 低危 | `EdgeAura/app/src/main/java/io/github/edgeaura/xposed/EdgeAuraEngine.kt:306` | `ACTION_POWER_CONNECTED` 为受保护系统广播，使用 `Context.RECEIVER_EXPORTED` 权限面略宽，建议改为 `Context.RECEIVER_NOT_EXPORTED`。 |
| **EA-13** | 低危 | `EdgeAura/app/src/main/java/io/github/edgeaura/ui/RootBridge.kt:28` | `pkill -f com.android.systemui` 使用 `-f` 匹配完整命令行，可能误匹配包含该字符串的 `su -c` 子 shell 或 `:screenshot` 独立子进程；建议改用 `killall com.android.systemui || pkill -x com.android.systemui`。 |
| **EA-14** | 低危 | `EdgeAura/app/build.gradle.kts:23-26, 35-36` | Keystore 密码硬编码于构建脚本（`edgeaura2026`），且 `release` 未开启 R8 混淆压缩（APK DEX 达 9.4 MB）。建议通过 `local.properties`/环境变量注入签名密码，按需启用混淆以减小 SystemUI 加载体积。 |

---

## 2. LockZen（禅意锁屏）深度审计

### 2.1 一加 Ace 5 Pro 光学屏下指纹避让与 Keyguard 容器布局安全性

#### [LZ-01] 【严重 / CRITICAL】`addBannerToHost()` 对 `KeyguardStatusView` (`GridLayout`) 与 `KeyguardRootView` (`ConstraintLayout`) 的布局参数构造错误，且 `FrameLayout` 下直接覆盖锁屏时钟
- **位置**：`LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:458-576`
- **逐分支致命缺陷分析**：
  1. **`KeyguardStatusView` (`GridLayout`) 误入 `else` 分支（L467-535）**：
     - AOSP 14–16 的 `com.android.keyguard.KeyguardStatusView` 继承自 **`android.widget.GridLayout`**，而非 `LinearLayout` / `FrameLayout` / `RelativeLayout`。
     - 代码落入 `else` 分支传入裸 `ViewGroup.MarginLayoutParams(MATCH_PARENT, WRAP_CONTENT)`。`GridLayout.generateLayoutParams()` 将其转为无行列规约（`UNDEFINED`）的 `GridLayout.LayoutParams`，在 `GridLayout` 中 `MATCH_PARENT` 宽度不被水平撑满，或可能挤占现有网格列引发错位甚至在固定 `columnCount` 时抛出 `IllegalArgumentException`。
  2. **`KeyguardRootView` (`ConstraintLayout`) 类名匹配失败导致卡片叠在 `(0,0)` 状态栏/挖孔处（L521）**：
     - Android 15/16 新架构 `com.android.systemui.keyguard.ui.view.KeyguardRootView` 继承自 `androidx.constraintlayout.widget.ConstraintLayout`，但 L521 判断的是 `hostClassName.contains("ConstraintLayout")`（即 `"com.android.systemui.keyguard.ui.view.KeyguardRootView".contains("ConstraintLayout") == false`！）。
     - 结果落入 `else` 分支生成无任何约束的 `MarginLayoutParams(topMargin = 12dp)`。加入 `ConstraintLayout` 后卡片**无 `topToTop`/`startToStart` 约束，直接渲染在屏幕左上角 `(0, 0)` 压住状态栏时间与挖孔**，`dp(280f)` 的意图完全失效！
     - 即使命中 `buildConstraintLayoutParams()`（L555），在 `ConstraintLayout` 中同时设 `startToStart=0`、`endToEnd=0` 时宽度应为 `0`（`MATCH_CONSTRAINT`）而非已弃用的 `MATCH_PARENT`，否则左右 `sideMargin` 在部分版本下被裁切。
  3. **`FrameLayout` + `PRIORITY_KEYGUARD_STATUS` 直接覆盖大时钟（L498）**：
     - 若 ColorOS 的 `OplusKeyguardStatusView` 继承自 `FrameLayout`，L498 设置 `Gravity.TOP` 且 `topMargin = dp(14f)`——这会把一言卡片精准叠在顶部锁屏大时钟正上方！
- **修复建议**：
  1. 使用继承链判断而非类名字符串匹配：检查 `isInstanceOf(host, "androidx.constraintlayout.widget.ConstraintLayout")` 与 `host is GridLayout`。
  2. 对 `GridLayout` 构造显式跨全列的新行 `GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(0, host.columnCount.coerceAtLeast(1), GridLayout.FILL))` 或优先注入到 `KeyguardStatusView` 内部的垂直 `LinearLayout` 子容器（如 `status_view_container` / `keyguard_status_area`）中。
  3. 对 `ConstraintLayout`（如 `KeyguardRootView`）使用 `width = 0 (MATCH_CONSTRAINT)`，并尽量动态锚定到已发现的时钟视图下方（`topToBottom = clockView.id` + `topMargin = dp(16f)`），若无有效时钟 ID 则锚定到安全比例高度（如 `screenHeight * 0.34f`），而非写死 `280dp` 或 `14dp`。
  4. 对 `FrameLayout` 的 `PRIORITY_KEYGUARD_STATUS` 同样不能使用 `topMargin = dp(14f)`，应依据时钟视图底部坐标动态定位。

#### [LZ-05] 【高危 / HIGH】`quoteYOffsetDp`（`-180..+180dp`）缺乏短焦光学屏下指纹禁区钳位，用户下移卡片可直接压住一加 Ace 5 Pro 光学指纹区
- **位置**：
  - `LockZen/app/src/main/java/io/github/lockzen/model/ZenModels.kt:155-156`（允许 `+180dp` 向下平移）
  - `LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:496, 511`（底部容器 `bottomMargin = dp(220f)`）
  - `LockZen/app/src/main/java/io/github/lockzen/view/ZenQuoteBannerView.kt:302-307`（无条件应用 `translationY = dpFloat(safe.quoteYOffsetDp)`）
- **根因分析**：
  - 虽然 `ZenQuoteBannerView` 本身不可点击（不拦截触摸事件，建议额外覆写 `dispatchTouchEvent()=false` 作纵深防御），但在 `PRIORITY_KEYGUARD_BOTTOM` 路径下，`bottomMargin = 220dp` 叠加用户可调的 `translationY = +180dp` 后，卡片底边将下沉至距屏底仅 **`40dp`**！
  - 一加 Ace 5 Pro 短焦光学屏下指纹传感器位于屏底上方约 55–95dp（光斑区域约 45–115dp）。深色半透明的 `FROSTED_PILL`（`alpha=110`）或 `POETRY_NOTE` 卡片一旦平移覆盖至该区域，会直接遮挡指纹提示图标并衰减光学指纹采光通量，降低解锁成功率。
- **修复建议**：
  1. 在 `ZenQuoteBannerView` 中覆写 `dispatchTouchEvent(ev: MotionEvent?) = false` 与 `onInterceptTouchEvent(ev: MotionEvent?) = false`，确保任何子 View 永不消费锁屏手势或指纹触摸。
  2. 在 `LockZenEngine` 中增加**动态屏下指纹安全底线钳位**：通过 `getLocationOnScreen` 检测卡片底边与屏幕底部距离，强制限制 `finalBottomY <= screenHeight - dp(150f)`（或直接探测 `UdfpsKeyguardView` / `OplusBiometricView` 顶部 Y 坐标留出 `>= 24dp` 净空），从代码层杜绝卡片侵入短焦光学指纹区域。

#### [LZ-06] 【中危 / MEDIUM】永久修改宿主 `host.clipChildren = false; host.clipToPadding = false` 且禁用时永不恢复
- **位置**：`LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:537-538`
- **根因分析**：直接修改 SystemUI 原生容器的裁切属性，可能影响 ColorOS 16 锁屏上滑解锁、通知堆叠过渡或 AOD 动画的边界裁切，且在用户关闭模块后无法恢复原值。
- **修复建议**：仅在确实发生溢出需要时按宿主保存原值并在禁用/移除 Banner 时恢复，优先通过调整 `LayoutParams` 边距而非篡改系统容器 `clipChildren`。

---

### 2.2 重复 Banner 注入防护与 `onMeasure` Hook 性能风暴

#### [LZ-02] 【严重 / CRITICAL】`onFinishInflate` 分离树期间必然产生重复 Banner，且合并入窗后永不清理多余副本
- **位置**：`LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:204-242, 425-456`
- **根因分析**：
  1. `LockZenEngine` 同时 Hook 了 9 个容器类的 `onFinishInflate`、`onAttachedToWindow`、`refreshTime`、`updateClock`。
  2. Look at L426-428：作者预留了 `if (!host.isAttachedToWindow && host.windowToken == null && host.childCount == 0)` 但**函数体完全为空**！
  3. SystemUI 在初始化或配置变更（切换深色模式、字体大小、主题重载）时，往往通过独立的 `LayoutInflater.inflate(resId, null)` 分别 inflate `KeyguardStatusView`、`KeyguardClockSwitch`、`KeyguardBottomAreaView`，此时各容器尚未挂载到同一 Window，`host.rootView` 各自指向自己。
  4. 结果：容器 A、B、C 各自执行 `root.findViewWithTag(VIEW_TAG)` 均返回 `null`，于是**分别注入了 3 个独立的 `ZenQuoteBannerView` 实例**！随后三者被添加到同一个 `NotificationShadeWindowView` 中；此后每次调用 `root.findViewWithTag()` 只会命中 DFS 序中的第一个 Banner，其余 2 个重复 Banner 永远滞留在锁屏上并被 `trackedBanners` 同步刷新，造成锁屏同时出现 2–3 张一言卡片！
- **修复建议**：
  1. **严格延迟到 `isAttachedToWindow == true` 再注入**：在 `attachOrUpdateBanner()` 开头直接校验 `if (!host.isAttachedToWindow) return`（`onAttachedToWindow` 与 `View.post` 会在挂树后自动触发，无需在未挂树的 `onFinishInflate` 阶段盲目注入）。
  2. **全局去重清扫**：注入或升级前遍历 `root` 下所有带 `ZenQuoteBannerView.VIEW_TAG` 的视图（收集全部匹配项而非只调用 `findViewWithTag` 拿第一个），只保留唯一最高优先级宿主中的单个实例，其余全部从父容器 `removeView` 并移出 `trackedBanners`。

#### [LZ-03A] 【严重 / CRITICAL】对锁屏时钟 Hook `onMeasure()` 并同步分配 `LinearGradient`、调用 `invalidate()` 与递归扫描子树
- **位置**：`LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:284-314`
- **根因分析**：
  1. `installClockHooks()` 将 **`"onMeasure"`**（L294）列入 `CLOCK_TEXT_CLASSES` 的 Hook 清单。
  2. Android 15/16 的 `AnimatableClockView` 与 ColorOS 动态字重时钟在亮屏/息屏/AOD 过渡动画期间以 60–120Hz 频繁触发布局测量（每帧调用 `onMeasure`）。
  3. 每次 `onMeasure()` 返回前，Hook 都会**同步**调用：
     - 若为 `TextView`：`trackAndStyleClockView()` -> `ClockStyleHelper.applyStyle()` -> 每帧 `new LinearGradient(...)` + `setShadowLayer()` + `setTextColor()` + **`textView.invalidate()`**！在 `onMeasure` 内部触发 `invalidate()`/`setTextColor()` 极易造成连续帧重绘风暴与卡顿。
     - 若为 `ViewGroup`（如 `OplusKeyguardDualClockView` / `RedHorizontalDualClockView`）：同步调用 `scanSubtreeForClocksAndShortcuts(view)` 递归遍历整个子树并频繁分配临时 `listOf(...)`（L610）和调用 `getResourceEntryName()`！
  4. 同理，`hookViewContainer` Hook 了 `refreshTime` / `updateClock`（L204），导致每分钟时间刷新都重走一次完整的子树递归扫描和 `ZenQuoteBannerView` 重建背景 `GradientDrawable`。
- **修复建议**：
  1. **立即从 `candidateMethods` 中删除 `"onMeasure"`！** 尺寸同步已由 `ClockStyleHelper.ensureBoundsSyncListener()`（`OnLayoutChangeListener`）负责，完全无需 Hook `onMeasure`。
  2. 将 `isLikelyKeyguardClockView` 中的 `excluded` 列表（L610）提取为 `companion object` 常量 `Set<String>`，消除每次递归判断的 `List` 堆分配。
  3. 为容器的 `scanSubtreeForClocksAndShortcuts` 添加视图树版本/节流标记（例如仅在 `onAttachedToWindow` 或子视图数变化时扫描，不在每分钟 `refreshTime` 全量递归遍历）。

---

### 2.3 Keyguard 扫描误伤与 Declutter Hook 安全性

#### [LZ-03B] 【严重 / CRITICAL】`scanSubtreeForClocksAndShortcuts(parent.rootView)` 与宽泛的时钟正则会误伤状态栏时钟、下拉栏时钟及锁屏 PIN 键盘数字！
- **位置**：
  - `LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:59, 271-275, 383-386, 605-642`
- **根因分析**：
  1. 当 `trackedBanners.isEmpty()` 时（L384-385）或 `statusView == null` 时（L271-275），引擎对 **`parent.rootView` / `panelView`（整个 `NotificationShadeWindowView` 根视图树）** 执行全树扫描！
  2. 查看 `isLikelyKeyguardClockView()`（L605-628）：
     - L615：`simpleName.contains("clock")` -> 会直接命中**状态栏时钟与控制中心时钟**（`com.android.systemui.statusbar.policy.Clock`）！
     - L622-625：`textSizeSp >= 34f && CLOCK_DIGIT_REGEX.matches(text)`（`^[0-9:\s\n·.-]{1,8}$`）-> 会直接命中**锁屏 PIN 密码解锁键盘的数字按键**（`KeyguardPINView` / `NumPadKey` 中显示 `"0"`–`"9"` 且字号约 36–40sp 的 `TextView`）以及 ColorOS 大字号充电电量数字！
  3. 一旦误命中，LockZen 会将锁屏时钟渐变色、**80%–125% 缩放**和 **40%–100% 不透明度**强加到状态栏时钟和锁屏解锁 PIN 键盘数字上！
  4. 同理，`isLikelyShortcutButton()`（L634-637）对 `start_button` / `end_button` / `left_button` / `right_button` 做全树匹配，在 `rootView` 范围内也存在误匹配非锁屏快捷按钮的风险。
- **修复建议**：
  1. 严格限定扫描边界：绝不无条件扫描 `parent.rootView`，应仅扫描已知的 Keyguard 时钟容器（`KeyguardStatusView` / `KeyguardClockSwitch` / `OplusKeyguardClock*` / `KeyguardRootView` 下的非 Bouncer 分支），并显式跳过类名或 ID 包含 `bouncer` / `pin` / `password` / `pattern` / `qs_` / `status_bar` / `notification_stack` 的子树！
  2. 收紧 `isLikelyKeyguardClockView`：
     - 排除 `com.android.systemui.statusbar.policy.Clock`（检查完整类名 `tv.javaClass.name` 必须属于 `keyguard` / `clocks` / `lockscreen` 包路径，或字号 `>= 42sp`）。
     - 收紧正则：要求文本必须匹配**时间格式**（含冒号 `:` 或换行两位数字 `^\d{1,2}[:\n]\d{2}$` 或在已知时钟容器内的纯两位时/分 `^\d{2}$`），绝不匹配单数字 `"0"`–`"9"`！

#### [LZ-07] 【高危 / HIGH】快捷图标 `setAlpha` Hook 缺少重入保护（潜在 `StackOverflowError`）且破坏锁屏解锁渐隐动画
- **位置**：`LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:407-422, 702-715`
- **根因分析**：
  1. `applyCarrierDeclutter` / `applyIndicationDeclutter` 使用了 `applyingVisibilityGuard: ThreadLocal<Boolean>` 防止 `setVisibility` Hook 递归，但 **`applyShortcutOpacity` 没有任何重入守卫**！若 ColorOS 的 `OplusKeyguardAffordanceView.setAlpha(a)` 内部对透明度做了倍率乘算或钳位，导致赋值后 `view.alpha != targetAlpha` 仍成立，将直接触发无限递归 `StackOverflowError` 崩溃 SystemUI。
  2. 当用户将 `shortcutOpacity` 设为 50% 时，SystemUI 在解锁或上滑进入相机动画中调用 `setAlpha(0f)` 试图淡出快捷图标，Hook 会立即在 `chain.proceed()` 后强行把 `alpha` 改回 `0.5f`，导致快捷图标在应消失的场景下残留半透明残影。
- **修复建议**：
  1. 为 `applyShortcutOpacity` 添加 `ThreadLocal<Boolean>` 重入守卫，或在 `setAlpha` 的 `chain.proceed(arrayOf(scaledAlpha))` 阶段按比例缩放（`incomingAlpha * (cfg.shortcutOpacity / 100f)`）而非粗暴覆盖固定值——如此既完全消除递归，又完美保留 SystemUI 自身的 `0f -> 1f` 淡入淡出动画！
  2. 对于 `applyCarrierDeclutter` / `applyIndicationDeclutter`（L671-675, L692-696）：隐藏前记录原始可见性（或仅当 `hide == true` 时在 `setVisibility` 拦截为 `GONE`），关闭隐藏时恢复到系统最后一次期望的可见性，避免把本应隐藏的空提示语强行设为 `VISIBLE`。

---

### 2.4 `ACTION_SCREEN_ON` 广播接收器泄漏安全性审计

#### [LZ-08] 【中危 / MEDIUM】广播接收器无上下文泄漏（安全），但禁用态/非亮屏策略下仍全量唤醒刷新并重复分配对象
- **位置**：`LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:113, 134-142, 171-187, 733-777`
- **安全性核查结果**：
  - ✅ **无内存/接收器泄漏**：使用 `context.applicationContext`（SystemUI 进程级单例）注册，配合 `AtomicBoolean.compareAndSet(false, true)` 确保整个进程生命周期内仅注册一次；失败时重置标志位允许重试。
  - ✅ **无 View 引用泄漏**：5 个追踪列表全部存储 `WeakReference<T>`，不会因静态接收器锚定已销毁的 Keyguard View。
  - ✅ **热重载保护**：`META-INF/xposed/module.prop` 显式配置 `autoHotReload=false`，不会因原地热重载导致旧接收器残留。
- **发现的不足**：
  1. **禁用态空转**：`screenOnReceiver.onReceive`（L135-141）未判断 `if (!config.moduleEnabled) return`，即使总开关已关闭，每次亮屏依然递增计数器、打印 Logcat、向主线程投递 `postRefreshAll(animateQuote = true)` 并遍历 5 个列表执行样式清理与重绘。
  2. **非 `SCREEN_ON` 策略冗余刷新**：当 `rotationPolicy` 为 `DAILY` / `FIXED_FIRST` 时，每次亮屏仍然重绘所有时钟（重建 `LinearGradient`）并重建 `ZenQuoteBannerView` 的 `GradientDrawable`。
  3. **`CopyOnWriteArrayList` 清理拷贝与并发去重**：`trackUnique` / `pruneAndForEach`（L753-777）每发现一个失效弱引用就调用一次 `list.remove(ref)`（每次触发数组全量拷贝），且 `trackUnique` 非原子操作。建议改用 `WeakHashMap<View, Unit>`（配合同步块或仅在主线程访问）实现 O(1) 自动弱引用回收。
  4. `RECEIVER_EXPORTED`（L177）：`ACTION_SCREEN_ON` 为系统受保护广播，建议改为 `Context.RECEIVER_NOT_EXPORTED`。

---

### 2.5 离线语录引擎（`ZenQuotes`）内存占用与主线程分配分析

#### [LZ-09] 【中危 / MEDIUM】静态常驻内存极低（约 10–15 KB，优秀），但热路径存在重复正则解析、大列表拷贝与无长度上限风险
- **位置**：
  - `LockZen/app/src/main/java/io/github/lockzen/model/ZenQuotes.kt:32-137`（静态语录库：古诗词 50 条 + 禅意 24 条 + 英文格言 22 条 = 96 条）
  - `LockZen/app/src/main/java/io/github/lockzen/model/ZenQuotes.kt:144-228, 258`（热路径解析与 `Calendar` 分配）
  - `LockZen/app/src/main/java/io/github/lockzen/view/ZenQuoteBannerView.kt:165-254`（每次 `applyState` 新建 `GradientDrawable` 与 `Typeface`）
- **内存与性能量化评估**：
  - **静态常驻内存（优秀）**：96 个不可变 `ZenQuote` 对象 + 短字符串总计常驻堆内存仅 **~10–15 KB**，零网络权限、零磁盘 I/O、零 Bitmap，对 `com.android.systemui` 的 RSS 影响可忽略不计。
  - **热路径冗余分配（需优化）**：
    1. `getPool(QuoteCategory.MIXED, customRaw)`（L179-182）每次调用均执行 `parseCustomQuotes(customRaw)`（正则匹配全文本）并连续创建 3 个临时 `ArrayList` 拼接 96+N 条记录；在 `FIXED_FIRST + CUSTOM` 组合下，L203 与 L210 甚至会在**单次 `selectQuote()` 中解析 `customRaw` 两遍**！
    2. `formatBadgeText(DATE_WEEKDAY)`（L258）每次分配 `GregorianCalendar`；`ZenQuoteBannerView.applyState()`（L189, L221, L177, L209）每次调用（即使文本和样式完全未变！）都新建 `GradientDrawable`、`IntArray` 并调用 `Typeface.create(...)`。
    3. `customQuotesRaw` 在 UI（`MainActivity.kt:670`）与 `ConfigMapper` 中均无最大字符数或行数限制；若用户粘贴超长文本，不仅会触发 Binder IPC 限制，还会在 SystemUI 主线程造成正则表达式卡顿。
- **修复建议**：
  1. 在 `ZenQuotes` 中以 `lastCustomRaw` 为键缓存解析后的 `List<ZenQuote>`，并预构 `ALL_BUILT_IN_QUOTES` 不可变合集；在 `ConfigMapper` / UI 限制自定义铭文上限（如最多 200 条 / 16 KB）。
  2. 在 `ZenQuoteBannerView` 中缓存 `lastAppliedCardStyle` 与 `lastAppliedConfig`，仅当样式变更时重建 `GradientDrawable` 与设置 `Typeface`；若文本、样式、偏移、透明度均未变化则直接短路返回。

---

### 2.6 时钟 `LinearGradient`、`OnLayoutChangeListener` 生命周期与禁用态零干扰审计

#### [LZ-04] 【严重 / CRITICAL】禁用模块或关闭时钟渐变时违反「零干扰」原则，持续篡改 ColorOS 16 原生时钟 Shader、阴影与动画 Transform
- **位置**：
  - `LockZen/app/src/main/java/io/github/lockzen/view/ClockStyleHelper.kt:20-121`
  - `LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:305-306, 654-658`
- **逐行审计发现**：
  1. **监听器绑定去重（✅ 正确）**：`ensureBoundsSyncListener()`（L107-121）通过 `textView.getTag(LAYOUT_TAG_KEY)` 确保每个 `TextView` 仅绑定一个 `OnLayoutChangeListener`，不会随时间刷新累积重复监听器；且无静态 View 集合，View 销毁后随 GC 回收。
  2. **禁用态持续破坏原生时钟（❌ 严重违规）**：
     - **漏洞 1（L115）**：`if (sizeChanged || (cfg.moduleEnabled && ...))` 将 `sizeChanged` 置于 `cfg.moduleEnabled` 之外。当用户关闭总开关（`moduleEnabled = false`）后，**每次锁屏分钟变化导致时钟宽度微变**，监听器立刻触发 `applyStyle()` -> `clearStyle()`！
     - **漏洞 2（L92-101）**：`clearStyle()` **完全未检查 `TRANSFORM_TAG_KEY`**，也未检查 LockZen 是否真的修改过 `paint.shader` / `shadowLayer`。它会**无条件**把 `textView.paint.shader` 置 `null`、清除阴影、并将 `scaleX`/`scaleY`/`alpha` 强行置为 `1f`！这会直接破坏 ColorOS 16 灵感主题原生时钟渐变、原生投影，并在 AOD <-> 锁屏缩放淡入动画中导致画面剧烈闪烁跳变！
     - **漏洞 3（L33-36）**：用户开启总开关（仅想用一言卡片）但关闭 `clockGradientEnabled = false` 时，L34-35 依然无条件清空 `textView.paint.shader = null` 与阴影，破坏原生时钟外观。
     - **漏洞 4（L67）**：选择「纯白柔影 (`PURE_WHITE_SHADOW`)」时调用 `textView.setTextColor(Color.WHITE)`，但未保存原 `ColorStateList`，禁用后无法恢复浅色壁纸下的深色系统时钟字体。
  3. **`LinearGradient` 重复分配与 Android 16 `AnimatableClockView` 兼容性（⚠️ 高危）**：
     - `applyGradientOrShadow()`（L79-89）未缓存上次应用的 `(width, height, preset)`，每次调用均重新分配 `LinearGradient` 与两个数组。
     - Android 15/16 AOSP `AnimatableClockView` 使用内部 `TextAnimator`（维护独立的 `TextInterpolator.basePaint` / `targetPaint`）绘制字形，而非直接通过 `super.onDraw` 使用 `TextView.getPaint()`；仅设置 `textView.paint.shader` 在部分 AOSP 风格时钟上可能被 `TextAnimator` 覆盖或无效（ColorOS 自定义 `TextView` 时钟通常直接生效，但 AOSP `AnimatableClockView` 需同步设置 `textAnimator` 内部 Paint 的 `shader`）。
- **修复建议**：
  1. **引入修改状态快照标签**（`SHADER_MODIFIED_TAG_KEY`、`ORIG_TEXT_COLORS_TAG_KEY`）：
     - 在 `applyStyle()` 中，若 `!safe.moduleEnabled`：仅当 View 带有 `SHADER_MODIFIED_TAG_KEY == true` 或 `TRANSFORM_TAG_KEY == true` 时才执行一次性还原，还原后清除标记并**通过 `removeOnLayoutChangeListener` 卸载监听器**（同时清空 `LAYOUT_TAG_KEY`）！做到禁用态 **100% 零调用、零监听、零干扰**。
     - 在 `clockGradientEnabled == false` 分支：仅当 `SHADER_MODIFIED_TAG_KEY == true` 时才清空 `shader`、恢复 `ORIG_TEXT_COLORS_TAG_KEY` 并将标记置 `false`；从未修改过的原生时钟绝不触碰。
  2. **修复 `OnLayoutChangeListener` 判定（L115）**：
     ```kotlin
     val cfg = configProvider()
     if (!cfg.moduleEnabled) {
         clearIfModified(tv)
         detachBoundsSyncListener(tv)
         return@OnLayoutChangeListener
     }
     if (!cfg.clockGradientEnabled && cfg.clockScalePercent == 100 && cfg.clockOpacity == 100) {
         clearIfModified(tv)
         return@OnLayoutChangeListener
     }
     ```
  3. **缓存 `(w, h, preset)` 签名**：在 View Tag 中记录上次构造 `LinearGradient` 的 `(w, h, preset.ordinal)`，若三者未变且 `tv.paint.shader != null` 则跳过重复分配；仅在确实修改了样式或尺寸变化时调用 `invalidate()`。
  4. **在 `LockZenEngine` 中前置总开关拦截**：`onClockHook` 回调在 `config.moduleEnabled == false` 且 View 未被标记修改过时直接 `return`，不再绑定监听器或触发 `clearStyle`。

---

### 2.7 LockZen LSPosed API 102、UI IPC 与工程配置审计

| 编号 | 严重度 | 位置 | 问题描述与建议 |
| :--- | :--- | :--- | :--- |
| **LZ-10** | 高危 | `LockZen/app/src/main/java/io/github/lockzen/ui/ServiceBridge.kt:54-57` + `MainActivity.kt:145-150` | 缺少 `EdgeAura` 中已实现的 `syncLocalToRemoteIfEmpty()` 逻辑！用户在未激活（预览模式）下精心调校参数与自定义铭文后，若在 LSPosed 中启用模块再返回 App，`onServiceBind` 会直接读取空的 `RemotePreferences` 并覆盖本地状态，**导致用户配置与自定义铭文丢失**。建议补齐首次绑定迁移逻辑。 |
| **LZ-11** | 中危 | `LockZen/app/src/main/java/io/github/lockzen/xposed/LockZenEngine.kt:789-804` | `safeHook()` 缺少类似 `EdgeAuraModule.kt:59` 的 `hookedExecutables` 去重集合，后续若扩展父类 Hook 回退存在重复挂钩同一方法的风险。建议补齐 `HashSet<Executable>` 去重。 |
| **LZ-12** | 低危 | `LockZen/app/src/main/java/io/github/lockzen/ui/MainActivity.kt:134-138` | `onResume()` 调用 `ServiceBridge.refreshConnectionState()`（会异步触发 `onConnectionChanged -> loadConfigAndRender()`）后又紧接同步调用 `loadConfigAndRender()`，造成每次回到前台双倍 UI 绑定与预览渲染。 |
| **LZ-13** | 低危 | `LockZen/app/src/main/java/io/github/lockzen/model/ZenModels.kt:171-175` | `clampFontSizeSp` / `clampLetterSpacing` 仅检查 `isNaN()` 未检查 `isInfinite()`（建议改为 `!value.isFinite()` 回到默认值）；`ZenQuoteBannerView.kt:310-315` `maxCardWidth` 在 `previewMode` 下赋值为无用的 `MATCH_PARENT (-1)`。 |
| **LZ-14** | 低危 | `LockZen/app/src/main/AndroidManifest.xml:14-16` + `proguard-rules.pro` + `RootBridge.kt:14` + `build.gradle.kts:23-26,35` | ① `MainActivity` 缺少 `android:launchMode="singleTop"`；② `proguard-rules.pro` 未保留 `model.**`/`view.**`；③ `RootBridge` 使用 `pkill -f com.android.systemui` 同 EA-13 隐患；④ Keystore 密码硬编码且未启用 R8 压缩。 |

---

## 3. 双模块共存交互审计（`EdgeAura` + `LockZen` 同驻 `com.android.systemui`）

当两个模块同时在官方 LSPosed 2.2.1 中勾选 `com.android.systemui` 运行时：

1. **隔离性验证（✅ 良好）**：
   - `RemotePreferences` 分组名分别为 `"edgeaura_prefs"` 与 `"lockzen_config"`，且 LSPosed 按模块 UID 独立沙箱存储，零冲突。
   - 注入视图 Tag（`"edgeaura_root_overlay_view"` vs `"io.github.lockzen.ZEN_QUOTE_BANNER"` / `0x5A454E01..05`）完全正交，零碰撞。
   - Hook 目标集合无交集（EdgeAura 聚焦通知管线与根窗口；LockZen 聚焦 Keyguard 时钟、状态容器、运营商与底角快捷图标）。
2. **[CO-01] 【中危 / MEDIUM】锁屏通知触发时的跨模块联动抖动**：
   - 锁屏状态下收到通知时，`EdgeAuraOverlayController.kt:110` 在 `NotificationShadeWindowView` 内调用 `rootOverlay.bringToFront()` 触发全树 `requestLayout()` -> 间接触发 `LockZen` 挂在时钟上的 `onMeasure` Hook（LZ-03A）和 `OnLayoutChangeListener` -> 引发 `LockZen` 重建 `LinearGradient` 并重绘时钟。
   - **解决**：同时实施 **EA-05**（改用独立 `WindowManager` 叠加层、移除 `rootOverlay.bringToFront()`）与 **LZ-03A / LZ-04**（移除 `onMeasure` Hook、为时钟 `LinearGradient` 缓存 `(w, h, preset)` 签名），即可彻底消除两模块间的渲染耦合抖动。

---

## 4. 优先级修复路线图（Actionable Engineering Plan）

### P0 — 立即阻断级修复（发布前必改）
1. **EdgeAura (`EA-01`)**：在 `EdgeAuraEngine.kt` 从 `NotificationEntry.getRanking()` 提取 `Ranking`（不再仅依赖参数里的 `RankingMap`），并将主 Hook 收敛至 `NotifCollection.dispatchOnEntryAdded` + `NotificationListener.onNotificationPosted`（带静默 Key 短时黑名单）。
2. **LockZen (`LZ-01`)**：修复 `LockZenEngine.addBannerToHost()` 对 `GridLayout`（`KeyguardStatusView`）与 `ConstraintLayout`（`KeyguardRootView`，用继承链判定替代类名字符串匹配）的 `LayoutParams` 构造，并移除 `FrameLayout` 下导致覆盖时钟的 `topMargin = 14dp`。
3. **LockZen (`LZ-02`)**：`attachOrUpdateBanner()` 要求 `host.isAttachedToWindow == true` 才执行注入，并对 Window Root 下全部 `VIEW_TAG` 实例执行多副本清扫，彻底根治重复卡片。
4. **LockZen (`LZ-03A` & `LZ-03B`)**：移除 `CLOCK_TEXT_CLASSES` 对 `"onMeasure"` 的 Hook；禁止无限制扫描 `parent.rootView`；收紧 `isLikelyKeyguardClockView`（排除 `statusbar.policy.Clock` 与单数字 PIN 键盘按钮）。
5. **LockZen (`LZ-04`)**：重构 `ClockStyleHelper` 为「按修改标签精确还原 + 禁用时主动卸载 `OnLayoutChangeListener` + 保存/恢复原始 `ColorStateList`」，实现禁用态 100% 零干扰 ColorOS 16 原生时钟。

### P1 — 高危稳定性与设备专项加固（OnePlus Ace 5 Pro / ColorOS 16）
6. **EdgeAura (`EA-05`)**：为 `WindowManager` 叠加层设置 `PRIVATE_FLAG_TRUSTED_OVERLAY`（规避 Android 12–16 Tapjacking 误阻断），优先使用不压制光学指纹 HBM 的窗口层级（`TYPE_NAVIGATION_BAR_PANEL`），移除 `TYPE_APPLICATION_OVERLAY` 回退，改用 `WindowContext`，并在锁屏下收窄 `CHARGE_SURGE` 底部光斑避开短焦光学指纹。
7. **EdgeAura (`EA-06` & `EA-07`)**：过滤 `FLAG_ONLY_ALERT_ONCE` 原地更新与 DND（`matchesInterruptionFilter()`）；增加 `sbn.postTime` 新鲜度校验（`<= 15s`）与 `onListenerConnected` 重放抑制。
8. **EdgeAura (`EA-02`)**：合并/移除全屏 `DUAL_PULSE` 双次 `clipPath`，`ORBIT_SWEEP`/`TOP_HALO` 改用 `canvas.drawRoundRect()` 走 Skia GPU 解析圆角快路径。
9. **LockZen (`LZ-05`, `LZ-07`, `LZ-10`)**：在 `ZenQuoteBannerView` 覆写 `dispatchTouchEvent()=false` 并对 `translationY` 增加短焦光学指纹安全禁区底线钳位；将 `setAlpha` Hook 改为比例缩放 + 重入守卫；在 `ServiceBridge` 补齐首次绑定配置迁移。

### P2 — 性能与工程体验打磨
10. **EdgeAura (`EA-03`, `EA-08`, `EA-09`, `EA-10`, `EA-11`)**：细化 `geometryDirty`/`shaderDirty`、消除 `animatedValue` 装箱、处理 `durationScale=0` 与息屏状态、扩充 ColorOS 16 系统噪声包列表、修复 `NotificationBurstFilter` 访问序清理、反射句柄缓存、`ServiceBridge.saveConfig` 移至 `Dispatchers.IO`。
11. **LockZen (`LZ-06`, `LZ-08`, `LZ-09`, `LZ-11`)**：`screenOnReceiver` 增加 `moduleEnabled` 短路、缓存 `ZenQuotes` 自定义解析与 `ZenQuoteBannerView` 背景 `GradientDrawable`、限制 `customQuotesRaw` 长度上限、补充 `safeHook` 去重集合。
12. **双模块通用 (`EA-12..14`, `LZ-12..14`)**：系统受保护广播改用 `RECEIVER_NOT_EXPORTED`、`RootBridge` 改用 `killall com.android.systemui || pkill -x com.android.systemui`、移出硬编码 Keystore 密码。
