# 千映影视 2.3.2 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.3.2-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.3.2-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.3.2-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.3.2-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2302`、`versionName=2.3.2`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.3.2 改了什么

### 1. TV 三卡圆钮上下压边
- 2.3.1 三卡内容高度 `paddingTop 7 + 类别行 21 + 7 + 填源 36 + 14 + 圆钮 48 + paddingBottom 10 = 143dp`，超过卡高 140dp，圆钮被底部裁掉约 3dp。
- 改 `activity_setting.xml` 三张 `cardVod/cardLive/cardWall` 高度 140→150dp（内部间距/按钮尺寸按改版2定稿不动）。
- AVD 实测：`cardVod [54,54][760,390]`（336px=150dp）、`vodHome [242,252][349,359]`（107px=48dp 完整）。

### 2. TV 流畅度优化
- `SplashExitView`：`bgPaint` 去掉 `FILTER_BITMAP_FLAG|DITHER_FLAG`（背景是 1/4 分辨率渐变位图，最近邻拉伸即可，TV 上不再每帧双线性采样+抖动）。
- `CustomWallView`：
  - `theme()` 的 Palette 计算挪到后台线程（`Task.execute` + `App.post`，`themeSeq` 过滤过期回调）；
  - `loadImage()` 的 wallCache 图改 `Glide.with(this).load(file).into(binding.image)` 异步解码（原 `Drawable.createFromPath` 在主线程整图解码）；TV 每个 Activity 都会注入 CustomWallView，这一下减少了每次建页的主线程阻塞。
- `CollectActivity`（TV 搜索）：`mViewModel.getSearch()` 每个站点结果都触发一次 `pager.adapter.notifyDataSetChanged()`；改为 `App.post(mPagerNotify, 16)` 合并（App.post 带 removeCallbacks，天然去抖），`search()` 初始通知同样走它。

### 验证
- AVD API 30 x86_64 leanback debug：三卡尺寸/圆钮完整（uiautomator bounds）；首页→设置页启动 logcat 无 FATAL。
