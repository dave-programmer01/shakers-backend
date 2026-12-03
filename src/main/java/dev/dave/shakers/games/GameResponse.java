package dev.dave.shakers.games;

import java.util.UUID;

public record GameResponse(UUID id, String slug, String name, GameCategory category) {

    public static GameResponse from(Game game) {
        return new GameResponse(game.getId(), game.getSlug(), game.getName(), game.getCategory());
    }
}
