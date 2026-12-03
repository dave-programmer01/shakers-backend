package dev.dave.shakers.line;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface QueuePartyMemberRepository extends JpaRepository<QueuePartyMember, UUID> {

    boolean existsByUserIdAndActiveTrue(UUID userId);

    // Who to push to about these parties. Not filtered on active: a skipped party's members are already inactive.
    @Query("select m.user.id from QueuePartyMember m where m.party.id in :partyIds and m.user is not null")
    List<UUID> findUserIdsByPartyIds(Collection<UUID> partyIds);
}
