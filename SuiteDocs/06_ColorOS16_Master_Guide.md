# 一加 Ace 5 Pro (PKR110) · ColorOS 16 · LSPosed 2.2.1 (API 102) 总装、使用与急救手册

> 本手册基于当前这台 **一加 Ace 5 Pro (`PKR110`)** 的实机诊断快照（`PKR110_16.0.7.200(CN01B80P02)`）与全部自研 API 102 模块源码精准校对编写，所有包名、路径、Settings 键名、作用域与命令均可直接复制执行。

---

## 快速目录

- [0. 实机基准档案与套件总览](#0-实机基准档案与套件总览)
- [1. 一键批量安装脚本（电脑 ADB & 手机 Root 终端）](#1-一键批量安装脚本电脑-adb--手机-root-终端)
- [2. LSPosed 2.2.1 (API 102) 作用域与重启指南](#2-lsposed-221-api-102-作用域与重启指南)
- [3. KernelSU / APatch / Magisk 授权与排错（含 ARB 提醒）](#3-kernelsu--apatch--magisk-授权与排错含-arb-提醒)
- [4. 急救逃生方案（防变砖 / 防 SystemUI 闪退 · 10 秒恢复）](#4-急救逃生方案防变砖--防-systemui-闪退--10-秒恢复)
- [5. 一键收集所有模块诊断日志的单行 Root 命令](#5-一键收集所有模块诊断日志的单行-root-命令)

---

## 0. 实机基准档案与套件总览

### 0.1 本机已验证环境参数

| 项目 | 实机验证值 |
| :--- | :--- |
| **机型 / 型号** | 一加 Ace 5 Pro · `PKR110` |
| **系统版本** | ColorOS 16 · `PKR110_16.0.7.200(CN01B80P02)` · Android 16 (API 36.0) |
| **硬件规格** | 骁龙 8 至尊版 · 12.0 GB RAM · 6100 mAh 冰川电池 (100W 闪充) · `arm64-v8a (4K)` |
| **屏幕物理尺寸** | 6.78 英寸 · 物理分辨率 `1264 × 2780`（`mCropHint=Rect(0, 0 - 1264, 2780)`） |
| **LSPosed 环境** | `LSPosed 2.2.1 (7912)` · `libxposed API 102` · Dex 优化器包装已挂载 · API 调用保护已启用 |
| **LSPosed 管理器** | 寄生模式，宿主包名 `com.android.shell`（入口：通知栏或拨号盘 `*#*#5776733#*#*`） |
| **三大核心目标进程** | `system` (`system_server`)、`com.android.systemui`（含默认 `ImageWallpaper`）、`com.android.launcher` |
| **ColorOS 关键伴生包** | `com.oplus.wallpapers`、`com.oplus.themestore`、`com.heytap.pictorial`、`com.oplus.keyguard.clock.base`、`com.oplus.keyguard.personality.clocks`、`com.oplus.keyguard.style.widgets`、`com.android.wallpaper.livepicker` |
| **关键系统文件与键** | 壁纸目录 `/data/system/users/0/{wallpaper,wallpaper_orig,wallpaper_lock,wallpaper_lock_orig,wallpaper_info.xml}`（Android 16 为 ABX 二进制 XML）；Secure 键 `ui_night_mode`、`oplus_customize_settings_dark_wallpaper`、`Setting_Inspiration_Theme_Type`、`oplus_sysui_qs_tiles`、`no_frozen`；System 键 `systemui_lockWallpaper` |

### 0.2 推荐装机组合与模块清单

#### 方案 A（推荐主力）：2-APK 精简全能方案
仅装 2 个聚合模块即可覆盖全部视觉美学 + 日常高频效率功能，内存占用最低、Hook 零重复：

| 模块 | 中文名 | 包名 (`applicationId`) | 推荐 APK 文件名 | 核心定位 |
| :--- | :--- | :--- | :--- | :--- |
| **ColorOSNova** | 星辰美学 | `io.github.colorosnova` | `ColorOSNova-v1.0.0-signed.apk` | **6 合 1 旗舰视觉美学**：明暗双壁纸 + 灵动状态栏 + 曲面极光 + 毛玻璃桌面/通知 + 灵动小白条 + 禅意锁屏（内置 `FeatureGuard` 故障隔离） |
| **QuickFlow** | 灵犀效率 | `io.github.quickflow` | `QuickFlow-v1.0.0-signed.apk` | **全能效率与盲操**：息屏音量键切歌/手电筒、状态栏双击息屏/横滑调亮/长按动作、解 `FLAG_SECURE` 防截屏黑屏 + 全应用分屏小窗、剪贴板静默与短语库、清爽通知净化、充电不亮屏、180° 旋转、原生控制中心「咖啡因常亮 / 高级重启」磁贴 |

#### 方案 B（按需自由加装）：6 大可选便利专精模块
与 2-APK 方案完全独立解耦，可按个人习惯挑装或全装：

| 模块 | 包名 (`applicationId`) | 推荐 APK 文件名 | 核心功能与搭配说明 |
| :--- | :--- | :--- | :--- |
| **VolumePro** | `io.github.volumepro` | `VolumePro-v1.0.0-signed.apk` | 30 级精细媒体音量步进、强制默认调媒体音量、关闭高音量安全弹窗、音量面板自动收起时长、按应用记忆音量并退出恢复 |
| **AppVault** | `io.github.appvault` | `AppVault-v1.0.0-signed.apk` | 多任务卡片防窥/模糊（Recents Privacy）、单应用常亮防息屏、单应用或全局 120Hz 刷新率锁定 |
| **HapticCraft** | `io.github.hapticcraft` | `HapticCraft-v1.0.0-signed.apk` | 线性马达触感工坊：震动强度/时长曲线缩放、多套波形预设、夜间勿扰柔和减震（默认 23:00–07:00 衰减 50%）、充电/满电/解锁/截屏专属事件触感（自动放行来电与闹钟） |
| **AutoClean** | `io.github.autoclean` | `AutoClean-v1.0.0-signed.apk` | 深度通知净化与档案库：屏蔽 USB 调试 / 输入法切换 / VPN / 后台悬浮窗 / 系统更新等系统顽固常驻通知，支持自定义正则丢弃/静音，并归档最近 250 条历史至 `history.jsonl` |
| **FloatDock** | `io.github.floatdock` | `FloatDock-v1.0.0-signed.apk` | 屏幕左/右侧单手毛玻璃悬浮把手 + 6 扇区快捷轮盘，支持横屏自动隐藏（**仅需 SystemUI 作用域，免重启手机**） |
| **ScreenTone** | `io.github.screentone` | `ScreenTone-v1.0.0-signed.apk` | OLED 护眼色温与极暗滤镜：5 套调色预设、夜间自动定时护眼、按应用独立显示策略与低亮度提亮兜底 |

> **⚠️ 冲突与重叠提示（务必阅读）**：
> 1. **`ColorOSNova` 与独立 6 件套互斥**：如果你安装了 `ColorOSNova`（`io.github.colorosnova`），**切勿**同时在 LSPosed 中启用以下独立旧版模块，否则会对同一处系统 View / Service 重复挂载 Hook 造成叠层错位或闪退：
>    - `DualWall` (`io.github.dualwall`) · `PulseBar` (`io.github.pulsebar`) · `EdgeAura` (`io.github.edgeaura`) · `GlassDock` (`io.github.glassdock`) · `LiquidNav` (`io.github.liquidnav`) · `LockZen` (`io.github.lockzen`)
> 2. **`QuickFlow` 与 `AutoClean` 通知过滤轻微重叠**：两者均提供屏蔽 USB 调试/输入法/后台通知与关键词过滤。如果两个都装，建议只在一处开启同类过滤开关（推荐日常轻量放 `QuickFlow`，需要正则规则与历史归档则关闭 `QuickFlow` 的通知过滤，交由 `AutoClean` 统一接管）。

---

## 1. 一键批量安装脚本（电脑 ADB & 手机 Root 终端）

> **准备动作**：将待安装的 `*-signed.apk` 集中放在同一个文件夹：
> - 电脑端示例目录：`./ColorOS16Suite/`
> - 手机端示例目录：`/sdcard/Download/ColorOS16Suite/`
>
> **全部命令均采用 `-r` 覆盖安装参数，切勿先卸载旧版！（原因见 [第 2.4 节](#24-黄金铁律为什么更新重装千万不要先卸载)）**

### 1.1 电脑端 ADB 一键脚本（macOS / Linux `bash`）

保存为 `install_suite_adb.sh`，赋予权限 `chmod +x install_suite_adb.sh` 后运行：
- 仅装推荐 2-APK：`./install_suite_adb.sh --core`
- 装 2-APK + 6 个可选便利模块：`./install_suite_adb.sh --all`
- 仅加装 6 个可选便利模块：`./install_suite_adb.sh --extra`

```bash
#!/usr/bin/env bash
set -euo pipefail

APK_DIR="${APK_DIR:-./ColorOS16Suite}"
MODE="${1:---core}" # 可选: --core | --all | --extra

CORE_APKS=(
  "ColorOSNova-v1.0.0-signed.apk"
  "QuickFlow-v1.0.0-signed.apk"
)

EXTRA_APKS=(
  "VolumePro-v1.0.0-signed.apk"
  "AppVault-v1.0.0-signed.apk"
  "HapticCraft-v1.0.0-signed.apk"
  "AutoClean-v1.0.0-signed.apk"
  "FloatDock-v1.0.0-signed.apk"
  "ScreenTone-v1.0.0-signed.apk"
)

echo ">>> [1/3] 检测 ADB 设备连接..."
adb get-state >/dev/null
MODEL="$(adb shell getprop ro.product.model | tr -d '\r')"
VER="$(adb shell getprop ro.build.display.id | tr -d '\r')"
SDK="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
echo "已连接设备: ${MODEL} | 系统: ${VER} | API ${SDK}"
if [[ "${MODEL}" != *"PKR110"* ]]; then
  echo "⚠️  提示：当前连接机型为 ${MODEL}（非 PKR110），按回车继续或 Ctrl+C 取消..."
  read -r
fi

TARGETS=()
case "${MODE}" in
  --core)  TARGETS=("${CORE_APKS[@]}") ;;
  --extra) TARGETS=("${EXTRA_APKS[@]}") ;;
  --all)   TARGETS=("${CORE_APKS[@]}" "${EXTRA_APKS[@]}") ;;
  *) echo "用法: $0 [--core | --extra | --all]"; exit 1 ;;
esac

echo ">>> [2/3] 开始覆盖安装（保留所有配置与作用域）..."
OK=0
SKIP=0
for apk in "${TARGETS[@]}"; do
  full="${APK_DIR}/${apk}"
  if [[ ! -f "${full}" ]]; then
    # 兼容通配最新版本号（例如 ColorOSNova-v1.2.0-signed.apk）
    prefix="${apk%%-v*}"
    matched="$(ls -t "${APK_DIR}/${prefix}"*.apk 2>/dev/null | head -n 1 || true)"
    if [[ -n "${matched}" ]]; then
      full="${matched}"
    else
      echo "  [跳过] 未找到: ${apk}"
      ((SKIP+=1))
      continue
    fi
  fi
  echo "  [安装] $(basename "${full}")"
  adb install -r -d "${full}"
  ((OK+=1))
done

echo ">>> [3/3] 安装完成：成功 ${OK} 个，跳过 ${SKIP} 个。"
echo "下一步：打开 LSPosed 管理器（或各模块内一键申请作用域）勾选启用；"
echo "涉及 system 作用域的模块首次启用/升级后请执行: adb reboot"
```

### 1.2 电脑端 ADB 一键脚本（Windows `PowerShell`）

在存放 APK 的目录打开 PowerShell，直接运行：

```powershell
# 推荐主力 2-APK 方案；若需安装全部 8 个，将 $InstallExtra 改为 $true
$ApkDir = ".\ColorOS16Suite"
$InstallExtra = $false

$Core = @("ColorOSNova", "QuickFlow")
$Extra = @("VolumePro", "AppVault", "HapticCraft", "AutoClean", "FloatDock", "ScreenTone")
$List = if ($InstallExtra) { $Core + $Extra } else { $Core }

$model = (adb shell getprop ro.product.model).Trim()
$ver   = (adb shell getprop ro.build.display.id).Trim()
Write-Host "已连接设备: $model ($ver)" -ForegroundColor Cyan

foreach ($name in $List) {
    $file = Get-ChildItem -Path $ApkDir -Filter "$name*.apk" -ErrorAction SilentlyContinue |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $file) {
        Write-Host "[跳过] 未找到 $name*.apk" -ForegroundColor Yellow
        continue
    }
    Write-Host "[覆盖安装] $($file.Name) ..." -ForegroundColor Green
    adb install -r -d $file.FullName
}
Write-Host "全部安装完成！涉及 system 作用域的首次激活或更新请重启手机。" -ForegroundColor Cyan
```

### 1.3 手机端 Root 终端一键安装脚本（Termux / MT 管理器终端）

先把 APK 放进手机 `/sdcard/Download/ColorOS16Suite/`，在 Termux 先输入 `su` 切换到 `#` Root 提示符（若遇 `su: command not found` 请先看 [第 3.1 节](#31-彻底解决-termux-su-command-not-found)），然后粘贴执行：

#### A. 仅装 2-APK 精简全能方案（推荐单行）

```sh
DIR=/sdcard/Download/ColorOS16Suite; for p in ColorOSNova QuickFlow; do f=$(ls -t "$DIR"/${p}*.apk 2>/dev/null | head -n 1); [ -f "$f" ] || { echo "跳过: $p"; continue; }; echo "安装: $(basename "$f")"; pm install -r -d "$f" || { sz=$(stat -c%s "$f"); cat "$f" | pm install -r -d -S "$sz"; }; done
```

#### B. 安装全部 8 个（2-APK 主力 + 6 个可选便利模块）

```sh
DIR=/sdcard/Download/ColorOS16Suite; for p in ColorOSNova QuickFlow VolumePro AppVault HapticCraft AutoClean FloatDock ScreenTone; do f=$(ls -t "$DIR"/${p}*.apk 2>/dev/null | head -n 1); [ -f "$f" ] || { echo "跳过: $p"; continue; }; echo "安装: $(basename "$f")"; pm install -r -d "$f" || { sz=$(stat -c%s "$f"); cat "$f" | pm install -r -d -S "$sz"; }; done
```

> **💡 为什么命令里带了 `cat "$f" | pm install -r -d -S "$sz"` 兜底？**
> ColorOS 16 / Android 16 对 `/sdcard/` 的 FUSE 挂载层有时会阻止 `system_server` 下的 `PackageInstaller` 直接打开路径导致 `Failure [INSTALL_FAILED_INVALID_URI]` 或权限拒绝；通过标准输入流式喂给 `pm install -S <字节数>` 可 100% 绕过路径权限限制，稳定静默覆盖安装！

### 1.4 从「独立 6 件套」平滑切换到 `ColorOSNova`（星辰美学）

如果此前已经在手机上装了独立的 `DualWall / PulseBar / EdgeAura / GlassDock / LiquidNav / LockZen`：
1. 先打开 **LSPosed 管理器 → 模块**，关闭这 6 个独立模块的启用开关。
2. 安装 `ColorOSNova-v1.0.0-signed.apk` 并在 LSPosed 中启用它（勾选 `系统框架`、`系统界面`、`桌面`）。
3. 确认独立版已无需保留后，再卸载旧独立版（可选单行清理）：
   ```sh
   for pkg in io.github.dualwall io.github.pulsebar io.github.edgeaura io.github.glassdock io.github.liquidnav io.github.lockzen; do pm uninstall "$pkg" 2>/dev/null; done
   ```
4. 重启手机一次，打开「星辰美学」重新检查 6 个子模块开关即可。

### 1.5 安装后的 2 个顺手初始化动作
- **控制中心磁贴**：下拉 ColorOS 16 控制中心 → 右上角编辑磁贴 → 把 `QuickFlow` 提供的 **「咖啡因常亮」** 与 **「高级重启」** 拖入常用面板（同时在 `QuickFlow` 内允许通知权限，以便常亮倒计时通知正常驻留）。
- **墓碑保活**：在系统「设置 → 应用 → 应用管理 → 灵犀效率 → 耗电管理」中设为 **「允许后台活动」**，防止 `CaffeineKeepAliveService` 长时间常亮时被 ColorOS 16 墓碑冻结。

---

## 2. LSPosed 2.2.1 (API 102) 作用域与重启指南

### 2.1 全模块作用域与生效方式对照矩阵

所有本套模块均在 `META-INF/xposed/module.prop` 中声明：
`minApiVersion=101` / `targetApiVersion=102` / `staticScope=true` / `exceptionMode=protective` / `autoHotReload=false`

| 分组 | 模块 | 包名 | 必填 LSPosed 作用域 | 首次启用 / 更新 APK 后生效方式 | 日常改 App 开关与参数 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **主力 2-APK** | **ColorOSNova**（星辰美学） | `io.github.colorosnova` | `system`（系统框架）<br>`com.android.systemui`（系统界面）<br>`com.android.launcher`（桌面） | **必须重启手机**（含 `system`）；若仅调试 SystemUI/桌面子功能可单独杀进程 | 6 组 `RemotePreferences` **实时热生效** |
| **主力 2-APK** | **QuickFlow**（灵犀效率） | `io.github.quickflow` | `system`（系统框架）<br>`com.android.systemui`（系统界面） | **必须重启手机**（含 `system`）；仅刷新状态栏手势可 `killall com.android.systemui` | `quickflow_config` **实时热生效** |
| **可选便利** | **FloatDock**（侧边轮盘） | `io.github.floatdock` | 仅 `com.android.systemui` | **免重启手机！** `killall com.android.systemui` 2 秒生效 | `floatdock_config` **实时热生效** |
| **可选便利** | **VolumePro** | `io.github.volumepro` | `system`<br>`com.android.systemui` | **必须重启手机**（含 `system`） | `volumepro_config` **实时热生效** |
| **可选便利** | **AppVault** | `io.github.appvault` | `system`<br>`com.android.systemui` | **必须重启手机**（含 `system`） | `appvault_config` **实时热生效** |
| **可选便利** | **HapticCraft** | `io.github.hapticcraft` | `system`<br>`com.android.systemui` | **必须重启手机**（含 `system`） | `hapticcraft_config` **实时热生效** |
| **可选便利** | **AutoClean** | `io.github.autoclean` | `system`<br>`com.android.systemui` | **必须重启手机**（含 `system`） | `autoclean_config` **实时热生效** |
| **可选便利** | **ScreenTone** | `io.github.screentone` | `system`<br>`com.android.systemui` | **必须重启手机**（含 `system`） | `screentone_config` **实时热生效** |
| *独立备选* | *PulseBar / EdgeAura / LiquidNav / LockZen* | `io.github.{pulsebar,edgeaura,liquidnav,lockzen}` | 仅 `com.android.systemui` | **免重启手机！** `killall com.android.systemui` 2 秒生效 | 实时热生效 |
| *独立备选* | *GlassDock* | `io.github.glassdock` | `com.android.launcher`<br>`com.android.systemui` | **免重启手机！** 重启桌面 + SystemUI 3 秒生效 | 实时热生效 |
| *独立备选* | *DualWall* | `io.github.dualwall` | 仅 `system`（系统框架） | **必须重启手机**（含 `system`） | 实时热生效 |

### 2.2 常用热重启命令速查（区分场景，别白重启手机！）

1. **只需刷新 SystemUI（约 2 秒黑屏闪回锁屏，应用不会关闭）**：
   - 适用：`FloatDock`、`PulseBar`、`EdgeAura`、`LiquidNav`、`LockZen`，或仅想重挂 `ColorOSNova` / `QuickFlow` 的状态栏/锁屏/小白条界面 Hook。
   ```sh
   su -c "killall com.android.systemui || pkill -f com.android.systemui"
   ```
2. **只需刷新桌面 + SystemUI（约 3 秒生效）**：
   - 适用：独立版 `GlassDock`，或 `ColorOSNova` 桌面毛玻璃胶囊重挂载。
   ```sh
   su -c "am force-stop com.android.launcher; killall com.android.systemui"
   ```
3. **涉及 `system`（系统框架 `system_server`）的首次激活或更新 APK**：
   - 适用：`ColorOSNova`、`QuickFlow`、`VolumePro`、`AppVault`、`HapticCraft`、`AutoClean`、`ScreenTone`、`DualWall`。
   - **为什么不能用 `killall` 或软重启替代？**
     LSPosed API 102 的 `onSystemServerStarting()` 仅在开机启动 `system_server` 的最初几百毫秒内触发一次；而且在 Android 16 / ColorOS 16 上执行 `setprop ctl.restart zygote`（软重启）虽然会重建 `system_server`，但部分底层 Binder 状态与 SELinux 上下文偶发异常，因此 **首次激活或更新模块代码后，强烈建议直接完整重启手机**：
   ```sh
   su -c "reboot"
   ```
   > **提示**：装好 `QuickFlow` 后，下拉控制中心点 **「高级重启」磁贴** 即可一键触发「重启 SystemUI / 重启桌面 / 完整重启 / Recovery / Bootloader」，不用每次进终端敲命令。

### 2.3 API 102 实用技巧（LSPosed 2.2.1 专属）
- **一键自动申请作用域**：所有模块都支持 API 102 的 `XposedService.requestScope()` + `staticScope=true`。在 LSPosed 开启模块总开关后，直接打开模块 App 点击顶部「申请作用域」按钮，系统会弹出确认框一次性勾好全部精准作用域，无需手动在几百个系统应用里翻找 `com.android.systemui` 或 `com.android.launcher`！
- **隐藏桌面图标后如何打开设置页**：所有模块均在 `AndroidManifest.xml` 中注册了 `de.robv.android.xposed.category.MODULE_SETTINGS`。隐藏桌面图标后，从 **LSPosed 管理器（`com.android.shell`）→ 模块 → 点击对应模块名** 即可直接进入设置界面。
- **ColorOS 16 系统框架名称提示**：在 LSPosed 2.2.1 中文界面中，作用域 `system` 显示为 **「系统框架」**（图标为小机器人 / Android 系统），`com.android.systemui` 显示为 **「系统界面」**，`com.android.launcher` 显示为 **「系统桌面」**。

### 2.4 黄金铁律：为什么更新重装千万不要先卸载！

> **🚫 严禁「先卸载旧版 → 再装新版」！更新任何模块都必须直接覆盖安装（`adb install -r` / `pm install -r` / 文件管理器直接点新版 APK 点击「更新」）。**

本套所有模块均使用固定 Release Keystore（V1/V2/V3 签名），签名永久一致，支持无缝覆盖升级。**一旦先卸载，会瞬间触发以下 5 重损失**：

1. **API 102 `RemotePreferences` 与 `RemoteFile` 全部清空**：LSPosed 守护进程（`lspd`）会在收到卸载广播时彻底销毁该模块在系统侧托管的远程配置与远程文件——你在 `ColorOSNova` 中选好的 4 组壁纸原图、电量条渐变、极光配色、毛玻璃参数、在 `QuickFlow` 中保存的短语库、在 `AutoClean` / `VolumePro` / `AppVault` / `HapticCraft` / `ScreenTone` 中精调的规则会 **100% 归零丢失**。
2. **LSPosed 模块开关与作用域全部重置**：重装后模块默认处于「未启用」状态，必须重新进 LSPosed 打开开关、重新勾作用域、再重启手机。
3. **Root 授权自动失效**：卸载重装后 Android 会分配全新的应用 UID；KernelSU / APatch / Magisk 的授权均按 UID 绑定，原授权立即作废，必须重新打开 Root 管理器再次授权。
4. **控制中心磁贴与通知权限重置**：`QuickFlow` 的「咖啡因常亮」「高级重启」磁贴会从 `oplus_sysui_qs_tiles` 移除，需要重新编辑控制中心拖回并重新授权通知权限。
5. **系统持久化目录与空配置失配**：`/data/system/users/0/colorosnova/state.json` 等系统侧快照与新装的空白配置不同步，还需手动「立即校准」。

---

## 3. KernelSU / APatch / Magisk 授权与排错（含 ARB 提醒）

### 3.1 彻底解决 Termux `su: command not found`（本机实踩排错）

在之前给这台 `PKR110` 抓诊断日志时，Termux（zsh `➜ sdcard`）直接敲 `su -c '...'` 报了 `su: command not found`，随后切换到交互式 `su` 才成功变成 `# sdcard`。这在 **KernelSU / KernelSU Next / APatch** 设备上是最高频的新手坑，根因和根治办法如下：

#### 原因 1（最常见）：Root 管理器未放行 Termux，内核直接「隐身」了 `su`
与传统 Magisk 返回 `Permission denied` 不同，**KernelSU / APatch 默认采用白名单隐藏机制**：只要没在管理器里给 `com.termux` 打开超级用户开关，内核直接对 Termux 隐藏 `/system/bin/su`，所以 Shell 报的是 `su: command not found`！
- **解决方法**：
  1. 打开 **KernelSU / KernelSU Next / APatch 管理器 → 超级用户（Superuser）**。
  2. 搜索 `Termux`（`com.termux`），**打开 Root 授权开关**。
  3. **彻底退出 Termux**（在终端输入 `exit` 并从多任务划掉后台），重新打开 Termux 再敲 `su`，看到提示符变为 `#` 即成功！

#### 原因 2：Termux 自身 `PATH` 隔离（Magisk / 部分终端环境常见）
Termux 默认 `PATH` 只包含 `$PREFIX/bin`，有时不包含系统二进制路径：
- **永久修复（本机 Termux 使用 zsh，写入 `~/.zshrc`）**：
  ```sh
  echo 'export PATH="$PATH:/system/bin:/vendor/bin:/debug_ramdisk:/sbin"' >> ~/.zshrc
  source ~/.zshrc
  ```
- **或安装 Termux 官方封装 `tsu`**：
  ```sh
  pkg install -y tsu
  tsu
  ```

#### 原因 3：避开 Termux 两个实战小坑（实机亲测）
1. **避免直接粘贴超长多行 `su -c '...'`**：Termux 粘贴带换行的单引号命令容易在 zsh 中错行截断。建议先敲 `su` 回车进入 `#` Root 环境，再粘贴单行命令；或把脚本存成 `/sdcard/run.sh` 后执行 `su -c "sh /sdcard/run.sh"`。
2. **ColorOS 16 的 `settings list` 用 `grep` 必须加 `-a`**：ColorOS 16 的 `settings list system/secure` 中混有特殊控制字符，直接 `grep` 会提示 `grep: (standard input): binary file matches` 并跳过后续匹配！**务必使用 `grep -aiE`**（强制按文本处理）。

---

### 3.2 模块 Root 授权清单（哪些需要给？为什么？）

> **核心原则**：所有 Xposed Hook 代码由 LSPosed 直接注入 `system_server` / `SystemUI` / `Launcher` 运行，**Hook 功能本身不需要给模块 App 授予 Root 权限**！模块 App 申请 Root **仅用于 UI 里的预览读取、日志查看与一键重启快捷按钮**。

| 模块 | 是否建议给 Root | 授权后解锁的 UI 功能 | 不给 Root 的影响 |
| :--- | :---: | :--- | :--- |
| **ColorOSNova** (`io.github.colorosnova`) | **强烈建议** | 1. 读取 `/data/system/users/0/colorosnova/state.json` 并流式同步 4 张系统自动捕获壁纸的缩略图（避免 SELinux 权限报错）<br>2. App 内「一键重启 SystemUI / 桌面」与「切换深浅色测试 (`cmd uimode night`)」<br>3. 统一日志中心合并查看 `engine.log` + `logcat -s ColorOSNova` | **Hook 与双壁纸自动切换照常工作**，仅 App 内看不到系统捕获缩略图、日志与一键重启按钮 |
| **QuickFlow** (`io.github.quickflow`) | **强烈建议** | 1. 控制中心 **「高级重启」磁贴**（重启 SystemUI / 桌面 / 软重启 / 完整重启 / Recovery / Bootloader）<br>2. 查看 `/data/system/users/0/quickflow/engine.log` 与 `blocked.log`（最近 30 条拦截记录） | 手势/音量键/分屏/剪贴板/咖啡因磁贴均正常工作，仅「高级重启」磁贴和日志查看不可用 |
| **AutoClean** (`io.github.autoclean`) | **建议** | 读取 `/data/system/users/0/autoclean/` 下的 `history.jsonl`、`status.json`、`engine.log` | 通知拦截 Hook 照常工作，仅 App 内历史档案页无法直接读文件 |
| **其他模块** (`VolumePro` / `AppVault` / `HapticCraft` / `FloatDock` / `ScreenTone` / 独立版) | **按需授权** | 仅用于 App 内「一键重启 SystemUI / 桌面」和「一键查看 Logcat 诊断日志」 | 不给 Root 完全不影响核心功能，日志可直接在 LSPosed 管理器 → 日志 中查看 |

#### Root 管理器协同检查要点
- **Zygisk 唯一性原则**：
  - KernelSU / KernelSU Next / APatch：安装 **Zygisk Next** 或 **ReZygisk**，切勿同时装两个 Zygisk 实现。
  - Magisk：启用自带 Zygisk **或** 安装 Zygisk Next（二选一，装 Zygisk Next 时关闭 Magisk 自带 Zygisk）。
- **切勿对本套模块开启「强制拒绝列表 / 隐藏列表」**：虽说模块自身不被自己 Hook，但误把 `com.android.systemui`、`com.android.launcher` 或 `com.android.shell` 加入排除列表会导致 LSPosed 注入失败或管理器无法打开！
- **KernelSU / APatch 的 Umount Modules**：在超级用户页确认对 `Termux`、`ColorOSNova`、`QuickFlow` **不要勾选** 隐藏模块挂载（默认授权 Root 的应用会自动跳过 Umount）。

---

### 3.3 一加 Ace 5 Pro (`PKR110`) · ColorOS 16 防回滚（ARB）与 OTA 升级温馨提醒

> **🛡️ 高风险硬件熔断警告（一加骁龙 8 至尊版机型特别必读）**

一加骁龙 8 至尊版平台（含 **一加 Ace 5 Pro `PKR110`**）在 ColorOS 16 固件线上启用了严格的 **Anti-Rollback (ARB) 防回滚机制**（高通硬件级 QFPROM 熔断索引递增）：

1. **严禁跨大版本或跨关键安全补丁强行降级**：一旦手机刷入并启动了更高版本（如 `PKR110_16.0.7.200` 及后续新版本）触发 ARB 索引升级，**绝对不要**通过 Fastboot 线刷、第三方 9008 包或降级包强刷旧版本底包（尤其是旧版 `xbl` / `abl` / `boot` / `init_boot`），否则可能触发硬件校验失败导致 **无法开机的硬砖**（只能送官方售后救砖）。
2. **严禁混刷不同版本号的 `init_boot.img` / `boot.img`**：哪怕只是小版本号差了一位，用旧版本提取的修补镜像去刷高版本系统，也极易卡 Fastboot 或无限重启！
3. **ColorOS 16 升级 OTA 保 Root + 保 LSPosed 黄金 5 步法**：
   - **第 1 步（先留底）**：在电脑备份一份**当前版本 `PKR110_16.0.7.200` 的原厂未修补 `init_boot.img` 与 `boot.img`**（留作救急，升级后同步替换为新版原厂镜像）。
   - **第 2 步（先避险）**：大版本 OTA 更新前，建议先在 LSPosed 管理器中**暂时关闭涉及 `system` 作用域的模块**（如 `ColorOSNova`、`QuickFlow`），等新系统正常开机后再逐一重新打开（配置全部保留）。
   - **第 3 步（用全量包）**：优先使用同区域国行 **完整全量包（Full OTA）** 在系统本地更新中刷入，避免增量包校验失败。
   - **第 4 步（切勿立刻点重启！）**：系统更新进度条跑完弹出「立即重启」时**千万不要点**！立刻切回桌面打开你的 Root 管理器执行 **「安装到未使用的槽位（OTA 后）」**（Magisk / KernelSU LKM 走 `init_boot`；KernelSU GKI / APatch 走内核 `boot`，遵循你当前的 Root 安装方式），等显示安装完成后再从 Root 管理器点击重启！
   - **第 5 步（防系统更新骚扰）**：如果打算长期停留在当前稳定版本 `16.0.7.200`，可在 `AutoClean` 中勾选屏蔽系统更新常驻通知（无需精简冻结核心更新服务以免破坏系统完整性）。

---

## 4. 急救逃生方案（防变砖 / 防 SystemUI 闪退 · 10 秒恢复）

> **先吃定心丸**：本套全部模块均在 `module.prop` 开启了 `exceptionMode=protective`，且 `ColorOSNova` 对 6 大子引擎实现了 `FeatureGuard` 异常隔离、所有系统反射 Hook 均带安全捕获回退。即便 ColorOS 16 某次 OTA 改了内部类名，模块通常只会安静跳过该子功能并记一条日志，**不会拖死系统**。
>
> 但万一遇到极端冲突、SystemUI 闪退循环或开机异常，请按故障现象直接选用 **L1 → L4** 对应的 10 秒逃生方案！

### L1 急救：SystemUI 反复闪退 / 黑屏闪锁屏，但能连 ADB（10 秒恢复，零数据丢失）

#### 方法 1A：精准禁用单个疑似冲突模块（不卸载、不丢配置！）
```bash
# 例：单独暂停 ColorOSNova 或 QuickFlow，10 秒内恢复 SystemUI
adb shell pm disable-user --user 0 io.github.colorosnova
adb shell su -c "killall com.android.systemui"
# 如果涉及 system_server 异常，改为重启手机：
# adb reboot

# 排查修复后重新恢复启用（配置与壁纸完好无损）：
adb shell pm enable io.github.colorosnova
```

#### 方法 1B：一键暂停全部套件模块（核按钮，同样不丢任何配置！）
```bash
adb shell 'for p in io.github.colorosnova io.github.quickflow io.github.volumepro io.github.appvault io.github.hapticcraft io.github.autoclean io.github.floatdock io.github.screentone io.github.dualwall io.github.pulsebar io.github.edgeaura io.github.glassdock io.github.liquidnav io.github.lockzen; do pm disable-user --user 0 "$p" 2>/dev/null; done'
adb reboot
```

#### 方法 1C：一键仅禁用 LSPosed 框架本身（保留全部模块与所有配置！）
```bash
adb shell su -c 'for d in /data/adb/modules/*lsposed*; do [ -d "$d" ] && touch "$d/disable" && echo "Disabled: $d"; done; reboot'
```
- 开机后手机立刻回到 **100% 原生纯净状态**（Root 仍在，仅 LSPosed 暂停）。
- 进系统后删除 `disable` 文件即可恢复：
  ```bash
  adb shell su -c 'rm -f /data/adb/modules/*lsposed*/disable && reboot'
  ```

---

### L2 急救：OTA 后卡开机动画 / 无限重启 / 连不上 ADB（无需电脑，按键 10 秒进安全模式！）

> 适用于出门在外没有电脑、或者手机卡在开机阶段进不去桌面的紧急情况。

1. **先强制硬重启**：长按 **「电源键 + 音量上键」约 10 秒**，直到屏幕彻底黑屏并震动重启。
2. **在看到一加 Logo / 开机动画瞬间，按你的 Root 方案触发安全模式**：
   - **KernelSU / KernelSU Next**：在开机 Logo 出现后，**连续短按 3 次「音量下键」**（间隔约 0.5 秒），触发 KernelSU 安全模式，内核会自动跳过加载所有模块（含 Zygisk 与 LSPosed），直接纯净进入桌面！
   - **APatch**：同样在开机出现一加 Logo 后 **连续短按 3 次「音量下键」**，自动禁用所有 APM 模块纯净开机。
   - **Magisk**：在一加开机动画出现后 **持续按住「音量下键」不松手**，直到进入锁屏且左下角出现 **「安全模式」** 水印。此时 Magisk 已自动给全部模块写入 `disable` 标志，再正常重启一次手机即可退出系统安全模式并以「全模块禁用」状态正常开机！
3. **进系统后 3 步善后**：
   - 第一步：先抓一次日志（见 [第 5 节](#5-一键收集所有模块诊断日志的单行-root-命令)），保留事故现场方便定位。
   - 第二步：重新启用 Zygisk + LSPosed 前，先在 LSPosed 数据库中关闭刚刚更新的模块，或用 [L1 的 `pm disable-user`](#l1-急救systemui-反复闪退--黑屏闪锁屏但能连-adb10-秒恢复零数据丢失) 禁用疑似模块。
   - 第三步：打开 Root 管理器取消安全模式/重新开启 LSPosed 模块并重启。

---

### L3 急救：安全模式没触发，但能进 Fastboot / 第三方 Recovery（兜底必胜）

1. **进入 Fastboot**：长按 **「电源键 + 音量上 + 音量下」**（或卡重启时连电脑敲 `adb reboot bootloader`）。
2. **使用与当前系统完全同版本号（如 `PKR110_16.0.7.200`）的原厂未修补镜像无损启动**：
   - **Magisk / KernelSU LKM（修补在 `init_boot`）**：
     ```bash
     fastboot flash init_boot stock_PKR110_16.0.7.200_init_boot.img
     fastboot reboot
     ```
   - **KernelSU GKI / APatch（修补在 `boot`）**：
     ```bash
     fastboot flash boot stock_PKR110_16.0.7.200_boot.img
     fastboot reboot
     ```
   > 开机后即恢复原厂无 Root 状态，可备份资料或卸掉冲突模块，随后再重新刷入修补镜像恢复 Root。
   > **⚠️ 绝对禁止**：切勿执行 `fastboot -w`（会清空全部用户数据），切勿刷入**旧版本号**的 `boot`/`init_boot`（触发 ARB 风险）！
3. **若已刷入 TWRP / OrangeFox Recovery**：进入 Recovery → 终端执行：
   ```sh
   for d in /data/adb/modules/*lsposed*; do [ -d "$d" ] && touch "$d/disable"; done
   ```
   重启系统即 10 秒解救完毕！

---

### L4 急救：仅怀疑系统设置被改乱，快速还原 ColorOS 16 原厂状态

如果你已禁用模块，但发现深色壁纸压暗、深浅色模式或亮度等系统状态残留异常，执行以下单行命令一键还原 ColorOS 16 默认键值：

```sh
su -c '
settings put secure oplus_customize_settings_dark_wallpaper 1
cmd uimode night auto
killall com.android.systemui
'
```

---

## 5. 一键收集所有模块诊断日志的单行 Root 命令

当某个模块在你的 `PKR110` 上出现「功能没生效 / ColorOS OTA 后某个 Hook 失效 / 界面错位」需要继续迭代调优时，**直接复制下面这条单行命令**，它会自动采集：
1. 本机型号、ColorOS 16 版本、已安装的全部套件 APK 版本、存活关键进程 PID、Root/LSPosed 模块列表；
2. ColorOS 16 实机关切 Settings（使用 `grep -aiE` 避开二进制字符跳过坑）与 `uimode` 状态；
3. **全部模块实时 Logcat**（覆盖 `ColorOSNova`、`QuickFlow`、`VolumePro`、`AppVault`、`HapticCraft`、`AutoClean`、`FloatDock`、`ScreenTone` 以及独立 6 件套全部子 Tag 和 `LSPosed` 警告 / `AndroidRuntime` 报错）；
4. **LSPosed 2.2.1 开机持久化模块日志**（`/data/adb/lspd/log/modules_*.log` 尾部过滤，哪怕 Logcat 环形缓冲早已被刷掉，也能看到开机那一刻 `system_server` 的全部 Hook 结果！）；
5. **全部模块的磁盘持久化日志与状态文件**：
   - `/data/system/users/0/colorosnova/{state.json,engine.log}`
   - `/data/system/users/0/quickflow/{engine.log,blocked.log}`
   - `/data/system/users/0/dualwall/{state.json,engine.log}`
   - `/data/user_de/0/com.android.systemui/cache/pulsebar.log`
   - `/data/system/users/0/autoclean/{status.json,engine.log,history.jsonl}`
6. 自动输出文本报告并**同步打包成 `.zip`（无 `zip` 命令时自动降级 `.tar.gz`）保存到 `/sdcard/Download/`**，方便直接发送或上传排查（顺带解决远程对话不支持直接上传 `.txt` 附件的限制）！

### 5.1 手机端一键采集（在 Termux 先 `su` 进入 `#` 后整行粘贴）

```sh
TS=$(date +%Y%m%d_%H%M%S); OUT="/sdcard/Download/coloros16_suite_diag_${TS}.txt"; (echo "=== DEVICE ==="; echo "Model: $(getprop ro.product.model) | Display: $(getprop ro.build.display.id) | OplusROM: $(getprop ro.build.version.oplusrom) | Android: $(getprop ro.build.version.release) (SDK $(getprop ro.build.version.sdk))"; echo "PIDs: system_server=$(pidof system_server) systemui=$(pidof com.android.systemui) launcher=$(pidof com.android.launcher)"; echo "=== INSTALLED SUITE APKS ==="; for p in io.github.colorosnova io.github.quickflow io.github.volumepro io.github.appvault io.github.hapticcraft io.github.autoclean io.github.floatdock io.github.screentone io.github.dualwall io.github.pulsebar io.github.edgeaura io.github.glassdock io.github.liquidnav io.github.lockzen; do v=$(dumpsys package "$p" 2>/dev/null | grep -m1 versionName | tr -d ' '); [ -n "$v" ] && echo "  $p -> $v"; done; echo "=== ADB MODULES ==="; ls -la /data/adb/modules/ 2>/dev/null; echo "=== UIMODE & KEY SETTINGS ==="; dumpsys uimode 2>/dev/null | head -n 15; (settings list system; settings list secure) 2>/dev/null | grep -aiE "oplus_customize_settings_dark_wallpaper|Setting_Inspiration_Theme_Type|systemui_lockWallpaper|ui_night_mode|oplus_sysui_qs_tiles"; echo "=== PERSISTENT FILES ==="; for f in /data/system/users/0/colorosnova/state.json /data/system/users/0/colorosnova/engine.log /data/system/users/0/quickflow/engine.log /data/system/users/0/quickflow/blocked.log /data/system/users/0/dualwall/state.json /data/system/users/0/dualwall/engine.log /data/user_de/0/com.android.systemui/cache/pulsebar.log /data/system/users/0/autoclean/status.json /data/system/users/0/autoclean/engine.log /data/system/users/0/autoclean/history.jsonl; do [ -f "$f" ] && { echo "--- $f ---"; tail -n 120 "$f"; }; done; echo "=== LSPOSED BOOT LOG (FILTERED) ==="; LSPLOG=$(ls -t /data/adb/lspd/log/modules_*.log 2>/dev/null | head -n 1); [ -n "$LSPLOG" ] && { echo "File: $LSPLOG"; grep -aiE "ColorOSNova|QuickFlow|DualWall|PulseBar|EdgeAura|GlassDock|LiquidNav|LockZen|VolumePro|AppVault|HapticCraft|AutoClean|FloatDock|ScreenTone|ToneOverlay|PerAppDisplay" "$LSPLOG" | tail -n 250; }; echo "=== LOGCAT ALL MODULES ==="; logcat -d -v time -s ColorOSNova:V QuickFlow:V QuickFlowModule:V DualWallEngine:V DualWallModule:V PulseBar:V EdgeAura:V GlassDock:V LiquidNav:V LockZen:V VolumePro:V VolumeProModule:V AudioServiceHook:V VolumeDialogHook:V AppVolumeTracker:V AppVault:V AppVaultModule:V PerAppKeepAwakeHook:V RecentsPrivacyHook:V RefreshRateHook:V SystemUiRecentsBlurHook:V HapticCraft:V HapticCraftModule:V VibratorServiceHook:V EventHapticHook:V AutoClean:V FloatDock:V FloatDockModule:V ScreenTone:V ScreenToneModule:V ToneOverlay:V PerAppDisplay:V LSPosed:W LSPosed-Bridge:W AndroidRuntime:E *:S | tail -n 500) > "$OUT" 2>&1; if command -v zip >/dev/null 2>&1; then zip -jq "${OUT%.txt}.zip" "$OUT" && echo "DONE (ZIP): ${OUT%.txt}.zip"; else tar -czf "${OUT%.txt}.tar.gz" -C "$(dirname "$OUT")" "$(basename "$OUT")" && echo "DONE (TAR.GZ): ${OUT%.txt}.tar.gz (原文本: $OUT)"; fi
```

### 5.2 电脑端 ADB 一键拉取日志到当前目录（单行）

```bash
adb shell su -c 'logcat -d -v time -s ColorOSNova:V QuickFlow:V QuickFlowModule:V DualWallEngine:V DualWallModule:V PulseBar:V EdgeAura:V GlassDock:V LiquidNav:V LockZen:V VolumePro:V VolumeProModule:V AppVault:V AppVaultModule:V HapticCraft:V HapticCraftModule:V AutoClean:V FloatDock:V FloatDockModule:V ScreenTone:V ScreenToneModule:V ToneOverlay:V PerAppDisplay:V LSPosed:W AndroidRuntime:E *:S' > coloros16_suite_logcat_$(date +%Y%m%d_%H%M%S).txt && echo "已导出到当前目录"
```

### 5.3 单模块实时盯屏调试命令速查

| 排查目标 | 手机 Root 终端实时监控命令（`Ctrl+C` 退出） |
| :--- | :--- |
| **ColorOSNova 全部 6 子模块** | `logcat -v time -s ColorOSNova:V *:S` |
| **ColorOSNova 仅看某个子模块**（例：DualWall / GlassDock） | `logcat -v time -s ColorOSNova:V *:S \| grep -a "\[DualWall\]"` |
| **QuickFlow（灵犀效率）** | `logcat -v time -s QuickFlow:V QuickFlowModule:V *:S` |
| **VolumePro** | `logcat -v time -s VolumePro:V VolumeProModule:V AudioServiceHook:V VolumeDialogHook:V AppVolumeTracker:V *:S` |
| **AppVault** | `logcat -v time -s AppVault:V AppVaultModule:V PerAppKeepAwakeHook:V RecentsPrivacyHook:V RefreshRateHook:V SystemUiRecentsBlurHook:V *:S` |
| **HapticCraft** | `logcat -v time -s HapticCraft:V HapticCraftModule:V VibratorServiceHook:V EventHapticHook:V *:S` |
| **AutoClean** | `logcat -v time -s AutoClean:V *:S` |
| **FloatDock** | `logcat -v time -s FloatDock:V FloatDockModule:V *:S` |
| **ScreenTone** | `logcat -v time -s ScreenTone:V ScreenToneModule:V ToneOverlay:V PerAppDisplay:V *:S` |
| **只抓 SystemUI 崩溃堆栈** | `logcat -v time -b crash` |

---

> **最后一条日常心法**：更新永远 `-r` 覆盖不卸载，改参数先等热生效，换 SystemUI 模块只杀 `com.android.systemui`，动 `system` 框架再整机重启，大版本 OTA 前关 `system` 模块并留好同版本原厂 `init_boot`/`boot`——这套组合拳能让你在这台一加 Ace 5 Pro 上安心折腾、畅玩 ColorOS 16！
