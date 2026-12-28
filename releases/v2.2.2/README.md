# 千映影视 2.2.2 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.2-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.2-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.2-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.2-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2202`、`versionName=2.2.2`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.2 修了什么（在线更新：检查 + 下载）

### 问题
1. **下载很慢**：`pickUrls()` 按 1 字节 Range 探活的耗时给线路排名。TTFB 快 ≠ 吞吐高——实测同一网络下：直连 530KB/s、ghproxy.io 617KB/s、ghfast.top 278KB/s、gh-proxy.com 162KB/s、ghproxy.net **12KB/s**。按 TTFB 选中慢镜像后就一直慢到底，没有换线；`MAX_ATTEMPTS=3` 还把 5 条候选砍成 3 条。
2. **自定义下载客户端没生效**：`download.factory(client)` 之后调 `Download.start(callback)`（`start(null, cb)` → 用默认 `OkHttp.client()`，读取超时 30s 而非 60s）。
3. **检查更新的隐患**：只打 `api.github.com`（匿名 60 次/小时，共享出口 IP 常 403 限流）；403 还空转重试 3 次；若三条路都没拿到数据，最后会显示「已是最新版本」的误导提示。

### 改动（`VersionUpdater.java`）
- **按实测吞吐选路**：每条候选（直连 + 4 个镜像）并发用 Range 下 256KB（最多 3.5 秒，从收到首字节起算），按 B/s 排序，快的排前；测不到速度的排最后兜底。镜像表：去掉失效的 `mirror.ghproxy.com`，新增实测最快的 `ghproxy.io`。
- **换线看门狗**：当前线路已跑满 12 秒、平均速度 < 80KB/s 且还有没试过的候选 → 取消这条换下一条；每 5 秒轮询一次，完全卡住（没有进度回调）也能发现；已试过所有候选则不再换、慢也下完。
- 候选全部试完才报失败（不再只试 3 条）；每次开线路带自增 token，旧线路的迟到回调 / 进度全部作废。
- 自定义客户端改走 `Download.start(client, callback)`：连接 15s / 读取 60s 真正生效。
- **检查更新兜底**：① API latest 2 次，遇 403/404/422 立刻换路；② 网页兜底：`releases/latest` 的 302 Location 取 tag → `releases/expanded_assets/<tag>` 按 `<li>` 分块解析附件名 / 大小 / sha256（直连打不开时 ghfast.top、ghproxy.net 也能代理这两个页面）；③ 最后 API 列表；三条路都没数据时提示「检查更新失败：…」（新增 `version_check_failed`，三语言），不再误报「已是最新版本」。

### 实测（本机 curl）
| 线路 | 2MB 吞吐 |
|---|---|
| 直连 | 530 KB/s |
| ghproxy.io | 617 KB/s |
| ghfast.top | 278 KB/s |
| gh-proxy.com | 162 KB/s |
| ghproxy.net | 12 KB/s |
| mirror.ghproxy.com / gh-proxy.org / gh.llkk.cc / moeyy / hub.gitmirror / ghproxy.cc / gh.xxooo.cf / gitproxy.click | 不通或 403/429 |

`releases/expanded_assets/v2.2.1` 解析验证：4 个 APK 的名称、sha256、大小（56.5/53.2/56.6/53.3 MB）与 API 返回的 digest/size 一致。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 编译通过。
- 网页兜底解析对真实 `releases/expanded_assets/v2.2.1` HTML 的解析在 Python 复刻校验通过（名称 / sha256 / 大小都对得上）。
- 真机端到端（点版本号 → 下载新版本）待用户验证；模拟器无外网（宿主直连出网，AVD NAT 不通 GitHub）无法端到端。
