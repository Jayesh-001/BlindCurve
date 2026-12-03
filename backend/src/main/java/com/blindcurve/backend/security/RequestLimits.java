package com.blindcurve.backend.security;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;

final class RequestLimits extends OncePerRequestFilter {
    private static final int LIMIT = 256 * 1024;
    private static final int MAX_BUCKETS = 4096;
    private final Map<String, Integer> buckets = new HashMap<>();
    private long minute = -1;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        boolean bench = path.startsWith("/api/v1/mqtt/bench/");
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
        if (path.startsWith("/api/v1/auth/") || path.equals("/api/v1/hazard-reports")) {
            String principal = request.getUserPrincipal() == null ? request.getRemoteAddr()
                    : request.getUserPrincipal().getName();
            if (!allow(path + ":" + principal, path.startsWith("/api/v1/auth/") ? 20 : 30)) {
                response.setHeader("Retry-After", "60");
                problem(response, 429, "Request rate exceeded.");
                return;
            }
        }
        int limit = bench ? 1024 : 16 * 1024;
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
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"type\":\"about:blank\",\"status\":" + status
                + ",\"detail\":\"" + detail + "\"}");
    }
}
