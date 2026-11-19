package newshadow.host;

import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

import shadow.space.ShadowSpace;
import shadow.space.api.CloneInfo;

/** Shell-only sample control for an existing clone; deletion requires explicit confirmation. */
public final class AdbCloneControlProvider extends ContentProvider {
    private static final int ROOT_UID = 0;
    private static final int SHELL_UID = 2000;

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String packageName, Bundle extras) {
        requireShell();
        if (packageName == null || !packageName.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+"))
            throw new IllegalArgumentException("Explicit package name required");
        if (extras == null || !extras.containsKey("user"))
            throw new IllegalArgumentException("Explicit virtual user required");
        int user = parseVirtualUser(extras.get("user"));
        boolean registered = false;
        for (CloneInfo clone : ShadowSpace.getClones()) {
            if (packageName.equals(clone.getPackageName()) && user == clone.getUserId()) {
                registered = true;
                break;
            }
        }
        Bundle result = new Bundle();
        result.putBoolean("registered", registered);
        if ("registered.v1".equals(method)) return result;
        if (!registered) throw new IllegalArgumentException("Clone is not registered");
        if ("stop.v1".equals(method)) {
            ShadowSpace.stopClone(packageName, user);
        } else if ("delete-registration.v1".equals(method)) {
            if (!"DELETE_REGISTRATION".equals(extras.getString("confirm")))
                throw new SecurityException("Explicit delete confirmation missing");
            ShadowSpace.deleteClone(packageName, user);
        } else {
            throw new UnsupportedOperationException("Unknown clone control method");
        }
        // Both APIs submit requests. STOPPED or deleted must be verified separately.
        result.putString("request", "SUBMITTED");
        return result;
    }

    static int parseVirtualUser(Object value) {
        if (value instanceof Integer && (Integer) value >= 0) return (Integer) value;
        // Huawei Android 10 parcels `content call --extra user:i:0` as Long.
        // Keep the shell/root-only test surface within the SDK virtual-user int range.
        if (value instanceof Long && (Long) value >= 0
                && (Long) value <= Integer.MAX_VALUE) return ((Long) value).intValue();
        // A text binding is accepted only in canonical nonnegative decimal form.
        if (value instanceof String && ((String) value).matches("0|[1-9][0-9]*")) {
            try { return Integer.parseInt((String) value); }
            catch (NumberFormatException tooLarge) { /* Fail below. */ }
        }
        throw new IllegalArgumentException("Invalid virtual user type="
                + (value == null ? "null" : value.getClass().getName()));
    }

    private void requireShell() {
        int caller = Binder.getCallingUid();
        if ((caller != SHELL_UID && caller != ROOT_UID)
                || getContext() == null
                || !"newshadow.host".equals(getContext().getPackageName())
                || !"newshadow.host".equals(Application.getProcessName())
                || Process.myUid() == caller) {
            throw new SecurityException("ADB clone control requires physical shell to Host MAIN");
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) { throw new SecurityException("Unsupported"); }
    @Override public String getType(Uri uri) { throw new SecurityException("Unsupported"); }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new SecurityException("Unsupported"); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new SecurityException("Unsupported");
    }
    @Override public int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs) { throw new SecurityException("Unsupported"); }
}
