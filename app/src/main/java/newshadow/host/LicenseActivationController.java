package newshadow.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import shadow.space.ShadowSpace;
import shadow.space.api.ActivationCallback;
import shadow.space.api.ActivationStatus;

/** Host entry: user-provided card; activation verifies online. */
final class LicenseActivationController {
    private final Activity activity;
    private final TextView status;
    private final Button activate;
    LicenseActivationController(Activity activity, LinearLayout root) {
        this.activity = activity;
        LinearLayout actions = new LinearLayout(activity);
        activate = new Button(activity); activate.setText("卡密激活");
        activate.setOnClickListener(view -> enterCard());
        actions.addView(activate, new LinearLayout.LayoutParams(0, -2, 1));
        Button refresh = new Button(activity); refresh.setText("授权状态");
        refresh.setOnClickListener(view -> refresh());
        actions.addView(refresh, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(actions);
        status = new TextView(activity); status.setText("正在读取授权状态…"); root.addView(status);
        refresh();
    }
    private void enterCard() {
        EditText input = new EditText(activity); input.setSingleLine(true); input.setHint("NS1-…");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSaveEnabled(false);
        new AlertDialog.Builder(activity).setTitle("激活 SDK").setView(input)
                .setNegativeButton("取消", (dialog, which) -> input.setText(""))
                .setPositiveButton("在线验证", (dialog, which) -> {
                    byte[] card = input.getText().toString().getBytes(StandardCharsets.US_ASCII);
                    input.setText(""); activate.setEnabled(false); status.setText("正在验证…");
                    try {
                        ShadowSpace.activate(card, new ActivationCallback() {
                            @Override public void onResult(ActivationStatus result) { show(result); }
                            @Override public void onFailure(Throwable failure) { showFailure(failure); }
                        });
                    } catch (RuntimeException failure) { showFailure(failure); }
                    finally { Arrays.fill(card, (byte) 0); }
                }).show();
    }
    private void refresh() {
        Thread thread = new Thread(() -> {
            try { show(ShadowSpace.getActivationStatus()); }
            catch (RuntimeException failure) { showFailure(failure); }
        }, "license-status"); thread.setDaemon(true); thread.start();
    }
    private void show(ActivationStatus result) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            activate.setEnabled(true);
            status.setText("授权：" + result.getPhase() + " · 剩余 " + result.getRemainingMillis() / 1000
                    + " 秒 · 错误 " + result.getErrorCode() + " / " + result.getDenialCode());
        });
    }
    private void showFailure(Throwable failure) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            activate.setEnabled(true);
            status.setText("授权请求失败（" + failure.getClass().getSimpleName() + "）");
        });
    }
}
