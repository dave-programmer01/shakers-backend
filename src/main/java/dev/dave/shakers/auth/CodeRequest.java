package dev.dave.shakers.auth;

import jakarta.validation.constraints.NotBlank;

public record CodeRequest(@NotBlank String email) {
}
