# 千映影视 2.2.8 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.8-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.8-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.8-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.8-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2208`、`versionName=2.2.8`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.8 改了什么（开屏动画加软件名）

按《千映影视-开屏动画-AI执行文书 (2)》2.1 节参数，在 `widget/SplashExitView.java` 里加软件名「千映影视」：

- 文案字面量 `"千映影视"`（不用 `R.string.app_name`）；颜色 `#6B7699`；`Typeface.create("sans-serif-medium", Typeface.NORMAL)`；`Paint.Align.CENTER`。
- 字号 `fontSize = r * 0.32`；水平 `titleX = cx + 0.18r`。
- 手机竖屏：`titleTop = h - bottomInset - 1.25*fontSize`，`bottomInset = max(0.075h, navBottom + 12dp)`（`WindowInsets.Type.navigationBars()` 的 `getInsetsIgnoringVisibility`，API<30 用 `getSystemWindowInsetBottom()`；在 `onSizeChanged` 与 `onApplyWindowInsets` 里更新）。
- TV 横屏：`titleTop = cy + 1.37r`。
- 动效：`tp = clamp((t-450)/500)`、`te = ease(tp)`（`1-(1-t)^2.64`）；alpha `te*(0.88+0.12*breath)*fade`；上浮 `(1-te)*10dp`；`setLetterSpacing(0.32 - 0.14*te)`；950ms 后 `te=1` 随呼吸起伏，2350–2600ms 随整体淡出；`t<450ms` 不可见。

未改：Q 标/柔光/圆环/淡出/衔接/跳过逻辑；`Theme.Splash` × 6、Manifest、`activity-alias`、依赖、`VersionUpdater`、弹幕代码。

### 与文书骨架的差异（沿用 2.2.5/2.2.6 的现状）
- Q 标不做 0–400ms 淡入（系统开屏已显示完整 Q，从 alpha 0.90 / scale 1.00 呼吸起点接续，避免 Q 闪一下）。
- 不用每帧 shader：背景/柔光/Q 标预渲染 Bitmap（2.2.6 掉帧优化），柔光方向按 2.1 节规格为中心 α0.65 → 边缘 α0。

### 验证（AVD oktv API 30 x86_64）
- mobile debug：竖屏录屏抽帧——Q 在中心，圆环扩散，底部安全区出现「千映影视」（水平略右于中心），结尾淡出进主页。
- leanback debug：横屏录屏抽帧——「千映影视」在 Q 圆环正下方 `cy+1.37r`。
- logcat 无 FATAL。
