package dev.dave.shakers.matches;

public enum MatchStatus {
    PENDING,
    CONFIRMED, // by the losing side, by the report itself, or automatically after 24 hours (resolvedBy null)
    REJECTED
}
