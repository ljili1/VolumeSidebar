# VolumeSidebar

极简 Xposed 模块（**libxposed API 102**）：在屏幕边缘显示一根可拖动小条，
**点击呼出系统原生媒体音量面板**。全程不碰物理音量键；侧滑停顿等系统手势完全不受影响。

## 功能

- 模块开启时在屏幕边缘显示自绘小条（默认右缘中部，可拖动，松手自动贴边）
- **横屏自动隐藏**，回到竖屏自动恢复（默认行为，无开关）
- **位置记忆**：拖动后的位置持久保存（贴边侧 + 高度比例），重启不重置、不漂移
- **常驻显示**：宿主为 SystemUI 系统常驻进程，清后台不会被杀
- 点击小条 → 原生**媒体**音量面板（`STREAM_MUSIC` + `ADJUST_SAME` + `FLAG_SHOW_UI`，只弹面板不改音量）
- **直接展开音量面板**（可选开关，默认关）：开启后点侧边条直接弹出完整多通道面板；
  物理按键弹出的面板不受影响
- 设置页四个开关：**模块总开关 / 显示侧边条 / 直接展开音量面板 / 显示桌面图标**；
  前三个经框架远程配置即时同步到宿主，无需重启
- 默认隐藏桌面图标：**LSPosed → 模块 → 点击 VolumeSidebar** 进入设置页
- 总开关关闭 → 小条消失，系统完全恢复原状

## 原理

只注入 **SystemUI（`com.android.systemui`，系统界面）** 主进程：
它是系统常驻进程，清后台不会被杀。利用其系统权限添加
`TYPE_APPLICATION_OVERLAY` 小条窗口，点击直接调用 `AudioManager`。
不拦截任何系统窗口、不改任何系统手势。

「直接展开」：HyperOS 音量面板位于 SystemUI 插件（miui.systemui.plugin），
经插件工厂 `createPlugin` 获取插件类加载器后 Hook `MiuiVolumeDialogImpl.showH`，
仅侧边条唤出时强制展开。

## 环境要求

- 已解锁 BL，Magisk + 支持 **libxposed API 102** 的框架：
  **LSPosed 2.1+（lsposed.zip）或 Vector 2.2+**
  （旧版 LSPosed 1.x / 仅提供 legacy XposedBridge API 的框架无法加载本模块）
- HyperOS 1.0+（Android 13+）；已在 REDMI K100 Pro Max（OS4.0.9.0.XGNCNXM，Android 17）验证

## 安装与启用

1. 安装 APK（默认无桌面图标）
2. 框架中启用模块，作用域勾选：**系统界面（SystemUI）**，重启手机
3. 从模块列表点进设置页，确认「● 模块已激活」（= 框架服务已连接）
4. 点击屏幕边缘小条 → 媒体音量面板

## 构建与签名

**固定签名**：密钥库以 base64 存于 `keystore/volumesidebar.jks.b64`，
Gradle 构建时自动解码为 jks，debug/release 均用同一套密钥签名——
每次云打包产物可直接覆盖安装。

> 注意：密钥库随仓库公开，仅适用于个人开源模块场景；如需私密签名请改为私有仓库或 CI Secret。

- **云打包**：推送 `main` 自动构建，APK 在 run 的 Artifacts（VolumeSidebar-apk）下载；
  打 `v*` 标签自动附到 Release
- **本地**：Android Studio 打开直接 Build，或 `gradle assembleRelease`
  （Gradle 8.14.3+、JDK 17、Android SDK 37）

## 文件结构

```
app/src/main/
├── resources/META-INF/xposed/
│   ├── java_init.list     # 入口类声明（现代 libxposed 声明方式）
│   ├── module.prop        # minApiVersion/targetApiVersion=102
│   └── scope.list         # 作用域：com.android.systemui
└── java/io/doubao/volumesidebar/
    ├── MainHook.java      # 入口：XposedModule，注入 SystemUI 常驻进程
    ├── OwnHandle.java     # 自绘侧边条：拖动贴边、点击呼面板、横屏隐藏、位置记忆
    ├── ExpandPanelHook.java # 可选：经插件工厂 Hook 音量面板，直接展开完整面板
    ├── VolumePanel.java   # 呼出原生媒体音量面板
    ├── Config.java        # 远程配置监听（三个开关）
    ├── App.java           # 绑定框架服务 XposedService
    ├── MainActivity.java  # 设置页：状态 + 四个开关（经服务读写远程配置）
    └── Log.java           # 框架日志
```
