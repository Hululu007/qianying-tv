# 千映影视 2.2.6 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.6-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.6-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.6-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.6-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2206`、`versionName=2.2.6`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.6 改了什么（开屏动画掉帧）

### 现象
2.2.5 开屏动画正常显示了，但观感掉帧，尤其 Q 刚出现（衔接那一刻）不够丝滑。

### 改法（仅改 `source/app/src/main/java/com/fongmi/android/tv/widget/SplashExitView.java`）
- 背景径向渐变：原来每帧 `canvas.drawRect(全屏, shader)`，改成 `onSizeChanged` 一次画进 1/4 分辨率 Bitmap，每帧 `drawBitmap` 拉伸（FILTER_BITMAP + DITHER）。
- 同频柔光：原来 1×1 shader + `canvas.scale(glowR)`，改成预渲染 128px Bitmap，按 `glowR` 的 dstRect 画。
- Q 标：原来每帧 `Drawable.setBounds/setAlpha/draw`，改成预渲染 Bitmap（`2.18r × 1.06`），每帧 `drawBitmap` + `logoPaint.setAlpha` + dstRect 缩放。
- `onDraw` 不再 new 对象、不再调 `getDisplayMetrics()`；圆环线宽与 `cx/cy/r/logoBase` 在 `onSizeChanged` 算好，`RectF` 复用。
- 顺带修柔光方向：颜色数组由 `{0x00C7D0F4, 0xA6C7D0F4}`（中心透明→边缘实）改为 `{0xA6C7D0F4, 0x00C7D0F4}`（中心 α0.65 → 边缘 α0），符合设计规格。

### 不变
动画时长/参数/衔接/可跳过逻辑不变；`ic_splash_logo.png`（系统开屏 44% Q）、`ic_splash_q.png`（动画完整 Q）不变。

### 验证
AVD oktv API 30 x86_64，mobile debug 包，screenrecord 抽帧：Q + 柔光 + 圆环扩散 + 淡出正常，logcat 无 FATAL。
