package io.github.leonardccna.helpdesk.domain;

/** What someone can do. Requesters raise tickets; agents work them; admins also manage accounts. */
public enum Role {
    REQUESTER("Staff"),
    AGENT("IT agent"),
    ADMIN("Admin");

    private final String label;

    Role(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** Agents and admins: they see every ticket and can add internal notes. */
    public boolean isStaff() {
        return this != REQUESTER;
    }
}
