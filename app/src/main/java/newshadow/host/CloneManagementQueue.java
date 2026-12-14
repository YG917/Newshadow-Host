package newshadow.host;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import shadow.space.api.CloneId;
import shadow.space.api.CloneInfo;
import shadow.space.api.LaunchDecision;

/** Process-owned serial management lane. Closing a UI session never interrupts an SDK call. */
final class CloneManagementQueue {
    static final int MAX_QUEUED = 16; // In addition to at most one executing command.
    enum Admission { ACCEPTED, COALESCED, FULL, CLOSED }
    enum Operation { REFRESH, CREATE, LAUNCH, CLI_LAUNCH, STOP, DELETE }

    static final class Command {
        final Operation operation;
        final String packageName;
        final int userId;

        Command(Operation operation, String packageName, int userId) {
            this.operation = operation;
            this.packageName = packageName;
            this.userId = userId;
        }

        private String key() { return operation + "\0" + packageName + "\0" + userId; }
    }

    static final class Result {
        final Command command;
        final CloneListState.Snapshot snapshot;
        final CloneInfo created;
        final LaunchDecision launch;
        final boolean submitted;
        final int completedDeletes;
        final RuntimeException failure;
        // A successful action followed by a failed list read is not an action failure.
        final RuntimeException refreshFailure;

        Result(Command command, CloneListState.Snapshot snapshot, CloneInfo created,
                LaunchDecision launch, int completedDeletes, RuntimeException failure,
                RuntimeException refreshFailure) {
            this.command = command;
            this.snapshot = snapshot;
            this.created = created;
            this.launch = launch;
            this.submitted = launch != null ? launch.isSubmitted() : failure == null
                    && (command.operation == Operation.STOP || command.operation == Operation.DELETE);
            this.completedDeletes = completedDeletes;
            this.failure = failure;
            this.refreshFailure = refreshFailure;
        }
    }

    interface Listener { void onResult(Result result); }

    private final Object lock = new Object();
    private final CloneListState state;
    private final ThreadPoolExecutor worker;
    private final Listener cliCompletion; // Process-owned observer; must not capture an Activity.
    private volatile CloneListState.Snapshot latest;
    private long version; // Worker-owned after construction.

    CloneManagementQueue(CloneListState.Backend backend, Collection<CloneId> restoredDeletes) {
        this(backend, restoredDeletes, null);
    }

    CloneManagementQueue(CloneListState.Backend backend, Collection<CloneId> restoredDeletes,
            Listener cliCompletion) {
        this.cliCompletion = cliCompletion;
        state = new CloneListState(backend);
        // Restore once when this process owner is constructed, never from a stale Activity bundle.
        state.restorePendingDeletes(restoredDeletes);
        latest = state.snapshot(0);
        worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(MAX_QUEUED), runnable -> {
                    Thread thread = new Thread(runnable, "clone-management");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    CloneListState.Snapshot snapshot() { return latest; }

    Session openSession(Executor ui, Listener listener) { return new Session(ui, listener); }

    final class Session {
        private final Executor ui;
        private Listener listener; // Cleared on close: queued callbacks retain no Activity.
        private final Map<String, Work> outstanding = new LinkedHashMap<>();

        private Session(Executor ui, Listener listener) {
            this.ui = ui;
            this.listener = listener;
        }

        Admission submit(Command command) {
            synchronized (lock) {
                if (listener == null) return Admission.CLOSED;
                String key = command.key();
                if (outstanding.containsKey(key)) return Admission.COALESCED;
                Work work = new Work(this, command);
                outstanding.put(key, work);
                try {
                    worker.execute(work);
                    return Admission.ACCEPTED;
                } catch (RejectedExecutionException full) {
                    outstanding.remove(key);
                    return Admission.FULL;
                }
            }
        }

        void close() {
            synchronized (lock) {
                listener = null;
                for (Work work : new ArrayList<>(outstanding.values())) {
                    // An admitted CLI command belongs to the process, not this UI lifetime.
                    if (!work.started && !work.isProcessOwned() && worker.remove(work)) {
                        outstanding.remove(work.command.key());
                    }
                }
            }
        }

        private void deliver(Result result) {
            synchronized (lock) {
                if (listener == null) return;
            }
            ui.execute(() -> {
                synchronized (lock) {
                    if (listener != null) listener.onResult(result);
                }
            });
        }
    }

    private final class Work implements Runnable {
        final Session owner;
        final Command command;
        boolean started; // Guarded by lock.

        Work(Session owner, Command command) { this.owner = owner; this.command = command; }

        boolean isProcessOwned() { return command.operation == Operation.CLI_LAUNCH; }

        @Override public void run() {
            synchronized (lock) {
                if (owner.listener == null && !isProcessOwned()) {
                    owner.outstanding.remove(command.key());
                    return;
                }
                started = true;
            }
            Result result;
            try {
                result = execute(command);
            } finally {
                synchronized (lock) { owner.outstanding.remove(command.key()); }
            }
            // Cleanup above must finish even if an observer fails. Such a failure remains
            // visible on the worker, but cannot suppress UI delivery or strand its key.
            try {
                if (isProcessOwned() && cliCompletion != null) cliCompletion.onResult(result);
            } finally {
                owner.deliver(result);
            }
        }
    }

    private Result execute(Command command) {
        CloneInfo created = null;
        LaunchDecision launch = null;
        int completed = 0;
        RuntimeException failure = null;
        RuntimeException refreshFailure = null;
        try {
            if (command.operation == Operation.REFRESH) {
                completed = state.refresh();
            } else {
                CloneId id = new CloneId(command.packageName, command.userId);
                switch (command.operation) {
                    case CREATE:
                        // Reject a stale selection instead of silently reusing a registered ID.
                        completed = state.refresh();
                        created = state.create(id);
                        break;
                    case LAUNCH: launch = state.launch(id); break;
                    case CLI_LAUNCH:
                        // One command, one lane: list/create/launch cannot interleave with delete.
                        completed = state.refresh();
                        launch = state.launchOrCreate(id);
                        break;
                    case STOP: state.stop(id); break;
                    case DELETE: state.delete(id); break;
                    default: throw new IllegalArgumentException("Unknown management operation");
                }
            }
        } catch (RuntimeException actionFailure) {
            failure = actionFailure;
        }
        if (command.operation != Operation.REFRESH) {
            // In particular, preserve an accepted delete before a follow-up Binder read can block.
            latest = state.snapshot(++version);
            try { completed += state.refresh(); }
            catch (RuntimeException listFailure) { refreshFailure = listFailure; }
        }
        CloneListState.Snapshot snapshot = state.snapshot(++version);
        latest = snapshot; // Publish even when the originating Activity has been destroyed.
        return new Result(command, snapshot, created, launch, completed, failure, refreshFailure);
    }
}
