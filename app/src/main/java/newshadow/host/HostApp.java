package newshadow.host;

import android.app.Application;
import android.content.Context;

import shadow.space.ShadowSpace;

/** All processes install the same lifecycle hooks. Management runs in the host MAIN process. */
public final class HostApp extends Application {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        ShadowSpace.attachBaseContext(base);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ShadowSpace.onCreate();
    }
}
