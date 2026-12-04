package com.blindcurve.backend.routing;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import com.blindcurve.backend.common.error.ApiFailure;

@RestController
@RequestMapping("/api/v1/routes")
class RouteController {
    private final RouteProvider provider;

    RouteController(RouteProvider provider) {
        this.provider = provider;
    }

    @PostMapping("/preview")
    Preview preview(@RequestBody Request request) {
        if (request.origin() == null || request.destination() == null ||
                !request.origin().valid() || !request.destination().valid() ||
                request.origin().equals(request.destination())) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "Provide distinct, valid origin and destination coordinates.");
        }
        return new Preview(provider.drivingRoutes(request.origin(), request.destination()));
    }

    record Point(Double latitude, Double longitude) {
        boolean valid() {
            return latitude != null && latitude >= -90 && latitude <= 90 &&
                    longitude != null && longitude >= -180 && longitude <= 180;
        }
        Object waypoint() {
            return java.util.Map.of("location", java.util.Map.of("latLng", this));
        }
    }
    record Request(Point origin, Point destination) {}
    record Route(String encodedPolyline, int distanceMeters, long durationSeconds) {}
    record Preview(List<Route> routes) {}
}

interface RouteProvider {
    List<RouteController.Route> drivingRoutes(RouteController.Point origin, RouteController.Point destination);
}
