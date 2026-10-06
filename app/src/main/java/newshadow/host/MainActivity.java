/*
 * 文件职责：宿主测试主界面。
 *   上部：已创建的分身列表 —— 点击=启动，长按=停止或删除登记。
 *   下部：本机可启动应用列表 —— 点击=为其创建分身。
 * 纯 android.app.* 编程式 UI，零第三方依赖。应用列表在后台线程加载，避免 ANR。
 */
package newshadow.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.Context;
import android.net.Uri;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.io.File;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import shadow.space.ShadowSpace;
import shadow.space.api.CloneId;
import shadow.space.api.CloneInfo;
import shadow.space.api.NativePatch;
import shadow.space.util.Log;

public class MainActivity extends Activity {
    private static final int PICK_NATIVE_PATCH = 301;
    private static final Handler patchDelivery = new Handler(Looper.getMainLooper());
    private static final PatchImportSession patchSession = new PatchImportSession(
            Executors.newSingleThreadExecutor(r -> new Thread(r, "import-native-patch")),
            task -> patchDelivery.post(task));
    private TextView patchStatus;
    private LogUploadController logUpload;
    private Button choosePatch;
    private Button disablePatch;
    private final Consumer<PatchImportSession.Snapshot> patchObserver = this::renderPatch;

    /** 一个可创建分身的应用条目。 */
    private static final class AppEntry {
        final String label;
        final String pkg;
        AppEntry(String label, String pkg) { this.label = label; this.pkg = pkg; }
        @Override public String toString() { return label + "  (" + pkg + ")"; }
    }

    private final CloneListState cloneState = new CloneListState(new CloneListState.Backend() {
        @Override public List<CloneInfo> getClones() { return ShadowSpace.getClones(); }
        @Override public boolean launch(CloneId id) {
            return ShadowSpace.launchClone(id.getPackageName(), id.getUserId());
        }
        @Override public void stop(CloneId id) {
            ShadowSpace.stopClone(id.getPackageName(), id.getUserId());
        }
        @Override public void delete(CloneId id) {
            ShadowSpace.deleteClone(id.getPackageName(), id.getUserId());
        }
    });
    private ArrayAdapter<CloneInfo> cloneAdapter;
    private TextView cloneEmptyView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean resumed;
    private final Runnable pendingRefresh = this::refreshClones;

    private final List<AppEntry> apps = new ArrayList<>();
    private ArrayAdapter<AppEntry> appAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        restorePendingDeletes(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout patchActions = new LinearLayout(this);
        choosePatch = new Button(this);
        choosePatch.setText("选择补丁 SO");
        choosePatch.setOnClickListener(v -> chooseNativePatch());
        patchActions.addView(choosePatch, new LinearLayout.LayoutParams(0, -2, 1));
        disablePatch = new Button(this);
        disablePatch.setText("停用补丁");
        disablePatch.setOnClickListener(v -> disableNativePatch());
        patchActions.addView(disablePatch, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(patchActions);
        patchStatus = new TextView(this);
        root.addView(patchStatus);
        logUpload = new LogUploadController(this, root);
        new LicenseActivationController(this, root);

        root.addView(header("已创建的分身（点击=启动，长按=停止 / 删除登记）"));
        Button refresh = new Button(this);
        refresh.setText("刷新分身列表");
        refresh.setOnClickListener(v -> refreshClones());
        root.addView(refresh);

        FrameLayout cloneContainer = new FrameLayout(this);
        ListView cloneList = new ListView(this);
        cloneAdapter = new ArrayAdapter<CloneInfo>(this, android.R.layout.simple_list_item_1,
                cloneState.rows()) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView row = (TextView) super.getView(position, convertView, parent);
                CloneInfo info = getItem(position);
                row.setText(info.getPackageName() + "  @ user " + info.getUserId()
                        + (cloneState.isPendingDelete(info.getId()) ? "\n删除完成状态待确认（长按可重试）" : ""));
                return row;
            }
        };
        cloneList.setAdapter(cloneAdapter);
        cloneList.setOnItemClickListener((p, v, pos, id) -> {
            CloneInfo info = cloneState.itemAt(pos);
            if (info != null) launch(info);
        });
        cloneList.setOnItemLongClickListener((p, v, pos, id) -> {
            CloneInfo info = cloneState.itemAt(pos);
            if (info == null) return false;
            showCloneActions(info.getId());
            return true;
        });
        cloneEmptyView = new TextView(this);
        cloneEmptyView.setText("正在读取分身列表…");
        cloneEmptyView.setGravity(Gravity.CENTER);
        cloneContainer.addView(cloneList, new FrameLayout.LayoutParams(-1, -1));
        cloneContainer.addView(cloneEmptyView, new FrameLayout.LayoutParams(-1, -1));
        cloneList.setEmptyView(cloneEmptyView);
        root.addView(cloneContainer, weighted(1));

        root.addView(header("选择应用创建分身（点击=创建）"));

        ListView appList = new ListView(this);
        appAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, apps);
        appList.setAdapter(appAdapter);
        appList.setOnItemClickListener((p, v, pos, id) -> create(apps.get(pos).pkg));
        root.addView(appList, weighted(2));

        setContentView(root);

        loadAppsAsync();
        if (savedInstanceState == null) handleLaunchIntent(getIntent());
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (logUpload != null) logUpload.attach();
        refreshClones();
        patchSession.attach(patchObserver);
        if (!patchSession.snapshot().initialized && !patchSession.snapshot().busy) {
            Context app = getApplicationContext();
            submitPatch("正在读取补丁状态…", "",
                    () -> patchStore(app).readSelected());
        }
    }

    @Override protected void onPause() {
        resumed = false;
        if (logUpload != null) logUpload.detach();
        patchSession.detach(patchObserver);
        handler.removeCallbacks(pendingRefresh);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        List<CloneId> pending = cloneState.pendingDeletes();
        ArrayList<String> packages = new ArrayList<>();
        int[] users = new int[pending.size()];
        for (int i = 0; i < pending.size(); i++) {
            packages.add(pending.get(i).getPackageName());
            users[i] = pending.get(i).getUserId();
        }
        outState.putStringArrayList("pendingDeletePackages", packages);
        outState.putIntArray("pendingDeleteUsers", users);
    }

    private void restorePendingDeletes(Bundle state) {
        if (state == null) return;
        ArrayList<String> packages = state.getStringArrayList("pendingDeletePackages");
        int[] users = state.getIntArray("pendingDeleteUsers");
        if (packages == null || users == null) return;
        List<CloneId> pending = new ArrayList<>();
        for (int i = 0; i < Math.min(packages.size(), users.length); i++) {
            pending.add(new CloneId(packages.get(i), users[i]));
        }
        cloneState.restorePendingDeletes(pending);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
    }

    /**
     * 命令行启动入口(免手点列表):
     *   adb shell am start -n newshadow.host/.MainActivity --es launch <pkg> [--ei user 0]
     * 分身不存在则按传入 user 创建再启动。便于自动化真机测试。
     */
    private void handleLaunchIntent(Intent intent) {
        if (intent == null) return;
        final String pkg = intent.getStringExtra("launch");
        if (pkg == null || pkg.isEmpty()) return;
        // A recreated Activity must not replay a previously consumed launch request.
        intent.removeExtra("launch");
        final int userId = intent.getIntExtra("user", 0);
        Log.d("HostLaunch", "entry=CLI event=REQUEST pkg=" + logPackage(pkg) + " user=" + userId);
        try {
            boolean exists = false;
            for (CloneInfo c : ShadowSpace.getClones()) {
                if (c.getPackageName().equals(pkg) && c.getUserId() == userId) { exists = true; break; }
            }
            if (!exists) {
                ShadowSpace.createClone(pkg, userId);
                refreshClones();
            }
            boolean ok = ShadowSpace.launchClone(pkg, userId);
            Log.d("HostLaunch", "entry=CLI event=RESULT pkg=" + logPackage(pkg) + " user=" + userId + " submitted=" + ok);
            toast((ok ? "CLI 启动请求已提交: " : "CLI 启动请求被拒绝: ") + pkg + " @ user " + userId);
        } catch (Exception e) {
            Log.w("HostLaunch", "entry=CLI event=THROW pkg=" + logPackage(pkg) + " user=" + userId, e);
            toast("CLI 启动异常: " + e.getMessage());
        }
    }

    // ---------------- 动作 ----------------

    private void chooseNativePatch() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(picker, PICK_NATIVE_PATCH); }
        catch (android.content.ActivityNotFoundException failure) {
            Log.w("NativePatch", "系统文件选择器不可用", failure);
            toast("系统文件选择器不可用，原补丁选择保留");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_NATIVE_PATCH || resultCode != RESULT_OK) return;
        Uri uri = data == null ? null : data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) {
            toast("未获得有效文件，原补丁选择保留");
            return;
        }
        Context app = getApplicationContext();
        submitPatch("正在导入并校验补丁…", "补丁已导入，下次启动生效。",
                () -> patchStore(app).importLibrary(app.getContentResolver().openInputStream(uri)));
    }

    private void disableNativePatch() {
        Context app = getApplicationContext();
        submitPatch("正在停用补丁…", "已停用；已运行进程中的补丁不会卸载。", () -> {
            patchStore(app).disable();
            return null;
        });
    }

    private static PatchLibraryStore patchStore(Context app) throws java.io.IOException {
        return new PatchLibraryStore(new File(app.getNoBackupFilesDir(), "native-patches"));
    }

    private void submitPatch(String pending, String success, Callable<NativePatch> action) {
        if (!patchSession.submit(pending, success, () -> {
            try {
                NativePatch patch = action.call();
                Log.d("NativePatch", "Host selection operation completed sha256="
                        + (patch == null ? "none" : patch.getSha256()));
                return patch;
            } catch (Exception failure) {
                Log.w("NativePatch", "Host selection operation failed", failure);
                throw failure;
            }
        })) toast("补丁操作正在进行，请等待完成");
    }

    private void renderPatch(PatchImportSession.Snapshot state) {
        choosePatch.setEnabled(!state.busy);
        disablePatch.setEnabled(!state.busy);
        String selection = !state.initialized ? "补丁状态未确认"
                : state.selected == null ? "未选择补丁" : "已选择 SHA-256 "
                        + state.selected.getSha256().substring(0, 12) + "…";
        patchStatus.setText(selection + (state.message.isEmpty() ? "" : "\n" + state.message)
                + "\n所有分身的普通主 / 子进程下次启动时加载。"
                + "\nisolated 服务和 exec 不加载；当前运行进程不热更新。");
    }

    private void create(String pkg) {
        try {
            CloneInfo info = ShadowSpace.createClone(pkg);
            toast("已创建分身：" + info.getId());
            refreshClones();
        } catch (Exception e) {
            toast("创建失败：" + e.getMessage());
        }
    }

    private void launch(CloneInfo info) {
        Log.d("HostLaunch", "entry=LIST event=REQUEST pkg=" + logPackage(info.getPackageName())
                + " user=" + info.getUserId() + " pendingDelete=" + cloneState.isPendingDelete(info.getId()));
        try {
            boolean ok = cloneState.launch(info.getId());
            Log.d("HostLaunch", "entry=LIST event=RESULT pkg=" + logPackage(info.getPackageName())
                    + " user=" + info.getUserId() + " submitted=" + ok);
            toast((ok ? "启动请求已提交：" : "启动请求被拒绝：") + info.getId());
        } catch (Exception e) {
            Log.w("HostLaunch", "entry=LIST event=THROW pkg=" + logPackage(info.getPackageName())
                    + " user=" + info.getUserId(), e);
            toast("启动失败：" + e.getMessage());
        }
    }

    private static String logPackage(String pkg) {
        if (pkg == null) return "null";
        return pkg.substring(0, Math.min(256, pkg.length())).replace('\n', '_').replace('\r', '_').replace('\t', '_');
    }

    private void showCloneActions(CloneId id) {
        if (cloneState.isPendingDelete(id)) {
            new AlertDialog.Builder(this).setTitle(id.toString())
                    .setItems(new String[]{"重试删除分身登记…"}, (dialog, which) -> confirmDelete(id))
                    .setNegativeButton("取消", null).show();
        } else {
            new AlertDialog.Builder(this).setTitle(id.toString())
                    .setItems(new String[]{"停止分身", "删除分身登记…"}, (dialog, which) -> {
                        if (which == 0) stop(id); else confirmDelete(id);
                    }).setNegativeButton("取消", null).show();
        }
    }

    private void stop(CloneId id) {
        try {
            cloneState.stop(id);
            toast("停止请求已提交；登记和实例目录保留：" + id);
        } catch (Exception e) {
            toast("停止失败：" + e.getMessage());
        }
        refreshClones();
    }

    private void confirmDelete(CloneId id) {
        new AlertDialog.Builder(this).setTitle("删除分身登记并清除数据？")
                .setMessage(id + "\n\n会请求停止分身，退出完成后移除登记，并清除虚拟语言和账号服务状态。"
                        + "同时会删除该分身的全部应用数据（内部数据 + 专属外部数据），此操作不可恢复；"
                        + "已安装的分身 APK 保留，再次创建会复用。"
                        + "\n\n删除可能异步完成；待确认期间不重新创建或启动同一身份。"
                        + "若服务重启或删除未完成，可刷新列表后手动重试。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除登记", (dialog, which) -> delete(id)).show();
    }

    private void delete(CloneId id) {
        try {
            cloneState.delete(id);
            cloneAdapter.notifyDataSetChanged();
            toast("删除登记请求已提交，完成状态待确认：" + id);
        } catch (Exception e) {
            toast("删除登记请求失败，请刷新确认状态：" + e.getMessage());
        }
        refreshClones();
    }

    private void refreshClones() {
        handler.removeCallbacks(pendingRefresh);
        try {
            int completed = cloneState.refresh();
            cloneEmptyView.setText("暂无分身，请从下方选择应用创建");
            cloneAdapter.notifyDataSetChanged();
            if (completed > 0) toast("已确认删除 " + completed + " 个分身登记；实例目录保留");
        } catch (Exception e) {
            cloneEmptyView.setText("分身列表读取失败，请点刷新重试");
            toast("列表刷新失败，原列表及待确认状态保留：" + e.getMessage());
            return; // No repeated automatic error toasts; resume/manual refresh can retry.
        }
        if (resumed && cloneState.hasPendingDeletes()) handler.postDelayed(pendingRefresh, 1000);
    }

    // ---------------- 加载可创建分身的应用 ----------------

    private void loadAppsAsync() {
        new Thread(() -> {
            final List<AppEntry> loaded = queryLaunchableApps();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                apps.clear();
                apps.addAll(loaded);
                appAdapter.notifyDataSetChanged();
            });
        }, "load-apps").start();
    }

    private List<AppEntry> queryLaunchableApps() {
        PackageManager pm = getPackageManager();
        String self = getPackageName();
        List<AppEntry> out = new ArrayList<>();
        for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
            if (ai.packageName.equals(self)) continue;
            // 只列“有启动入口”的用户可见应用。
            Intent launch = pm.getLaunchIntentForPackage(ai.packageName);
            if (launch == null) continue;
            CharSequence label = pm.getApplicationLabel(ai);
            out.add(new AppEntry(label == null ? ai.packageName : label.toString(), ai.packageName));
        }
        Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return out;
    }

    // ---------------- 小工具 ----------------

    private TextView header(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    private LinearLayout.LayoutParams weighted(float weight) {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, weight);
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
