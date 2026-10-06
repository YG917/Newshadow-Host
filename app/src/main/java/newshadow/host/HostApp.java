/*
 * 文件职责：宿主测试 App 的 Application。演示 ShadowSpace 的标准接入。
 * 每个进程（宿主/server/guest）都必须在 Application.attachBaseContext 阶段接入，
 * 且早于任何分身管理调用。
 */
package newshadow.host;

import android.app.Application;
import android.content.Context;

import java.io.File;
import java.io.IOException;

import shadow.space.ShadowSpace;
import shadow.space.api.BinderSchemaMode;
import shadow.space.api.ClientConfig;
import shadow.space.api.NativePatch;
import shadow.space.util.Log;

public class HostApp extends Application {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // GuestDataDirFix later projects Context storage methods to the guest's data root.
        // Capture the physical host root before attachment; do not create/access directories
        // here, because this Application also attaches in real isolated processes.
        // 测试宿主显式开启；生产宿主默认关闭，避免暴露 ROM/Hook 指纹。
        ShadowSpace.setDiagnosticsEnabled(true);
        // 完成物理进程角色判定与引导；补丁回调只由 SDK 的普通 guest 路径调用。
        ShadowSpace.attachBaseContext(base, new ClientConfig() {
            private volatile String physicalDataRoot;
            @Override public String getHostPackageName() {
                // Evaluated exactly on first attach, before guest hooks are registered. A duplicate
                // attach never calls this method, so it cannot recurse through a projected getter.
                android.content.pm.ApplicationInfo hostInfo = base.getApplicationInfo();
                physicalDataRoot = hostInfo.dataDir;
                return hostInfo.packageName;
            }
            @Override public NativePatch getGuestNativePatch() {
                String hostDataRoot = physicalDataRoot;
                if (hostDataRoot == null) {
                    throw new IllegalStateException("physical Host data root was not frozen at attach");
                }
                try {
                    return new PatchLibraryStore(new File(hostDataRoot, "no_backup/native-patches"))
                            .readSelected();
                } catch (IOException failure) {
                    Log.w("NativePatch", "无法读取已选择的补丁", failure);
                    throw new IllegalStateException("无法读取已选择的补丁", failure);
                }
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
