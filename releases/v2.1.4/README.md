# 千映影视 2.1.4 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.1.4-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.1.4-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.1.4-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.1.4-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256（`sha256sum -c SHA256SUMS.txt` 可直接校验） |

`versionCode=2104`、`versionName=2.1.4`，签名证书 SHA-256 `2eb43904…6b93e` 不变。SDK 口径不变：**compileSdk 37 / targetSdk 36 / buildTools 37.0.0**。

## 2.1.4 改了什么（5 处提速）

1. **无 md5 爬虫 jar 缓存优先**（`JarLoader.loadJar`）：以前 jar 无 `;md5;` 时每次启动 `fetchJar()` 重下（宝盒 `BH1116.jar` 1.22MB）+ dex 校验 + `Init.init`。现在 `Path.jar(jar)` 是有效文件就直接 `load()`；缺失/md5 不符/手动「更新配置」（`BaseLoader.setForceJar(true)`）才下载（保留 3 次重试）。
2. **启动时不占主线程**（`App.initRuntime`）：`RuntimeModule.refresh()` 与 `cleanRuntime()` 改为 `Task.execute` 后台执行；`onActivityResumed` 的 refresh 也改后台；`RuntimeModule.refresh()` 跳过已内嵌的 NODEJS（`isEmbedded()`，不再对它做 PackageManager 查询）。
3. **http 配置 JSON 缓存**（`VodConfig.load`）：`files/config/<md5(url)>.json`；非强制加载优先读缓存（离线可启动），后台静默拉最新 JSON 只写缓存；`urls` 仓库型配置（depot）不缓存避免递归。「更新配置」按钮扩展到所有 `http` 的 vod 配置（`VodConfig.updateConfig(config, cb)`），结果通过 `VodConfig.get().wasLastUpdateChanged()` / `getLastUpdateError()` 提示。
4. **`Task.executor` 线程池 5→8**。
5. **`AppIconSwitcher.apply()`**：`enabledAlias()` 已等于目标样式就只写设置、不再调 5 次 `setComponentEnabledSetting`。

## 风险点（已核对）

- jar 缓存后，源站换了 jar 同 URL 不会自动更新 → 点该配置弹窗的「更新配置」即可强制重下；config JSON 缓存同理（后台会静默刷缓存，或手动更新）。
- `RuntimeModule.refresh` 改后台：`RuntimeInstaller`/`Updater` 自己会同步调用 `refresh()`，不受影响；仅 App 启动/切页的两处改后台。
- 配置缓存 key 是 URL 的 md5：URL 变了自然换文件；缓存文件 >16MB 或读取失败按未命中处理。
- depot（`urls`）配置不缓存，行为与之前一致。
- `Task` 线程 5→8 只是并发多一点，无共享状态风险。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 编译通过。
- 真机端到端未验证。
