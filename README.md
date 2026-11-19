# Newshadow Host

用 Java 和系统 Android UI 接入 Newshadow SDK 的薄壳示例。这里只提供宿主源码、构建配置和 JVM 测试；不分发 SDK AAR、SO、APK、授权卡密、签名文件或本机配置。[SDK 接入导览](https://yg917.github.io/MyVirtualApp/#api)

## 接入与构建

需要 JDK 21、Android SDK API 37、Build Tools 36.0.0。仓库使用 Gradle 9.5.0 / AGP 9.3.2、Java 17；示例 minSdk 28、targetSdk 28，仅 arm64。低 target 是兼容测试条件，不是上架配置。

1. 自行取得配套的 `newshadow-release.aar`，放入 `app/libs/`；也可用 `-PnewshadowAarPath` 指定仓库外的 AAR 绝对路径。两种方式只选一种。
2. 在 Android Studio 配置本机 Android SDK，或设置 `ANDROID_HOME`。不要提交 `local.properties`。
3. 从仓库根目录构建：

```powershell
./gradlew.bat :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
```

Linux / macOS 使用 `./gradlew`；依赖已缓存时可加 `--offline`。Release 示例不可调试，默认使用开发机的 Android debug 签名，输出为 `app/build/outputs/apk/release/app-release.apk`。正式接入请自行配置签名并登记对应宿主身份。

## 启动授权

每一批列表或 CLI 启动都会重新读取授权状态。有效且拥有启动权限的 ACTIVE / RENEWING 会话直接复用。读取失败、服务拒绝或结果过期不会被当作启动成功，也不会自动重放请求。

默认没有启动卡密，使用界面的「卡密激活」手动输入。若确实需要无人值守测试，可临时设置环境变量 `NEWSHADOW_LICENSE_CARD`，或在用户级 `~/.gradle/gradle.properties` 提供 `newshadowLicenseCard`。有配置时，首次未激活或显式启动遇到可恢复的会话超时，才会提交在线验证，每批最多一次。手动输入框不回填配置，不提交空卡密。

**构建时提供的卡密会进入该 APK。** 不要把真实值写入工程、提交到 Git，或分发含该值的测试包。

## 代码入口

| 要做什么 | 从哪里看 |
| --- | --- |
| 所有进程接入 SDK | [HostApp](app/src/main/java/newshadow/host/HostApp.java)：在 Application 中衔接 attach 和 onCreate。示例使用 COMPATIBILITY，显式开启普通日志与诊断快照；业务宿主可按需开启。 |
| 创建、启动、停止、删除分身 | [MainActivity](app/src/main/java/newshadow/host/MainActivity.java) 调用[串行管理队列](app/src/main/java/newshadow/host/CloneManagementQueue.java)。耗时管理操作在宿主 MAIN **进程**的后台线程执行，而非 UI 线程。 |
| 复用会话或触发在线验证 | [激活控制器](app/src/main/java/newshadow/host/LicenseActivationController.java)、[就绪策略](app/src/main/java/newshadow/host/ActivationReadinessPolicy.java)和[启动协调器](app/src/main/java/newshadow/host/StartupActivationCoordinator.java)。 |
| 用户主动上传日志 | [LogUploadController](app/src/main/java/newshadow/host/LogUploadController.java) 调用 SDK 默认上传接口；页面会展示进度，不因页面重建而重复提交。 |

更多操作说明见[示例界面与 ADB](app/README.md)。SDK 的组件、权限与网络策略由配套 AAR 的清单和资源合并；示例不包含运行时实现或用户 SO 补丁接口。更改 applicationId 或签名时，需要重新登记宿主身份，并更新示例 ADB provider 的宿主包名校验。

`.gitignore` 排除私有输入和构建产物；仓库唯一的 JAR 是 Gradle wrapper。
