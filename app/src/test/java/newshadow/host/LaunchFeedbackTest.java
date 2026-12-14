package newshadow.host;

import org.junit.Test;

import shadow.space.api.CloneId;
import shadow.space.api.LaunchDecision;
import shadow.space.api.LaunchReason;

import static org.junit.Assert.*;

public class LaunchFeedbackTest {
    private final CloneId id = new CloneId("sample.app", 1);

    @Test public void requestStatusNeverClaimsTheAppIsReady() {
        String submitted = LaunchFeedback.describe(LaunchDecision.submitted(id));
        String queued = LaunchFeedback.describe(LaunchDecision.queued(id, LaunchReason.MAINTENANCE_DRAINING));
        assertTrue(submitted.contains("已提交"));
        assertFalse(submitted.contains("已启动"));
        assertTrue(queued.contains("已排队"));
        assertFalse(queued.contains("被拒绝"));
        assertTrue(queued.contains("无需重复"));
    }

    @Test public void stopAndDeleteGiveDifferentNextSteps() {
        String stopping = LaunchFeedback.describe(LaunchDecision.rejected(id, LaunchReason.STOPPING));
        String deleting = LaunchFeedback.describe(LaunchDecision.rejected(id, LaunchReason.DELETING));
        assertTrue(stopping.contains("稍后"));
        assertTrue(deleting.contains("删除"));
        assertFalse(deleting.contains("稍后"));
    }
}
