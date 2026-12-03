package dev.dave.shakers.matches;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

// Party ids from the line view. losingPartyId is there to catch stale reports: winners stay at the table,
// so a second "we won" tap would otherwise be scored against the party that just came up.
public record ReportResultRequest(@NotNull UUID winningPartyId, @NotNull UUID losingPartyId) {
}
