package newshadow.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import shadow.space.ShadowSpace;
import shadow.space.api.CloneId;
import shadow.space.api.CloneInfo;
import shadow.space.api.LaunchDecision;

public class MainActivity extends Activity {
    private LicenseActivationController activation;
    private AppPicker picker;
    private AlertDialog actionDialog;

    // The owner outlives Activity recreation. Neither the backend nor its queue captures a UI.
    private static CloneManagementQueue sharedManagement;
    private static synchronized CloneManagementQueue management(List<CloneId> restoredDeletes) {
        if (sharedManagement == null) {
            sharedManagement = new CloneManagementQueue(new CloneListState.Backend() {
                @Override public List<CloneInfo> getClones() { return ShadowSpace.getClones(); }
                @Override public CloneInfo create(CloneId id) {
                    return ShadowSpace.createClone(id.getPackageName(), id.getUserId());
                }
                @Override public LaunchDecision launch(CloneId id) {
                    return ShadowSpace.launchCloneWithDecision(id.getPackageName(), id.getUserId());
                }
                @Override public void stop(CloneId id) {
                    ShadowSpace.stopClone(id.getPackageName(), id.getUserId());
                }
                @Override public void delete(CloneId id) {
                    ShadowSpace.deleteClone(id.getPackageName(), id.getUserId());
                }
            }, restoredDeletes, result -> logLaunchResult("CLI", result));
        }
        return sharedManagement;
    }

    private CloneManagementQueue management;
    private CloneManagementQueue.Session managementSession;
    private CloneListState.Snapshot cloneSnapshot;
    private final List<CloneInfo> cloneRows = new ArrayList<>(); // UI adapter only.
    private ArrayAdapter<CloneInfo> cloneAdapter;
    private TextView count;
    private TextView listMessage;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean resumed;
    private final Runnable pendingRefresh = this::refreshClones;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        management = management(restoredPendingDeletes(savedInstanceState));
        cloneSnapshot = management.snapshot();
        cloneRows.addAll(cloneSnapshot.rows);
        managementSession = management.openSession(handler::post, this::managementFinished);

        // Keep controls scrollable on small screens and with larger accessibility fonts.
        ListView list = new ListView(this);
        View header = getLayoutInflater().inflate(R.layout.host_header, list, false);
        list.addHeaderView(header, null, false);
        activation = new LicenseActivationController(this, header);
        count = header.findViewById(R.id.clone_count);
        count.setText(getString(R.string.list_title, cloneRows.size()));
        listMessage = header.findViewById(R.id.list_message);
        header.findViewById(R.id.refresh).setOnClickListener(v -> {
            activation.refresh();
            refreshClones();
        });
        header.findViewById(R.id.add_clone).setOnClickListener(v -> {
            if (picker != null) picker.dismiss();
            picker = new AppPicker(this, this::confirmCreate);
            picker.show();
        });
        cloneAdapter = new ArrayAdapter<CloneInfo>(this, R.layout.clone_row, cloneRows) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View row = convertView != null ? convertView
                        : getLayoutInflater().inflate(R.layout.clone_row, parent, false);
                CloneInfo info = getItem(position);
                CloneId id = info.getId();
                TextView title = row.findViewById(R.id.clone_title);
                TextView detail = row.findViewById(R.id.clone_detail);
                Button manage = row.findViewById(R.id.manage);
                title.setText(info.getPackageName());
                detail.setText(getString(cloneSnapshot.pendingDeletes.contains(id)
                        ? R.string.pending_delete : R.string.clone_number, info.getUserId()));
                manage.setContentDescription(getString(R.string.manage_clone, id.toString()));
                manage.setOnClickListener(view -> showCloneActions(id));
                return row;
            }
        };
        list.setAdapter(cloneAdapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            CloneInfo info = cloneSnapshot.itemAt(pos - list.getHeaderViewsCount());
            if (info == null) return;
            if (cloneSnapshot.pendingDeletes.contains(info.getId())) showCloneActions(info.getId());
            else launch(info);
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            CloneInfo info = cloneSnapshot.itemAt(pos - list.getHeaderViewsCount());
            if (info == null) return false;
            showCloneActions(info.getId());
            return true;
        });
        setContentView(list);
        if (savedInstanceState == null) handleLaunchIntent(getIntent());
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (activation != null) activation.refresh();
        refreshClones();
    }

    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(pendingRefresh);
        super.onPause();
    }

    @Override protected void onDestroy() {
        resumed = false;
        handler.removeCallbacks(pendingRefresh);
        if (managementSession != null) managementSession.close();
        if (activation != null) activation.destroy();
        if (picker != null) picker.dismiss();
        if (actionDialog != null) actionDialog.dismiss();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        List<CloneId> pending = new ArrayList<>(management.snapshot().pendingDeletes);
        ArrayList<String> packages = new ArrayList<>();
        int[] users = new int[pending.size()];
        for (int i = 0; i < pending.size(); i++) {
            packages.add(pending.get(i).getPackageName());
            users[i] = pending.get(i).getUserId();
        }
        outState.putStringArrayList("pendingDeletePackages", packages);
        outState.putIntArray("pendingDeleteUsers", users);
    }

    private static List<CloneId> restoredPendingDeletes(Bundle state) {
        List<CloneId> pending = new ArrayList<>();
        if (state == null) return pending;
        ArrayList<String> packages = state.getStringArrayList("pendingDeletePackages");
        int[] users = state.getIntArray("pendingDeleteUsers");
        if (packages == null || users == null) return pending;
        for (int i = 0; i < Math.min(packages.size(), users.length); i++) {
            pending.add(new CloneId(packages.get(i), users[i]));
        }
        return pending;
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
        if (userId < 0 || pkg.trim().isEmpty()) {
            toast("包名或分身编号无效");
            return;
        }
        Log.d("HostLaunch", "entry=CLI event=REQUEST");
        awaitActivation("CLI", pkg, userId, () -> launchFromIntent(pkg, userId));
    }

    private void launchFromIntent(String pkg, int userId) {
        submit(CloneManagementQueue.Operation.CLI_LAUNCH, pkg, userId);
    }

    // ---------------- 动作 ----------------

    private void confirmCreate(AppChoice item) {
        if (isFinishing() || isDestroyed()) return;
        EditText user = new EditText(this);
        user.setHint(R.string.user_id);
        user.setInputType(InputType.TYPE_CLASS_NUMBER);
        user.setText(String.format(Locale.ROOT, "%d", cloneSnapshot.nextUser(item.packageName)));
        user.setSelectAllOnFocus(true);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("添加分身 · " + item.label)
                .setMessage(item.packageName + "\n选一个未使用的分身编号，默认填入最小可用值。")
                .setView(user)
                .setPositiveButton("创建", null)
                .setNegativeButton(android.R.string.cancel, null).create();
        actionDialog = dialog;
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int number;
            try { number = Integer.parseInt(user.getText().toString()); }
            catch (NumberFormatException invalid) { number = -1; }
            if (number < 0) { user.setError("请输入 0 到 2147483647 的整数"); return; }
            CloneId id = new CloneId(item.packageName, number);
            if (cloneSnapshot.pendingDeletes.contains(id)) {
                user.setError("该编号还在等待确认删除");
                return;
            }
            for (CloneInfo row : cloneSnapshot.rows) {
                if (id.equals(row.getId())) { user.setError("该编号已登记，请换一个编号"); return; }
            }
            dialog.dismiss();
            submit(CloneManagementQueue.Operation.CREATE, item.packageName, number);
        });
    }

    private void launch(CloneInfo info) {
        Log.d("HostLaunch", "entry=LIST event=REQUEST");
        awaitActivation("LIST", info.getPackageName(), info.getUserId(), () -> launchReady(info));
    }

    private void launchReady(CloneInfo info) {
        submit(CloneManagementQueue.Operation.LAUNCH, info.getPackageName(), info.getUserId());
    }

    private void awaitActivation(String entry, String pkg, int userId, Runnable action) {
        if (isFinishing() || isDestroyed()) return;
        StartupActivationCoordinator.Request request = activation.whenReady(pkg + "@" + userId, action, () -> {
            Log.d("HostLaunch", "entry=" + entry + " event=AUTH_NOT_READY");
            toast("授权未就绪，启动请求未提交：" + pkg + " @ user " + userId);
        });
        if (request == StartupActivationCoordinator.Request.WAITING
                || request == StartupActivationCoordinator.Request.COALESCED) {
            Log.d("HostLaunch", "entry=" + entry + " event=WAIT_ACTIVATION");
            toast("正在等待授权结果：" + pkg + " @ user " + userId);
        }
    }

    // Keep host receipts useful without writing package names, virtual users or exception text to logcat.
    private static void logLaunchResult(String entry, CloneManagementQueue.Result result) {
        if (result.failure == null) {
            Log.d("HostLaunch", "entry=" + entry + " event=RESULT status=" + result.launch.getStatus()
                    + " reason=" + result.launch.getReason() + " submitted=" + result.submitted);
        } else {
            Log.w("HostLaunch", "entry=" + entry + " event=THROW type=" + result.failure.getClass().getSimpleName());
        }
        if (result.refreshFailure != null) {
            Log.w("HostLaunch", "entry=" + entry + " event=REFRESH_THROW type="
                    + result.refreshFailure.getClass().getSimpleName());
        }
    }

    private static void logCliAdmission(CloneManagementQueue.Admission admission) {
        if (admission == CloneManagementQueue.Admission.FULL
                || admission == CloneManagementQueue.Admission.CLOSED) {
            Log.w("HostLaunch", "entry=CLI event=NOT_SUBMITTED reason=" + admission);
        } else {
            Log.d("HostLaunch", "entry=CLI event=QUEUE admission=" + admission);
        }
    }

    private void showCloneActions(CloneId id) {
        if (cloneSnapshot.pendingDeletes.contains(id)) {
            actionDialog = new AlertDialog.Builder(this).setTitle(id.toString())
                    .setItems(new String[]{"重试删除分身…"}, (dialog, which) -> confirmDelete(id))
                    .setNegativeButton("取消", null).show();
        } else {
            actionDialog = new AlertDialog.Builder(this).setTitle(id.toString())
                    .setItems(new String[]{"停止分身", "删除分身…"}, (dialog, which) -> {
                        if (which == 0) stop(id); else confirmDelete(id);
                    }).setNegativeButton("取消", null).show();
        }
    }

    private void stop(CloneId id) {
        submit(CloneManagementQueue.Operation.STOP, id.getPackageName(), id.getUserId());
    }

    private void confirmDelete(CloneId id) {
        actionDialog = new AlertDialog.Builder(this).setTitle("删除分身登记并清除数据？")
                .setMessage(id + "\n\n会请求停止分身，退出完成后移除登记，并清除虚拟语言和账号服务状态。"
                        + "同时会尝试清理该分身的内部和专属外部数据。已清理的数据不可恢复，登记消失不保证文件已全部清除。"
                        + "不会卸载已安装的 APK，也不会清理其他分身。"
                        + "\n\n删除可能异步完成，待确认期间不能重新创建或启动同一身份。"
                        + "若服务重启或删除未完成，可刷新列表后手动重试。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除分身", (dialog, which) -> delete(id)).show();
    }

    private void delete(CloneId id) {
        submit(CloneManagementQueue.Operation.DELETE, id.getPackageName(), id.getUserId());
    }

    private void refreshClones() {
        handler.removeCallbacks(pendingRefresh);
        submit(CloneManagementQueue.Operation.REFRESH, null, 0);
    }

    private void submit(CloneManagementQueue.Operation operation, String pkg, int userId) {
        boolean cli = operation == CloneManagementQueue.Operation.CLI_LAUNCH;
        if (isFinishing() || isDestroyed()) {
            if (cli) logCliAdmission(CloneManagementQueue.Admission.CLOSED);
            return;
        }
        CloneManagementQueue.Admission admission = managementSession.submit(
                new CloneManagementQueue.Command(operation, pkg, userId));
        if (cli) logCliAdmission(admission);
        if (admission == CloneManagementQueue.Admission.FULL) {
            toast("管理队列已满，本次请求未提交，请稍后重试");
        } else if (admission == CloneManagementQueue.Admission.CLOSED) {
            toast("管理会话已关闭，本次请求未提交");
        }
    }

    private void managementFinished(CloneManagementQueue.Result result) {
        if (isFinishing() || isDestroyed()) return;
        handler.removeCallbacks(pendingRefresh);
        if (result.snapshot.version >= cloneSnapshot.version) {
            cloneSnapshot = result.snapshot;
            cloneRows.clear();
            cloneRows.addAll(cloneSnapshot.rows);
            cloneAdapter.notifyDataSetChanged();
            count.setText(getString(R.string.list_title, cloneRows.size()));
        }
        CloneManagementQueue.Command command = result.command;
        String id = command.packageName + " @ user " + command.userId;
        if (command.operation == CloneManagementQueue.Operation.LAUNCH) {
            logLaunchResult("LIST", result);
        }
        if (result.failure != null && command.operation != CloneManagementQueue.Operation.REFRESH) {
            toast("操作未完成，请刷新列表确认 · " + result.failure.getClass().getSimpleName());
        } else if (result.failure == null) {
            switch (command.operation) {
                case CREATE: toast("已创建分身：" + result.created.getId()); break;
                case LAUNCH: case CLI_LAUNCH:
                    toast(LaunchFeedback.describe(result.launch) + "\n" + id); break;
                case STOP: toast("停止请求已提交，登记和实例目录保留：" + id); break;
                case DELETE: toast("删除登记请求已提交，完成状态以新列表确认为准：" + id); break;
                default: break;
            }
        }
        RuntimeException listFailure = command.operation == CloneManagementQueue.Operation.REFRESH
                ? result.failure : result.refreshFailure;
        if (listFailure != null) {
            listMessage.setText("列表读取失败，已保留上次结果，请点刷新重试");
            return; // No repeated automatic error toasts; resume/manual refresh can retry.
        }
        listMessage.setText(cloneRows.isEmpty() ? R.string.not_registered : R.string.list_hint);
        if (result.completedDeletes > 0) toast("已确认删除 " + result.completedDeletes + " 个分身登记");
        handler.removeCallbacks(pendingRefresh);
        if (resumed && !cloneSnapshot.pendingDeletes.isEmpty()) handler.postDelayed(pendingRefresh, 1000);
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }

}
