# 千映影视 2.2.9 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.9-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.9-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.9-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.9-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2209`、`versionName=2.2.9`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.9 改了什么（开屏两行文案）

按《千映影视-开屏动画-AI执行文书 (3)》2.1 节，在 `widget/SplashExitView.java` 把单行软件名改成两行：

- 主标题 `"千映影视"` `#6B7699` `r×0.32`，450–950ms 淡入 + 上浮 10dp + 字距 0.32em→0.18em。
- 标语 `"一屏千映  万象光影"`（两个半角空格）`#8790AE` `r×0.23`，延后 120ms：570–1070ms 淡入 + 上浮 8dp + 字距 0.30em→0.18em；alpha 乘 0.90。
- 水平位置两行共用 `titleX = cx + 0.12r`（由 0.18r 改为 0.12r）。
- 手机竖屏：`subTop = h - bottomInset - 1.25×subSize`、`mainTop = subTop - 1.9×subSize`，`bottomInset = max(0.075h, navBottom + 12dp)`。
- TV 横屏：`mainTop = cy + 1.37r`、`subTop = mainTop + 1.25×mainSize + 6dp`。

### 性能
- 两个文字 Paint 的颜色/字体/对齐在 `init` 设定、字号与 `ascent` 在 `onSizeChanged` 算好，每帧只 `setLetterSpacing`/`setAlpha`/`drawText`，不再每帧 `getFontMetrics()` 分配。
- 文字 alpha 为 0 时不画（450ms 前主标题、570ms 前标语零开销）。
- 其余保持 2.2.6 的预渲染 Bitmap 路径（背景 1/4 分辨率、柔光 128px、Q 标 Bitmap；`RectF` 复用，`onDraw` 无 new）。

### 未改
Q 标/柔光/圆环/淡出/衔接/跳过逻辑；`Theme.Splash` × 6、Manifest、`activity-alias`、依赖、`VersionUpdater`、弹幕代码。

### 验证
AVD oktv API 30 x86_64：
- mobile debug 录屏抽帧：手机竖屏底部两行「千映影视 / 一屏千映  万象光影」依次出现，位于导航条上方安全区内，水平中心略右于屏幕中心。
- leanback debug 录屏抽帧：TV 横屏两行位于 Q 圆环下方。
- logcat 无 FATAL。
