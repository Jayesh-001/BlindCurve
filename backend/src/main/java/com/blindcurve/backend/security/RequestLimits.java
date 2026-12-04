package com.blindcurve.backend.security;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;

final class RequestLimits extends OncePerRequestFilter {
    private static final int LIMIT = 256 * 1024;
    private static final int MAX_BUCKETS = 4096;
    private final Map<String, Integer> buckets = new HashMap<>();
    private long minute = -1;
    private final int routeAccountLimit;
    private final int routeGlobalLimit;
    private final LongSupplier nanoTime;
    private final ArrayDeque<Long> routeRequests = new ArrayDeque<>();
    private final Map<String, ArrayDeque<Long>> routeAccounts = new HashMap<>();

    RequestLimits(int routeAccountLimit, int routeGlobalLimit) {
        this(routeAccountLimit, routeGlobalLimit, System::nanoTime);
    }

    RequestLimits(int routeAccountLimit, int routeGlobalLimit, LongSupplier nanoTime) {
        if (routeAccountLimit < 1 || routeGlobalLimit < routeAccountLimit || routeGlobalLimit > 300) {
            throw new IllegalArgumentException("Invalid route request limits");
        }
        this.routeAccountLimit = routeAccountLimit;
        this.routeGlobalLimit = routeGlobalLimit;
        this.nanoTime = nanoTime;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        boolean bench = path.startsWith("/api/v1/mqtt/bench/");
        boolean route = path.equals("/api/v1/routes/preview") && "POST".equals(request.getMethod());
        if (route) {
            response.setHeader("Cache-Control", "no-store");
            if (request.getUserPrincipal() == null) {
                problem(response, 401, "AUTHENTICATION_REQUIRED", "Authentication required.");
                return;
            }
            if (!allowRoute(request.getUserPrincipal().getName())) {
                response.setHeader("Retry-After", "60");
                problem(response, 429, "ROUTE_RATE_LIMITED", "Route request rate exceeded.");
                return;
            }
        }
        if (bench) {
            response.setHeader("Cache-Control", "no-store");
            if (!allow("mqtt-bench:" + request.getUserPrincipal().getName(), 30)) {
                response.setHeader("Retry-After", "60");
                problem(response, 429, "Request rate exceeded.");
                return;
            }
        }
        if (!"POST".equals(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        if (path.startsWith("/api/v1/auth/") || path.equals("/api/v1/hazard-reports")
                || path.equals("/api/v1/blind-curve-marks")) {
            String principal = request.getUserPrincipal() == null ? request.getRemoteAddr()
                    : request.getUserPrincipal().getName();
            if (!allow(path + ":" + principal, path.startsWith("/api/v1/auth/") ? 20 : 30)) {
                response.setHeader("Retry-After", "60");
                problem(response, 429, "Request rate exceeded.");
                return;
            }
        }
        int limit = bench || route ? 1024 : 16 * 1024;
        if (path.equals("/api/v1/admin/road-geometries")) {
            limit = LIMIT;
        }
        if (request.getContentLengthLong() > limit) {
            problem(response, 413, "Request body too large.");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(limit + 1);
        if (body.length > limit) {
            problem(response, 413, "Request body too large.");
            return;
        }
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public ServletInputStream getInputStream() {
                var stream = new ByteArrayInputStream(body);
                return new ServletInputStream() {
                    public int read() { return stream.read(); }
                    public int read(byte[] bytes, int offset, int count) { return stream.read(bytes, offset, count); }
                    public boolean isFinished() { return stream.available() == 0; }
                    public boolean isReady() { return true; }
                    public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                };
            }
        }, response);
    }

    synchronized boolean allowRoute(String subject) {
        long now = nanoTime.getAsLong();
        expireRouteRequests(routeRequests, now);
        if (routeRequests.size() >= routeGlobalLimit) return false;
        routeAccounts.values().removeIf(requests -> {
            expireRouteRequests(requests, now);
            return requests.isEmpty();
        });
        var requests = routeAccounts.computeIfAbsent(subject, ignored -> new ArrayDeque<>());
        if (requests.size() >= routeAccountLimit) return false;
        requests.addLast(now);
        routeRequests.addLast(now);
        return true;
    }

    private static void expireRouteRequests(ArrayDeque<Long> requests, long now) {
        while (!requests.isEmpty() && now - requests.peekFirst() >= TimeUnit.MINUTES.toNanos(1)) {
            requests.removeFirst();
        }
    }

    private synchronized boolean allow(String key, int limit) {
        long current = Instant.now().getEpochSecond() / 60;
        if (minute != current) {
            buckets.clear();
            minute = current;
        }
        if (buckets.size() >= MAX_BUCKETS && !buckets.containsKey(key)) {
            return false;
        }
        int count = buckets.getOrDefault(key, 0);
        if (count >= limit) {
            return false;
        }
        buckets.put(key, count + 1);
        return true;
    }

    static void problem(HttpServletResponse response, int status, String detail) throws IOException {
        problem(response, status, null, detail);
    }

    static void problem(HttpServletResponse response, int status, String code, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"type\":\"about:blank\",\"status\":" + status
                + (code == null ? "" : ",\"code\":\"" + code + "\"")
                + ",\"detail\":\"" + detail + "\"}");
    }
}
