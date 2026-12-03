package dev.dave.shakers.matches;

import java.util.UUID;

// Published when a reported result waits for the losing side: they get a push to confirm or reject it
public record MatchPendingEvent(UUID matchId) {
}
