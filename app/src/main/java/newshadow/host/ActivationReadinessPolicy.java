package newshadow.host;

import shadow.space.api.ActivationStatus;

/** A fresh Native snapshot, not Activity lifetime, determines launch readiness. */
final class ActivationReadinessPolicy {
    enum Action { READY, ACTIVATE_COLD_OWNER, REACTIVATE_TIMED_OUT_OWNER, ENTER_CARD, UNAVAILABLE }

    // Native protocol Error::Timeout, not server Reason::LicenseExpired or a generic failure.
    private static final int ERROR_TIMEOUT = 8;

    // A failed attempt may carry a still-active snapshot from an earlier session.
    static boolean callSucceeded(ActivationStatus status) {
        return status.hasActivationResult() && status.getActivationResultCode() == 0;
    }

    static Action decide(ActivationStatus.Phase phase, long remainingMillis, long features,
                         int error, int denial, boolean explicitLaunch) {
        Action ordinary = decide(phase, remainingMillis, features);
        if (ordinary == Action.UNAVAILABLE && explicitLaunch
                && phase == ActivationStatus.Phase.BLOCKED && error == ERROR_TIMEOUT && denial == 0) {
            return Action.REACTIVATE_TIMED_OUT_OWNER;
        }
        return ordinary;
    }

    static Action decide(ActivationStatus.Phase phase, long remainingMillis, long features) {
        if (phase == ActivationStatus.Phase.UNACTIVATED) return Action.ACTIVATE_COLD_OWNER;
        if ((phase == ActivationStatus.Phase.ACTIVE || phase == ActivationStatus.Phase.RENEWING)
                && remainingMillis > 0 && (features & 1L) != 0) return Action.READY;
        return Action.UNAVAILABLE;
    }

    // Only a local build input can turn an online check into unattended activation.
    static Action withConfiguredCard(Action action, boolean configured) {
        if (!configured && (action == Action.ACTIVATE_COLD_OWNER
                || action == Action.REACTIVATE_TIMED_OUT_OWNER)) return Action.ENTER_CARD;
        return action;
    }

    private ActivationReadinessPolicy() { }
}
