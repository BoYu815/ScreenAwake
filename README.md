# 注视常亮

看向屏幕时，注视常亮会让 Android 手机或平板保持亮屏。移开视线几秒后，应用释放常亮请求，系统按你设置的时间自动熄屏。

<img src="assets/poster.png" alt="注视常亮宣传海报，展示手机和平板上的眼睛悬浮窗" width="560">

## 安装与使用

1. 从 [v1.2 Release](https://github.com/BoYu815/ScreenAwake/releases/tag/v1.2) 下载签名 APK 并安装。支持有前置摄像头的 Android 8.0 及以上设备。
2. 打开应用，点「开始检测」并授予摄像头权限。需要在其他应用中使用时，开启「悬浮窗权限」。
3. 回到桌面或切到其他应用。检测到你看向屏幕时，小眼睛会睁开，移开视线时会闭上。按住眼睛可以拖动，应用会记住位置。
4. 点应用里的「停止检测」即可退出检测。

应用在设备上根据头部朝向和睁眼状态估计是否看向屏幕。摄像头画面不联网、不保存。

## 版本记录

| 版本 | 更新内容 |
| --- | --- |
| [1.2](https://github.com/BoYu815/ScreenAwake/releases/tag/v1.2) | 首页显示版本号。已在 Android 16 手机和平板上验证眼睛睁闭、拖动、位置记忆和跨应用常亮。 |
| [1.1](https://github.com/BoYu815/ScreenAwake/releases/tag/v1.1) | 后台显示会睁闭的小眼睛，支持拖动和位置记忆。 |
| [1.0](https://github.com/BoYu815/ScreenAwake/releases/tag/v1.0) | 使用前置摄像头进行本地检测，支持跨应用常亮，常亮时显示小圆点。 |

## 从源码构建

使用 JDK 17 和 Android SDK 35，通过 Android Studio 打开本项目，或在项目根目录运行 `./gradlew assembleDebug`。Windows PowerShell 可运行 `.\gradlew.bat assembleDebug`。
