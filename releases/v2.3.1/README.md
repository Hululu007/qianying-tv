# 千映影视 2.3.1 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.3.1-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.3.1-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.3.1-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.3.1-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2301`、`versionName=2.3.1`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.3.1 改了什么

### 1. TV 设置页三卡协调（《千映影视-TV设置页改版2-AI执行文书》）
仅 `leanback/res/layout/activity_setting.xml` + `shape_tv_setting_source_{normal,focused}.xml`、`shape_tv_setting_op_{normal,focused}.xml`：
- 填源按钮 `vod/live/wall`：高 32→36dp、左右 margin 12→53dp（收窄约到卡宽 62%）、圆角 7→8dp；
- 圆形按钮：44→48dp、圆角 22→24dp、间距 28→52dp、圆角按钮行 marginTop 12→14dp、图标 padding 11→12dp；
- `nextFocus*` 矩阵、ID、点击/长按监听均未改。

### 2. 隧道模式停用（TV 播放黑屏「有声无画」）
- 现象：TV 播放设置 → 输出设置 → 开启「隧道模式」后所有视频只有声音、画面全黑；关掉隧道即恢复。
- 改法：`OutputSetting.isTunnel()` 恒返回 false；`putTunnel()` 只写入 false；`SettingOutputActivity.setVisible()` 里隧道行改为 GONE（输出设置页只剩「音频直通」「优先 AAC」）。旧版本存过的 `output_tunnel=true` 升级后自动按关闭处理。

### 3. PY 源历史 / 最近观看封面
- 根因：`VodHistoryPolicy.findOrCreate()` 里 `history.setVodPic(item.getPic())` 无条件覆盖——部分 PY 源 detail 接口不带 `vod_pic`，进播放就会把历史里已有的封面清成空串（列表页看过有封面，历史页 / 首页最近观看卡片却没封面）。
- 改法：`if (!TextUtils.isEmpty(item.getPic())) history.setVodPic(item.getPic());`（`VodPlaybackController.updateHistory` 原本就有同样的非空保护）。

### 4. 切换视频壁纸报「配置取得失败」
- 根因：`WallConfig.load()` 里 `setSnapshot(file)` 用 Glide 抽视频首帧（`MediaMetadataRetriever`），个别动态壁纸抽不到首帧 → 抛 `GlideException` → 整次切换失败并弹「配置取得失败」。
- 改法：`setSnapshot` 改为 catch Throwable，失败时删除 `wallCache` 旧快照后继续，壁纸照常切换（视频本身由自定义壁纸 View 用 ExoPlayer 播放）。

### 验证
- AVD API 30 x86_64 leanback debug：三卡尺寸（`vod` 高 81px=36dp、`vodHome` 107px=48dp、两圆钮间距 116px=52dp）按 uiautomator bounds 核对；焦点按 `↑→→↓↓→←←↓` 实测落点一致（cardVod→cardLive→cardWall→wall→wallDefault→wallRefresh→wallDefault→cardLive→live）；输出设置页 dump 只剩「Output settings / Audio passthrough / Prefer aac track」。
- 3、4 两项为代码审查确认（无对应真机/素材可复测）。
