package com.blindcurve.backend.security;

import com.blindcurve.backend.security.MqttBenchLeases.Credential;
import com.blindcurve.backend.security.MqttBenchLeases.Invitation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/mqtt/bench/scopes")
class MqttBenchController {
    private final MqttBenchEnrollment enrollment;

    MqttBenchController(MqttBenchEnrollment enrollment) {
        this.enrollment = enrollment;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Invitation create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Create request) {
        return enrollment.create(jwt, request.publicKey());
    }

    @PostMapping("/abandon")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void abandon(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Create request) {
        enrollment.abandon(jwt, request.publicKey());
    }

    @PostMapping("/{scope}/join")
    Credential join(@AuthenticationPrincipal Jwt jwt, @PathVariable @Pattern(regexp = MqttBenchLeases.IDENTIFIER)
            String scope, @Valid @RequestBody Join request) {
        return enrollment.join(scope, jwt, request.invitation(), request.publicKey());
    }

    @GetMapping("/{scope}/credentials")
    Credential credentials(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = MqttBenchLeases.IDENTIFIER) String scope) {
        return enrollment.credentials(scope, jwt);
    }

    @DeleteMapping("/{scope}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = MqttBenchLeases.IDENTIFIER) String scope) {
        enrollment.revoke(scope, jwt);
    }

    record Create(@NotNull @Pattern(regexp = MqttBenchLeases.SECRET) String publicKey) {}
    record Join(@NotNull @Pattern(regexp = MqttBenchLeases.SECRET) String invitation,
            @NotNull @Pattern(regexp = MqttBenchLeases.SECRET) String publicKey) {}
}
