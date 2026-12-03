package dev.dave.shakers.games;

import jakarta.validation.constraints.NotNull;

// Boolean, not boolean: with a primitive, a body of {} would read as false and deactivate the table
public record UpdateTableRequest(@NotNull Boolean active) {
}
