# 千映影视 2.2.5 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.5-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.5-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.5-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.5-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2205`、`versionName=2.2.5`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.5 修了什么（开屏第一幕不是完整 Q）

### 现象
2.2.4 冷启动：系统开屏先停一会儿——手机上是一块渐变方块中间挖空一个 Q（空心 Q）、电视上是一圈 Q 描边；停完后动画才从「Q 淡入」重新开始，衔接生硬。

### 根因
Android 12+ 对 `windowSplashScreenAnimatedIcon` 的非自适应图标会走 `SplashscreenIconDrawableFactory.AdaptiveForegroundDrawable`：**把图放大 1.5 倍，再按图标遮罩裁剪**（相当于要求图标是自适应图标的前景，内容须在中心 ~2/3 安全区）。2.2.4 的启动图 Q 占满画布，放大 1.5 倍后只剩 Q 中间的空洞落在遮罩里 → 目视就是一个「空心的 Q」。

### 改动
- `source/app/src/main/res/drawable-nodpi/ic_splash_logo.png`：重做成自适应前景规格——Q 居中只占画布 44%（Q 尾尖半径 0.48 图标盒内，圆形遮罩裁不到），放大 1.5 倍后显示为完整 Q。
- 新增 `source/app/src/main/res/drawable-nodpi/ic_splash_q.png`：2.2.4 的 302×308 透明 Q 原样另存，给动画用。
- `source/app/src/main/java/com/fongmi/android/tv/widget/SplashExitView.java`：Q 标读取 `R.drawable.ic_splash_q`；去掉 Q 的 0–400ms 淡入（alpha 0→255 / scale 0.92→1.00），改为直接以呼吸起点（alpha 0.90、scale 1.00）接续，随后 1000ms 周期呼吸（±0.05 / alpha 0.90–1.00）。柔光、圆环、淡出的参数与时间不变。

### 验证（AVD oktv API 30 x86_64，mobile debug 包，screenrecord 抽帧）
- 静态开屏：淡紫灰底 + 完整 Q（不再空心）。
- 动画：从同一位置的 Q 接续呼吸 → 圆环扩散 → 2600ms 淡出进主页；点击 / 方向键仍可跳过。
- logcat 无 FATAL。
