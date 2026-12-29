# 千映影视 2.2.4 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.4-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.4-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.4-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.4-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2204`、`versionName=2.2.4`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.4 改了什么（开屏动画）

### 新增
- `source/app/src/main/java/com/fongmi/android/tv/widget/SplashExitView.java`：自绘开屏退出动画 View。
- `source/app/src/main/java/com/fongmi/android/tv/widget/SplashExit.java`：`attach(SplashScreen, Activity)`，挂退出动画监听。

### 改动
- `source/app/src/main/res/drawable-nodpi/ic_splash_logo.png`：换成透明底 Q 标（302×308 RGBA）。
- `source/app/src/main/res/values/colors.xml`：`splash_background` `#0A0A0C` → `#DDE3F4`。
- `source/app/src/mobile/.../HomeActivity.java`、`source/app/src/leanback/.../HomeActivity.java`：
  ```java
  SplashScreen splash = SplashScreen.installSplashScreen(this);
  SplashExit.attach(splash, this);
  ```
  注：`androidx.core:core-splashscreen:1.2.0` 没有 `SplashScreen.getInstance`，故用 `installSplashScreen` 的返回值。

### 动画参数（定稿）
- 背景径向渐变：中心 `#DDE3F4` → 边缘 `#EEECF4`，`R = hypot(w/2, h/2)`。
- Q 标：`r = min(w,h)*0.17`，`size = 2.18r`；0–400ms alpha `0→255`、scale `0.92→1.00`；之后 1000ms 周期呼吸，scale `1.00±0.05`、alpha `0.90–1.00`。
- 同频柔光 `#C7D0F4`，半径 `r*(1.55+0.35*breath)`。
- 圆环 `#A8B8E0`，5 圈（80/640/1200/1760/2320ms 发射），单圈 2000ms、`1.15r → 2.50r`、峰值 alpha 0.42 线性衰减；线宽手机 2.4dp / 电视 3.0dp。
- 总时长 2600ms，2350–2600ms 整体淡出；缓动 `1-(1-t)^2.64`。
- 点击画面或任意按键立即跳过并移除覆盖层。

### 未改动（红线）
`mobile/AndroidManifest.xml`、`leanback/AndroidManifest.xml`、6 个 `Theme.Splash`、`gradle/libs.versions.toml`、`source/app/build.gradle` 依赖段、`pendingAction`/`initView`、弹幕与 `VersionUpdater`。

### 验证
- `./gradlew assembleMobileRelease assembleLeanbackRelease` 成功（4 个 release APK）。
- AVD oktv API 30 x86_64，mobile debug 包抓帧：冷启动浅紫灰底 → 渐变 + 柔光 + 圆环 + Q 标 → 约 2.6s 自动进主页；点击与方向键可跳过；logcat 无 FATAL。
