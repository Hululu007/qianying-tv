# 千映影视 2.2.0 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.0-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.0-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.0-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.0-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256（`sha256sum -c SHA256SUMS.txt` 可直接校验） |

`versionCode=2200`、`versionName=2.2.0`，签名证书 SHA-256 `2eb43904…6b93e` 不变。SDK 口径不变：**compileSdk 37 / targetSdk 36 / buildTools 37.0.0**。

## 2.2.0 改了什么

按《千映影视-弹幕优化-AI执行文书》分三阶段完成（阶段 1 稳定性与请求治理、阶段 2 渲染与解析正确性、阶段 3 规范清理），另修网页端上传。

### 阶段 1（P0）

- **TASK-01 TV 端换集重载弹幕**：`leanback/VideoActivity` 的 `mDanmakuPlaybackId` 由 `long` 改 `String`（初值 `""`），去重键 `vodId + "|" + episodeName`；集数优先 `VodPlaybackInfo.get().episodeName()`，退回 `mHistory.getVodRemarks()`；有候选但下载失败时清 key 重试（不拉黑），无候选才记失败 key；`onReloadDanmaku()` 重置 key；两端 `autoLoadDanmaku` 统一按 `isSpiderFirst()` 决定源弹幕/接口优先级。
- **TASK-02 缓存与请求治理**：`OkHttpClient` 按超时档位 `ConcurrentHashMap<Long, OkHttpClient>` 复用（均 `followRedirects(true)` + `followSslRedirects(true)`）；`CacheEntry<T>{value, expiresAt, error}` + 两级 `LruCache`（搜索 128 条：成功 30 分钟 / 空结果 45 秒；内容 64 条：成功 2 小时 / 失败 45 秒）；`search()`/`load()` 优先命中缓存，`force` 与 detect 绕过；`ACTIVE_CALLS` 登记每条 Call（`finally` 移除），`cancelAll()` 在两端 `onDestroy`、切集（`onItemClick(Episode)`）、换线路（`onItemClick(Flag)`）调用；保留 `future.cancel(true)` 与 `interleave()`。
- **TASK-03 分层超时**：`DanmakuSetting.getTimeoutMs()` 默认 25000（15000–60000，弹幕设置面板新增「加载超时」15/25/40/60 秒一行）；`SEARCH_GRACE_MS = 3000`；`newLoadBudget()` = 现在 + 45000ms，搜索与候选下载共用同一 deadline；「检测」用 `DETECT_TIMEOUT_MS = 60000`。
- **TASK-04 弹弹Play 按集筛选**：`searchDandan()` 复用 `episodeDigits()` + `episodeHit()`，命中集号放 `matched`、其余 `others`，返回 `matched + others`；单番上限 40 条；`episode` 为空顺序不变；`dandanplay://episodeId` 格式不变。

### 阶段 2（P1）

- **TASK-05 暂停冻结 + 固定弹幕静态轨道**：`DanmakuView.setPaused(boolean)`（移除 ticker 回调、记录 `pausedAt`，恢复时所有 `Active.start += 暂停时长`）；`addFixed()` 顶部/底部各独立 4 条轨道、满则丢弃；`drawFixed()` 只按分配好的轨道 y 画；`sync(positionMs, paused)` 由两端 `syncDanmakuPosition()` 传入暂停状态。
- **TASK-06 设置缓存 + 字号**：`refreshSettings()` 读 `DanmakuSetting` 到字段（textSize/lineSpacing/alpha/speed/area/fps/colorMode/followSpeed/enabled/fixedColor），`onDraw`/`frameDelay`/`addScroll`/`setupFill` 只读字段；两端 `onDanmakuSettingChanged()` 调 `refreshSettings()`；字号 = `baseTextPx × clamp(item.size / 25f, 0.7f, 1.8f)`。
- **TASK-07 解析规范**：`parseJson` 按字段判单位（`progress`/`timeMs`/`offset_time` 毫秒，`time`/`t` 秒，未知字段按量级兜底）；`fetchBytes` 限制 8 MB；`Referer` 仅 host 含 `bilibili` 时附加。
- **TASK-08 时间轴逐帧同步**：新增 `PositionProvider{getPositionMs()}` + `setPositionProvider()`；`ticker.run()` 每帧读 provider 更新 `lastPositionMs`（<0 沿用旧值）再 `invalidate()`；两端注入 provider（内部复用 `danmakuPosition()` 空安全）；暂停时不推进。
- **TASK-09 检测并发化**：`testApis()` 用 `DanmakuApi.submit()` 并发各接口，`Future[]` 按索引取保持原顺序，总时限 `DETECT_TIMEOUT_MS`（超时文案「未完成：60 秒内没返回」）；检测用独立的 `DETECT_CALLS`，`cancelDetection()` 在 `onDestroyView` 调用；文案与 `apiStatus` 展示方式不变。
- **TASK-10 高密弹幕**：每帧预算 `min(24, PENDING_LIMIT - pending.size())`；先丢 `time < position - 3000` 的过期条目，再按 60 上限丢最旧；轨道满且已过期直接丢弃；保留不叠字判断。
- **TASK-11 渐变 Shader 缓存**：`LruCache<String, Shader>` 按 `(宽度取整到 16px, c1, c2)` 缓存，`LinearGradient` 以 x=0 为起点，绘制时 `canvas.translate(x, 0)`；非渐变模式 `evictAll()`。

### 阶段 3（P2）

- **TASK-12** 弹弹Play 签名 `base64(sha256(AppId + Timestamp + Path + AppSecret))` + `X-Timestamp`（`sign(appId, secret, path, timestamp)`）。
- **TASK-13** `autoLoadDanmaku` 显式用 `isSpiderFirst()`（默认 true：自动采集开 → 源弹幕优先，其次接口，源弹幕兜底）。
- **TASK-14** `DanmakuSetting.removeApi()` 末尾补 `notifyApiChanged()`。
- **TASK-15** 手动点选候选：`DanmakuSearchDialog` 把「选中项→末尾」的候选（`adapter.snapshot()`）传给 `onDanmakuPicked(List<Danmaku>)`，`pickAndLoadWithDetail(candidates)` 并发失败时按选中顺序逐条试。
- **TASK-16** 删除未用成员（`escape()`、`Active.gradient`、`attached`）。
- **TASK-17** `pickAndLoadWithDetail` 汇总全部失败原因（`LinkedHashMap<String,Integer>` → 「HTTP 401 ×3、超时 ×2」）写入 `PickResult.error`。
- **TASK-19** `XML_D` 兼容单/双引号 `p` 属性；`unescape()` 补 `&#x27;`/`&apos;`/`&#34;`/`&#x3C;`/`&#x3E;`/`&#xD;`；`parse()` / `parseBytes()` 末尾按 `(time, text)` 去重。
- **TASK-18**（可选）公共 `DanmakuController` 抽取未做，两端 `autoLoadDanmaku` 仍各自一份（行为已对齐）。

### 网页端上传修复

- `script.js`：`onFileSelected()` 把选中文件存成数组 `pendingUploadFiles`，`confirmUpload()` 用它（部分手机浏览器会把 `input.files` 清空 → 以前直接 `return`，表现就是「点了确定没任何反应」）；`window.uploadTransfer` 缺失/异常不再静默，toast 提示。
- `upload.js`：上一次任务失败/暂停后 `!running` 时，新选的文件不再被塞进死任务里干等 —— 作废没传完的旧条目并 `resume()`；`complete ||= …` 改 `complete = complete || …`（兼容旧浏览器）。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 每阶段编译通过（三阶段各自 commit）。
- 模拟器（oktv / API 30，手机版 debug）实测网页端 `/file`、`/upload/start`→`chunk`→`finish` 上传到中文子目录（`/测试目录`）成功；内置 Chromium 走完「进入子文件夹 → 选文件 → 确认 → 上传完成」整条前端链路（`sim_glue.txt` 落入子目录）。
- 真机端到端未验证（执行文书验收断言需真机播放场景）。
