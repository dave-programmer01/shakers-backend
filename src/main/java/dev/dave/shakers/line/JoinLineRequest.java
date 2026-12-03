package dev.dave.shakers.line;

import jakarta.validation.Valid;

// No partner means joining alone. The requester is always a member; a guest only joins as a partner.
public record JoinLineRequest(@Valid PartnerRequest partner) {
}
