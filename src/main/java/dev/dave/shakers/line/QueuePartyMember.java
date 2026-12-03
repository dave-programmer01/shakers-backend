package dev.dave.shakers.line;

import dev.dave.shakers.users.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "queue_party_members")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class QueuePartyMember {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "party_id", nullable = false)
    private QueueParty party;

    // Exactly one of user and guestName is set (CHECK constraint in V5)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(length = 30)
    private String guestName;

    @Column(nullable = false)
    private boolean active = true;

    private QueuePartyMember(QueueParty party, User user, String guestName) {
        this.party = party;
        this.user = user;
        this.guestName = guestName;
    }

    static QueuePartyMember forUser(QueueParty party, User user) {
        return new QueuePartyMember(party, user, null);
    }

    static QueuePartyMember forGuest(QueueParty party, String guestName) {
        return new QueuePartyMember(party, null, guestName);
    }

    // Only QueueParty.end() calls this
    void deactivate() {
        active = false;
    }
}
