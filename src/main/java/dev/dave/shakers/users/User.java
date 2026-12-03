package dev.dave.shakers.users;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true)
    private String email;

    @Setter
    @Column( length = 20)
    private String username;

    @Enumerated(EnumType.STRING)
    @Setter
    @Column(nullable = false)
    private Role role =  Role.USER;

    @CreationTimestamp
    @Column(updatable = false)
    private Instant createdAt;

    public User(String email){

        this.email = normalizeEmail(email);

    }

    public static String normalizeEmail(String email) {
        if(email == null || email.isBlank()){
            throw new IllegalArgumentException("Email cannot be null or blank");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
