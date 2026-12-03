package dev.dave.shakers.line;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QueuePartyRepository extends JpaRepository<QueueParty, UUID> {

    List<QueueParty> findByGameIdAndStatusOrderByJoinedAtAscIdAsc(UUID gameId, PartyStatus status);

    List<QueueParty> findByTableIdAndStatusOrderByJoinedAtAscIdAsc(UUID tableId, PartyStatus status);

    long countByTableIdAndStatus(UUID tableId, PartyStatus status);

    // At most one: the unique index allows one active membership per user, across all games
    @Query("select m.party from QueuePartyMember m where m.user.id = :userId and m.active = true")
    Optional<QueueParty> findActiveByUserId(UUID userId);

    // One query for both seated and waiting parties, so the line view comes from a single snapshot
    @Query("""
            select p from QueueParty p
            join fetch p.members m
            left join fetch m.user
            where p.game.id = :gameId and p.status in :statuses
            order by p.joinedAt, p.id
            """)
    List<QueueParty> findWithMembers(UUID gameId, Collection<PartyStatus> statuses);
}
