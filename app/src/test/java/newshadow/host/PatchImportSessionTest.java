package newshadow.host;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import shadow.space.api.NativePatch;

import static org.junit.Assert.*;

public final class PatchImportSessionTest {
    private static final NativePatch PATCH = new NativePatch(
            new java.io.File(System.getProperty("java.io.tmpdir"), "patch.so").getAbsolutePath(), "A".repeat(64));

    private static final class Queue implements Executor {
        final ArrayDeque<Runnable> work = new ArrayDeque<>();
        @Override public void execute(Runnable next) { work.add(next); }
        void run() { work.remove().run(); }
    }

    @Test public void recreatedObserverReceivesCompletionWithoutReplayingImport() {
        Queue worker = new Queue(), ui = new Queue();
        PatchImportSession session = new PatchImportSession(worker, ui);
        List<PatchImportSession.Snapshot> first = new ArrayList<>(), second = new ArrayList<>();
        Consumer<PatchImportSession.Snapshot> old = first::add;
        session.attach(old);
        int[] calls = {0};
        assertTrue(session.submit("pending", "done", () -> { calls[0]++; return PATCH; }));
        session.detach(old);
        session.attach(second::add);
        worker.run();
        ui.run();
        assertEquals(1, calls[0]);
        assertEquals(2, first.size());
        assertTrue(second.get(0).busy);
        assertSame(PATCH, second.get(1).selected);
        assertEquals("done", second.get(1).message);
    }

    @Test public void concurrentActionIsRejectedAndFailurePreservesSelectedPatch() {
        Queue worker = new Queue(), ui = new Queue();
        PatchImportSession session = new PatchImportSession(worker, ui);
        session.submit("pending", "done", () -> PATCH);
        assertFalse(session.submit("duplicate", "wrong", () -> null));
        worker.run(); ui.run();
        session.submit("pending", "wrong success", () -> { throw new IOException("copy interrupted"); });
        worker.run(); ui.run();
        assertSame(PATCH, session.snapshot().selected);
        assertTrue(session.snapshot().message.contains("copy interrupted"));
        assertFalse(session.snapshot().busy);
        assertTrue(session.snapshot().initialized);
    }

    @Test public void initialReadFailureStaysUnknownAndCanRecoverOnNextRead() {
        for (NativePatch recovered : new NativePatch[] {PATCH, null}) {
            Queue worker = new Queue(), ui = new Queue();
            PatchImportSession session = new PatchImportSession(worker, ui);
            assertTrue(session.submit("reading", "", () -> {
                throw new IOException("selection unreadable");
            }));
            worker.run(); ui.run();
            assertFalse(session.snapshot().busy);
            assertFalse(session.snapshot().initialized);
            assertNull(session.snapshot().selected);
            assertTrue(session.snapshot().message.contains("selection unreadable"));

            assertTrue(session.submit("reading again", "read complete", () -> recovered));
            assertFalse(session.snapshot().initialized);
            worker.run(); ui.run();
            assertFalse(session.snapshot().busy);
            assertTrue(session.snapshot().initialized);
            assertSame(recovered, session.snapshot().selected);
            assertEquals("read complete", session.snapshot().message);
        }
    }

    @Test public void completionWithoutActivityIsRetainedForNextObserverAndDisableClearsSelection() {
        Queue worker = new Queue(), ui = new Queue();
        PatchImportSession session = new PatchImportSession(worker, ui);
        session.submit("pending", "done", () -> PATCH);
        worker.run(); ui.run();
        List<PatchImportSession.Snapshot> later = new ArrayList<>();
        session.attach(later::add);
        assertSame(PATCH, later.get(0).selected);
        session.submit("disabling", "disabled", () -> null);
        worker.run(); ui.run();
        assertNull(session.snapshot().selected);
        assertEquals("disabled", session.snapshot().message);
    }

    @Test public void staleActivityDetachDoesNotRemoveNewObserver() {
        PatchImportSession session = new PatchImportSession(Runnable::run, Runnable::run);
        Consumer<PatchImportSession.Snapshot> old = state -> {};
        List<PatchImportSession.Snapshot> next = new ArrayList<>();
        session.attach(old);
        session.attach(next::add);
        session.detach(old);
        session.submit("pending", "done", () -> PATCH);
        assertEquals(3, next.size());
        assertSame(PATCH, next.get(2).selected);
    }
}
