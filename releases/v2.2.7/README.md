# 千映影视 2.2.7 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.7-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.7-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.7-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.7-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2207`、`versionName=2.2.7`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.7 修了什么（TV 历史清空后首页最近观看残留）

### 现象
TV 版进「最近观看」列表全部删除后，回到首页，首页的「最近观看」卡片还在。

### 根因
`History.clear(cid)` 用 `Task.executeSerial(() -> delete(cid))` 丢后台串行线程删库；`HistoryActivity.clearAll()` 紧接着同步 `History.get()` 重查和 `RefreshEvent.history()`，`HomeActivity.onRefreshEvent`（主线程内联回调）这时查库，删除任务往往还没执行 → 首页拿到旧列表，什么都没变。

### 改动
- `source/app/src/leanback/java/com/fongmi/android/tv/ui/activity/HistoryActivity.java`：`clearAll()` 由 `History.clear(...)` 改为同步 `History.delete(VodConfig.getCid())`（Room 允许主线程查询，删 60 条以内很快），确认删完再重查列表、发 `RefreshEvent.history()`。
- `source/app/src/leanback/java/com/fongmi/android/tv/ui/activity/HomeActivity.java`：`onResume()` 增加 `getHistory()`，从历史页 / 播放页返回首页时按数据库重新刷「最近观看」行（防其它路径下残留）。

### 验证
AVD oktv API 30 x86_64，leanback debug 包：
- `sqlite3 databases/tv` 往 History 插两条测试记录（cid=0）→ 启动首页出现两张「最近观看」卡片；
- 进 HistoryActivity → Clear → OK → 列表变空，`select count(*) from History` = 0；
- 返回首页：两张卡片已消失；logcat 无 FATAL。
