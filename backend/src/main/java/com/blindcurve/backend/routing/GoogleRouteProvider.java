package com.blindcurve.backend.routing;

import com.blindcurve.backend.common.error.ApiFailure;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
final class GoogleRouteProvider implements RouteProvider {
    private static final URI ENDPOINT = URI.create("https://routes.googleapis.com/directions/v2:computeRoutes");
    private HttpClient http;
    private final Semaphore concurrent = new Semaphore(4);
    private final ObjectMapper json;
    private final String key;

    GoogleRouteProvider(ObjectMapper json, @Value("${BC_ROUTES_API_KEY:}") String key) {
        this.json = json;
        this.key = key.trim();
    }

    @Override
    public List<RouteController.Route> drivingRoutes(RouteController.Point origin, RouteController.Point destination) {
        if (!key.matches("[A-Za-z0-9_-]{25,100}")) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "ROUTES_NOT_CONFIGURED", "Route preview is not configured.");
        }
        if (!concurrent.tryAcquire()) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "ROUTE_RATE_LIMITED", "Route capacity reached. Try again later.");
        }
        try {
            var request = HttpRequest.newBuilder(ENDPOINT).timeout(Duration.ofSeconds(6))
                    .header("Content-Type", "application/json")
                    .header("X-Goog-Api-Key", key)
                    .header("X-Goog-FieldMask", "routes.distanceMeters,routes.duration,routes.polyline.encodedPolyline")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                            "origin", origin.waypoint(), "destination", destination.waypoint(),
                            "travelMode", "DRIVE", "routingPreference", "TRAFFIC_UNAWARE",
                            "polylineQuality", "OVERVIEW")))).build();
            var pending = client().sendAsync(request, info -> info.statusCode() == 200
                    ? boundedBody() : HttpResponse.BodySubscribers.replacing(new byte[0]));
            try {
                var response = pending.get(6, TimeUnit.SECONDS);
                checkStatus(response.statusCode());
                return parse(json.readTree(response.body()));
            } catch (TimeoutException ex) {
                pending.cancel(true);
                throw timeout();
            } catch (InterruptedException ex) {
                pending.cancel(true);
                Thread.currentThread().interrupt();
                throw unavailable();
            } catch (ExecutionException ex) {
                if (ex.getCause() instanceof java.net.http.HttpTimeoutException) throw timeout();
                throw unavailable();
            } catch (RuntimeException ex) {
                if (ex instanceof ApiFailure failure) throw failure;
                throw unavailable();
            }
        } catch (java.io.UncheckedIOException ex) {
            throw unavailable();
        } finally {
            concurrent.release();
        }
    }

    private synchronized HttpClient client() {
        if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        return http;
    }

    static void checkStatus(int status) {
        if (status == 401 || status == 403) {
            throw new ApiFailure(HttpStatus.BAD_GATEWAY, "ROUTES_PROVIDER_CREDENTIAL_REJECTED",
                    "Google Routes rejected the server credential or project authorization.");
        }
        if (status == 429) throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "ROUTES_PROVIDER_QUOTA",
                "Google Routes quota reached. Try again later.");
        if (status == 408 || status == 504) throw timeout();
        if (status != 200) throw unavailable();
    }

    static List<RouteController.Route> parse(JsonNode root) {
        if (root == null || !root.isObject()) throw unavailable();
        var routes = root.get("routes");
        if (routes == null) return List.of();
        if (!routes.isArray() || routes.size() > 3) throw unavailable();
        var result = new ArrayList<RouteController.Route>();
        for (var route : routes) {
            var distance = route.path("distanceMeters");
            String duration = route.path("duration").asString("");
            String line = route.path("polyline").path("encodedPolyline").asString("");
            if (!distance.isIntegralNumber() || !distance.canConvertToInt() || distance.intValue() < 0 ||
                    !duration.matches("[0-9]{1,8}(\\.[0-9]{1,9})?s") ||
                    line.length() < 4 || line.length() > 48_000 ||
                    !line.chars().allMatch(value -> value >= 63 && value <= 126)) throw unavailable();
            result.add(new RouteController.Route(line, distance.intValue(),
                    (long) Math.ceil(Double.parseDouble(duration.substring(0, duration.length() - 1)))));
        }
        return List.copyOf(result);
    }

    private static HttpResponse.BodySubscriber<byte[]> boundedBody() {
        var delegate = HttpResponse.BodySubscribers.ofByteArray();
        return new HttpResponse.BodySubscriber<>() {
            private Flow.Subscription subscription;
            private long bytes;
            public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
            public void onSubscribe(Flow.Subscription subscription) {
                this.subscription = subscription;
                delegate.onSubscribe(subscription);
            }
            public void onNext(List<ByteBuffer> data) {
                for (var buffer : data) bytes += buffer.remaining();
                if (bytes > 256 * 1024) {
                    subscription.cancel();
                    delegate.onError(new IOException("Route response exceeded limit"));
                } else {
                    delegate.onNext(data);
                }
            }
            public void onError(Throwable failure) { delegate.onError(failure); }
            public void onComplete() { delegate.onComplete(); }
        };
    }

    private static ApiFailure timeout() {
        return new ApiFailure(HttpStatus.GATEWAY_TIMEOUT, "ROUTES_PROVIDER_TIMEOUT", "Route provider timed out.");
    }
    private static ApiFailure unavailable() {
        return new ApiFailure(HttpStatus.BAD_GATEWAY, "ROUTES_PROVIDER_UNAVAILABLE", "Route provider is unavailable.");
    }
}
