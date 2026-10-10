# Newshadow Host

Newshadow Android SDK 的 Java 宿主接入示例，公开宿主界面、接入代码和 JVM 测试。
仓库不包含 SDK AAR、Native SO、APK、授权卡密、签名密钥或本机配置。

## 接入与构建

环境：JDK 21、Android SDK API 37、Build Tools 36.0.0、Gradle 9.5.0 / AGP 9.3.2。
Java 源码级别 17，minSdk 28、targetSdk 28，仅 arm64。低 target 是示例的兼容测试条件。

1. 将配套的 `newshadow-release.aar` 放入 `app/libs/`，或通过 `-PnewshadowAarPath` 指定外部文件。
2. 用 Android Studio 打开仓库根目录，配置本机 Android SDK；不提交 `local.properties`。
3. 运行以下门禁：

```powershell
./gradlew.bat :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
```

Linux / macOS 使用 `./gradlew`；已有完整依赖缓存时可加 `--offline`。
Release APK 输出到 `app/build/outputs/apk/release/app-release.apk`，不可调试。
示例使用开发机自行生成的 Android debug 签名；正式接入请使用自己的签名配置并登记对应宿主身份。
SDK 的保护与许可策略由提供的 AAR 决定。

## 启动授权

启动时先读取真实 SDK 授权状态，已有有效 ACTIVE 会话时继续使用，不重复激活。
需要激活且提供了本机构建配置时，提交一次在线请求；列表／CLI 启动等待真实授权结果。
没有配置时显示手动激活入口，不提交空卡密，不将授权失败报告为成功。

可在终端临时设置 `NEWSHADOW_LICENSE_CARD`，或在用户级 `~/.gradle/gradle.properties`
设置 `newshadowLicenseCard`。仓库不提供真实值，也不要将该配置写入工程内文件或提交到 Git。
这些值会进入所构建的 APK，不是用于保存服务器私钥的机制；分发测试 APK 前自行确认内容。
手动输入框不预填启动配置。

## 代码入口

- [HostApp](app/src/main/java/newshadow/host/HostApp.java)：所有进程的标准 attach / onCreate 接入，显式采用 COMPATIBILITY；示例开启诊断。
- [MainActivity](app/src/main/java/newshadow/host/MainActivity.java)：登记列表、创建／启动／停止／删除，以及 CLI 启动。
- [LicenseActivationController](app/src/main/java/newshadow/host/LicenseActivationController.java)：启动状态查询、可选配置激活和手动激活。
- [StartupActivationCoordinator](app/src/main/java/newshadow/host/StartupActivationCoordinator.java)：有界等待、同身份请求合并、过期回调和 Activity 关闭处理。
- [LogUploadController](app/src/main/java/newshadow/host/LogUploadController.java)：调用 SDK 日志上传入口。
- [宿主操作说明](app/README.md)：ADB 控制、数据操作边界与测试入口。

组件、权限、可选 feature 和网络策略由配套 AAR 的清单与资源合并。
示例已移除用户 SO 选择和 SDK 补丁 API；业务 SO 由宿主自行按标准 Android 加载方式管理。
更改 applicationId 或签名时，重新登记宿主身份；示例 ADB provider 的包名校验也需要同步调整。

`.gitignore` 排除 SDK 二进制、构建产物和私有配置。Gradle wrapper JAR 是唯一纳入仓库的 JAR。
