# 千映影视 2.1.6 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.1.6-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.1.6-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.1.6-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.1.6-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256（`sha256sum -c SHA256SUMS.txt` 可直接校验） |

`versionCode=2106`、`versionName=2.1.6`，签名证书 SHA-256 `2eb43904…6b93e` 不变。SDK 口径不变：**compileSdk 37 / targetSdk 36 / buildTools 37.0.0**。

## 2.1.6 改了什么

### 1. 弹幕加载提速（`danmaku/DanmakuApi`）

- **搜索并发**：`search()` 改成 `searchApisParallel()` —— 所有「接口 × 片名变体 × 带不带集数」组合一次性丢进 `ExecutorCompletionService`（6 线程 daemon 池 `danmaku-net`），谁先返回非空用谁，总等待上限 8s，拿到后其余任务 `cancel(true)`。原来的 `searchOnce` 串行 for 循环已删。
- **候选源并发下载**：`pickAndLoad()` 把最多 10 条候选源同时 `load()`，先到先用，总等待上限 12s（原逐条串行 try/catch）。
- **超时缩短**：`searchGeneric` / `searchDandan` 客户端 20s → 8s（`SEARCH_TIMEOUT_MS`）；`fetchBytes` / `loadDandan` 20s → 12s（`LOAD_TIMEOUT_MS`）。

### 2. 弹幕来源优先级（两端 `VideoActivity`）

- 新字段 `private volatile List<Danmaku> mSourceDanmaku`；`startPlayback(Result result, ...)` 一进来就 `mSourceDanmaku = result.getDanmaku()`（spider 的 `danmaku` 字段 / `Result.danmaku`），非空时把去重 key 清掉（手机 `mDanmakuKey`+`mDanmakuFailedKey`，TV `mDanmakuPlaybackId = -1`），让 READY 时按新优先级重新加载。
- `autoLoadDanmaku` 线程里：
  - `DanmakuSetting.isAuto() == true`（自动采集开）→ 先 `DanmakuApi.pickAndLoad(mSourceDanmaku)`；为空再 `DanmakuApi.search(keyword, ep)` + `pickAndLoad`（含弹弹Play 兜底）；
  - `isAuto() == false`（自动采集关）→ 跳过源弹幕，直接 `DanmakuApi.search`（只用弹幕接口列表）。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 编译通过。
- 真机端到端未验证（带源弹幕的源、自动采集开关切换优先级）。
