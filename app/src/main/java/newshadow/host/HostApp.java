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
        // 测试宿主显式开启；生产宿主默认关闭，避免暴露 ROM/Hook 指纹。
        ShadowSpace.setDiagnosticsEnabled(true);
        // 完成物理进程角色判定与引导。
        ShadowSpace.attachBaseContext(base, new ClientConfig() {
            @Override public String getHostPackageName() {
                // Evaluated exactly on first attach, before guest hooks are registered. A duplicate
                // attach never calls this method, so it cannot recurse through a projected getter.
                return base.getApplicationInfo().packageName;
            }
            @Override public BinderSchemaMode getBinderSchemaMode() {
                // 测试宿主保留已在 API35 真机验证过的 Connectivity/feature-tag 条件规则。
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
