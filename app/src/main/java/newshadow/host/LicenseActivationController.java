package newshadow.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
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
    private AlertDialog inputDialog;
    private final StartupActivationCoordinator startup = new StartupActivationCoordinator();
    // UI-thread revision: a late passive read must not overwrite a newer activation result.
    private long displayRevision;
    private volatile boolean destroyed;
    LicenseActivationController(Activity activity, View header) {
        this.activity = activity;
        activate = header.findViewById(R.id.activate);
        status = header.findViewById(R.id.license_status);
        activate.setOnClickListener(view -> enterCard());
        startAutomatically();
    }
    private void enterCard() {
        EditText input = new EditText(activity); input.setSingleLine(true); input.setHint("请输入授权卡密");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        inputDialog = new AlertDialog.Builder(activity).setTitle("激活 SDK").setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("在线验证", null).create();
        inputDialog.setOnDismissListener(ignored -> input.getText().clear());
        inputDialog.show();
        inputDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> {
            String text = input.getText().toString().trim();
            if (!text.matches("[!-~]{1,64}")) {
                input.setError("请检查卡密格式和长度");
                return;
            }
            inputDialog.dismiss();
            long request = startup.beginActivation();
            if (request != 0 && alive()) submitCard(text.getBytes(StandardCharsets.US_ASCII), request);
        });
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
            status.setText("正在验证授权…");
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
        return result != null && ActivationReadinessPolicy.callSucceeded(result)
                && ActivationReadinessPolicy.decide(result.getPhase(),
                result.getRemainingMillis(), result.getFeatures()) == ActivationReadinessPolicy.Action.READY;
    }
    StartupActivationCoordinator.Request whenReady(String identity, Runnable action, Runnable unavailable) {
        if (!alive()) return StartupActivationCoordinator.Request.CLOSED;
        return startup.awaitFresh(identity, () -> { if (alive()) action.run(); },
                () -> { if (alive()) unavailable.run(); }, this::checkCurrentOwner);
    }
    void destroy() {
        destroyed = true;
        ++displayRevision;
        startup.close();
        if (inputDialog != null) inputDialog.dismiss();
    }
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
            String message = switch (result.getPhase()) {
                case ACTIVE, RENEWING -> {
                    boolean ready = ActivationReadinessPolicy.decide(result.getPhase(),
                            result.getRemainingMillis(), result.getFeatures()) == ActivationReadinessPolicy.Action.READY;
                    yield ready ? "授权有效 · 剩余 " + result.getRemainingMillis() / 1000 + " 秒"
                            : "当前会话无法启动分身，请刷新";
                }
                case UNACTIVATED -> "尚未激活，请输入卡密";
                case VERIFYING -> "正在验证，请稍后刷新";
                case BLOCKED -> result.getErrorCode() == 8 && result.getDenialCode() == 0
                        ? (CONFIGURED_LICENSE_CARD.isEmpty() ? "会话超时，请重新激活" : "会话超时，下次启动时重新验证")
                        : "授权不可用，请核对卡密和宿主登记";
            };
            if (result.hasActivationResult() && !ActivationReadinessPolicy.callSucceeded(result)) {
                message = "本次激活未通过（" + result.getActivationResultCode() + "）\n" + message;
            }
            status.setText(message);
        });
    }
    private void showFailure(Throwable failure) {
        activity.runOnUiThread(() -> {
            if (!alive()) return;
            activate.setEnabled(!startup.isPending());
            status.setText(activity.getString(R.string.activation_failed, failure.getClass().getSimpleName()));
        });
    }
}
