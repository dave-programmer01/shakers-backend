package dev.dave.shakers.line;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

// Exactly one of userId (another student) or guestName (someone without an account).
// Used when joining as a pair, and when filling the short side of a NEEDS_PARTNER table.
public record PartnerRequest(
        UUID userId,
        @Size(max = 30) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String guestName
) {
    @AssertTrue(message = "give exactly one of userId or guestName")
    public boolean isExactlyOne() {
        return (userId == null) != (guestName == null);
    }
}
