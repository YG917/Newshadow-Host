/* 宿主列表的真实登记快照和动作语义；不依赖 Android，便于直接测试状态转换。 */
package newshadow.host;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import shadow.space.api.CloneId;
import shadow.space.api.CloneInfo;
import shadow.space.api.LaunchDecision;

final class CloneListState {
    interface Backend {
        List<CloneInfo> getClones();
        CloneInfo create(CloneId id);
        LaunchDecision launch(CloneId id);
        void stop(CloneId id);
        void delete(CloneId id);
    }

    private final Backend backend;
    private final List<CloneInfo> rows = new ArrayList<>();
    private final List<CloneInfo> rowView = Collections.unmodifiableList(rows);
    private final Set<CloneId> pendingDeletes = new LinkedHashSet<>();

    CloneListState(Backend backend) { this.backend = backend; }

    /** Detached values only: no Activity ever observes the worker's mutable collections. */
    static final class Snapshot {
        final long version;
        final List<CloneInfo> rows;
        final Set<CloneId> pendingDeletes;

        Snapshot(long version, Collection<CloneInfo> rows, Collection<CloneId> pendingDeletes) {
            this.version = version;
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
            this.pendingDeletes = Collections.unmodifiableSet(new LinkedHashSet<>(pendingDeletes));
        }

        CloneInfo itemAt(int position) {
            return position >= 0 && position < rows.size() ? rows.get(position) : null;
        }

        int nextUser(String packageName) {
            Set<Integer> taken = new LinkedHashSet<>();
            for (CloneInfo info : rows) {
                if (packageName.equals(info.getPackageName())) taken.add(info.getUserId());
            }
            for (CloneId id : pendingDeletes) {
                if (packageName.equals(id.getPackageName())) taken.add(id.getUserId());
            }
            int user = 0;
            while (taken.contains(user)) user++;
            return user;
        }
    }

    Snapshot snapshot(long version) { return new Snapshot(version, rows, pendingDeletes); }

    List<CloneInfo> rows() { return rowView; }

    // Empty views have no row. Also reject positions invalidated by a list refresh.
    CloneInfo itemAt(int position) {
        return position >= 0 && position < rows.size() ? rows.get(position) : null;
    }

    /** Only a successful fresh snapshot may replace rows or confirm pending deletion. */
    int refresh() {
        List<CloneInfo> next = new ArrayList<>(backend.getClones());
        Set<CloneId> registered = new LinkedHashSet<>();
        for (CloneInfo info : next) registered.add(info.getId());
        int before = pendingDeletes.size();
        pendingDeletes.retainAll(registered);
        rows.clear();
        rows.addAll(next);
        return before - pendingDeletes.size();
    }

    LaunchDecision launch(CloneId id) {
        requireActionable(id);
        return backend.launch(id);
    }

    CloneInfo create(CloneId id) {
        requireNotPending(id);
        if (registered(id)) throw new IllegalStateException("该编号已登记，请选择其他编号");
        return backend.create(id);
    }

    /** Caller must obtain a successful fresh registration snapshot first. */
    LaunchDecision launchOrCreate(CloneId id) {
        requireNotPending(id);
        if (!registered(id)) backend.create(id);
        return backend.launch(id);
    }

    void stop(CloneId id) {
        requireActionable(id);
        backend.stop(id);
    }

    void delete(CloneId id) {
        requireRegistered(id);
        backend.delete(id);
        // A void API result means request submitted, never proof of completed deletion.
        pendingDeletes.add(id);
    }

    boolean isPendingDelete(CloneId id) { return pendingDeletes.contains(id); }
    boolean hasPendingDeletes() { return !pendingDeletes.isEmpty(); }
    List<CloneId> pendingDeletes() { return new ArrayList<>(pendingDeletes); }

    void restorePendingDeletes(Collection<CloneId> ids) {
        pendingDeletes.addAll(ids);
    }

    private void requireActionable(CloneId id) {
        requireRegistered(id);
        requireNotPending(id);
    }

    private void requireNotPending(CloneId id) {
        if (isPendingDelete(id)) {
            throw new IllegalStateException("删除登记完成状态待确认，请刷新或重试删除");
        }
    }

    private boolean registered(CloneId id) {
        for (CloneInfo row : rows) if (row.getId().equals(id)) return true;
        return false;
    }

    private void requireRegistered(CloneId id) {
        if (!registered(id)) throw new IllegalStateException("分身登记已变化，请刷新列表");
    }
}
