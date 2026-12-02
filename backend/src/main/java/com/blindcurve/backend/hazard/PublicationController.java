package com.blindcurve.backend.hazard;

import java.security.Principal;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class PublicationController {
    private final PublicationService publications;

    PublicationController(PublicationService publications) {
        this.publications = publications;
    }

    @PostMapping("/admin/road-geometries")
    @ResponseStatus(HttpStatus.CREATED)
    PublicationService.GeometryDraft importRoad(Principal actor, @RequestBody PublicationService.GeometryInput body) {
        return publications.importRoad(id(actor), body);
    }

    @PostMapping("/admin/hazards")
    @ResponseStatus(HttpStatus.CREATED)
    PublicationService.Published publish(Principal actor, @RequestBody PublicationService.HazardInput body) {
        return publications.publish(id(actor), body);
    }

    @PostMapping("/admin/hazards/{id}/withdraw")
    PublicationService.Published withdraw(Principal actor, @PathVariable UUID id, @RequestBody Withdrawal body) {
        return publications.withdraw(id(actor), id, body.expectedRevision(), body.reason());
    }

    @GetMapping("/hazard-datasets/current")
    PublicationService.Dataset current() {
        return publications.current();
    }

    @GetMapping("/hazard-datasets/changes")
    PublicationService.Changes changes(@RequestParam long afterVersion) {
        return publications.changes(afterVersion);
    }

    @GetMapping("/hazards")
    PublicationService.Snapshot regional(@RequestParam Double latitude, @RequestParam Double longitude,
            @RequestParam double radiusMeters, @RequestParam(defaultValue = "10") int limit,
            @RequestParam(required = false) Long version) {
        return publications.regional(latitude, longitude, radiusMeters, limit, version);
    }

    @GetMapping("/hazards/{id}")
    PublicationService.Hazard detail(@PathVariable UUID id) {
        return publications.detail(id);
    }

    @GetMapping("/road-geometries/{id}")
    PublicationService.Road road(@PathVariable UUID id) {
        return publications.road(id);
    }

    private static UUID id(Principal principal) {
        return UUID.fromString(principal.getName());
    }

    record Withdrawal(Long expectedRevision, String reason) {}
}
