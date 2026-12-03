package dev.dave.shakers.line;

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
@Table(name = "queue_parties")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class QueueParty {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "game_id", nullable = false)
    private Game game;

    // Set when the party is pulled onto a table
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "table_id")
    private GameTable table;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PartyStatus status = PartyStatus.WAITING;

    // From the injected Clock. Position in line is joinedAt order, then id.
    @Column(nullable = false, updatable = false)
    private Instant joinedAt;

    // When fillTables put the party on a table
    private Instant pulledAt;

    // When they tapped "I'm here". A party that has checked in can never be skipped.
    private Instant checkedInAt;

    @OneToMany(mappedBy = "party", cascade = CascadeType.PERSIST)
    private List<QueuePartyMember> members = new ArrayList<>();

    public QueueParty(Game game, Instant joinedAt) {
        this.game = game;
        this.joinedAt = joinedAt;
    }

    // Read-only so members can only change through this class
    public List<QueuePartyMember> getMembers() {
        return Collections.unmodifiableList(members);
    }

    public void addUser(User user) {
        members.add(QueuePartyMember.forUser(this, user));
    }

    public void addGuest(String guestName) {
        members.add(QueuePartyMember.forGuest(this, guestName));
    }

    public boolean hasActiveMember(UUID userId) {
        return members.stream().anyMatch(member ->
                member.isActive() && member.getUser() != null && member.getUser().getId().equals(userId));
    }

    public void seatAt(GameTable table, Instant pulledAt) {
        this.status = PartyStatus.PLAYING;
        this.table = table;
        this.pulledAt = pulledAt;
        this.checkedInAt = null;
    }

    // Checking in again keeps the first time, so a double-tap is harmless
    public void checkIn(Instant at) {
        if (checkedInAt == null) {
            checkedInAt = at;
        }
    }

    // Status and member deactivation always change together. An ended party with active
    // members would keep its users locked out of every line by the unique index.
    public void end(PartyStatus endStatus) {
        if (endStatus.isActive()) {
            throw new IllegalArgumentException("A party can't end as " + endStatus);
        }
        status = endStatus;
        members.forEach(QueuePartyMember::deactivate);
    }
}
