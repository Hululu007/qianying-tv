# 千映影视 2.1.5 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.1.5-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.1.5-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.1.5-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.1.5-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256（`sha256sum -c SHA256SUMS.txt` 可直接校验） |

`versionCode=2105`、`versionName=2.1.5`，签名证书 SHA-256 `2eb43904…6b93e` 不变。SDK 口径不变：**compileSdk 37 / targetSdk 36 / buildTools 37.0.0**。

## 2.1.5 改了什么

### 1. 同站点线路全部失败后不换其他站点

- `VodFallbackPolicy.fallbackToNextLine()`：`controller.selectFlag(flag)` 可能提前 return（`resolveFlag/seamless` 找不到对应集数时不起播、也不会报错），原代码仍 `return true` → 永久卡在这条线，不再往下试也不会换站。现在紧接着 `lineStarted(flag)` 检查（`state.getPendingRequest()` 指向新线路即算起播），未起播就继续循环下一条线路；全部线路都不行 → `fallbackToNextSource`。
- `VodFallbackPolicy.mismatch()`：`autoFallback` 时原来要求 `item.getName().equals(keyword)` 完全相等；TVBox 各站片名带后缀/括号差异 → 搜索候选全被 `removeIf` 滤掉 → 换不了站。现统一为 `contains`（同手动搜索）。
- `mismatch()` / `nextSource()`：`failedIds` 与当前项比较改为 `siteKey + "|" + vodId`（CMS 站 vod id 常撞号 `1/2/3…`），不再误杀别站候选。
- `fallbackToNextSource(false)`：`sources` 非空但 `isAutoFallback()==false`（手动选过源）时原来什么都不做 → 改为直接 `search(host.getVodName(), true)`。
- 猫源（Node js.md5）和 PY 源同样走 `VodPlaybackController` + `VodFallbackPolicy`，一并修复。

### 2. 每条线路重试次数改为最多 2 次、单次超时缩短

- `VodPlaybackController.refreshRetry()`：`VideoActivity.onRefresh()`（PlayerManager 的 `REFRESH` 错误重试回调）改为 `mVod.refreshRetry()`，它先 `playbackRetry.tryAcquire(key, id)` 把本集/本线路的「一次重试」配额用掉，再 `refresh()`。这样 REFRESH 重试一次后，再失败时 `playbackError()` 里的 `retryPlayback()` 会被配额挡住 → 直接换线/换站。非 REFRESH 类错误（解析失败、启动超时等）仍由 `retryPlayback()` 提供唯一一次重试。总计：**每条线路最多 2 次尝试**（之前可能 3 次：首次 + REFRESH + retryPlayback）。
- `Constant`：`TIMEOUT_PLAY` 30s → 20s、`TIMEOUT_PARSE_DEF` / `TIMEOUT_PARSE_WEB` 30s → 20s（`TIMEOUT_VOD` 45s、`TIMEOUT_SEARCH` 45s 不变）。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 编译通过。
- 真机端到端（TVBox 全线路失败→换站、重试次数）未验证。
