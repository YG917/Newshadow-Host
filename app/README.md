# 宿主测试界面

这是纯 `android.app.*` 测试 Host。上方仅显示真实 `CloneInfo` 登记，空态由 `ListView.emptyView` 呈现，无可点击的占位行。下方点击应用创建分身。

## 可选补丁 SO

“选择补丁 SO”通过系统文件选择器导入一个 arm64 ELF64 little-endian ET_DYN 文件，最大 128 MiB。
所有分身的普通主 / 子进程在下次新进程启动时读取所选补丁；isolated 服务和 exec 不加载。
Host MAIN / SERVER 只管理选择，不试加载，界面的“已导入”不表示 JNI_OnLoad 已执行或所有分身已经加载成功。
实际加载与失败由 SDK 在对应 guest 进程记录。
HostApp 在首次 `ShadowSpace.attachBaseContext` 前保存 `ApplicationInfo.dataDir` 的物理 Host 路径，
回调由该路径定位标准 `no_backup/native-patches`；不能延迟调用 `base.getNoBackupFilesDir()`，
因为 guest 引导会将该 Context 方法投影到 guest 数据目录。捕获路径不创建目录，避免 isolated 进程发生无权限访问。

导入文件放在 Host 私有 `noBackupFilesDir/native-patches/<SHA256>.so`。
URI 只用于本次读取，不保存持久 URI 权限，也不将 provider 的文件名用作路径。
临时文件打开后、写入内容前设为只读，沿已打开描述符复制并 fsync，再由 SDK 的
`NativePatchFiles.verify` 检查 ELF/program headers/完整文件大小和 SHA。相同字节重复导入复用原文件；
替换使用新的 SHA 文件，旧文件保留。`active` 是原子替换的小于 8 KiB 配置，格式为
`native-patch-v1` 一行和 64 位大写 SHA 一行（均含换行）；空文件表示明确停用。
格式错误、非普通文件、可写或 SHA 不符的 payload 都报错，不静默当作未选。

“停用补丁”仅原子清除选择，不删除旧 SO、不调用 dlclose、不恢复补丁已经产生的进程内效果。
运行中不会热替换，已经运行的 guest 需结束后重新创建物理进程才能使用新选择。
导入取消或失败保留旧选择；操作在单一后台队列执行，旋转 / 离开界面不会重放导入。
新 Activity 重新订阅同一 MAIN 进程中的任务结果，任务不持有离开页面的 Activity。
进程被系统终止后没有自动恢复 URI 任务，完整发布的选择仍可重新读取。

本功能仅导入用户选择的本地补丁，不增加插件仓库、下载器、补丁调用协议或全局权限开关。
补丁与执行它的 guest 处于同一进程，不能把该机制视为不可信代码沙箱。
JNI_OnLoad 的类可见性与加载失败边界、路径隐藏范围由 SDK 合同定义，不能从 Host UI 成功导入外推。

## 操作合同

### ADB 快速控制

已登记分身可从固定设备序列号提交停止或删除登记请求，无须触摸列表。入口只接受物理 shell/root UID，必须显式给出包名和虚拟用户；普通应用调用被拒绝。返回的 `SUBMITTED` 不表示生命周期已完成，应另查设备状态。删除命令需额外确认字串，沿用下方 UI 的 `deleteClone` 合同，仍保留实例数据目录。

```text
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method registered.v1 --arg <package> --extra user:i:0
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method stop.v1 --arg <package> --extra user:i:0
adb -s DEVICE_SERIAL shell content call --uri content://newshadow.host.adbclone --method delete-registration.v1 --arg <package> --extra user:i:0 --extra confirm:s:DELETE_REGISTRATION
```

原有 `am start -n newshadow.host/.MainActivity --es launch <package> --ei user 0` 快速启动入口仍在；启动回执也只表示提交，不证明分身已运行。

- 点击登记：提交启动请求。返回 `true` 只说明请求已提交，不表示 guest 已成功启动；拒绝和异常独立提示。
- 长按 → 停止分身：调用 `stopClone`，保留登记和实例目录。提交成功只报告停止请求已提交。
- 长按 → 删除分身登记：再次确认后调用 `deleteClone`。它请求停止，退出完成后移除登记，并清除虚拟 Locale/Account 服务状态；实例目录和其中的应用数据保留。此动作不是清除全部数据，也没有新增清数据 API。
- 删除请求返回后标记“完成状态待确认”，登记在新快照中消失才报告确认删除。待确认行只允许手动重试删除，避免将启动/停止理解为撤销删除。
- Activity 保存待确认身份，恢复时重读列表；前台有待确认删除时每秒只读刷新，暂停页面后停止轮询。刷新异常保留原快照和待确认状态、停止本轮自动轮询，用户可点刷新或返回页面重试。不会自动重放删除请求。
- 待确认标记是已保存 Activity 状态的一部分，不是框架的持久删除账本。全新启动且没有可恢复状态时无法仅凭 `getClones()` 判断历史删除是否仍在等待；可以长按该登记再次确认删除。服务异常后也不凭本地标记推断删除进度。

`CloneListState` 是包内可测试策略，持有真实行、稳定 `CloneId` 和待确认集合。只有成功的 `getClones()` 快照可替换现有行并确认删除；动作异常向 UI 传播，不返回假成功。UI 不直接操作任何实例目录。

## 验证入口与边界

在仓库根目录执行 `./gradlew.bat :app:testDebugUnitTest --offline`。离线运行需要本机已有 JUnit 4.13.2／AGP 等依赖缓存，并自行提供 `app/libs` AAR（或用 `newshadowAarPath` 指定）。

`CloneListStateTest` 覆盖真实空行/非法索引、停止/删除分流、异步及即时删除确认、读取/动作失败、Activity 待确认状态重建、列表重排后的稳定动作身份、过期对话框目标、显式重试以及启动拒绝。它测试生产策略代码，不断言源码字符串。

JVM 测试不代表 Android 窗口、触摸与框架进程退出已在设备验收。后续设备检查应覆盖：空态点击/长按无动作；停止后登记保留；取消删除无动作；确认删除文案；待确认期间旋转/离开后返回；最后一个登记删除后显示空态；失败提示与手动刷新恢复。设备运行需单独按当前授权安排。

补丁存储与 Activity 订阅策略的窄测：

```text
./gradlew.bat :app:testDebugUnitTest --offline --tests newshadow.host.PatchLibraryStoreTest --tests newshadow.host.PatchImportSessionTest
```
