package com.blindcurve.backend.security;

import java.security.Principal;
import java.util.UUID;

import com.blindcurve.backend.common.error.ApiFailure;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class AccountController {
    private final AccountService accounts;

    AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    AccountService.Profile register(@Valid @RequestBody Registration body, BindingResult validation) {
        if (validation.hasFieldErrors("email")) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "Enter a valid email address (up to 254 characters).");
        }
        if (validation.hasFieldErrors("displayName")) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "Enter a display name (1 to 80 characters).");
        }
        if (validation.hasErrors()) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, AccountService.REGISTRATION_PASSWORD_HELP);
        }
        return accounts.register(body.email(), body.displayName(), body.password());
    }

    @PostMapping("/auth/login")
    AccountService.Tokens login(@Valid @RequestBody Credentials body) {
        return requireTokens(accounts.login(body.email(), body.password()));
    }

    @PostMapping("/auth/refresh")
    AccountService.Tokens refresh(@Valid @RequestBody Refresh body) {
        return requireTokens(accounts.refresh(body.refreshToken()));
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@Valid @RequestBody Refresh body) {
        if (!accounts.logout(body.refreshToken())) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "The HTTP session ended. MQTT revocation is pending.");
        }
    }

    @GetMapping("/users/me")
    AccountService.Profile me(Principal principal) {
        return accounts.me(UUID.fromString(principal.getName()));
    }

    private static AccountService.Tokens requireTokens(AccountService.Tokens tokens) {
        if (tokens == null) {
            throw new ApiFailure(HttpStatus.UNAUTHORIZED, "Invalid credentials or session.");
        }
        return tokens;
    }

    record Registration(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 80) String displayName,
                        @NotBlank @Size(max = 72) String password) {}
    record Credentials(@NotBlank @Size(max = 254) String email,
                       @NotBlank @Size(max = 72) String password) {}
    record Refresh(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String refreshToken) {}
}
