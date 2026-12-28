# VolumeSidebar

极简 LSPosed 模块：在屏幕边缘显示一根可拖动小条，**点击呼出系统原生媒体音量面板**。
全程不碰物理音量键；侧滑停顿等系统手势完全不受影响。

## 功能

- 模块开启时在屏幕边缘显示自绘小条（默认右缘中部，可拖动，松手自动贴边）
- **横屏自动隐藏**，回到竖屏自动恢复（默认行为，无开关）
- **位置记忆**：拖动后的位置持久保存（贴边侧 + 高度比例），宿主重启、手机重启、
  分辨率变化都不重置、不漂移；每次显示前自动贴边限位
- 点击小条 → 原生**媒体**音量面板（`STREAM_MUSIC` + `ADJUST_SAME` + `FLAG_SHOW_UI`，只弹面板不改音量）
- 设置页仅三个开关：**模块总开关 / 显示侧边条 / 显示桌面图标**，前两个广播即时生效
- 默认隐藏桌面图标：**LSPosed → 模块 → 点击 VolumeSidebar** 进入设置页
- 总开关关闭 → 小条消失，系统完全恢复原状

## 原理

只注入手机管家（`com.miui.securitycenter`）主进程：
利用其系统应用的悬浮窗权限添加 `TYPE_APPLICATION_OVERLAY` 小条窗口，
点击直接调用 `AudioManager`。不拦截任何系统窗口、不改任何系统手势。

## 环境要求

- 已解锁 BL，Magisk + Zygisk 版 LSPosed（或 Vector 等兼容框架）
- HyperOS 1.0+（Android 13+）；已在 REDMI K100 Pro Max（OS4.0.9.0.XGNCNXM，Android 17）验证

## 安装与启用

1. 安装 APK（默认无桌面图标）
2. LSPosed 启用模块，作用域勾选：**手机管家** 和模块自身，重启手机管家
3. 从 LSPosed 模块列表点进设置页，确认「● 模块已激活」
4. 点击屏幕边缘小条 → 媒体音量面板

## 构建与签名

**固定签名**：密钥库以 base64 存于 `keystore/volumesidebar.jks.b64`，
Gradle 构建时自动解码为 jks，debug/release 均用同一套密钥签名——
每次云打包产物可直接覆盖安装。

> 注意：密钥库随仓库公开，仅适用于个人开源模块场景；如需私密签名请改为私有仓库或 CI Secret。

- **云打包**：推送 `main` 自动构建，APK 在 run 的 Artifacts（VolumeSidebar-apk）下载；
  打 `v*` 标签自动附到 Release
- **本地**：Android Studio 打开直接 Build，或 `gradle assembleRelease`
  （Gradle 8.11.1+、JDK 17、Android SDK 36）

## 文件结构

```
app/src/main/java/io/doubao/volumesidebar/
├── MainHook.java      # 入口：注入手机管家主进程
├── OwnHandle.java     # 自绘侧边条：拖动贴边、点击呼面板、横屏隐藏、位置记忆
├── VolumePanel.java   # 呼出原生媒体音量面板
├── Config.java        # 两个开关
├── MainActivity.java  # 设置页：状态 + 三个开关
└── Log.java           # 日志
```
