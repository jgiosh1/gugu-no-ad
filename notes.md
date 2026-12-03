## 果果无广 v8.4.5（versionCode 87）

纯无障碍 Android 工具：识别红果短剧的广告页并自动上滑一次，把用户带回正片。不截屏、不 OCR、不联网、不注入。

### 本版修复（真机实测）
- 横屏不再误判：红果横屏是独立页面 `ShortSeriesLandActivity`，无障碍树里一条文字都没有。现在按窗口类名判横屏，直接按正片处理，不判定
- 竖屏正片不再被滑走：`isVisibleToUser()` 在 Android 17 / OriginOS 上对可见 TextView 也返回 false，改用节点 bounds 兜底
- 只读当前窗口节点，滤掉混进树的系统状态栏（时间/电量）
- 新增备案号「微短剧备字」作为正片证据

### 安装
1. 下载 `gugu-v8.4.5.apk`（Android 7.0+，targetSdk 34）
2. 打开 App → 开启无障碍服务
3. 安卓 13+ 侧载需在应用信息里打开「允许受限设置」

### 校验
MD5 `b69f32e73c9b3d7c9ce04ea1f2520561`
