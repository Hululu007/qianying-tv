# 千映影视 2.3.3 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.3.3-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.3.3-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.3.3-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.3.3-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2303`、`versionName=2.3.3`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.3.3 修了什么（壁纸无法更换）

### 现象
升级 2.3.2 后，手机版 / TV 版换壁纸（不管换哪个地址）画面不变，像「壁纸地址全部拉取失败」。

### 根因
- 2.3.2 把 `CustomWallView.loadImage()` 从 `Drawable.createFromPath(file)` 改成 `Glide.with(this).load(file).into(image)` 异步解码；
- 壁纸快照永远写到同一路径 `files/wallpaper_cache`，Glide 以「模型」（File，按路径比较）作缓存 key → 每次换壁纸重写同一路径，直接命中内存里的旧图 → 画面停在第一次那张。
- 壁纸本身其实是拉取成功的（`wallpaper_0`/`wallpaper_cache`/`wall_color` 都随壁纸更新，只是显示层拿了旧缓存）。

### 改法
`loadImage()` 的 Glide 链加 `signature(new ObjectKey(file.lastModified() + ":" + file.length()))`。

### 实测
AVD API 30，手机 debug 包：
- `file:///sdcard/wallA.jpg`（纯红）→ 设置页背景 (220,30,30)；
- 改成 `wallB.jpg`（纯蓝）刷新 → 背景 (20,41,220)；
- 2.3.2 同一流程背景仍是旧图（复现）；图片 / HTTP / mp4 视频三条加载路径均成功（wall_type=0/2、wallpaper_0、wallpaper_cache、wall_color 随壁纸更新）。
- TV 版用同一个 `CustomWallView`，随手机版一起修好。
