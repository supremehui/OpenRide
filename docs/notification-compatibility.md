# 多品牌实时通知兼容测试版

0.12.2-local（versionCode 29）在已有三星方案上增加通知适配层，保持原蓝牙协议、认证、连接、后台存在监测及控车入口。包名和本地签名延续 0.12.1-local；安装升级需要相同签名，公开源码不附带私钥。

## 各平台路径

| 设备 | 此版实现 | 验证／授权边界 |
| --- | --- | --- |
| 三星 | 继续原 Android Live Updates 和 BigTextStyle 通知样式 | 本版未做三星设备回归；此前版本有使用者正常反馈 |
| 小米／REDMI／POCO | 普通通知附加 `miui.focus.param`、本地图标和已有动作，尝试超级岛／焦点通知 | 未进行真机测试。官方接入要求 App ID、签名校验和场景审核，本构建没有获得这些授权；扩展仅是实验路径，系统可忽略 |
| vivo／iQOO | 普通通知附加原子通知本地参数，场景 `CAR_STATE`，创建／更新／结束使用同一通知 ID | 未进行真机测试，需厂商场景授权。该场景能否用于此类应用、胶囊样式能否直接呈现仍需确认 |
| OPPO／一加／realme | Android 16 及以上使用标准 ProgressStyle 实时通知与不确定进度样式；保留实际里程、计时和按钮 | 未进行真机测试。没有接入需要 serviceId 和厂商审批的私有流体云意图共享通道；旧系统仅普通通知 |
| 其他 Android | Android 16 及以上请求原生 Live Updates，旧版普通通知 | 由系统能力和通知权限决定 |

此版本不能视为上述品牌均已通过“上岛”验证。原生实时通知和厂商超级岛／原子岛授权是不同能力；检测到允许原生实时通知，不表示已获得厂商场景授权。不会使用其他应用包名、凭据或场景冒充授权。

## 使用与检查

1. 在设置的“实时通知与骑行”中开启“连接实时胶囊”，允许应用通知。
2. 打开“系统实时通知设置”，检查系统是否允许本应用实时展示。
3. 在“多品牌通知 · 兼容测试版”查看当前设备路径与系统返回状态。
4. 未连接车辆且没有骑行通知时，可点“发送测试通知”。测试会发布一条 20 秒通知，仅提供打开应用操作，不鸣笛、不上下电、不启动定位记录。
5. 已存在车辆通知时，预览不会再发布第二张实时通知。可以在车辆断开后再测试。
6. 小米／vivo 若显示异常，可关闭“厂商胶囊扩展（测试）”，恢复仅标准通知。该开关只控制厂商附加参数，不会关闭蓝牙或骑行服务。

实际控车仍使用一条连接／骑行通知（ID 5101）。未上电提供“鸣笛寻车”；骑行时保留计时与里程，以及“结束记录”和可用时的“下电”。各厂商胶囊的摘要态不一定容纳全部按钮，应展开完整通知操作。测试通知使用独立 ID 5102，只在没有活动车辆通知时发布。

## 失败处理

小米扩展设置未授权时不屏蔽普通通知，vivo 请求展示失败时显示普通通知。若系统在发布时拒绝厂商附加参数，会去掉这些参数重新发布原通知，保留计时与动作。设备未提供或未允许专属展示时，以通知栏正常显示为准。通知兼容层不创建第二个蓝牙连接，也不申请新的账号或车辆权限。

“系统已提升实时展示”的诊断来自 Android 的通知标记；厂商私有胶囊未必返回这个标记，显示与否仍需实际查看。预览成功只验证通知展示，不代表后台蓝牙唤醒、GPS 或车辆控车已经通过该品牌验证。

## 验证

新增 Android 回归测试覆盖厂商附加参数不覆盖原始按钮／计时、小米未授权降级字段、vivo 车机状态场景、扩展开关、拒绝后的参数清理，以及三星样式和 OPPO 模板的隔离。编译测试包与运行设备测试分别记录；本版没有小米、vivo 或 OPPO 测试设备，不会把测试包编译结果标为真机通过。

交付源码已通过 `:core:check`、`:app:assembleRelease`、`:app:lintRelease` 和 `:app:assembleDebugAndroidTest`。Lint 为 0 个错误、30 个警告。新增的 6 项 Android 兼容回归测试仅完成编译，尚未在设备执行。APK 签名已与 0.12.1-local 比对一致，versionCode 从 28 增至 29；本次未执行手机覆盖安装。

## 接口依据

- [Android Live Updates](https://developer.android.com/develop/ui/views/notifications/live-update)
- [Android ProgressStyle](https://developer.android.com/reference/android/app/Notification.ProgressStyle)
- [小米超级岛开发指南](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2131)
- [小米官方接入与审核流程](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2132)
- [vivo 原子通知文档](https://dev.vivo.com.cn/documentCenter/doc/896)
- [阿里云 vivo 本地通知参数说明](https://help.aliyun.com/zh/document_detail/3030718.html)
- [OPPO 流体云框架](https://open.oppomobile.com/documentation/page/info?id=12965)

只使用本地通知扩展，无云推送 SDK 或后台服务器。厂商正式接入仍需合法申请，以对应平台的最新要求为准。
