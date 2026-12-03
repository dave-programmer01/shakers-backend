package dev.dave.shakers.line;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class LineController {

    private final LineService lineService;

    @GetMapping("/games/{gameId}/line")
    public LineResponse line(@PathVariable UUID gameId) {
        return lineService.getLine(gameId);
    }

    // The body is optional: no body, or {}, joins alone
    @PostMapping("/games/{gameId}/line")
    @ResponseStatus(HttpStatus.CREATED)
    public PartyResponse join(@PathVariable UUID gameId, @AuthenticationPrincipal Jwt jwt,
                              @Valid @RequestBody(required = false) JoinLineRequest request) {
        return lineService.join(gameId, userId(jwt), request == null ? null : request.partner());
    }

    @DeleteMapping("/games/{gameId}/line/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@PathVariable UUID gameId, @AuthenticationPrincipal Jwt jwt) {
        lineService.leave(gameId, userId(jwt));
    }

    @GetMapping("/tables/{tableId}/partner-suggestion")
    public PartnerSuggestionResponse partnerSuggestion(@PathVariable UUID tableId) {
        return lineService.suggestPartner(tableId);
    }

    @PostMapping("/tables/{tableId}/partner")
    public LineResponse.Table addPartner(@PathVariable UUID tableId, @AuthenticationPrincipal Jwt jwt,
                                         @Valid @RequestBody PartnerRequest request) {
        return lineService.addPartner(tableId, userId(jwt), request);
    }

    // The same tap that opens the "You're up" notification
    @PostMapping("/tables/{tableId}/check-in")
    public LineResponse.Table checkIn(@PathVariable UUID tableId, @AuthenticationPrincipal Jwt jwt) {
        return lineService.checkIn(tableId, userId(jwt));
    }

    @PostMapping("/tables/{tableId}/skip")
    public LineResponse.Table skip(@PathVariable UUID tableId, @AuthenticationPrincipal Jwt jwt,
                                   @Valid @RequestBody SkipRequest request) {
        return lineService.skip(tableId, userId(jwt), request.partyId());
    }

    private static UUID userId(Jwt jwt) {
        String subject = jwt.getSubject();
        assert subject != null;
        return UUID.fromString(subject);
    }
}
