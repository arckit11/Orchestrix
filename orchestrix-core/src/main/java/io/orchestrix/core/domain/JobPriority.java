package io.orchestrix.core.domain;

/**
 * Execution priority tiers for job queuing and worker allocation.
 */
public enum JobPriority {
    LOW(1),
    NORMAL(5),
    HIGH(10),
    CRITICAL(20);

    private final int level;

    JobPriority(int level) {
        this.level = level;
    }

    public int getLevel() {
        return level;
    }
}
