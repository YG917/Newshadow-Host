# 宿主测试界面

这是纯 `android.app.*` 示例 Host。上方展示真实登记列表，空态没有可点击占位行；下方选择应用创建分身。

## 启动与授权

启动时查询 SDK 的真实授权状态。有效会话直接复用；配置了本机启动卡密时自动请求在线激活，
列表和 CLI 启动在结果返回前等待。未配置时使用“卡密激活”按钮；失败结果原样呈现，不自动重放启动请求。
具体构建配置见[仓库说明](../README.md#启动授权)。

## 宿主自有 SO

示例不提供用户 SO 选择、存储或 SDK 补丁入口；有需要时由宿主自行管理 ABI、更新和标准加载时机。
SDK 自身的 `appcore` 初始化仍由标准接入流程完成。

## ADB 控制

入口只接受物理 shell/root UID，并要求显式包名和虚拟用户。先枚举设备，再指定自己的设备序列号：

```text
adb devices -l
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method registered.v1 --arg <package> --extra user:i:0
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method stop.v1 --arg <package> --extra user:i:0
adb -s DEVICE_SERIAL shell am start --display 0 -f 0x14000000 -n newshadow.host/.MainActivity --es launch <package> --ei user 0
```

返回 `SUBMITTED` 仅表示请求提交，实际启动／停止须另核对。删除入口另要求 `DELETE_REGISTRATION` 确认字串；
执行前核对所用 SDK 的删除合同和页面提示，删除与停止不同，可能涉及分身应用数据清理。
示例不自动执行删除、卸载或清数据。停止保留登记和实例数据。

## 列表状态

- 点击登记提交启动请求；提交成功不表示分身已就绪。
- 长按可停止或确认删除；待确认删除的身份不重新创建／启动。
- 删除返回后等待真实列表快照确认登记消失，不以返回值宣称异步清理已完成。
- 页面恢复后重读列表，失败保留原快照；刷新不会自动重放删除请求。
- `CloneListState` 管理稳定身份和待确认集合，UI 不直接处理实例目录。

## 验证

```powershell
./gradlew.bat :app:testDebugUnitTest --offline
```

测试覆盖列表状态、shell 控制输入、启动等待队列、同身份合并、激活失败及过期回调。
JVM 测试不代替 Android 窗口、触摸、授权服务或分身业务的设备验收。
