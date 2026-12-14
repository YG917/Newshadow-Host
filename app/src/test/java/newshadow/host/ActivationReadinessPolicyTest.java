package newshadow.host;

import org.junit.Test;
import shadow.space.api.ActivationStatus;
import static newshadow.host.ActivationReadinessPolicy.Action.*;
import static org.junit.Assert.*;

public final class ActivationReadinessPolicyTest {
    @Test public void currentSessionCannotTurnFailedVerificationIntoSuccess() {
        long[] data = new long[8];
        data[0] = ActivationStatus.Phase.ACTIVE.ordinal();
        assertFalse(ActivationReadinessPolicy.callSucceeded(new ActivationStatus(data)));
        assertFalse(ActivationReadinessPolicy.callSucceeded(new ActivationStatus(data, 1)));
        assertTrue(ActivationReadinessPolicy.callSucceeded(new ActivationStatus(data, 0)));
    }

    @Test public void missingLocalInputOffersManualEntryOnlyWhenAnOnlineRequestIsNeeded() {
        for (ActivationReadinessPolicy.Action action : ActivationReadinessPolicy.Action.values()) {
            assertEquals(action, ActivationReadinessPolicy.withConfiguredCard(action, true));
            boolean needsCard = action == ACTIVATE_COLD_OWNER || action == REACTIVATE_TIMED_OUT_OWNER;
            assertEquals(needsCard ? ENTER_CARD : action,
                    ActivationReadinessPolicy.withConfiguredCard(action, false));
        }
    }

    @Test public void onlyExplicitLaunchCanRecoverNativeTimeout() {
        for (boolean explicit : new boolean[]{false, true}) {
            assertEquals(explicit ? REACTIVATE_TIMED_OUT_OWNER : UNAVAILABLE,
                    ActivationReadinessPolicy.decide(ActivationStatus.Phase.BLOCKED, 0, 0, 8, 0, explicit));
            assertEquals(ACTIVATE_COLD_OWNER,
                    ActivationReadinessPolicy.decide(ActivationStatus.Phase.UNACTIVATED, 0, 0, 7, 0, explicit));
            assertEquals(UNAVAILABLE,
                    ActivationReadinessPolicy.decide(null, 0, 0, 8, 0, explicit));
        }
    }

    @Test public void serverDenialsAndIntegrityFailuresNeverTriggerAutomaticReplacement() {
        for (int error = 0; error <= 20; ++error) {
            if (error == 8) continue;
            assertEquals("error=" + error, UNAVAILABLE,
                    ActivationReadinessPolicy.decide(ActivationStatus.Phase.BLOCKED, 0, 0, error, 0, true));
        }
        for (int denial = 1; denial <= 7; ++denial) {
            assertEquals(UNAVAILABLE,
                    ActivationReadinessPolicy.decide(ActivationStatus.Phase.BLOCKED, 0, 0, 8, denial, true));
            assertEquals(UNAVAILABLE,
                    ActivationReadinessPolicy.decide(ActivationStatus.Phase.BLOCKED, 0, 0, 12, denial, true));
        }
    }

    @Test public void aRunningExchangeOrExpiredSnapshotIsNotPermissionToReplaceSession() {
        for (ActivationStatus.Phase phase : new ActivationStatus.Phase[]{
                ActivationStatus.Phase.ACTIVE, ActivationStatus.Phase.RENEWING, ActivationStatus.Phase.VERIFYING}) {
            assertEquals(UNAVAILABLE, ActivationReadinessPolicy.decide(phase, 0, 1, 8, 0, true));
        }
        assertEquals(READY, ActivationReadinessPolicy.decide(ActivationStatus.Phase.RENEWING, 1, 1, 0, 0, true));
    }

    @Test public void onlyKnownColdServerAutomaticallyActivates() {
        assertEquals(ACTIVATE_COLD_OWNER, ActivationReadinessPolicy.decide(ActivationStatus.Phase.UNACTIVATED, 0, 0));
        assertEquals(UNAVAILABLE, ActivationReadinessPolicy.decide(null, 0, 0));
        assertEquals(UNAVAILABLE, ActivationReadinessPolicy.decide(ActivationStatus.Phase.BLOCKED, 5000, 1));
        assertEquals(UNAVAILABLE, ActivationReadinessPolicy.decide(ActivationStatus.Phase.VERIFYING, 5000, 1));
    }

    @Test public void unexpiredRenewalMustNotReplaceLiveSession() {
        for (ActivationStatus.Phase phase : new ActivationStatus.Phase[]{
                ActivationStatus.Phase.ACTIVE, ActivationStatus.Phase.RENEWING}) {
            assertEquals(READY, ActivationReadinessPolicy.decide(phase, 1, 1));
            assertEquals(UNAVAILABLE, ActivationReadinessPolicy.decide(phase, 0, 1));
            assertEquals(UNAVAILABLE, ActivationReadinessPolicy.decide(phase, -1, 1));
            assertEquals(UNAVAILABLE, ActivationReadinessPolicy.decide(phase, 10000, 0));
            assertEquals(UNAVAILABLE, ActivationReadinessPolicy.decide(phase, 10000, 2));
        }
    }
}
