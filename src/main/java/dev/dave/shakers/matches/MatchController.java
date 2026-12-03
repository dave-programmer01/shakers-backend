package dev.dave.shakers.matches;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class MatchController {

    private final MatchService matchService;

    @PostMapping("/tables/{tableId}/result")
    @ResponseStatus(HttpStatus.CREATED)
    public ReportResultResponse reportResult(@PathVariable UUID tableId, @AuthenticationPrincipal Jwt jwt,
                                             @Valid @RequestBody ReportResultRequest request) {
        return matchService.reportResult(tableId, userId(jwt), request);
    }

    @PostMapping("/matches/{matchId}/confirm")
    public MatchResponse confirm(@PathVariable UUID matchId, @AuthenticationPrincipal Jwt jwt) {
        return matchService.confirm(matchId, userId(jwt));
    }

    @PostMapping("/matches/{matchId}/reject")
    public MatchResponse reject(@PathVariable UUID matchId, @AuthenticationPrincipal Jwt jwt) {
        return matchService.reject(matchId, userId(jwt));
    }

    // Matches waiting for my confirmation: the confirm screen and the push notification (T19) read this
    @GetMapping("/me/matches/pending")
    public List<MatchResponse> pending(@AuthenticationPrincipal Jwt jwt) {
        return matchService.pendingFor(userId(jwt));
    }

    private static UUID userId(Jwt jwt) {
        String subject = jwt.getSubject();
        assert subject != null;
        return UUID.fromString(subject);
    }
}
