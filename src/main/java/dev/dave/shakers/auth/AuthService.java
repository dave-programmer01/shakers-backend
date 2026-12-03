package dev.dave.shakers.auth;

import dev.dave.shakers.email.EmailSender;
import dev.dave.shakers.users.User;
import dev.dave.shakers.users.UserRepository;
import dev.dave.shakers.users.UserResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);

    private final LoginCodeRepository loginCodes;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final EmailSender emailSender;
    private final TokenService tokenService;
    private final AuthProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public enum CodeRequestResult { SENT, DOMAIN_NOT_ALLOWED, TOO_SOON }

    @Transactional
    public CodeRequestResult requestCode(String rawEmail) {
        String email = User.normalizeEmail(rawEmail);
        if (!email.endsWith("@" + properties.allowedEmailDomain())) {
            return CodeRequestResult.DOMAIN_NOT_ALLOWED;
        }

        Instant now = clock.instant();
        if (loginCodes.existsByEmailAndCreatedAtAfter(email, now.minus(RESEND_COOLDOWN))) {
            return CodeRequestResult.TOO_SOON;
        }
        loginCodes.consumeUnusedCodes(email, now);

        String code = "%06d".formatted(random.nextInt(1_000_000));
        loginCodes.save(new LoginCode(email, passwordEncoder.encode(code), now, now.plus(properties.codeTtl())));
        emailSender.send(email, "Your Shakers login code",
                "Your Shakers login code is " + code + ". It expires in " + properties.codeTtl().toMinutes() + " minutes.");
        return CodeRequestResult.SENT;
    }

    // Failures return empty rather than throw: an exception would roll back the attempts increment.
    @Transactional
    public Optional<AuthResponse> verify(String rawEmail, String code) {
        String email = User.normalizeEmail(rawEmail);
        Instant now = clock.instant();

        LoginCode loginCode = loginCodes
                .findFirstByEmailAndConsumedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(email, now)
                .orElse(null);
        if (loginCode == null || loginCode.getAttempts() >= properties.maxAttempts()) {
            return Optional.empty();
        }
        if (!passwordEncoder.matches(code, loginCode.getCodeHash())) {
            loginCode.recordFailedAttempt();
            loginCodes.save(loginCode);
            return Optional.empty();
        }

        loginCode.consume(now);
        User user = users.findByEmail(email).orElseGet(() -> users.save(new User(email)));
        return Optional.of(new AuthResponse(tokenService.issue(user), UserResponse.from(user), user.getUsername() == null));
    }
}
