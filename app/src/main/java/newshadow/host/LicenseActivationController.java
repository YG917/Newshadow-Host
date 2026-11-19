package newshadow.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.util.Log;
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
    // UI-thread revision: a late passive read must not overwrite a newer activation result.
    private long displayRevision;
    private volatile boolean destroyed;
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
                    byte[] card = input.getText().toString().trim().getBytes(StandardCharsets.US_ASCII);
                    input.setText("");
                    if (card.length == 0) { status.setText("请输入非空卡密后重试"); return; }
                    long request = startup.beginActivation();
                    if (request == 0 || !alive()) { Arrays.fill(card, (byte) 0); return; }
                    activate.setEnabled(false); status.setText("正在验证…");
                    submitCard(card, request);
                }).show();
    }
    private void startAutomatically() {
        final long request = startup.beginStartup();
        if (request == 0) return;
        checkCurrentOwner(request);
    }
    private void checkCurrentOwner(long request) {
        if (!alive() || !startup.isCurrent(request)) return;
        final long display = ++displayRevision;
        activate.setEnabled(false);
        status.setText("正在核对当前服务授权…");
        Thread thread = new Thread(() -> {
            final ActivationStatus observed;
            try { observed = ShadowSpace.getActivationStatus(); }
            catch (RuntimeException failure) {
                // Transport failure is not evidence of a cold owner. Never replace a
                // possibly active session merely because its status was unavailable.
                activationFailed(request, failure);
                return;
            }
            activity.runOnUiThread(() -> {
                if (!alive() || !startup.isCurrent(request)) return;
                ActivationReadinessPolicy.Action action = observed == null
                        ? ActivationReadinessPolicy.Action.UNAVAILABLE
                        : ActivationReadinessPolicy.decide(observed.getPhase(),
                                observed.getRemainingMillis(), observed.getFeatures(),
                                observed.getErrorCode(), observed.getDenialCode(),
                                startup.hasPendingLaunches(request));
                action = ActivationReadinessPolicy.withConfiguredCard(action, !CONFIGURED_LICENSE_CARD.isEmpty());
                Log.d("HostLaunch", "event=AUTH_CHECK ticket=" + request + " phase="
                        + (observed == null ? "UNAVAILABLE" : observed.getPhase()) + " action=" + action);
                if (action == ActivationReadinessPolicy.Action.ACTIVATE_COLD_OWNER
                        || action == ActivationReadinessPolicy.Action.REACTIVATE_TIMED_OUT_OWNER) {
                    // A user-requested launch may replace a timed-out session once,
                    // through normal online activation. Passive reads cannot do so.
                    // Never replace a still-valid renewal or a server-denied session.
                    submitCard(CONFIGURED_LICENSE_CARD.getBytes(StandardCharsets.US_ASCII), request);
                } else if (action == ActivationReadinessPolicy.Action.ENTER_CARD) {
                    if (startup.complete(request, false) && display == displayRevision) {
                        activate.setEnabled(true);
                        status.setText("未配置启动卡密，请点击“卡密激活”");
                    }
                } else if (startup.complete(request, action == ActivationReadinessPolicy.Action.READY)) {
                    if (display == displayRevision) {
                        if (observed != null) show(observed); else showFailure(new IllegalStateException());
                    }
                }
            });
        }, "license-readiness");
        thread.setDaemon(true); thread.start();
    }
    private void submitCard(byte[] card, long request) {
        try {
            if (!alive() || !startup.claimOnlineAttempt(request)) return;
            final long display = ++displayRevision;
            activate.setEnabled(false);
            status.setText("正在在线验证…");
            ShadowSpace.activate(card, new ActivationCallback() {
                @Override public void onResult(ActivationStatus result) {
                    if (result == null) { activationFailed(request, new IllegalStateException()); return; }
                    activity.runOnUiThread(() -> {
                        if (!alive()) return;
                        if (startup.complete(request, usable(result)) && display == displayRevision) show(result);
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
            long display = displayRevision;
            if (startup.complete(request, false) && display == displayRevision) showFailure(failure);
        });
    }
    private static boolean usable(ActivationStatus result) {
        return result != null && ActivationReadinessPolicy.decide(result.getPhase(),
                result.getRemainingMillis(), result.getFeatures()) == ActivationReadinessPolicy.Action.READY;
    }
    StartupActivationCoordinator.Request whenReady(String identity, Runnable action, Runnable unavailable) {
        if (!alive()) return StartupActivationCoordinator.Request.CLOSED;
        return startup.awaitFresh(identity, () -> { if (alive()) action.run(); },
                () -> { if (alive()) unavailable.run(); }, this::checkCurrentOwner);
    }
    void destroy() { destroyed = true; ++displayRevision; startup.close(); }
    private boolean alive() { return !destroyed && !activity.isFinishing() && !activity.isDestroyed(); }
    // Also called by onResume: status display only, never activation or launch replay.
    void refresh() {
        if (!alive() || startup.isPending()) return;
        final long display = ++displayRevision;
        Thread thread = new Thread(() -> {
            try {
                ActivationStatus result = ShadowSpace.getActivationStatus();
                activity.runOnUiThread(() -> {
                    if (!alive() || startup.isPending() || display != displayRevision) return;
                    if (result != null) show(result); else showFailure(new IllegalStateException());
                });
            } catch (RuntimeException failure) {
                activity.runOnUiThread(() -> {
                    if (alive() && !startup.isPending() && display == displayRevision) showFailure(failure);
                });
            }
        }, "license-status"); thread.setDaemon(true); thread.start();
    }
    private void show(ActivationStatus result) {
        activity.runOnUiThread(() -> {
            if (!alive()) return;
            activate.setEnabled(!startup.isPending());
            status.setText("授权：" + result.getPhase() + " · 剩余 " + result.getRemainingMillis() / 1000
                    + " 秒 · 错误 " + result.getErrorCode() + " / " + result.getDenialCode()
                    + (result.getPhase() == ActivationStatus.Phase.BLOCKED
                            && result.getErrorCode() == 8 && result.getDenialCode() == 0
                            ? (CONFIGURED_LICENSE_CARD.isEmpty() ? "\n会话已超时，请点击“卡密激活”"
                                    : "\n会话已超时；再次启动分身时将在线重新验证一次") : ""));
        });
    }
    private void showFailure(Throwable failure) {
        activity.runOnUiThread(() -> {
            if (!alive()) return;
            activate.setEnabled(!startup.isPending());
            status.setText("授权请求失败（" + failure.getClass().getSimpleName() + "）");
        });
    }
}
