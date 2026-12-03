package dev.dave.shakers.line;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

// partyId: the party the caller sees as not here (from the line view)
public record SkipRequest(@NotNull UUID partyId) {
}
