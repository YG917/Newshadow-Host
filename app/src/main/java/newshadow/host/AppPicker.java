package newshadow.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Query visible launcher activities only after the user opens the picker. */
final class AppPicker {
    private final Activity activity;
    private final AlertDialog dialog;
    private final EditText query;
    private final TextView empty;
    private final List<AppChoice> choices = new ArrayList<>();
    private final List<AppChoice> visible = new ArrayList<>();
    private final ArrayAdapter<AppChoice> adapter;
    private Thread loader;

    AppPicker(Activity activity, Consumer<AppChoice> pick) {
        this.activity = activity;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * activity.getResources().getDisplayMetrics().density);
        root.setPadding(pad, 0, pad, 0);
        query = new EditText(activity);
        query.setHint(R.string.search_apps);
        query.setSingleLine();
        query.setSaveEnabled(false);
        root.addView(query, -1, -2);
        ListView list = new ListView(activity);
        empty = new TextView(activity);
        empty.setGravity(Gravity.CENTER);
        empty.setText("正在读取可启动的应用…");
        root.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setEmptyView(empty);
        adapter = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, visible);
        list.setAdapter(adapter);
        dialog = new AlertDialog.Builder(activity).setTitle(R.string.choose_app)
                .setView(root).setNegativeButton(android.R.string.cancel, null).create();
        dialog.setOnDismissListener(ignored -> { if (loader != null) loader.interrupt(); });
        list.setOnItemClickListener((parent, row, position, id) -> {
            AppChoice item = adapter.getItem(position);
            dialog.dismiss();
            pick.accept(item);
        });
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { if (!choices.isEmpty()) filter(); }
        });
    }

    void show() {
        dialog.show();
        // Leave room for the keyboard, even on landscape phones.
        dialog.getWindow().setLayout(-1, -1);
        loader = new Thread(() -> {
            try {
                List<AppChoice> result = queryApps();
                activity.runOnUiThread(() -> {
                    if (!dialog.isShowing() || activity.isDestroyed()) return;
                    choices.addAll(result);
                    filter();
                });
            } catch (RuntimeException unavailable) {
                activity.runOnUiThread(() -> {
                    if (dialog.isShowing()) empty.setText("无法读取应用，请检查权限后重新打开");
                });
            }
        }, "app-picker");
        loader.start();
    }

    void dismiss() { dialog.dismiss(); }

    private void filter() {
        String text = query.getText().toString();
        visible.clear();
        for (AppChoice item : choices) if (item.matches(text)) visible.add(item);
        empty.setText(choices.isEmpty() ? "未找到可见的启动入口，请检查应用列表权限" : "没有匹配的应用");
        adapter.notifyDataSetChanged();
    }

    private List<AppChoice> queryApps() {
        PackageManager pm = activity.getPackageManager();
        String self = activity.getPackageName();
        Map<String, AppChoice> apps = new LinkedHashMap<>();
        for (String category : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_INFO}) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo entry : pm.queryIntentActivities(intent, 0)) {
                if (Thread.currentThread().isInterrupted()) return new ArrayList<>();
                if (entry.activityInfo == null || !entry.activityInfo.exported) continue;
                ApplicationInfo info = entry.activityInfo.applicationInfo;
                if (info == null || self.equals(info.packageName) || apps.containsKey(info.packageName)) continue;
                String label = null;
                try {
                    CharSequence name = pm.getApplicationLabel(info);
                    if (name != null) label = name.toString();
                } catch (RuntimeException removed) { /* App changed during the query. Keep its package name. */ }
                apps.put(info.packageName, new AppChoice(label, info.packageName));
            }
        }
        List<AppChoice> sorted = new ArrayList<>(apps.values());
        Collator byName = Collator.getInstance();
        sorted.sort((a, b) -> byName.compare(a.label, b.label));
        return sorted;
    }
}
