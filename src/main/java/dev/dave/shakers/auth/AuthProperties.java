package dev.dave.shakers.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties("app.auth")
public record AuthProperties(
        @NotBlank String allowedEmailDomain,
        @NotNull Duration codeTtl,
        @Positive int maxAttempts,
        @NotBlank String jwtSecret,
        @NotNull Duration jwtTtl
) {
}
