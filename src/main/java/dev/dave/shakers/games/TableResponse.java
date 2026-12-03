package dev.dave.shakers.games;

import java.util.UUID;

// No status here: GET /games/{id}/line is the only place table status comes from
public record TableResponse(UUID id, String name, boolean active) {

    public static TableResponse from(GameTable table) {
        return new TableResponse(table.getId(), table.getName(), table.isActive());
    }
}
