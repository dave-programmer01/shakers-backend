package dev.dave.shakers.ratings;

import dev.dave.shakers.games.Game;
import dev.dave.shakers.matches.MatchFormat;
import dev.dave.shakers.users.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ratings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Rating {

    public static final int STARTING_ELO = 1200;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "game_id", nullable = false)
    private Game game;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private MatchFormat format;

    @Column(nullable = false)
    private int elo = STARTING_ELO;

    @Column(nullable = false)
    private int wins;

    @Column(nullable = false)
    private int losses;

    @Column(nullable = false)
    private int currentStreak;

    @Column(nullable = false)
    private int bestStreak;

    // When they last played (a match's reportedAt), not when it was confirmed
    private Instant lastPlayedAt;

    Rating(User user, Game game, MatchFormat format) {
        this.user = user;
        this.game = game;
        this.format = format;
    }

    void recordWin(int delta, Instant playedAt) {
        elo += delta;
        wins++;
        currentStreak++;
        bestStreak = Math.max(bestStreak, currentStreak);
        played(playedAt);
    }

    void recordLoss(int delta, Instant playedAt) {
        elo -= delta;
        losses++;
        currentStreak = 0;
        played(playedAt);
    }

    // Matches can be confirmed out of the order they were played (auto-confirm), so this never moves backwards
    private void played(Instant playedAt) {
        if (lastPlayedAt == null || playedAt.isAfter(lastPlayedAt)) {
            lastPlayedAt = playedAt;
        }
    }
}
