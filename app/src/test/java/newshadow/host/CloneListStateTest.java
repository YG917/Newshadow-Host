package newshadow.host;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import shadow.space.api.CloneId;
import shadow.space.api.CloneInfo;
import shadow.space.api.LaunchDecision;
import shadow.space.api.LaunchReason;

import static org.junit.Assert.*;

public final class CloneListStateTest {
    private static final CloneInfo FIRST = clone("sample.first", 0);
    private static final CloneInfo SECOND = clone("sample.first", 1);

    private static CloneInfo clone(String pkg, int user) {
        return new CloneInfo(new CloneId(pkg, user), "/sample.apk");
    }

    private static final class Backend implements CloneListState.Backend {
        List<CloneInfo> registered = new ArrayList<>();
        final List<String> calls = new ArrayList<>();
        RuntimeException listFailure;
        RuntimeException actionFailure;
        boolean launchAccepted = true;
        boolean deleteImmediately;

        @Override public List<CloneInfo> getClones() {
            if (listFailure != null) throw listFailure;
            return registered;
        }
        @Override public CloneInfo create(CloneId id) {
            action("create", id);
            CloneInfo info = new CloneInfo(id, "/sample.apk");
            registered.add(info);
            return info;
        }
        @Override public LaunchDecision launch(CloneId id) {
            action("launch", id);
            return launchAccepted ? LaunchDecision.submitted(id)
                    : LaunchDecision.rejected(id, LaunchReason.STOPPING);
        }
        @Override public void stop(CloneId id) { action("stop", id); }
        @Override public void delete(CloneId id) {
            action("delete", id);
            if (deleteImmediately) registered.removeIf(row -> row.getId().equals(id));
        }
        private void action(String action, CloneId id) {
            calls.add(action + ":" + id);
            if (actionFailure != null) throw actionFailure;
        }
    }

    @Test public void emptyAndInvalidPositionsHaveNoActionableRow() {
        Backend backend = new Backend();
        CloneListState state = new CloneListState(backend);
        state.refresh();
        assertTrue(state.rows().isEmpty());
        assertNull(state.itemAt(0));
        assertNull(state.itemAt(-1));
        assertNull(state.itemAt(Integer.MAX_VALUE));
        assertTrue(backend.calls.isEmpty());
        backend.registered.add(FIRST);
        state.refresh();
        assertSame(FIRST, state.itemAt(0));
        backend.registered.clear();
        state.refresh();
        assertNull(state.itemAt(0));
    }

    @Test public void stopPreservesRegistrationAndDoesNotRequestDeletion() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState state = new CloneListState(backend);
        state.refresh();
        state.stop(FIRST.getId());
        assertEquals(Collections.singletonList("stop:sample.first@0"), backend.calls);
        assertEquals(Collections.singletonList(FIRST), state.rows());
        assertFalse(state.hasPendingDeletes());
        assertEquals(0, state.refresh());
    }

    @Test public void deletionRemainsPendingUntilFreshSnapshotConfirmsRemoval() {
        Backend backend = new Backend();
        backend.registered.addAll(Arrays.asList(FIRST, SECOND));
        CloneListState state = new CloneListState(backend);
        state.refresh();
        state.delete(FIRST.getId());
        assertEquals(Collections.singletonList("delete:sample.first@0"), backend.calls);
        assertTrue(state.isPendingDelete(FIRST.getId()));
        assertEquals(2, state.rows().size());
        assertEquals(0, state.refresh());
        backend.registered.remove(FIRST);
        assertEquals(1, state.refresh());
        assertFalse(state.hasPendingDeletes());
        assertEquals(Collections.singletonList(SECOND), state.rows());
        assertEquals(0, state.refresh());
    }

    @Test public void immediateDeletionStillRequiresReadConfirmation() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        backend.deleteImmediately = true;
        CloneListState state = new CloneListState(backend);
        state.refresh();
        state.delete(FIRST.getId());
        assertTrue(state.hasPendingDeletes());
        assertEquals(1, state.rows().size());
        assertEquals(1, state.refresh());
        assertTrue(state.rows().isEmpty());
    }

    @Test public void refreshFailurePreservesRowsAndPendingWithoutFalseCompletion() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState state = new CloneListState(backend);
        state.refresh();
        state.delete(FIRST.getId());
        backend.registered.clear();
        backend.listFailure = new IllegalStateException("server unavailable");
        assertSame(backend.listFailure, assertThrows(IllegalStateException.class, state::refresh));
        assertEquals(Collections.singletonList(FIRST), state.rows());
        assertTrue(state.isPendingDelete(FIRST.getId()));
        backend.listFailure = null;
        assertEquals(1, state.refresh());
    }

    @Test public void actionFailuresPropagateAndCannotBecomeAcceptedDeletion() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState state = new CloneListState(backend);
        state.refresh();
        backend.actionFailure = new IllegalStateException("request rejected");
        assertSame(backend.actionFailure, assertThrows(IllegalStateException.class,
                () -> state.stop(FIRST.getId())));
        assertSame(backend.actionFailure, assertThrows(IllegalStateException.class,
                () -> state.delete(FIRST.getId())));
        assertSame(backend.actionFailure, assertThrows(IllegalStateException.class,
                () -> state.launch(FIRST.getId())));
        assertFalse(state.hasPendingDeletes());
        assertEquals(Collections.singletonList(FIRST), state.rows());
    }

    @Test public void restoredPendingStateDoesNotReplayDestructiveActions() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState old = new CloneListState(backend);
        old.refresh();
        old.delete(FIRST.getId());
        List<CloneId> saved = old.pendingDeletes();
        CloneListState restored = new CloneListState(backend);
        restored.restorePendingDeletes(saved);
        saved.clear();
        assertEquals(0, restored.refresh());
        assertTrue(restored.isPendingDelete(FIRST.getId()));
        assertEquals(Collections.singletonList("delete:sample.first@0"), backend.calls);
        backend.registered.clear();
        assertEquals(1, restored.refresh());
        assertFalse(restored.hasPendingDeletes());
    }

    @Test public void dialogTargetRemainsSameIdentityAfterRowsReorder() {
        Backend backend = new Backend();
        backend.registered.addAll(Arrays.asList(FIRST, SECOND));
        CloneListState state = new CloneListState(backend);
        state.refresh();
        CloneId selected = state.itemAt(0).getId();
        Collections.reverse(backend.registered);
        state.refresh();
        state.delete(selected);
        assertEquals(Collections.singletonList("delete:sample.first@0"), backend.calls);
        assertFalse(state.isPendingDelete(SECOND.getId()));
    }

    @Test public void staleDialogTargetIsRejectedBeforeCallingBackend() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState state = new CloneListState(backend);
        state.refresh();
        CloneId selected = state.itemAt(0).getId();
        backend.registered.clear();
        state.refresh();
        assertThrows(IllegalStateException.class, () -> state.stop(selected));
        assertThrows(IllegalStateException.class, () -> state.delete(selected));
        assertThrows(IllegalStateException.class, () -> state.launch(selected));
        assertTrue(backend.calls.isEmpty());
    }

    @Test public void pendingRowAllowsOnlyExplicitDeleteRetry() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState state = new CloneListState(backend);
        state.refresh();
        state.delete(FIRST.getId());
        assertThrows(IllegalStateException.class, () -> state.launch(FIRST.getId()));
        assertThrows(IllegalStateException.class, () -> state.stop(FIRST.getId()));
        state.refresh();
        assertEquals(1, backend.calls.size());
        state.delete(FIRST.getId());
        assertEquals(Arrays.asList("delete:sample.first@0", "delete:sample.first@0"), backend.calls);
        assertEquals(1, state.pendingDeletes().size());
    }

    @Test public void launchRejectionIsReturnedWithoutInventingSuccess() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        backend.launchAccepted = false;
        CloneListState state = new CloneListState(backend);
        state.refresh();
        assertTrue(state.launch(FIRST.getId()).isRetryable());
        assertEquals(Collections.singletonList("launch:sample.first@0"), backend.calls);
    }

    @Test public void detachedSnapshotDoesNotChangeAfterWorkerRefreshOrDelete() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState state = new CloneListState(backend);
        state.refresh();
        CloneListState.Snapshot before = state.snapshot(7);
        state.delete(FIRST.getId());
        CloneListState.Snapshot pending = state.snapshot(8);
        backend.registered.clear();
        state.refresh();
        assertEquals(7, before.version);
        assertEquals(Collections.singletonList(FIRST), before.rows);
        assertTrue(before.pendingDeletes.isEmpty());
        assertTrue(pending.pendingDeletes.contains(FIRST.getId()));
        assertThrows(UnsupportedOperationException.class, () -> before.rows.clear());
        assertThrows(UnsupportedOperationException.class, () -> pending.pendingDeletes.clear());
        assertNull(before.itemAt(-1));
    }

    @Test public void pendingDeleteBlocksCreateAndCliButAllowsAnotherIdentity() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState state = new CloneListState(backend);
        state.refresh();
        state.delete(FIRST.getId());
        assertThrows(IllegalStateException.class, () -> state.create(FIRST.getId()));
        assertThrows(IllegalStateException.class, () -> state.launchOrCreate(FIRST.getId()));
        assertTrue(state.launchOrCreate(SECOND.getId()).isSubmitted());
        assertEquals(Arrays.asList("delete:sample.first@0", "create:sample.first@1", "launch:sample.first@1"), backend.calls);
    }

    @Test public void suggestedUserSkipsRegisteredAndPendingIdsForThisPackageOnly() {
        Backend backend = new Backend();
        backend.registered.addAll(Arrays.asList(FIRST, clone("sample.first", 3), clone("sample.other", 2)));
        CloneListState state = new CloneListState(backend);
        state.refresh();
        state.restorePendingDeletes(Collections.singletonList(SECOND.getId()));
        CloneListState.Snapshot snapshot = state.snapshot(1);
        assertEquals(2, snapshot.nextUser("sample.first"));
        assertEquals(0, snapshot.nextUser("sample.other"));
        assertEquals(0, snapshot.nextUser("new.app"));
        state.refresh();
        assertEquals(1, state.snapshot(2).nextUser("sample.first"));
        assertEquals(2, snapshot.nextUser("sample.first"));
    }

    @Test public void duplicateCreationDoesNotCallTheSdk() {
        Backend backend = new Backend();
        backend.registered.add(FIRST);
        CloneListState state = new CloneListState(backend);
        state.refresh();
        assertThrows(IllegalStateException.class, () -> state.create(FIRST.getId()));
        assertTrue(backend.calls.isEmpty());
        assertEquals(SECOND.getId(), state.create(SECOND.getId()).getId());
    }
}
