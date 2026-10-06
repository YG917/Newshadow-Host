package newshadow.host;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import shadow.space.api.NativePatch;

/** One MAIN-process import session; callbacks can move to a recreated Activity without replay. */
final class PatchImportSession {
    static final class Snapshot {
        final boolean busy;
        final boolean initialized;
        final NativePatch selected;
        final String message;

        Snapshot(boolean busy, boolean initialized, NativePatch selected, String message) {
            this.busy = busy;
            this.initialized = initialized;
            this.selected = selected;
            this.message = message;
        }
    }

    private final Executor worker;
    private final Executor delivery;
    private Consumer<Snapshot> observer;
    private Snapshot snapshot = new Snapshot(false, false, null, "正在读取补丁状态…");

    PatchImportSession(Executor worker, Executor delivery) {
        this.worker = worker;
        this.delivery = delivery;
    }

    // All state methods and the delivery executor run on the UI thread.
    void attach(Consumer<Snapshot> next) {
        observer = next;
        next.accept(snapshot);
    }

    void detach(Consumer<Snapshot> previous) {
        if (observer == previous) observer = null;
    }

    Snapshot snapshot() { return snapshot; }

    boolean submit(String pending, String success, Callable<NativePatch> action) {
        if (snapshot.busy) return false;
        update(new Snapshot(true, snapshot.initialized, snapshot.selected, pending));
        worker.execute(() -> {
            NativePatch result = null;
            Exception failure = null;
            try { result = action.call(); }
            catch (Exception problem) { failure = problem; }
            NativePatch selected = result;
            Exception error = failure;
            delivery.execute(() -> update(new Snapshot(false, error == null || snapshot.initialized,
                    error == null ? selected : snapshot.selected,
                    error == null ? success : "操作失败：" + failureMessage(error))));
        });
        return true;
    }

    private void update(Snapshot next) {
        snapshot = next;
        if (observer != null) observer.accept(next);
    }

    private static String failureMessage(Exception failure) {
        String message = failure.getMessage();
        if (message == null || message.isEmpty()) message = failure.getClass().getSimpleName();
        return message.substring(0, Math.min(240, message.length()))
                .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }
}
