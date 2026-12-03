package dev.dave.shakers.auth;

import jakarta.validation.constraints.NotBlank;

public record VerifyRequest(@NotBlank String email, @NotBlank String code) {
}
