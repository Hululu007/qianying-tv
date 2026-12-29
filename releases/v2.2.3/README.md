# 千映影视 2.2.3 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.3-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.3-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.3-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.3-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2203`、`versionName=2.2.3`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.3 修了什么（TV 设置页焦点跳行）

### 问题
TV 设置页的行序在 1.1.4 起插入了「PY 资源管理」「桌面图标」两行（`pySource` / `appIcon`），但 `player`（播放设置）的 `nextFocusDown` 还指向 `@id/size`（旧顺序 播放设置 → 图片尺寸 时留下的），结果按 ↓ 时直接从播放设置落到图片尺寸，把中间两行整段跳过。同类的旧指向还有 `size` 的 `nextFocusDown=@id/doh` —— 跳过左半格的「无痕模式」并横跳到右半格的 DoH。

### 改动（`source/app/src/leanback/res/layout/activity_setting.xml`，+18/−2）
- `player`：`nextFocusDown` → `@id/pySource`（`nextFocusUp=@id/wall` 不变）
- `pySource`：`nextFocusUp=@id/player`，`nextFocusDown=@id/appIcon`
- `appIcon`：`nextFocusUp=@id/pySource`，`nextFocusDown=@id/size`
- `size`：`nextFocusDown` → `@id/incognito`（原 `@id/doh`），`nextFocusUp=@id/appIcon`
- `incognito`：`nextFocusUp=@id/size`，`nextFocusDown=@id/backup`
- `doh`：`nextFocusUp=@id/size`，`nextFocusDown=@id/restore`
- `backup`：`nextFocusUp=@id/incognito`，`nextFocusDown=@id/cache`
- `restore`：`nextFocusUp=@id/doh`，`nextFocusDown=@id/cache`
- `cache`：`nextFocusDown=@id/version`（`nextFocusUp=@id/backup` 不变）
- `version`：`nextFocusUp=@id/cache`，`nextFocusDown=@id/about`
- `about`：`nextFocusUp=@id/version`（不变）

### 验证（AVD oktv API 30 x86_64，leanback debug 包，uiautomator dump 逐键读取 focused 节点）
- 连续 ↓：vod → live → wall → player → pySource → appIcon → size → incognito → backup → cache → version → about（到底）
- 连续 ↑：about → version → cache → backup → incognito → size → appIcon → pySource → player → wall → live → vod
- 无痕模式按 → 到 doh，再 ↓ 到恢复，↑ 回 DoH（左右列各自走）
