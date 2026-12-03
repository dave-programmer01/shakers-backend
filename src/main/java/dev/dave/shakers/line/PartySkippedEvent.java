package dev.dave.shakers.line;

import java.util.UUID;

// Published by LineService.skip: the skipped party gets a push
public record PartySkippedEvent(UUID tableId, UUID partyId) {
}
