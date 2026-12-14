# Newshadow Host

我用 Java 和 Android 原生控件写的 Newshadow 宿主示例。同一个应用可以创建多个分身，分别启动、停止和删除。

[在线演示](https://yg917.github.io/MyVirtualApp/#demo) · [接入指南](https://yg917.github.io/MyVirtualApp/docs.html) · [API 参考](https://yg917.github.io/MyVirtualApp/docs.html#api-directory)

## 使用

点「添加分身」，按应用名或包名搜索。默认填入该应用最小的空闲编号，也可以自己指定。点击分身启动，长按或点「管理」打开操作菜单。

## 构建

JDK 21 · Android SDK 37 · Build Tools 36.0.0 · Android 9+ · arm64-v8a

SDK 单独提供。将配套的 `newshadow-release.aar` 放入 `app/libs/`，或通过 `-PnewshadowAarPath` 指定绝对路径。

```powershell
./gradlew.bat :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
```

macOS 和 Linux 使用 `./gradlew`。APK 输出到 `app/build/outputs/apk/release/app-release.apk`。

## 启动授权

示例采用本机 Android debug 签名。宿主包名和签名需要与授权登记一致。首次运行点「卡密激活」，已有有效会话会自动复用。

## 代码入口

| 入口 | 功能 |
| --- | --- |
| [HostApp](app/src/main/java/newshadow/host/HostApp.java) | 在各进程接入 SDK |
| [MainActivity](app/src/main/java/newshadow/host/MainActivity.java) | 分身列表、编号与操作 |
| [AppPicker](app/src/main/java/newshadow/host/AppPicker.java) | 按需加载和搜索应用 |
| [LicenseActivationController](app/src/main/java/newshadow/host/LicenseActivationController.java) | 在线激活与会话状态 |
| [CloneManagementQueue](app/src/main/java/newshadow/host/CloneManagementQueue.java) | 串行执行分身操作 |
| [LaunchFeedback](app/src/main/java/newshadow/host/LaunchFeedback.java) | 区分启动提交、维护排队和拒绝 |

[调试与接口变动](app/README.md) · [单元测试](app/src/test/java/newshadow/host)
