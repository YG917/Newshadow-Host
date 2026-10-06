# Newshadow Host

Newshadow Android SDK 的 Java 宿主接入示例。这个仓库公开宿主界面、接入代码和 JVM 测试，
仓库不包含 SDK AAR、Native SO、授权卡密、签名密钥或本机配置。
构建只需自行提供含 Native payload 的兼容 SDK AAR；另外导入的补丁 SO 为可选。

## 接入与构建

环境与原宿主一致：JDK 21、Android SDK API 37、Build Tools 36.0.0、
Gradle 9.5.0 / AGP 9.3.2。Java 源码级别为 17，minSdk 28、targetSdk 28，仅 arm64。

1. 将获授权的 `newshadow-release.aar` 放入 `app/libs/`。
2. 用 Android Studio 打开仓库根目录，配置本机 Android SDK 路径；`local.properties` 不提交。
3. 在终端运行：

```powershell
./gradlew.bat :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
```

Linux / macOS 使用 `./gradlew`。离线构建可加 `--offline`，前提是本机已有全部依赖缓存。
也可以显式指定 AAR：

```powershell
./gradlew.bat :app:assembleRelease -PnewshadowAarPath=/path/to/newshadow-release.aar
```

Release APK 输出到 `app/build/outputs/apk/release/app-release.apk`。
示例 Release 为不可调试 APK，沿用本机 Android debug 签名配置；对接时按自己的签名证书登记宿主身份。
仓库不包含任何签名文件。SDK AAR 的保护与许可策略由所提供的 SDK 决定。

## 代码入口

- [HostApp](app/src/main/java/newshadow/host/HostApp.java)：每个进程在 `attachBaseContext` 调用
  `ShadowSpace.attachBaseContext`，在 `onCreate` 调用 `ShadowSpace.onCreate`；按实际 ApplicationInfo 获取宿主包名。
- [MainActivity](app/src/main/java/newshadow/host/MainActivity.java)：读取实际登记，创建、启动、停止和删除分身登记。
- [LicenseActivationController](app/src/main/java/newshadow/host/LicenseActivationController.java)：手动输入卡密并在线激活，读取真实授权状态。
- [PatchLibraryStore](app/src/main/java/newshadow/host/PatchLibraryStore.java)：导入、验证和管理可选补丁 SO。
- [LogUploadController](app/src/main/java/newshadow/host/LogUploadController.java)：使用 SDK 的日志上传入口。
- [宿主操作说明](app/README.md)：补丁流程、ADB 控制与停止／删除的行为边界。

宿主显式使用 `BinderSchemaMode.COMPATIBILITY`。SDK 的组件、权限、可选 feature 和网络策略
由 AAR 清单与资源合并，需使用与这些接入 API 配套的 AAR。
更改 applicationId 或签名后，按新的包名和证书进行授权登记。
示例 ADB 控制 provider 含原包名／进程校验；改包名时同步
`AdbCloneControlProvider.java` 的校验与 Manifest authority。

## 可选补丁 SO

通过界面选择本地 arm64 SO，宿主仅负责导入和保存选择。
SDK 在新启动的普通分身进程中执行加载，Host MAIN / SERVER、isolated 和 exec 不加载。
“已导入”代表存储选择成功；实际 JNI 加载结果需查看对应 guest 的 SDK 日志。
停用只清除选择，保留 SO 与分身数据，不热替换运行中的进程。

仓库的 `.gitignore` 排除 SDK 二进制、构建产物、密钥与本机配置。
新增集成配置时继续使用本机输入，不将真实卡密或凭据写入源码。
