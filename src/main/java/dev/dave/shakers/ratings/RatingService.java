package dev.dave.shakers.ratings;

import dev.dave.shakers.common.NotFoundException;
import dev.dave.shakers.games.Game;
import dev.dave.shakers.games.GameRepository;
import dev.dave.shakers.matches.Match;
import dev.dave.shakers.matches.MatchFormat;
import dev.dave.shakers.matches.MatchParticipant;
import dev.dave.shakers.matches.MatchRepository;
import dev.dave.shakers.matches.MatchResponse;
import dev.dave.shakers.matches.MatchResult;
import dev.dave.shakers.users.User;
import dev.dave.shakers.users.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RatingService {

    // Only players who played within this window are on a leaderboard. Everyone keeps their rating.
    private static final Duration ACTIVE_WITHIN = Duration.ofDays(30);
    private static final int LEADERBOARD_SIZE = 100;
    private static final int RECENT_MATCHES = 10;

    private final RatingRepository ratings;
    private final GameRepository games;
    private final UserRepository users;
    private final MatchRepository matches;
    private final Clock clock;

    /**
     * Applies a confirmed match to its players' ratings. MatchService.markConfirmed is the only caller.
     * <p>
     * The caller must hold the match's game lock. That's what makes this safe without any locking of its own:
     * two matches with the same player confirmed at once can't lose an update, and two first-ever matches
     * can't both create the same rating row. (MANDATORY at least makes "no transaction at all" fail loudly.)
     * <p>
     * Elo depends on order, and ratings are applied in the order matches are confirmed, not the order they
     * were played: a match auto-confirmed after 24 hours lands after newer matches confirmed by hand. At this
     * scale that moves a rating by a point or two. It's a known property, not a bug. Streaks follow the same
     * confirmation order; lastPlayedAt doesn't (see Rating.played).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(Match match) {
        if (!match.isRated()) {
            return;
        }
        List<Rating> winners = new ArrayList<>();
        List<Rating> losers = new ArrayList<>();
        // A rated match has no guests, so every participant is a user
        for (MatchParticipant participant : match.getParticipants()) {
            Rating rating = ratingFor(participant.getUser(), match);
            (participant.getResult() == MatchResult.WIN ? winners : losers).add(rating);
        }
        int delta = EloCalculator.teamDelta(elos(winners), elos(losers));
        winners.forEach(rating -> rating.recordWin(delta, match.getReportedAt()));
        losers.forEach(rating -> rating.recordLoss(delta, match.getReportedAt()));
    }

    @Transactional(readOnly = true)
    public List<LeaderboardEntry> leaderboard(UUID gameId, MatchFormat format) {
        games.findById(gameId).filter(Game::isActive).orElseThrow(() -> new NotFoundException("Game not found"));
        List<Rating> top = ratings.findLeaderboard(
                gameId, format, clock.instant().minus(ACTIVE_WITHIN), Limit.of(LEADERBOARD_SIZE));

        // Equal Elo shares a rank, and the next rank is skipped: 1, 2, 2, 4
        List<LeaderboardEntry> board = new ArrayList<>();
        for (int i = 0; i < top.size(); i++) {
            Rating rating = top.get(i);
            boolean tiedWithAbove = i > 0 && rating.getElo() == top.get(i - 1).getElo();
            int rank = tiedWithAbove ? board.get(i - 1).rank() : i + 1;
            board.add(LeaderboardEntry.of(rank, rating));
        }
        return board;
    }

    @Transactional(readOnly = true)
    public ProfileResponse profile(UUID userId) {
        User user = users.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        return new ProfileResponse(
                user.getUsername(),
                ratings.findByUserIdWithGame(userId).stream().map(ProfileResponse.GameRating::from).toList(),
                matches.findRecentConfirmed(userId, Limit.of(RECENT_MATCHES)).stream().map(MatchResponse::from).toList());
    }

    // Plain get-or-create: safe because the caller holds the game lock (see apply)
    private Rating ratingFor(User user, Match match) {
        return ratings.findByUserIdAndGameIdAndFormat(user.getId(), match.getGame().getId(), match.getFormat())
                .orElseGet(() -> ratings.save(new Rating(user, match.getGame(), match.getFormat())));
    }

    private static List<Integer> elos(List<Rating> side) {
        return side.stream().map(Rating::getElo).toList();
    }
}
