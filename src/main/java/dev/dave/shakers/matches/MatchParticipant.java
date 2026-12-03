package dev.dave.shakers.matches;

import dev.dave.shakers.users.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "match_participants")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MatchParticipant {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "match_id", nullable = false)
    private Match match;

    // Exactly one of user and guestName is set (CHECK constraint in V6)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(length = 30)
    private String guestName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 1)
    private Side side;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4)
    private MatchResult result;

    MatchParticipant(Match match, User user, String guestName, Side side, MatchResult result) {
        this.match = match;
        this.user = user;
        this.guestName = guestName;
        this.side = side;
        this.result = result;
    }

    boolean isUser(UUID userId) {
        return user != null && user.getId().equals(userId);
    }
}
