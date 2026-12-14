package newshadow.host;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import shadow.space.api.CloneId;
import shadow.space.api.CloneInfo;
import shadow.space.api.LaunchDecision;
import shadow.space.api.LaunchReason;

import static org.junit.Assert.*;
import static newshadow.host.CloneManagementQueue.Admission.*;
import static newshadow.host.CloneManagementQueue.Operation.*;

public final class CloneManagementQueueTest {
    private static final CloneId ID = new CloneId("sample.app", 0);
    private static final CloneInfo INFO = new CloneInfo(ID, "/sample.apk");

    private static final class Gate {
        final String operation;
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        Gate(String operation) { this.operation = operation; }
        void entered() throws InterruptedException { assertTrue(entered.await(5, TimeUnit.SECONDS)); }
    }

    private static final class Backend implements CloneListState.Backend {
        final List<CloneInfo> registered = Collections.synchronizedList(new ArrayList<>());
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final List<Thread> threads = Collections.synchronizedList(new ArrayList<>());
        volatile Gate gate;
        volatile RuntimeException listFailure;
        volatile RuntimeException actionFailure;
        volatile LaunchDecision launchResult;
        volatile boolean immediateDelete;
        volatile boolean failListAfterDelete;

        Gate block(String operation) { Gate next = new Gate(operation); gate = next; return next; }
        private void call(String operation) {
            calls.add(operation);
            threads.add(Thread.currentThread());
            Gate next = gate;
            if (next != null && next.operation.equals(operation)) {
                gate = null;
                next.entered.countDown();
                try { assertTrue(next.release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            }
            if (!operation.equals("list") && actionFailure != null) throw actionFailure;
        }
        @Override public List<CloneInfo> getClones() {
            call("list");
            if (listFailure != null) throw listFailure;
            synchronized (registered) { return new ArrayList<>(registered); }
        }
        @Override public CloneInfo create(CloneId id) {
            call("create:" + id);
            CloneInfo created = new CloneInfo(id, "/created.apk");
            registered.add(created);
            return created;
        }
        @Override public LaunchDecision launch(CloneId id) {
            call("launch:" + id);
            return launchResult == null ? LaunchDecision.submitted(id) : launchResult;
        }
        @Override public void stop(CloneId id) { call("stop:" + id); }
        @Override public void delete(CloneId id) {
            call("delete:" + id);
            if (immediateDelete) registered.removeIf(row -> row.getId().equals(id));
            if (failListAfterDelete) listFailure = new IllegalStateException("list unavailable");
        }
    }

    private static final class Ui implements Executor {
        final LinkedBlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
        final List<CloneManagementQueue.Result> results = new ArrayList<>();
        final Thread thread = Thread.currentThread();
        @Override public void execute(Runnable callback) { callbacks.add(callback); }
        CloneManagementQueue.Session open(CloneManagementQueue queue) {
            return queue.openSession(this, result -> {
                assertSame(thread, Thread.currentThread());
                results.add(result);
            });
        }
        Runnable take() throws InterruptedException {
            Runnable callback = callbacks.poll(5, TimeUnit.SECONDS);
            assertNotNull("UI result was not posted", callback);
            return callback;
        }
        CloneManagementQueue.Result next() throws InterruptedException {
            int before = results.size();
            take().run();
            assertEquals(before + 1, results.size());
            return results.get(before);
        }
    }

    private static CloneManagementQueue queue(Backend backend) {
        return new CloneManagementQueue(backend, Collections.emptyList());
    }
    private static CloneManagementQueue.Command command(CloneManagementQueue.Operation operation) {
        return new CloneManagementQueue.Command(operation, ID.getPackageName(), ID.getUserId());
    }

    @Test public void sdkWorkIsSerialOffCallerAndCallbacksRequireUiDispatch() throws Exception {
        Backend backend = new Backend(); backend.registered.add(INFO);
        CloneManagementQueue queue = queue(backend); Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue);
        Gate gate = backend.block("list");
        try {
            assertEquals(ACCEPTED, session.submit(command(REFRESH))); gate.entered();
            assertEquals(ACCEPTED, session.submit(command(STOP)));
            assertEquals(Collections.singletonList("list"), backend.calls);
            assertTrue(ui.results.isEmpty());
        } finally { gate.release.countDown(); }
        CloneManagementQueue.Result read = ui.next();
        CloneManagementQueue.Result stop = ui.next();
        assertEquals(Arrays.asList("list", "stop:sample.app@0", "list"), backend.calls);
        assertTrue(stop.snapshot.version > read.snapshot.version);
        assertTrue(stop.submitted);
        for (Thread thread : backend.threads) {
            assertNotSame(Thread.currentThread(), thread);
            assertSame(backend.threads.get(0), thread);
        }
        session.close();
    }

    @Test public void capacityIsSixteenWaitingAndFullNeverRunsOnCaller() throws Exception {
        Backend backend = new Backend(); CloneManagementQueue queue = queue(backend);
        Ui ui = new Ui(); CloneManagementQueue.Session session = ui.open(queue);
        Gate gate = backend.block("list");
        try {
            assertEquals(ACCEPTED, session.submit(command(REFRESH))); gate.entered();
            for (int i = 0; i < CloneManagementQueue.MAX_QUEUED; i++) {
                assertEquals(ACCEPTED, session.submit(new CloneManagementQueue.Command(CREATE, "sample.app", i)));
            }
            assertEquals(COALESCED, session.submit(command(REFRESH)));
            assertEquals(COALESCED, session.submit(command(CREATE)));
            assertEquals(FULL, session.submit(new CloneManagementQueue.Command(CREATE, "overflow.app", 0)));
            assertEquals(Collections.singletonList("list"), backend.calls);
            session.close();
            assertEquals(CLOSED, session.submit(command(STOP)));
        } finally { gate.release.countDown(); }
        Ui replacement = new Ui(); CloneManagementQueue.Session next = replacement.open(queue);
        assertEquals(ACCEPTED, next.submit(command(REFRESH)));
        replacement.next();
        assertEquals(Arrays.asList("list", "list"), backend.calls); // All queued actions were canceled.
        assertTrue(ui.callbacks.isEmpty()); next.close();
    }

    @Test public void callbackAlreadyPostedCannotReachClosedActivity() throws Exception {
        Backend backend = new Backend(); CloneManagementQueue queue = queue(backend);
        Ui ui = new Ui(); CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(REFRESH));
        Runnable posted = ui.take();
        session.close(); posted.run();
        assertTrue(ui.results.isEmpty());
        assertTrue(queue.snapshot().version > 0);
    }

    @Test public void activeDeleteSurvivesUiCloseAndFailedListDoesNotConfirmCompletion() throws Exception {
        Backend backend = new Backend(); backend.registered.add(INFO);
        CloneManagementQueue queue = queue(backend); Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(REFRESH)); ui.next();
        backend.failListAfterDelete = true;
        Gate gate = backend.block("delete:" + ID);
        try {
            session.submit(command(DELETE)); gate.entered();
            session.close();
        } finally { gate.release.countDown(); }
        Ui replacement = new Ui(); CloneManagementQueue.Session next = replacement.open(queue);
        next.submit(command(REFRESH));
        CloneManagementQueue.Result failed = replacement.next();
        assertNotNull(failed.failure);
        assertEquals(Collections.singletonList(INFO), failed.snapshot.rows);
        assertTrue(failed.snapshot.pendingDeletes.contains(ID));
        assertTrue(ui.callbacks.isEmpty());
        backend.listFailure = null; backend.registered.clear();
        next.submit(command(REFRESH));
        CloneManagementQueue.Result confirmed = replacement.next();
        assertEquals(1, confirmed.completedDeletes);
        assertTrue(confirmed.snapshot.pendingDeletes.isEmpty()); next.close();
    }

    @Test public void acceptedDeleteSnapshotPublishesBeforePotentiallyBlockedRead() throws Exception {
        Backend backend = new Backend(); backend.registered.add(INFO);
        CloneManagementQueue queue = queue(backend); Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(REFRESH)); ui.next();
        Gate gate = backend.block("list");
        try {
            session.submit(command(DELETE)); gate.entered();
            assertTrue(queue.snapshot().pendingDeletes.contains(ID));
            assertTrue(ui.callbacks.isEmpty());
        } finally { gate.release.countDown(); }
        assertTrue(ui.next().snapshot.pendingDeletes.contains(ID)); session.close();
    }

    @Test public void commandFailureIsRealAndDoesNotStopLaterQueueWork() throws Exception {
        Backend backend = new Backend(); backend.registered.add(INFO);
        CloneManagementQueue queue = queue(backend); Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(REFRESH)); ui.next();
        RuntimeException failure = new IllegalStateException("delete rejected");
        backend.actionFailure = failure;
        session.submit(command(DELETE));
        CloneManagementQueue.Result result = ui.next();
        assertSame(failure, result.failure); assertFalse(result.submitted);
        assertTrue(result.snapshot.pendingDeletes.isEmpty());
        backend.actionFailure = null;
        session.submit(command(STOP)); assertTrue(ui.next().submitted); session.close();
    }

    @Test public void submittedDeleteAndFailedRefreshHaveSeparateOutcomes() throws Exception {
        Backend backend = new Backend(); backend.registered.add(INFO);
        CloneManagementQueue queue = queue(backend); Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(REFRESH)); ui.next();
        backend.failListAfterDelete = true;
        session.submit(command(DELETE)); CloneManagementQueue.Result result = ui.next();
        assertNull(result.failure); assertTrue(result.submitted);
        assertNotNull(result.refreshFailure); assertEquals(0, result.completedDeletes);
        assertTrue(result.snapshot.pendingDeletes.contains(ID)); session.close();
    }

    @Test public void explicitDeleteRetryIsAllowedAfterDuplicateInFlightWasCoalesced() throws Exception {
        Backend backend = new Backend(); backend.registered.add(INFO);
        CloneManagementQueue queue = queue(backend); Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(REFRESH)); ui.next();
        Gate gate = backend.block("delete:" + ID);
        try {
            assertEquals(ACCEPTED, session.submit(command(DELETE))); gate.entered();
            assertEquals(COALESCED, session.submit(command(DELETE)));
        } finally { gate.release.countDown(); }
        assertEquals(0, ui.next().completedDeletes);
        backend.immediateDelete = true;
        assertEquals(ACCEPTED, session.submit(command(DELETE)));
        CloneManagementQueue.Result retry = ui.next();
        assertTrue(retry.submitted); assertEquals(1, retry.completedDeletes);
        assertTrue(retry.snapshot.rows.isEmpty()); session.close();
    }

    @Test public void cliListCreateAndLaunchAreOneOrderedCommand() throws Exception {
        Backend backend = new Backend(); CloneManagementQueue queue = queue(backend);
        Ui ui = new Ui(); CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(CLI_LAUNCH)); CloneManagementQueue.Result result = ui.next();
        assertTrue(result.submitted); assertNull(result.failure);
        assertEquals(Arrays.asList("list", "create:sample.app@0", "launch:sample.app@0", "list"), backend.calls);
        backend.calls.clear(); backend.launchResult = LaunchDecision.rejected(ID, LaunchReason.NO_FREE_SLOT);
        session.submit(command(CLI_LAUNCH)); CloneManagementQueue.Result denied = ui.next();
        assertNull(denied.failure); assertFalse(denied.submitted);
        assertEquals(LaunchReason.NO_FREE_SLOT, denied.launch.getReason());
        assertEquals(Arrays.asList("list", "launch:sample.app@0", "list"), backend.calls); session.close();
    }

    @Test public void pendingDeleteBlocksCliAndCreateUntilFreshAbsence() throws Exception {
        Backend backend = new Backend(); backend.registered.add(INFO);
        CloneManagementQueue queue = new CloneManagementQueue(backend, Collections.singletonList(ID));
        Ui ui = new Ui(); CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(CLI_LAUNCH)); assertNotNull(ui.next().failure);
        session.submit(command(CREATE)); assertNotNull(ui.next().failure);
        assertEquals(Arrays.asList("list", "list", "list", "list"), backend.calls);
        backend.registered.clear(); backend.calls.clear();
        session.submit(command(CLI_LAUNCH)); CloneManagementQueue.Result confirmed = ui.next();
        assertNull(confirmed.failure); assertTrue(confirmed.submitted); assertEquals(1, confirmed.completedDeletes);
        assertEquals(Arrays.asList("list", "create:sample.app@0", "launch:sample.app@0", "list"), backend.calls);
        session.close();
    }

    @Test public void cliListFailureCannotBecomeAssumedAbsentOrCreate() throws Exception {
        Backend backend = new Backend(); backend.listFailure = new IllegalStateException("offline");
        CloneManagementQueue queue = queue(backend); Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(CLI_LAUNCH)); CloneManagementQueue.Result result = ui.next();
        assertSame(backend.listFailure, result.failure); assertFalse(result.submitted);
        assertEquals(Arrays.asList("list", "list"), backend.calls); session.close();
    }

    @Test public void queuedDecisionSurvivesListAndCliWithoutReplay() throws Exception {
        Backend backend = new Backend();
        backend.registered.add(INFO);
        backend.launchResult = LaunchDecision.queued(ID, LaunchReason.MAINTENANCE_DRAINING);
        Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue(backend));
        session.submit(command(REFRESH)); ui.next();
        for (CloneManagementQueue.Operation action : Arrays.asList(LAUNCH, CLI_LAUNCH)) {
            session.submit(command(action));
            CloneManagementQueue.Result result = ui.next();
            assertEquals(backend.launchResult, result.launch);
            assertTrue(result.launch.isQueued());
            assertFalse(result.submitted);
            assertNull(result.failure);
        }
        session.submit(command(REFRESH)); ui.next();
        assertEquals(2, Collections.frequency(backend.calls, "launch:" + ID));
        session.close();
    }

    @Test public void stalePickerSelectionCannotCreateAnExistingIdentity() throws Exception {
        Backend backend = new Backend();
        Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue(backend));
        session.submit(command(REFRESH)); ui.next();
        backend.registered.add(INFO);
        session.submit(command(CREATE));
        CloneManagementQueue.Result result = ui.next();
        assertNotNull(result.failure);
        assertNull(result.created);
        assertFalse(backend.calls.contains("create:" + ID));
        assertSame(INFO, result.snapshot.itemAt(0));
        session.close();
    }

    @Test public void missingFreshSnapshotPreventsCreation() throws Exception {
        Backend backend = new Backend();
        backend.listFailure = new IllegalStateException("unavailable");
        Ui ui = new Ui();
        CloneManagementQueue.Session session = ui.open(queue(backend));
        session.submit(command(CREATE));
        assertSame(backend.listFailure, ui.next().failure);
        assertFalse(backend.calls.contains("create:" + ID));
        session.close();
    }

    @Test public void acceptedQueuedCliSurvivesCloseWhileOrdinaryUiWorkIsCanceled() throws Exception {
        Backend backend = new Backend();
        LinkedBlockingQueue<CloneManagementQueue.Result> completed = new LinkedBlockingQueue<>();
        CloneManagementQueue queue = new CloneManagementQueue(backend, Collections.emptyList(), completed::add);
        Ui oldUi = new Ui(); CloneManagementQueue.Session old = oldUi.open(queue);
        Ui replacement = new Ui(); CloneManagementQueue.Session next = replacement.open(queue);
        Gate gate = backend.block("list");
        try {
            assertEquals(ACCEPTED, old.submit(command(REFRESH))); gate.entered();
            assertEquals(ACCEPTED, old.submit(command(CLI_LAUNCH)));
            assertEquals(ACCEPTED, old.submit(new CloneManagementQueue.Command(CREATE, "canceled.app", 0)));
            old.close();
            assertEquals(CLOSED, old.submit(command(CLI_LAUNCH)));
            assertEquals(ACCEPTED, next.submit(command(REFRESH)));
        } finally { gate.release.countDown(); }
        replacement.next();
        CloneManagementQueue.Result cli = completed.poll(5, TimeUnit.SECONDS);
        assertNotNull(cli); assertTrue(cli.submitted); assertNull(cli.failure);
        assertTrue(completed.isEmpty()); assertTrue(oldUi.callbacks.isEmpty());
        assertEquals(Arrays.asList("list", "list", "create:sample.app@0", "launch:sample.app@0", "list", "list"),
                backend.calls);
        next.close();
    }

    @Test public void runningCliSurvivesCloseAndNewOwnerSameIdentityIsNotCoalesced() throws Exception {
        Backend backend = new Backend();
        LinkedBlockingQueue<CloneManagementQueue.Result> completed = new LinkedBlockingQueue<>();
        CloneManagementQueue queue = new CloneManagementQueue(backend, Collections.emptyList(), completed::add);
        Ui oldUi = new Ui(); CloneManagementQueue.Session old = oldUi.open(queue);
        Ui replacement = new Ui(); CloneManagementQueue.Session next = replacement.open(queue);
        Gate gate = backend.block("launch:" + ID);
        try {
            assertEquals(ACCEPTED, old.submit(command(CLI_LAUNCH))); gate.entered();
            old.close();
            assertEquals(ACCEPTED, next.submit(command(CLI_LAUNCH)));
            assertEquals(COALESCED, next.submit(command(CLI_LAUNCH)));
        } finally { gate.release.countDown(); }
        assertTrue(replacement.next().submitted);
        assertNotNull(completed.poll(5, TimeUnit.SECONDS));
        assertNotNull(completed.poll(5, TimeUnit.SECONDS));
        assertTrue(completed.isEmpty()); assertTrue(oldUi.callbacks.isEmpty());
        assertEquals(Arrays.asList("list", "create:sample.app@0", "launch:sample.app@0", "list",
                "list", "launch:sample.app@0", "list"), backend.calls);
        next.close();
    }

    @Test public void retainedCliCommandsKeepCapacityBoundAndRejectedRequestsNeverExecute() throws Exception {
        Backend backend = new Backend();
        LinkedBlockingQueue<CloneManagementQueue.Result> completed = new LinkedBlockingQueue<>();
        CloneManagementQueue queue = new CloneManagementQueue(backend, Collections.emptyList(), completed::add);
        Ui oldUi = new Ui(); CloneManagementQueue.Session old = oldUi.open(queue);
        Ui replacement = new Ui(); CloneManagementQueue.Session next = replacement.open(queue);
        CloneManagementQueue.Command overflow = new CloneManagementQueue.Command(CLI_LAUNCH, "overflow.app", 0);
        Gate gate = backend.block("list");
        try {
            assertEquals(ACCEPTED, old.submit(command(REFRESH))); gate.entered();
            for (int i = 0; i < CloneManagementQueue.MAX_QUEUED; i++) {
                assertEquals(ACCEPTED, old.submit(new CloneManagementQueue.Command(CLI_LAUNCH, "sample.app", i)));
            }
            assertEquals(FULL, old.submit(overflow));
            old.close();
            assertEquals(FULL, next.submit(overflow));
        } finally { gate.release.countDown(); }
        for (int i = 0; i < CloneManagementQueue.MAX_QUEUED; i++) {
            CloneManagementQueue.Result result = completed.poll(5, TimeUnit.SECONDS);
            assertNotNull(result); assertTrue(result.submitted); assertEquals(i, result.command.userId);
        }
        assertEquals(ACCEPTED, next.submit(command(REFRESH))); replacement.next();
        assertEquals(CloneManagementQueue.MAX_QUEUED,
                backend.calls.stream().filter(call -> call.startsWith("launch:")).count());
        assertTrue(backend.calls.stream().noneMatch(call -> call.contains("overflow.app")));
        assertTrue(oldUi.callbacks.isEmpty()); assertTrue(completed.isEmpty()); next.close();
    }

    @Test public void detachedCliFailureKeepsOriginalExceptionInProcessCompletion() throws Exception {
        Backend backend = new Backend();
        RuntimeException failure = new IllegalStateException("create rejected"); backend.actionFailure = failure;
        LinkedBlockingQueue<CloneManagementQueue.Result> completed = new LinkedBlockingQueue<>();
        CloneManagementQueue queue = new CloneManagementQueue(backend, Collections.emptyList(), completed::add);
        Ui ui = new Ui(); CloneManagementQueue.Session session = ui.open(queue);
        Gate gate = backend.block("list");
        try {
            assertEquals(ACCEPTED, session.submit(command(CLI_LAUNCH))); gate.entered();
            session.close();
        } finally { gate.release.countDown(); }
        CloneManagementQueue.Result result = completed.poll(5, TimeUnit.SECONDS);
        assertNotNull(result); assertSame(failure, result.failure); assertFalse(result.submitted);
        assertTrue(ui.callbacks.isEmpty());
        assertEquals(Arrays.asList("list", "create:sample.app@0", "list"), backend.calls);
    }

    @Test public void failingProcessObserverCannotStrandKeyOrSuppressLiveUiDelivery() throws Exception {
        Backend backend = new Backend();
        RuntimeException failure = new IllegalStateException("observer failed");
        AtomicInteger observed = new AtomicInteger();
        AtomicReference<Throwable> reported = new AtomicReference<>();
        CountDownLatch report = new CountDownLatch(1);
        CloneManagementQueue queue = new CloneManagementQueue(backend, Collections.emptyList(), result -> {
            if (observed.incrementAndGet() == 1) {
                Thread.currentThread().setUncaughtExceptionHandler((thread, error) -> {
                    reported.set(error); report.countDown();
                });
                throw failure;
            }
        });
        Ui ui = new Ui(); CloneManagementQueue.Session session = ui.open(queue);
        assertEquals(ACCEPTED, session.submit(command(CLI_LAUNCH)));
        assertTrue(ui.next().submitted);
        assertTrue(report.await(5, TimeUnit.SECONDS)); assertSame(failure, reported.get());
        assertEquals(ACCEPTED, session.submit(command(CLI_LAUNCH)));
        assertTrue(ui.next().submitted); assertEquals(2, observed.get());
        assertEquals(Arrays.asList("list", "create:sample.app@0", "launch:sample.app@0", "list",
                "list", "launch:sample.app@0", "list"), backend.calls);
        session.close();
    }

    @Test public void savedPendingInputAndPublishedSnapshotsAreDetached() throws Exception {
        Backend backend = new Backend(); backend.registered.add(INFO);
        List<CloneId> saved = new ArrayList<>(Collections.singletonList(ID));
        CloneManagementQueue queue = new CloneManagementQueue(backend, saved); saved.clear();
        CloneListState.Snapshot before = queue.snapshot();
        assertTrue(before.pendingDeletes.contains(ID));
        Ui ui = new Ui(); CloneManagementQueue.Session session = ui.open(queue);
        session.submit(command(REFRESH)); CloneManagementQueue.Result result = ui.next();
        assertTrue(before.rows.isEmpty()); assertEquals(Collections.singletonList(INFO), result.snapshot.rows);
        assertThrows(UnsupportedOperationException.class, () -> result.snapshot.rows.clear());
        session.close();
    }
}
