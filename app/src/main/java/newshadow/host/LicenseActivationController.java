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

/** Test Host startup and manual activation both use the existing online verifier. */
final class LicenseActivationController {
    private static final String CONFIGURED_LICENSE_CARD = BuildConfig.NEWSHADOW_LICENSE_CARD;
    private final Activity activity;
    private final TextView status;
    private final Button activate;
    private final StartupActivationCoordinator startup = new StartupActivationCoordinator();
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
        startAutomatically();
    }
    private void enterCard() {
        EditText input = new EditText(activity); input.setSingleLine(true); input.setHint("NS1-…");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSaveEnabled(false);
        new AlertDialog.Builder(activity).setTitle("激活 SDK").setView(input)
                .setNegativeButton("取消", (dialog, which) -> input.setText(""))
                .setPositiveButton("在线验证", (dialog, which) -> {
                    byte[] card = input.getText().toString().getBytes(StandardCharsets.US_ASCII);
                    input.setText("");
                    long request = startup.beginActivation();
                    if (request == 0 || !alive()) { Arrays.fill(card, (byte) 0); return; }
                    activate.setEnabled(false); status.setText("正在验证…");
                    submitCard(card, request);
                }).show();
    }
    private void startAutomatically() {
        final long request = startup.beginStartup();
        if (request == 0) return;
        activate.setEnabled(false);
        status.setText("正在读取授权状态并自动激活…");
        Thread thread = new Thread(() -> {
            ActivationStatus current = null;
            RuntimeException statusFailure = null;
            try { current = ShadowSpace.getActivationStatus(); }
            catch (RuntimeException failure) {
                // A failed status read is not an authorization result. Try the
                // one existing activation request, whose own failure is shown.
                statusFailure = failure;
            }
            final ActivationStatus observed = current;
            final RuntimeException queryFailure = statusFailure;
            activity.runOnUiThread(() -> {
                if (!alive()) return;
                if (usable(observed)) {
                    // Re-activation replaces the current SERVER session. Keep
                    // a live ACTIVE session instead of interrupting its clones.
                    if (startup.complete(request, true)) show(observed);
                } else {
                    if (CONFIGURED_LICENSE_CARD.isEmpty()) {
                        if (startup.complete(request, false)) {
                            activate.setEnabled(true);
                            status.setText(queryFailure == null
                                    ? "未配置启动卡密，请点击卡密激活"
                                    : "授权状态读取失败（" + queryFailure.getClass().getSimpleName()
                                            + "），请点击卡密激活重试");
                        }
                        return;
                    }
                    if (queryFailure != null) status.setText("授权状态读取失败（"
                            + queryFailure.getClass().getSimpleName() + "），正在验证…");
                    submitCard(CONFIGURED_LICENSE_CARD.getBytes(StandardCharsets.US_ASCII), request);
                }
            });
        }, "license-startup");
        thread.setDaemon(true); thread.start();
    }
    private void submitCard(byte[] card, long request) {
        try {
            if (!alive()) return;
            ShadowSpace.activate(card, new ActivationCallback() {
                @Override public void onResult(ActivationStatus result) {
                    if (result == null) { activationFailed(request, new IllegalStateException()); return; }
                    activity.runOnUiThread(() -> {
                        if (!alive()) return;
                        if (startup.complete(request, usable(result))) show(result);
                    });
                }
                @Override public void onFailure(Throwable failure) { activationFailed(request, failure); }
            });
        } catch (RuntimeException failure) { activationFailed(request, failure); }
        finally { Arrays.fill(card, (byte) 0); }
    }
    private void activationFailed(long request, Throwable failure) {
        activity.runOnUiThread(() -> {
            if (!alive()) return;
            if (startup.complete(request, false)) showFailure(failure);
        });
    }
    private static boolean usable(ActivationStatus result) {
        return result != null && result.getPhase() == ActivationStatus.Phase.ACTIVE
                && result.getRemainingMillis() > 0;
    }
    StartupActivationCoordinator.Request whenReady(String identity, Runnable action, Runnable unavailable) {
        if (!alive()) return StartupActivationCoordinator.Request.CLOSED;
        return startup.await(identity, () -> { if (alive()) action.run(); },
                () -> { if (alive()) unavailable.run(); });
    }
    void destroy() { startup.close(); }
    private boolean alive() { return !activity.isFinishing() && !activity.isDestroyed(); }
    private void refresh() {
        Thread thread = new Thread(() -> {
            try { show(ShadowSpace.getActivationStatus()); }
            catch (RuntimeException failure) { showFailure(failure); }
        }, "license-status"); thread.setDaemon(true); thread.start();
    }
    private void show(ActivationStatus result) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            activate.setEnabled(!startup.isPending());
            status.setText("授权：" + result.getPhase() + " · 剩余 " + result.getRemainingMillis() / 1000
                    + " 秒 · 错误 " + result.getErrorCode() + " / " + result.getDenialCode());
        });
    }
    private void showFailure(Throwable failure) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            activate.setEnabled(!startup.isPending());
            status.setText("授权请求失败（" + failure.getClass().getSimpleName() + "）");
        });
    }
}
