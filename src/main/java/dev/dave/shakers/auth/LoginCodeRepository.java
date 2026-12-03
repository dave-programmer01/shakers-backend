package dev.dave.shakers.auth;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface LoginCodeRepository extends JpaRepository<LoginCode, UUID> {

    boolean existsByEmailAndCreatedAtAfter(String email, Instant since);

    @Modifying
    @Query("update LoginCode c set c.consumedAt = :now where c.email = :email and c.consumedAt is null")
    void consumeUnusedCodes(String email, Instant now);

    // Row lock so parallel guesses can't all read the same attempt count and slip past max-attempts
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<LoginCode> findFirstByEmailAndConsumedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(String email, Instant now);
}
