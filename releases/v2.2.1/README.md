# 千映影视 2.2.1 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.2.1-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.2.1-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.2.1-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.2.1-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2201`、`versionName=2.2.1`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.2.1 修了什么

**网页端「本地」上传：手机浏览器上点「确定」后整页重载 → 选好的文件丢失 → 页面掉回根目录「没反应」。**

录屏确认的流程：选文件 → 浏览器「确认上传？」→ 点确定 → 浏览器开始整页加载（标题变回静态「影视」）→ 回到本地-根目录。根因：对话框关窗走的是 `closeDialog()` 里的 `history.back()`（`openDialog()` 曾 `pushState({dialog})`），在部分手机浏览器上 `history.back()` 变成了真实的整页后退/重新加载。

- `openDialog()` / `replaceDialog()` 不再写 `history` 的 `dialog` 状态；`closeDialog()` 只 `hideDialog()`；移除 `dialogClosing` 分支；`popstate` 里仍是 `hideDialog + restoreNavigation`（返回键照常）。
- `setNavigation()` 的 pushState/replaceState 包 `try/catch`（被浏览器限流/禁用时不抛错，不打断上传）。
- `restoreNavigation(initial)`：整页重载（首次加载）且 URL 无 `path` 时，用 `sessionStorage['tv.files.path']` 回到上次的文件夹；`listFile()` 成功时写这个值。
- `Nano.getAssets()` 静态资源响应加 `Cache-Control: no-store`，升级后立刻拿到新 JS/HTML。
- 上传相关（2.2.0 已加）：`onFileSelected()` 存 `pendingUploadFiles` 数组、`confirmUpload()` 用它 + 空列表 toast + try/catch；`upload.js` 死任务作废旧条目并 `resume()`；`||=` → `||`。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 通过；`node --check` script.js / upload.js 通过。
- 桌面 Chromium 实测原流程（进「测试目录」→ 选文件 → 确认 → 上传完成 → 文件落入子目录）正常；桌面 Chromium 上 `history.back()` 本来就是同文档，问题只出在手机浏览器。
- 真机端到端待用户验证。
