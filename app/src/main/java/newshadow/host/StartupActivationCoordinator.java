package newshadow.host;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongConsumer;

/** UI-thread-owned startup waiting state; SDK results remain the authority. */
final class StartupActivationCoordinator {
    static final int MAX_PENDING_LAUNCHES = 16;
    enum Request { WAITING, COALESCED, REJECTED, CLOSED }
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
    private boolean onlineAttempted;
    private long sequence;

    long beginStartup() {
        if (startupRequested || state == State.CLOSED) return 0;
        startupRequested = true;
        return beginActivation();
    }

    long beginActivation() {
        if (state == State.PENDING || state == State.CLOSED) return 0;
        state = State.PENDING;
        onlineAttempted = false;
        return ++sequence;
    }

    boolean isPending() { return state == State.PENDING; }

    boolean isCurrent(long request) { return state == State.PENDING && request == sequence; }

    /** A passive status check may acquire intent only from an accepted launch in this batch. */
    boolean hasPendingLaunches(long request) { return isCurrent(request) && !pending.isEmpty(); }

    /** Neither duplicate observations nor an unsuccessful result may retry an online attempt. */
    boolean claimOnlineAttempt(long request) {
        if (!isCurrent(request) || onlineAttempted) return false;
        onlineAttempted = true;
        return true;
    }

    /** Every new batch observes the current SERVER; READY is never a reusable lease. */
    Request awaitFresh(String identity, Runnable ready, Runnable unavailable, LongConsumer verify) {
        long request = beginActivation();
        Request result = await(identity, ready, unavailable);
        if (request != 0) verify.accept(request);
        return result;
    }

    Request await(String identity, Runnable ready, Runnable unavailable) {
        if (state == State.CLOSED) return Request.CLOSED;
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
