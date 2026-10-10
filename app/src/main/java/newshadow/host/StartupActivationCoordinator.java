package newshadow.host;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** UI-thread-owned startup waiting state; SDK results remain the authority. */
final class StartupActivationCoordinator {
    static final int MAX_PENDING_LAUNCHES = 16;
    enum Request { RUN, WAITING, COALESCED, REJECTED, CLOSED }
    private enum State { NEW, PENDING, READY, FAILED, CLOSED }

    private static final class Pending {
        final Runnable ready;
        final Runnable unavailable;
        Pending(Runnable ready, Runnable unavailable) {
            this.ready = ready;
            this.unavailable = unavailable;
        }
    }

    private final Map<String, Pending> pending = new LinkedHashMap<>();
    private State state = State.NEW;
    private boolean startupRequested;
    private long sequence;

    long beginStartup() {
        if (startupRequested || state == State.CLOSED) return 0;
        startupRequested = true;
        return beginActivation();
    }

    long beginActivation() {
        if (state == State.PENDING || state == State.CLOSED) return 0;
        state = State.PENDING;
        return ++sequence;
    }

    boolean isPending() { return state == State.PENDING; }

    Request await(String identity, Runnable ready, Runnable unavailable) {
        if (state == State.CLOSED) return Request.CLOSED;
        if (state == State.READY) {
            ready.run();
            return Request.RUN;
        }
        if (state == State.FAILED || pending.size() >= MAX_PENDING_LAUNCHES
                && !pending.containsKey(identity)) {
            unavailable.run();
            return Request.REJECTED;
        }
        if (pending.containsKey(identity)) return Request.COALESCED;
        pending.put(identity, new Pending(ready, unavailable));
        return Request.WAITING;
    }

    boolean complete(long request, boolean usable) {
        if (state != State.PENDING || request != sequence) return false;
        state = usable ? State.READY : State.FAILED;
        ArrayList<Pending> waiting = new ArrayList<>(pending.values());
        pending.clear();
        for (Pending action : waiting) {
            if (state == State.CLOSED) break;
            if (usable) action.ready.run(); else action.unavailable.run();
        }
        return true;
    }

    void close() {
        state = State.CLOSED;
        pending.clear();
    }
}
