/*
 * 文件职责：宿主测试 App 的 Application。演示 ShadowSpace 的标准接入。
 * 每个进程（宿主/server/guest）都必须在 Application.attachBaseContext 阶段接入，
 * 且早于任何分身管理调用。
 */
package newshadow.host;

import android.app.Application;
import android.content.Context;

import shadow.space.ShadowSpace;
import shadow.space.api.BinderSchemaMode;
import shadow.space.api.ClientConfig;

public class HostApp extends Application {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // 仅示例显式开启诊断快照和普通日志；业务宿主按需选择。
        ShadowSpace.setDiagnosticsEnabled(true);
        // 测试宿主需要引导日志；普通宿主可省略。文件和 SDK logcat 镜像共用这个开关。
        ShadowSpace.setLogging(true);
        // 完成物理进程角色判定与引导。
        ShadowSpace.attachBaseContext(base, new ClientConfig() {
            @Override public String getHostPackageName() {
                // Evaluated exactly on first attach, before guest hooks are registered. A duplicate
                // attach never calls this method, so it cannot recurse through a projected getter.
                return base.getApplicationInfo().packageName;
            }
            @Override public BinderSchemaMode getBinderSchemaMode() {
                // 此示例选择兼容模式。
                return BinderSchemaMode.COMPATIBILITY;
            }
        });
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ShadowSpace.onCreate();
    }
}
