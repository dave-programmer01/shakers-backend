package dev.dave.shakers.games;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "game_tables")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GameTable {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // The default for @ManyToOne is EAGER, which would load the game with every table
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "game_id", nullable = false)
    private Game game;

    @Column(nullable = false, length = 30)
    private String name;

    @Setter
    @Column(nullable = false)
    private boolean active = true;

    @CreationTimestamp
    @Column(updatable = false)
    private Instant createdAt;

    public GameTable(Game game, String name) {
        this.game = game;
        this.name = name;
    }
}
