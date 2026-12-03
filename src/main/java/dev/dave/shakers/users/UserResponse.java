package dev.dave.shakers.users;

import java.util.UUID;

public record UserResponse(UUID id, String email, String username, Role role) {

    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getUsername(), user.getRole());
    }
}
