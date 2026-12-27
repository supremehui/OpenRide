# OpenRide Samsung 定制分支

本分支 [`custom/samsung-live-rides`](https://github.com/supremehui/OpenRide/tree/custom/samsung-live-rides) 维护在公开 Fork [supremehui/OpenRide](https://github.com/supremehui/OpenRide)，基于 [kenvix/OpenRide](https://github.com/kenvix/OpenRide) 的提交 [`415b61c05b9aca0320273bd02b7fdcb2ade7e473`](https://github.com/kenvix/OpenRide/commit/415b61c05b9aca0320273bd02b7fdcb2ade7e473)，对应上游 0.11.3。当前定制版为 **0.12.2-local**，`versionCode = 29`，包名 `org.openride.app`。定制版与上游的版本号分别维护。

0.12.2-local 增加跨厂商通知适配和无车辆操作的预览入口，属于兼容测试版。各品牌路径、授权限制和测试方法见[多品牌实时通知兼容说明](notification-compatibility.md)。

原项目及其版权声明保留，源码继续采用 [Apache License 2.0](../LICENSE)。修改过的原有文件已标注定制修改，原有说明仍可在 Git 历史中查阅。

## 定制功能

| 功能 | 行为 |
| --- | --- |
| 连接实时通知 | 设置中可开启。已有控车层发布连接状态后显示；未上电时提供“鸣笛寻车” |
| 合并通知 | 连接通知与骑行前台服务共用通知编号和渠道；记录期间由骑行服务更新同一张通知 |
| 骑行通知 | 显示骑行里程、计时和定位／移动状态。已上电时提供“结束记录”和“下电”，取消鸣笛按钮 |
| 结束记录 | 保存并结束轨迹，不发送下电命令。仍连接且开启连接通知时，恢复车辆状态通知 |
| 下电 | 通过原项目串行控车入口发送；等待车辆状态确认，自动骑行记录在确认下电后结束。失败或待确认时保留相应状态 |
| 骑行页 | 底部“车辆”和“活动”之间增加“骑行”，支持日历、每日行程、距离、时间及速度曲线 |
| 手机 GPS | 使用 Android LocationManager，离线保存轨迹并绘制无底图轨迹线；无需 Google Maps API Key |
| 轨迹过滤 | 处理低精度点、重复点、异常跳点、定位间断及静止漂移；不能保证在隧道等无定位环境中恢复完整路线 |
| 自动记录 | 可选设置，默认关闭。观察原控车层已确认的上电状态，等待控车操作结束后启动；需后台定位授权 |
| 自动结束 | 自动行程在确认下电或蓝牙持续断开约 120 秒后结束；关闭自动记录也会结束自动行程 |
| 充电记录 | 可添加、编辑、删除及补记充满／部分充电记录，按车辆统计距最近一次充满后记录的 GPS 里程 |
| 本地存储 | SQLite 保存行程、轨迹点和充电事件；重启应用时收尾中断记录；纳入 Android 加密备份／换机规则 |

“距上次充满公里数”仅累加本应用实际记录的距离，未记录的骑行无法补算。离线轨迹图没有道路底图、导航或自动道路匹配。账号同步功能仍会访问原项目的官方服务。

Android Live Updates 使用系统公开接口，三星胶囊／Now Bar 的展示由系统版本、通知权限和用户设置决定。开启应用通知与系统对应的实时通知选项后使用。

## 保持原样的基础文件

以下文件与上述上游提交逐字节相同，本分支新增层仅观察已发布状态，并通过原入口执行通知中的控车操作。

- `core/src/main/kotlin/org/openride/core/AimaProtocol.kt`
- `core/src/main/kotlin/org/openride/core/AimaStandardProtocol.kt`
- `app/src/main/kotlin/org/openride/app/GattVehicleTransport.kt`
- `app/src/main/kotlin/org/openride/app/RealVehicleControl.kt`
- `app/src/main/kotlin/org/openride/app/VehiclePresenceService.kt`
- `app/src/main/kotlin/org/openride/app/PresenceRegistration.kt`
- `app/src/main/kotlin/org/openride/app/VehicleConnections.kt`
- `app/src/main/kotlin/org/openride/app/VehicleKeyStore.kt`
- `app/src/main/kotlin/org/openride/app/AimaCloudClient.kt`

新增层位于 `RideAdditions.kt`、`JourneyRecordingService.kt`、`JourneyScreen.kt`、`JourneyStore.kt` 和 `core/JourneyMotion.kt`。现有界面、应用初始化、清单、备份配置和版本配置有必要的接入修改。`VehicleShortcut.kt` 仅增加一个 Lint 注解。

## 构建

需要 JDK 17、Gradle 9.6.0、Android SDK Platform 37.1 和 Build Tools 36.0.0。Android 最低 API 31。仓库沿用上游构建脚本，没有附带工具链或 Gradle Wrapper。首次构建需要网络下载依赖。

在仓库根目录使用 PowerShell，按本机位置调整工具目录。

```powershell
$env:JAVA_HOME = 'C:\Tools\jdk-17'
& .\scripts\build.ps1 `
    -GradleHome 'C:\Tools\gradle-9.6.0' `
    -AndroidSdk 'C:\Android\Sdk' `
    -Tasks @(':core:check', ':app:assembleRelease', ':app:lintRelease', ':app:assembleDebugAndroidTest')
```

Release 生成的未签名 APK 位于 `app/build/outputs/apk/release/app-release-unsigned.apk`。调试构建使用 `:app:assembleDebug`，输出位于 `app/build/outputs/apk/debug/`。构建缓存和临时配置写入被 Git 忽略的 `analysis/`。

连接解锁的 Android 测试设备后，可运行 `:app:connectedDebugAndroidTest`。通知与轨迹测试使用固定的合成坐标、虚构地址和临时数据库，不包含真实用户记录。

## 本地签名与覆盖升级

仓库不包含发布签名或任何私钥。请使用自己的密钥，在仓库外单独保存；APK 签名需要 JDK 和 SDK Build Tools。已有本定制安装的后续升级须使用原本的同一份本地签名密钥，并按 Android 版本规则递增 `versionCode`。重新生成密钥无法获得相同签名，也不能保证覆盖其他人签名的安装。

以下示例假定你已准备好自己的密钥，密码由交互提示读取，不写入命令或源码。

```powershell
$buildTools = 'C:\Android\Sdk\build-tools\36.0.0'
& "$buildTools\zipalign.exe" -f -p 4 `
    '.\app\build\outputs\apk\release\app-release-unsigned.apk' `
    '.\app\build\outputs\apk\release\OpenRide-aligned.apk'
& "$buildTools\apksigner.bat" sign `
    --ks 'C:\Private\OpenRide-local.p12' `
    --ks-key-alias 'your-key-alias' `
    --out '.\app\build\outputs\apk\release\OpenRide-local.apk' `
    '.\app\build\outputs\apk\release\OpenRide-aligned.apk'
& "$buildTools\apksigner.bat" verify --verbose `
    '.\app\build\outputs\apk\release\OpenRide-local.apk'
```

## 验证范围

- 2026-12-14 公开源码准备版本已通过 `:core:check`、`:app:assembleRelease`、`:app:lintRelease` 和 `:app:assembleDebugAndroidTest`。核心协议及新增 GPS 过滤检查通过，Lint 为 0 个错误、27 个警告。此处没有执行 Android 设备测试。
- 0.12.0-local 的选定真机测试已覆盖行程存储、充电基准、恢复和原生实时通知特征。使用者已反馈三星胶囊、未上电鸣笛、熄屏记录精度和耗电可用。
- 0.12.1-local 增加合并通知和按钮状态回归测试源码；该版本尚未完成真机安装与控车验证。编译测试包不等于已执行设备测试。下电状态确认、通知切换和断连恢复仍需在车辆停稳时实测。

## 公开提交边界

仅提交源码、原项目公开资源、必要构建配置与说明。`.gitignore` 排除签名容器、密码文件、凭据目录、APK、数据库、轨迹导出、日志和本机配置；提交前仍须审查暂存区，忽略规则不能替代内容检查。

禁止提交本地签名私钥、密码、账号令牌、车辆钥匙、应用私有目录、真实定位数据、设备抓包和测试截图。原项目公开的协议常量与合成测试向量属于实现／测试代码，不是个人车辆钥匙。

本分支保留上游历史；新增工作维护在定制分支。同步上游时先审查变更并验证基础连接，再合入定制分支。不会自动向原作者创建 Pull Request。
