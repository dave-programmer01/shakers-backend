package dev.dave.shakers.push;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PushTokenRepository extends JpaRepository<PushToken, UUID> {

    // Saves the token, or refreshes last_seen_at if it's already there. A token that shows up under another user
    // (someone logged out and a friend logged in on the same phone) moves to that user. One statement, so two
    // registrations of the same token at once can't collide.
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO push_tokens (user_id, token, created_at, last_seen_at)
            VALUES (:userId, :token, :now, :now)
            ON CONFLICT (token) DO UPDATE SET user_id = EXCLUDED.user_id, last_seen_at = EXCLUDED.last_seen_at
            """, nativeQuery = true)
    void register(UUID userId, String token, Instant now);

    @Transactional
    @Modifying
    @Query("delete from PushToken t where t.token = :token and t.userId = :userId")
    void deleteByTokenAndUserId(String token, UUID userId);

    @Transactional
    @Modifying
    @Query("delete from PushToken t where t.token in :tokens")
    void deleteByTokenIn(Collection<String> tokens);

    @Query("select t.token from PushToken t where t.userId in :userIds")
    List<String> findTokensByUserIds(Collection<UUID> userIds);
}
