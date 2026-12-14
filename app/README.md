# 分身管理

分身由包名和非负编号共同标识。界面和命令行共用一条后台队列，同一页面中相同的在途请求会合并。

| 调用 | 行为 |
| --- | --- |
| `launchCloneWithDecision` | 返回 `SUBMITTED`、`QUEUED` 或 `REJECTED`。提交只表示系统收到了请求，维护排队由 SDK 自动处理。 |
| `stopClone` | 异步停止，保留登记和数据。 |
| `deleteClone` | 停止后移除登记，尝试清理该分身的内部和专属外部数据。已清理的文件不可恢复，原 APK 保留。 |

界面以新的 `getClones()` 快照判断登记是否移除。读取失败保留原列表，删除期间同一身份不能重新创建或启动。

## 构建配置

示例使用 Java 17、Gradle 9.5.0、AGP 9.3.2，minSdk 和 targetSdk 均为 28。

默认在应用内输入卡密。自动化测试可使用环境变量 `NEWSHADOW_LICENSE_CARD` 或用户级 Gradle 属性 `newshadowLicenseCard`。该配置会写入构建的 APK。

## ADB 调试

```sh
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method registered.v1 --arg dev.example.tasks --extra user:i:0
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method stop.v1 --arg dev.example.tasks --extra user:i:0
adb -s DEVICE_SERIAL shell am start -n newshadow.host/.MainActivity --es launch dev.example.tasks --ei user 0
```

`dev.example.tasks` 代表已安装的目标应用。前两条通过示例 Provider 调用，入口受系统权限和 shell/root 身份检查约束。第三条使用启动 Intent，授权就绪后按需登记并启动分身。

## 0.2 变动

- 初始化使用 `ShadowSpace.attachBaseContext(base)` 和 `ShadowSpace.onCreate()`。当前 SDK 已移除旧版 Binder 模式和日志导出、上传接口。
- 通过 `LaunchDecision` 展示启动结果。原有 `launchClone()` 对排队和拒绝都返回 `false`。
- 分身列表支持多编号、应用搜索和删除后的状态刷新。
