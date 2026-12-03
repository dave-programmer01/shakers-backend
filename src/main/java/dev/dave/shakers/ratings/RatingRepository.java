package dev.dave.shakers.ratings;

import dev.dave.shakers.matches.MatchFormat;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RatingRepository extends JpaRepository<Rating, UUID> {

    Optional<Rating> findByUserIdAndGameIdAndFormat(UUID userId, UUID gameId, MatchFormat format);

    // Ties on Elo and wins fall back to username, so the order is the same on every request
    @Query("""
            select r from Rating r
            join fetch r.user u
            where r.game.id = :gameId and r.format = :format and r.lastPlayedAt >= :activeSince
            order by r.elo desc, r.wins desc, u.username
            """)
    List<Rating> findLeaderboard(UUID gameId, MatchFormat format, Instant activeSince, Limit limit);

    @Query("""
            select r from Rating r
            join fetch r.game g
            where r.user.id = :userId
            order by g.name, r.format
            """)
    List<Rating> findByUserIdWithGame(UUID userId);
}
