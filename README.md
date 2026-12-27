# VolumeSidebar

把 HyperOS「全局侧边栏（侧边栏工具箱）」呼出的面板，替换为**系统原声音量面板**的 LSPosed 模块。

- **模块自绘侧边条**：系统设为「侧滑停顿」时原生侧边条不创建，模块开启时自行在屏幕边缘
  显示一根可拖动小条（松手自动贴边），**点击 → 原生媒体音量面板**
- **双模式共存（默认）**：点击侧边条 → 媒体音量面板；侧滑停顿手势 → 原侧边栏工具箱照常
- **模块总开关关闭 = 完全不起作用**，自绘侧边条消失，系统恢复原状
- 开关经广播**即时生效**，无需重启宿主进程
- **默认隐藏桌面图标**：从 **LSPosed 模块列表点击本模块**直接进入设置页，页内可恢复图标
- **内置日志页**：宿主窗口日志实时回传模块 App，无需 adb 即可校准
- 呼出音量面板调用 `AudioManager.adjustStreamVolume(STREAM_MUSIC, ADJUST_SAME, FLAG_SHOW_UI)`：
  只弹面板、不改变音量，固定**媒体**音量通道
- 全程不碰物理按键，无第三方 UI；侧滑停顿交互零改动

> ⚠️ 本模块为通用实现，未在实机上验证。侧边栏窗口标题/类名随 HyperOS 版本变化，
> 首次使用大概率需要按日志校准一次关键字（见下文「校准」）。

## 原理

**主路径（v1.3 起）：模块自绘侧边条。**
手机管家是系统应用，具备悬浮窗权限；模块在其主进程添加一根边缘小条
（`TYPE_APPLICATION_OVERLAY`，可拖动、松手贴边），点击直接调用
`AudioManager.adjustStreamVolume(STREAM_MUSIC, ADJUST_SAME, FLAG_SHOW_UI)`
呼出原生**媒体**音量面板。不依赖原生侧边条窗口是否存在，
侧滑停顿手势路径完全不受影响；模块关闭时小条移除。

**补充路径：原生侧边条窗口拦截**（原生侧边条存在时生效）。
HyperOS 的全局侧边栏由手机管家（`com.miui.securitycenter`）承载：
边缘的触发条和展开的工具箱面板都是该进程添加的悬浮窗。

模块 Hook 该进程的 `WindowManagerGlobal#addView`：

1. 窗口标题/视图类名命中侧边栏关键字（默认 `sidebar,side_bar,toolbox`）才处理；
2. 命中触发条关键字（`handle,indicator,gesture,edge`）或窗口宽度 < 80dp 的窄条 →
   **放行**（保留侧边条），同时跟踪该 View：记录原生点击、接受显隐广播；
3. 面板窗口的触发源判定（双模式共存核心，**沿用原生交互，不自定义手势**）：
   - 弹出前 `trigger_window_ms`（默认 2000ms）内侧边条发生过**原生点击**
     （系统自身的 `performClick` / `OnClickListener`，点击判定完全由系统完成）
     → 阻止面板窗口加入，呼出原生音量面板；
   - 无点击记录（侧滑停顿 / 拖动）→ **放行原侧边栏**；
   - 关闭「双模式共存」则一律替换为音量面板；关闭「模块总开关」则完全不干预；
4. 通过构造器收集到的侧边栏控制器实例，尝试调用其 `hide/dismiss/close` 方法复位状态，
   避免下一次手势失灵。

侧边条点击记录方式：自定义 View 类 Hook `performClick`；
framework 通用类则包装实例 `OnClickListener`（只记录、原逻辑照常执行）。

备用策略（默认关闭）：扫描 dex 中类名含 `sidebar` 的类，直接替换其 `show` 系列方法。
注意：备用策略不区分触发源，会把侧滑停顿也换成音量面板，**请保持关闭**。

## 环境要求

- 已解锁 BL，Magisk + Zygisk 版 LSPosed（或 Vector 等兼容框架）
- HyperOS 1.0+（Android 13+，minSdk 33）
- 建议提前安装救砖模块（如 Magisk 的「防变砖」类模块）

## 已按 REDMI K100 Pro Max 适配（OS4.0.9.0.XGNCNXM）

- 机型代号 songyuan，澎湃OS 4.0 / Android 17 / 国行
- OS4 上侧边栏手势由系统桌面（com.miui.home）处理，面板窗口仍由手机管家承载：
  模块同时注入这两个进程，兜底覆盖窗口宿主变化
- LSPosed 作用域需勾选：**手机管家、系统桌面、系统界面、系统界面插件、模块自身**，
  启用后重启这些作用域（OS4 面板窗口宿主可能变化，模块已全部覆盖）
- 侧边栏开关路径：设置 → 更多设置 → 自由窗口 → 侧边工具箱 → 开启「侧边栏」
- OS4 注意：原生「侧滑停顿呼出」手势与返回手势共用，若滑动经常触发返回，
  可搭配 SwipeGate 模块调整触发距离（作用域：系统桌面）

## 构建

### GitHub Actions 云打包（推荐）

推送到 `main` 分支或手动触发 workflow 即自动构建；
APK 在对应 run 的 **Artifacts → VolumeSidebar-debug-apk** 下载；
打 `v*` 标签会自动把 APK 附到 Release。

### 本地构建

1. 用 Android Studio（Ladybug 及以上）打开本目录，等待 Gradle 同步
   （依赖仓库已含 `https://api.xposed.info/`，Xposed API 为 compileOnly）
2. Build → Build APK(s)，产物在 `app/build/outputs/apk/debug/app-debug.apk`
3. 或命令行：`gradle assembleDebug`（需 Gradle 8.11.1+、JDK 17 与 Android SDK 36）

## 安装与启用

1. 安装 APK（**默认无桌面图标**）
2. LSPosed 中启用模块，作用域勾选：**手机管家、系统桌面、系统界面（com.android.systemui）、系统界面插件（miui.systemui.plugin）** 和模块自身
3. 重启上述作用域（LSPosed 作用域页长按 → 重启）或重启手机
4. 系统设置里搜索「侧边栏」，开启全局侧边栏，呼出方式保持「侧滑停顿」
5. 打开模块设置页：**LSPosed → 模块 → 点击 VolumeSidebar**，或
   `adb shell am start -n io.doubao.volumesidebar/.MainActivity`；
   确认显示「模块已激活」（想放回桌面就打开「显示桌面图标」开关）
6. 模块开启后屏幕边缘出现**自绘侧边条**（可拖动）：**点击** → 媒体音量面板；
   **侧滑停顿** → 原侧边栏；关闭模块总开关 → 小条消失、完全恢复系统原逻辑

## 模块 App 开关说明

| 开关 | 默认 | 生效方式 |
|---|---|---|
| 模块总开关（关闭=完全不起作用） | 开 | **广播即时生效** |
| 双模式共存：点击侧边条→音量，侧滑停顿→原侧边栏 | 开 | **广播即时生效** |
| 显示侧边条 | 开 | **广播即时生效** |
| 显示桌面图标 | 关 | 立即（Launcher 别名启停） |
| 记录悬浮窗日志 | 开 | 重启宿主 |
| 备用策略（show 方法替换） | 关 | 重启宿主；**请保持关闭**：会把侧滑停顿也换成音量面板，破坏双模式 |

宿主进程重启后，打开一次模块设置页即自动同步全部开关状态。
设置页内还有「测试呼出媒体音量面板」按钮（不依赖模块激活）和实时日志区。

## 校准（补充路径，自绘侧边条不依赖本节）

不同 HyperOS 版本的窗口标题不同，若原生侧边条存在但点击后无反应 / 工具箱照常弹出：

**首选：模块设置页内置日志区**（打开设置页后操作侧边条，日志实时显示）。
有 adb 时也可以：

```bash
adb logcat -s LSPosed | grep VolumeSidebar
```

滑动呼出一次侧边栏，日志会打印类似：

```
[VolumeSidebar] addView title=xxx view=com.miui.xxx.XxxView w=... h=...
```

- 找到**工具箱面板**那条日志 → 把其标题/类名中的稳定片段加入 `block_keywords`
- 找到**边缘触发条**那条日志 → 把其片段加入 `allow_keywords`
- 关键字通过模块 prefs 提供（`settings` prefs，键：`block_keywords` / `allow_keywords`，
  逗号分隔，小写包含匹配）。新版 LSPosed 若限制传统 XSharedPreferences 读取，
  可直接改 `Config.java` 中的默认值后重新编译，最可靠。

自绘侧边条未出现时：看日志是否有「已添加模块自绘侧边条」；
若有「添加自绘侧边条失败」请把错误日志发给开发者（通常是悬浮窗权限问题）。

## 风险与回退

- 拦截窗口可能使侧边栏控制器状态不同步（模块已尽力自动复位）；
  若出现手势失灵，重启手机管家即可恢复
- 手机管家异常时：LSPosed 中禁用本模块 → 重启手机管家/手机；
  极端情况用安全模式或 Recovery 删除 LSPosed 模块目录
- 本模块只读不改系统文件，禁用后即完全恢复原状

## 文件结构

```
app/src/main/java/io/doubao/volumesidebar/
├── MainHook.java        # 入口：自绘侧边条初始化 + 窗口拦截 + dex 扫描 + 备用策略
├── OwnHandle.java       # 模块自绘侧边条：拖动贴边，点击呼出媒体音量面板
├── VolumePanel.java     # 呼出原生媒体音量面板（ADJUST_SAME + FLAG_SHOW_UI）
├── HandleManager.java   # 侧边条跟踪：原生点击记录（双模式）+ 显隐/配置广播
├── SidebarControl.java  # 侧边栏控制器实例收集与状态复位
├── Config.java          # 配置与关键字匹配
├── MainActivity.java    # 设置页（开关/日志/图标）+ 激活状态自检
└── Log.java             # 日志（LSPosed + 广播回传 App）
```
