package dev.dave.shakers.ratings;

import dev.dave.shakers.matches.MatchFormat;
import dev.dave.shakers.matches.MatchResponse;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

// recentMatches: the last 10 confirmed matches, newest first
public record ProfileResponse(String username, List<GameRating> ratings, List<MatchResponse> recentMatches) {

    public record GameRating(UUID gameId, String gameName, MatchFormat format, int elo, int wins, int losses,
                             int currentStreak, int bestStreak, Instant lastPlayedAt) {

        static GameRating from(Rating rating) {
            return new GameRating(rating.getGame().getId(), rating.getGame().getName(), rating.getFormat(),
                    rating.getElo(), rating.getWins(), rating.getLosses(), rating.getCurrentStreak(),
                    rating.getBestStreak(), rating.getLastPlayedAt());
        }
    }
}
