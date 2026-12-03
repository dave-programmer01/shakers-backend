package dev.dave.shakers.auth;

import dev.dave.shakers.users.UserResponse;

public record AuthResponse(String token, UserResponse user, boolean needsUsername) {
}
