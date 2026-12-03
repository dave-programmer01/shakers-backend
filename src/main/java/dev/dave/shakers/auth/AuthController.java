package dev.dave.shakers.auth;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    // 202 whether or not an account exists, so this can't be used to probe for accounts
    @PostMapping("/request-code")
    public ResponseEntity<Void> requestCode(@Valid @RequestBody CodeRequest request) {
        return switch (authService.requestCode(request.email())) {
            case SENT -> ResponseEntity.accepted().build();
            case DOMAIN_NOT_ALLOWED -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use your student email.");
            case TOO_SOON -> throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Wait a minute before requesting another code.");
        };
    }

    // Thrown here, after AuthService's transaction has committed, so a failed attempt still counts
    @PostMapping("/verify")
    public AuthResponse verify(@Valid @RequestBody VerifyRequest request) {
        return authService.verify(request.email(), request.code())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired code."));
    }
}
