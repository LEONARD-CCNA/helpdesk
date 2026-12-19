package io.github.leonardccna.helpdesk.domain;

/**
 * How urgent a ticket is, and its service targets in business minutes.
 * A business day is nine hours (08:00 to 17:00 by default).
 */
public enum Priority {
    LOW("Low", 2 * 540, 5 * 540),
    NORMAL("Normal", 540, 3 * 540),
    HIGH("High", 240, 540),
    URGENT("Urgent", 60, 240);

    private final String label;
    private final int responseMinutes;
    private final int resolutionMinutes;

    Priority(String label, int responseMinutes, int resolutionMinutes) {
        this.label = label;
        this.responseMinutes = responseMinutes;
        this.resolutionMinutes = resolutionMinutes;
    }

    public String label() {
        return label;
    }

    /** Business minutes allowed until an agent first replies. */
    public int responseMinutes() {
        return responseMinutes;
    }

    /** Business minutes allowed until the ticket is resolved, not counting time waiting on the requester. */
    public int resolutionMinutes() {
        return resolutionMinutes;
    }
}
