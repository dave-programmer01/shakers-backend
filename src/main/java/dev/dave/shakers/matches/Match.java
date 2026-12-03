package dev.dave.shakers.matches;

import dev.dave.shakers.games.Game;
import dev.dave.shakers.games.GameTable;
import dev.dave.shakers.users.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "matches")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Match {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "game_id", nullable = false)
    private Game game;

    // Null for challenges (v2)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "table_id")
    private GameTable table;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private MatchFormat format;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private MatchStatus status = MatchStatus.PENDING;

    // False if any player is a guest
    @Column(nullable = false)
    private boolean rated;

    @Column(nullable = false, updatable = false)
    private UUID reportedBy;

    @Column(nullable = false, updatable = false)
    private Instant reportedAt;

    private Instant resolvedAt;

    // Who confirmed or rejected it. Null on a CONFIRMED match means nobody answered within 24 hours and
    // MatchAutoConfirmJob confirmed it: that's how an auto-confirm is told apart. Every REJECTED match has one.
    private UUID resolvedBy;

    // Second safeguard: everything that resolves a match holds the game lock (MatchService.lockedMatch), so this
    // shouldn't fire. If something ever skips that rule, whichever save comes second still fails (409).
    @Version
    @Column(nullable = false)
    private long version;

    @OneToMany(mappedBy = "match", cascade = CascadeType.PERSIST)
    @OrderBy("side")
    private List<MatchParticipant> participants = new ArrayList<>();

    public Match(Game game, GameTable table, MatchFormat format, boolean rated, UUID reportedBy, Instant reportedAt) {
        this.game = game;
        this.table = table;
        this.format = format;
        this.rated = rated;
        this.reportedBy = reportedBy;
        this.reportedAt = reportedAt;
    }

    public List<MatchParticipant> getParticipants() {
        return Collections.unmodifiableList(participants);
    }

    public void addParticipant(User user, String guestName, Side side, MatchResult result) {
        participants.add(new MatchParticipant(this, user, guestName, side, result));
    }

    public boolean isLoser(UUID userId) {
        return participants.stream()
                .anyMatch(participant -> participant.getResult() == MatchResult.LOSS && participant.isUser(userId));
    }

    public void confirm(UUID confirmedBy, Instant at) {
        resolve(MatchStatus.CONFIRMED, confirmedBy, at);
    }

    public void reject(UUID rejectedBy, Instant at) {
        resolve(MatchStatus.REJECTED, rejectedBy, at);
    }

    private void resolve(MatchStatus outcome, UUID resolvedBy, Instant at) {
        if (status != MatchStatus.PENDING) {
            throw new IllegalStateException("Match " + id + " is already " + status);
        }
        this.status = outcome;
        this.resolvedBy = resolvedBy;
        this.resolvedAt = at;
    }
}
