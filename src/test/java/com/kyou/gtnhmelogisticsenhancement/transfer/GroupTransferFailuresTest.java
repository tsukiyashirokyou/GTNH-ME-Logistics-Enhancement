package com.kyou.gtnhmelogisticsenhancement.transfer;

import static org.junit.Assert.assertEquals;

import java.util.UUID;

import org.junit.Test;

public class GroupTransferFailuresTest {

    private final GroupTransferFailures failures = new GroupTransferFailures();
    private final UUID target = UUID.randomUUID();

    @Test
    public void rejectionFollowedBySuccessfulFallbackDoesNotShowAnIssue() {
        this.failures.noteTarget(this.target, "rejected");
        assertEquals("", this.failures.getTargetReason(this.target));
        this.failures.finishCandidate(null);
        this.failures.complete();
        assertEquals("", this.failures.getReason());
        assertEquals("", this.failures.getTargetReason(this.target));
    }

    @Test
    public void terminalFailureRemainsVisibleUntilTheNextCleanPass() {
        this.failures.noteTarget(this.target, "permission_denied");
        this.failures.finishCandidate("permission_denied");
        this.failures.finishCandidate(null);
        this.failures.complete();
        assertEquals("permission_denied", this.failures.getReason());
        assertEquals("permission_denied", this.failures.getTargetReason(this.target));
        this.failures.finishCandidate(null);
        this.failures.complete();
        assertEquals("", this.failures.getReason());
        assertEquals("", this.failures.getTargetReason(this.target));
    }

    @Test
    public void aDeferredCandidateCanRecoverWithinTheSamePass() {
        this.failures.defer("insufficient_energy");
        assertEquals("insufficient_energy", this.failures.getReason());
        this.failures.finishCandidate(null);
        this.failures.complete();
        assertEquals("", this.failures.getReason());
    }
}
