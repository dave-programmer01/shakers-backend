package dev.dave.shakers.games;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTableRequest(@NotBlank @Size(max = 30) String name) {
}
