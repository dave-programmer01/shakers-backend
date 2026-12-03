package dev.dave.shakers.ratings;

import java.util.UUID;

public record LeaderboardEntry(int rank, UUID userId, String username, int elo, int wins, int losses,
                               int currentStreak, int bestStreak) {

    static LeaderboardEntry of(int rank, Rating rating) {
        return new LeaderboardEntry(rank, rating.getUser().getId(), rating.getUser().getUsername(), rating.getElo(),
                rating.getWins(), rating.getLosses(), rating.getCurrentStreak(), rating.getBestStreak());
    }
}
