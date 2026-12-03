package dev.dave.shakers.matches;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MatchRepository extends JpaRepository<Match, UUID> {

    // PENDING matches where this user is on the losing side, oldest first
    @Query("""
            select distinct m from Match m
            join m.participants p
            where m.status = dev.dave.shakers.matches.MatchStatus.PENDING
              and p.user.id = :userId
              and p.result = dev.dave.shakers.matches.MatchResult.LOSS
            order by m.reportedAt
            """)
    List<Match> findPendingForLoser(UUID userId);

    // The losing side's users (guests have no phone to push to)
    @Query("""
            select p.user.id from MatchParticipant p
            where p.match.id = :matchId and p.result = dev.dave.shakers.matches.MatchResult.LOSS and p.user is not null
            """)
    List<UUID> findLosingUserIds(UUID matchId);

    // Just the game id, so the game can be locked before the match itself is loaded (MatchService.lockedMatch)
    @Query("select m.game.id from Match m where m.id = :matchId")
    Optional<UUID> findGameIdById(UUID matchId);

    // For MatchAutoConfirmJob, oldest first
    @Query("""
            select m.id from Match m
            where m.status = dev.dave.shakers.matches.MatchStatus.PENDING and m.reportedAt < :cutoff
            order by m.reportedAt
            """)
    List<UUID> findPendingReportedBefore(Instant cutoff);

    // For the profile, newest first
    @Query("""
            select m from Match m
            where m.status = dev.dave.shakers.matches.MatchStatus.CONFIRMED
              and exists (select p from MatchParticipant p where p.match = m and p.user.id = :userId)
            order by m.reportedAt desc
            """)
    List<Match> findRecentConfirmed(UUID userId, Limit limit);
}
