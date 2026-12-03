package dev.dave.shakers.line;

// suggestion is null when no solo party is waiting
public record PartnerSuggestionResponse(LineResponse.Party suggestion) {
}
