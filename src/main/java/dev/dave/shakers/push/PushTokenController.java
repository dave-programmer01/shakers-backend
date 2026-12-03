package dev.dave.shakers.push;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class PushTokenController {

    private final PushTokenRepository tokens;
    private final Clock clock;

    // The app sends this after every login and app start: it saves the token, or refreshes it
    @PostMapping("/me/push-tokens")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void register(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PushTokenRequest request) {
        tokens.register(userId(jwt), request.token(), clock.instant());
    }

    // On logout. Only removes your own token; anything else is a no-op, so the answer is always 204.
    // Expo tokens contain [ and ], so the app has to URL-encode the token in the path.
    @DeleteMapping("/me/push-tokens/{token}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unregister(@AuthenticationPrincipal Jwt jwt, @PathVariable String token) {
        tokens.deleteByTokenAndUserId(token, userId(jwt));
    }

    private static UUID userId(Jwt jwt) {
        String subject = jwt.getSubject();
        assert subject != null;
        return UUID.fromString(subject);
    }
}
