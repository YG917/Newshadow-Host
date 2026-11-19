# 宿主测试界面

上方显示已登记分身，下方列出本机可启动的应用。点击下方应用创建分身；点击已登记行会在授权就绪后提交启动。列表为空时没有可点击的占位行。手动激活与可选本机构建配置见[启动授权](../README.md#启动授权)。

## 停止和删除不是同一操作

| 操作 | 提交后发生什么 |
| --- | --- |
| 停止分身 | 请求停止；登记与分身数据保留。提交不代表进程已经退出。 |
| 删除分身 | 二次确认后请求停止，退出完成后移除登记。SDK 分别尝试清理该分身的内部数据（CE / DE）和专属外部数据；已清除的数据不可恢复。不会卸载物理 APK。 |

删除可以异步完成。示例只在新的 `getClones()` 快照中确认登记消失，**不据此断言所有文件已清空**。待确认时不能重新创建、启动或停止同一身份；可长按手动重试删除。列表读取失败会保留之前的快照，不重放删除请求。

## ADB 调试

先用 `adb devices -l` 确认自己的设备，将 `DEVICE_SERIAL`、`<package>` 和虚拟用户换为实际目标。以下命令只是示例，不会由应用自动执行：

```text
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method registered.v1 --arg <package> --extra user:i:0
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method stop.v1 --arg <package> --extra user:i:0
adb -s DEVICE_SERIAL shell am start -n newshadow.host/.MainActivity --es launch <package> --ei user 0
```

前两条调用的是仅接受物理 shell/root UID 的示例 provider；必须提供包名和虚拟用户。它的删除方法沿用名字 `delete-registration.v1`，需额外确认 `DELETE_REGISTRATION`，**并非只删登记**。返回 `SUBMITTED` 仅表示已提交。

第三条走测试 Activity 的启动 Intent，不是受上述 UID 校验保护的管理接口。它会在指定身份尚未登记时先创建再提交启动；业务宿主不需要此测试入口时应将其移除。

## 队列与页面重建

- 同一页面上尚在途的相同操作会合并，队列满时明确告知未提交。启动返回 `true` 不代表目标应用已就绪。
- 关闭页面不会中断已经执行的 SDK 调用。已入队的 CLI 启动归宿主进程管理；已关闭页面不再接收结果。
- 日志由用户点击上传。回到页面可以看到同一进程内正在进行的任务；开启普通日志或诊断快照不会自动上传。

## 验证

```powershell
./gradlew.bat :app:testDebugUnitTest --offline
```

JVM 用例覆盖授权就绪策略、启动等待与过期回调、后台队列、列表快照、删除确认和 ADB 输入解析。它们不替代设备上的窗口、触摸、授权服务或业务启动验收。
