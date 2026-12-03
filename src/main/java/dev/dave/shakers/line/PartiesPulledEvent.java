package dev.dave.shakers.line;

import java.util.List;
import java.util.UUID;

// Published by fillTables for each table it seated parties at: those parties get a "You're up" push
public record PartiesPulledEvent(UUID tableId, List<UUID> partyIds) {
}
