package newshadow.host;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public final class StartupActivationCoordinatorTest {
    @Test public void acceptedLaunchUpgradesPendingPassiveCheckWithoutStartingAnotherCheck() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long request = state.beginStartup();
        assertTrue(state.isCurrent(request));
        assertFalse(state.hasPendingLaunches(request));
        List<String> events = new ArrayList<>();
        assertEquals(StartupActivationCoordinator.Request.WAITING,
                state.awaitFresh("app@0", () -> events.add("launch"), () -> fail(), ignored -> fail()));
        assertTrue(state.hasPendingLaunches(request));
        assertTrue(state.claimOnlineAttempt(request));
        assertFalse(state.claimOnlineAttempt(request));
        assertTrue(events.isEmpty());
        assertTrue(state.complete(request, true));
        assertEquals(Arrays.asList("launch"), events);
        assertFalse(state.isCurrent(request));
        assertFalse(state.hasPendingLaunches(request));
        assertFalse(state.claimOnlineAttempt(request));
    }

    @Test public void failedRecoveryDoesNotRetryOrReplayWithoutAnotherExplicitRequest() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        List<Long> checks = new ArrayList<>();
        List<String> events = new ArrayList<>();
        state.awaitFresh("app@0", () -> fail(), () -> events.add("unavailable"), checks::add);
        long first = checks.get(0);
        assertTrue(state.claimOnlineAttempt(first));
        assertFalse(state.claimOnlineAttempt(first));
        assertTrue(state.complete(first, false));
        assertEquals(Arrays.asList("unavailable"), events);
        assertFalse(state.claimOnlineAttempt(first));
        assertFalse(state.complete(first, true));
        assertEquals(1, checks.size());
        state.awaitFresh("app@0", () -> events.add("launch"), () -> fail(), checks::add);
        long second = checks.get(1);
        assertFalse(state.isCurrent(first));
        assertFalse(state.hasPendingLaunches(first));
        assertFalse(state.claimOnlineAttempt(first));
        assertTrue(state.claimOnlineAttempt(second));
        assertTrue(state.complete(second, true));
        assertEquals(Arrays.asList("unavailable", "launch"), events);
    }

    @Test public void destructionInvalidatesInFlightObservationAndOnlineAttempt() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long request = state.beginStartup();
        state.await("app@0", () -> fail(), () -> fail());
        state.close();
        assertFalse(state.isCurrent(request));
        assertFalse(state.hasPendingLaunches(request));
        assertFalse(state.claimOnlineAttempt(request));
    }

    @Test public void duplicateLaunchesShareExactlyOneOnlineAttemptAndOneLaunch() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        List<Long> checks = new ArrayList<>();
        List<String> events = new ArrayList<>();
        state.awaitFresh("app@0", () -> events.add("launch"), () -> fail(), checks::add);
        for (int i = 0; i < 20; ++i) {
            assertEquals(StartupActivationCoordinator.Request.COALESCED,
                    state.awaitFresh("app@0", () -> fail(), () -> fail(), ignored -> fail()));
        }
        assertEquals(1, checks.size());
        assertTrue(state.claimOnlineAttempt(checks.get(0)));
        assertFalse(state.claimOnlineAttempt(checks.get(0)));
        assertTrue(state.complete(checks.get(0), true));
        assertEquals(Arrays.asList("launch"), events);
    }

    @Test public void startupStartsOnceAndLaunchWaitsForRealCompletion() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long request = state.beginStartup();
        assertTrue(request > 0);
        assertEquals(0, state.beginStartup());
        assertEquals(0, state.beginActivation());
        List<String> events = new ArrayList<>();
        assertEquals(StartupActivationCoordinator.Request.WAITING,
                state.await("app@0", () -> events.add("launch"), () -> events.add("failure")));
        assertTrue(events.isEmpty());
        state.complete(request, true);
        assertEquals(Arrays.asList("launch"), events);
        assertFalse(state.isPending());
        state.complete(request, true);
        assertEquals(1, events.size());
    }

    @Test public void duplicateIdentityCoalescesAndDistinctIdentitiesRetainOrder() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long request = state.beginStartup();
        List<String> events = new ArrayList<>();
        state.await("app@0", () -> events.add("first"), () -> fail());
        assertEquals(StartupActivationCoordinator.Request.COALESCED,
                state.await("app@0", () -> events.add("duplicate"), () -> fail()));
        state.await("app@1", () -> events.add("second"), () -> fail());
        state.complete(request, true);
        assertEquals(Arrays.asList("first", "second"), events);
    }

    @Test public void failureAndNonActiveResultNeverRunLaunch() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long request = state.beginStartup();
        List<String> events = new ArrayList<>();
        state.await("app@0", () -> events.add("launch"), () -> events.add("failure"));
        state.complete(request, false);
        assertEquals(Arrays.asList("failure"), events);
        assertEquals(StartupActivationCoordinator.Request.REJECTED,
                state.await("app@1", () -> events.add("launch"), () -> events.add("rejected")));
        assertEquals(Arrays.asList("failure", "rejected"), events);
    }

    @Test public void manualRetryUsesNewTicketAndIgnoresLateOldResult() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long initial = state.beginStartup();
        state.complete(initial, false);
        long retry = state.beginActivation();
        assertTrue(retry > initial);
        List<String> events = new ArrayList<>();
        state.await("app@0", () -> events.add("launch"), () -> fail());
        state.complete(initial, true);
        assertTrue(state.isPending());
        assertTrue(events.isEmpty());
        state.complete(retry, true);
        assertEquals(Arrays.asList("launch"), events);
    }

    @Test public void queueIsBoundedWithoutRejectingExistingIdentity() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long request = state.beginStartup();
        List<String> events = new ArrayList<>();
        for (int i = 0; i < StartupActivationCoordinator.MAX_PENDING_LAUNCHES; i++) {
            final String key = "app@" + i;
            assertEquals(StartupActivationCoordinator.Request.WAITING,
                    state.await(key, () -> events.add(key), () -> fail()));
        }
        assertEquals(StartupActivationCoordinator.Request.COALESCED,
                state.await("app@0", () -> fail(), () -> fail()));
        assertEquals(StartupActivationCoordinator.Request.REJECTED,
                state.await("overflow@0", () -> fail(), () -> events.add("capacity")));
        state.complete(request, true);
        assertEquals(StartupActivationCoordinator.MAX_PENDING_LAUNCHES + 1, events.size());
        assertEquals("capacity", events.get(0));
    }

    @Test public void destroyCancelsWaitersAndLateCallbackCannotRun() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long request = state.beginStartup();
        state.await("app@0", () -> fail(), () -> fail());
        state.close();
        state.complete(request, true);
        assertEquals(0, state.beginActivation());
        assertEquals(0, state.beginStartup());
        assertEquals(StartupActivationCoordinator.Request.CLOSED,
                state.await("app@1", () -> fail(), () -> fail()));
    }

    @Test public void closeDuringDrainSuppressesRemainingActivityWork() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long request = state.beginStartup();
        List<String> events = new ArrayList<>();
        state.await("app@0", () -> { events.add("first"); state.close(); }, () -> fail());
        state.await("app@1", () -> fail(), () -> fail());
        state.complete(request, true);
        assertEquals(Arrays.asList("first"), events);
    }

    @Test public void alreadyActiveCompletionDoesNotAuthorizeLaterLaunch() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long observed = state.beginStartup();
        state.complete(observed, true);
        List<String> events = new ArrayList<>();
        List<Long> checks = new ArrayList<>();
        assertEquals(StartupActivationCoordinator.Request.WAITING,
                state.awaitFresh("app@0", () -> events.add("launch"), () -> fail(), checks::add));
        assertTrue(events.isEmpty());
        assertEquals(1, checks.size());
        assertTrue(checks.get(0) > observed);
        state.complete(checks.get(0), true);
        assertEquals(0, state.beginStartup());
        long manual = state.beginActivation();
        assertTrue(manual > observed);
        assertTrue(state.isPending());
        state.complete(manual, false);
        assertEquals(Arrays.asList("launch"), events);
    }

    @Test public void replacementServerCannotReuseCachedReadyAndRequestsCoalesce() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long initial = state.beginStartup();
        state.complete(initial, true);
        List<Long> checks = new ArrayList<>();
        List<String> events = new ArrayList<>();
        state.awaitFresh("app@0", () -> events.add("wrong-launch"), () -> events.add("unavailable"), checks::add);
        assertEquals(StartupActivationCoordinator.Request.COALESCED,
                state.awaitFresh("app@0", () -> fail(), () -> fail(), checks::add));
        assertEquals(1, checks.size());
        assertTrue(events.isEmpty());
        assertFalse(state.complete(initial, true));
        assertTrue(state.complete(checks.get(0), false));
        assertEquals(Arrays.asList("unavailable"), events);
        // A later explicit launch checks the current SERVER again, even after failure.
        state.awaitFresh("app@0", () -> events.add("launch"), () -> fail(), checks::add);
        assertEquals(2, checks.size());
        assertTrue(state.complete(checks.get(1), true));
        assertEquals(Arrays.asList("unavailable", "launch"), events);
    }

    @Test public void closedActivityDoesNotStartFreshStatusQuery() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        state.close();
        assertEquals(StartupActivationCoordinator.Request.CLOSED,
                state.awaitFresh("app@0", () -> fail(), () -> fail(), ignored -> fail()));
    }
}
