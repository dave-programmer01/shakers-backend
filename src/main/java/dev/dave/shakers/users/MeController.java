package dev.dave.shakers.users;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping("/me")
@RequiredArgsConstructor
public class MeController {

    private final UserRepository userRepository;

    @GetMapping
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return UserResponse.from(currentUser(jwt));
    }

    @PatchMapping("/username")
    public UserResponse changeUsername(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UsernameRequest request) {
        User user = currentUser(jwt);
        String username = request.username();

        // Re-sending your own name (a retry, or a case change) isn't a conflict
        if (!username.equalsIgnoreCase(user.getUsername()) && userRepository.existsByUsernameIgnoreCase(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That username is taken.");
        }

        user.setUsername(username);
        // saveAndFlush so a lost race hits the unique index here; GlobalExceptionHandler turns that into 409
        return UserResponse.from(userRepository.saveAndFlush(user));
    }

    // 401 when the user was deleted after the token was issued
    private User currentUser(Jwt jwt) {
        String subject = jwt.getSubject();
        assert subject != null;
        return userRepository.findById(UUID.fromString(subject))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This account no longer exists."));
    }
}
