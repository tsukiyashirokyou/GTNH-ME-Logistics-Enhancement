package com.kyou.gtnhmelogisticsenhancement.transfer;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Keep the last actionable result visible while new work is scheduled. */
final class GroupTransferFailures {

    private String reason = "";
    private Map<UUID, String> targets = Collections.emptyMap();
    private Map<UUID, String> candidateTargets = Collections.emptyMap();
    private boolean failed;

    String getReason() {
        return this.reason;
    }

    String getTargetReason(final UUID id) {
        return this.targets.getOrDefault(id, "");
    }

    void noteTarget(final UUID id, final String failure) {
        if (this.candidateTargets.isEmpty()) {
            this.candidateTargets = new HashMap<>();
        }
        this.candidateTargets.put(id, failure);
    }

    /** Keep failures only if all usable alternatives leave part of the candidate undelivered. */
    void finishCandidate(final String failure) {
        if (failure != null) {
            if (!this.failed) {
                this.targets = new HashMap<>();
            }
            this.failed = true;
            this.reason = failure;
            this.targets.putAll(this.candidateTargets);
        }
        this.candidateTargets = Collections.emptyMap();
    }

    void defer(final String failure) {
        if (!this.failed) {
            this.reason = failure;
            this.targets = Collections.emptyMap();
        }
    }

    void complete() {
        if (!this.failed) {
            this.clear();
        } else {
            this.endPass();
        }
    }

    void endPass() {
        this.failed = false;
        this.candidateTargets = Collections.emptyMap();
    }

    void clear() {
        this.reason = "";
        this.targets = Collections.emptyMap();
        this.endPass();
    }
}
