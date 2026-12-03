package dev.dave.shakers.users;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UsernameRequest(
        @NotNull @Size(min = 3, max = 20) @Pattern(regexp = "^[a-zA-Z0-9_]+$") String username
) {
}
