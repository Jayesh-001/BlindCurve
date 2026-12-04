package com.blindcurve.backend.routing;

import com.blindcurve.backend.common.error.ApiFailure;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import org.springframework.http.HttpStatus;
import static org.junit.jupiter.api.Assertions.*;

class RoutePreviewTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final RouteController.Point origin = new RouteController.Point(10.0, 20.0);
    private final RouteController.Point destination = new RouteController.Point(11.0, 21.0);

    @Test void rejectsInvalidCoordinatesBeforeCallingProvider() {
        var controller = new RouteController((a, b) -> fail("Provider must not be called"));
        for (var invalid : List.of(new RouteController.Point(Double.NaN, 20.0),
                new RouteController.Point(10.0, null), new RouteController.Point(91.0, 20.0), origin)) {
            var failure = assertThrows(ApiFailure.class,
                    () -> controller.preview(new RouteController.Request(origin, invalid)));
            assertEquals(HttpStatus.BAD_REQUEST, failure.status());
        }
    }

    @Test void usesAnInjectedProviderAndRetainsNoRouteResult() {
        var controller = new RouteController((a, b) -> {
            assertEquals(origin, a);
            assertEquals(destination, b);
            return List.of();
        });
        assertTrue(controller.preview(new RouteController.Request(origin, destination)).routes().isEmpty());
    }

    @Test void parsesFieldsAndRejectsMalformedProviderData() {
        var parsed = GoogleRouteProvider.parse(json.readTree("""
                {"routes":[{"distanceMeters":1200,"duration":"10.05s","polyline":{"encodedPolyline":"????"}}]}
                """));
        assertEquals(List.of(new RouteController.Route("????", 1200, 11)), parsed);
        assertTrue(GoogleRouteProvider.parse(json.readTree("{}")).isEmpty());
        assertThrows(ApiFailure.class, () -> GoogleRouteProvider.parse(json.readTree("""
                {"routes":[{"distanceMeters":-1,"duration":"bad","polyline":{}}]}
                """)));
    }

    @Test void mapsQuotaAndTimeoutAndHandlesMissingServerKey() {
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                assertThrows(ApiFailure.class, () -> GoogleRouteProvider.checkStatus(429)).status());
        assertEquals(HttpStatus.GATEWAY_TIMEOUT,
                assertThrows(ApiFailure.class, () -> GoogleRouteProvider.checkStatus(504)).status());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ApiFailure.class, () -> new GoogleRouteProvider(json, "")
                        .drivingRoutes(origin, destination)).status());
    }

    @Test void upstreamForbiddenNeverBecomesAccountForbidden() {
        var failure = assertThrows(ApiFailure.class, () -> GoogleRouteProvider.checkStatus(403));
        assertEquals(HttpStatus.BAD_GATEWAY, failure.status());
        assertEquals("ROUTES_PROVIDER_CREDENTIAL_REJECTED", failure.code());
        assertEquals("ROUTES_PROVIDER_QUOTA",
                assertThrows(ApiFailure.class, () -> GoogleRouteProvider.checkStatus(429)).code());
        assertEquals("ROUTES_NOT_CONFIGURED",
                assertThrows(ApiFailure.class, () -> new GoogleRouteProvider(json, "")
                        .drivingRoutes(origin, destination)).code());
    }
}
