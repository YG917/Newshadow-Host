package newshadow.host;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public final class StartupActivationCoordinatorTest {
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

    @Test public void alreadyActiveCompletionAndLaterManualActivationRemainDistinct() {
        StartupActivationCoordinator state = new StartupActivationCoordinator();
        long observed = state.beginStartup();
        state.complete(observed, true);
        List<String> events = new ArrayList<>();
        assertEquals(StartupActivationCoordinator.Request.RUN,
                state.await("app@0", () -> events.add("launch"), () -> fail()));
        assertEquals(0, state.beginStartup());
        long manual = state.beginActivation();
        assertTrue(manual > observed);
        assertTrue(state.isPending());
        state.complete(manual, false);
        assertEquals(Arrays.asList("launch"), events);
    }
}
